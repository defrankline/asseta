package com.asseta.supervisor.ui.accountability

import com.asseta.core.database.ClientOperationEntity
import com.asseta.core.domain.inbox.InboxStatus
import com.asseta.core.model.ClientOperationStatus
import com.asseta.core.model.sync.AccountabilityOps
import com.asseta.core.model.sync.CashTransferDto
import com.asseta.core.model.sync.CustodianDto
import com.asseta.core.model.sync.FieldHoursPurchaseDto
import com.asseta.core.model.sync.FloatEntryDto
import com.asseta.core.model.sync.MachineHoursDto
import com.asseta.core.model.sync.PurchaseTotalsDto
import com.asseta.core.sync.data.FieldAccountabilityCache
import com.asseta.supervisor.ui.Route
import com.asseta.supervisor.ui.isForm
import com.asseta.supervisor.ui.title
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountabilityPresentationTest {
    private fun custodian(id: String, name: String) = CustodianDto(id, name, null, hasLogin = false, isActive = true, kind = "OPERATOR")
    private fun transfer(id: String, from: String, to: String, status: String = CashTransferDto.PENDING, clientId: String? = null) =
        CashTransferDto(id, clientId, from, to, "50000", null, "TZS", status, "2026-10-25T08:00:00Z", "2026-10-25T08:00:00Z", source = "SYNC")
    private fun op(id: String, type: String, entity: String, status: ClientOperationStatus = ClientOperationStatus.PENDING) =
        ClientOperationEntity(id, "t", type, "x", entity, "{}", null, 1_000L, status, 0, null, null, null)

    private val cache = FieldAccountabilityCache(
        custodians = listOf(custodian("me", "Asha"), custodian("op1", "Baraka")),
        transfers = listOf(transfer("t1", "op1", "me"), transfer("t2", "me", "op1", CashTransferDto.ACKNOWLEDGED, clientId = "c2")),
        floats = listOf(FloatEntryDto("f1", "me", "FLOAT_ISSUED", "100000", "TZS", "2026-10-24T08:00:00Z", ackRequired = true, ackStatus = "PENDING")),
    )

    @Test
    fun `cash to acknowledge lists transfers to me and floats, minus answered ones`() {
        val rows = MoneyAccountability.toAcknowledge(cache, "me", emptySet())
        assertEquals(listOf("Transfer from Baraka", "Float from the office"), rows.map { it.title })
        val answered = MoneyAccountability.answeredIds(listOf(op("o1", AccountabilityOps.CASH_TRANSFER_ACKNOWLEDGEMENT, "t1")))
        assertEquals(listOf("f1"), MoneyAccountability.toAcknowledge(cache, "me", answered).map { it.id })
    }

    @Test
    fun `transfers merge my server transfers with unsynced ones`() {
        val local = op("o2", AccountabilityOps.CASH_TRANSFER, "c9")
        val already = op("o3", AccountabilityOps.CASH_TRANSFER, "c2", ClientOperationStatus.ACKED)
        val rows = MoneyAccountability.transfers(cache, "me", listOf(local, already)) { mapOf("to_staff_id" to "op1", "amount" to "7000", "currency" to "TZS") }
        assertEquals(3, rows.size) // c2 is the server's t2
        assertEquals(InboxStatus.WAITING, rows.first { it.key == "o2" }.status)
        assertEquals("To Baraka", rows.first { it.key == "t2" }.title)
        assertEquals("Acknowledged", rows.first { it.key == "t2" }.statusText)
        assertEquals("From Baraka", rows.first { it.key == "t1" }.title)
    }

    @Test
    fun `custodian options list me first and purchases show hours left`() {
        assertEquals(listOf("Me", "Baraka"), custodianOptions(cache.custodians, "me").map { it.title })
        val p = FieldHoursPurchaseDto("p1", "HP-2026-00001", "c1", "Joe", "m1", "20", "ACTIVE",
            PurchaseTotalsDto("20", "20", "8", "12", "0"), listOf(MachineHoursDto("m1", "0"), MachineHoursDto("m2", "12")))
        assertEquals("HP-2026-00001 · 12 h left", purchaseOptions(listOf(p)).single().title)
        assertEquals("m2", HoursTransferViewModel.defaultFrom(p))
    }

    @Test
    fun `hours sale total wording`() {
        val book = com.asseta.core.domain.accountability.HoursPriceBook(
            prices = mapOf("ex01" to com.asseta.core.domain.accountability.HoursPrice("ex01", java.math.BigDecimal("95000.0000"), java.math.BigDecimal.ZERO, "TZS")),
            discounts = mapOf("acme" to java.math.BigDecimal("10.00")),
        )
        fun line(customer: String?, hours: String, walkIn: Boolean = false, machine: String? = "ex01") =
            FieldAccountabilityTexts.hoursPrice(com.asseta.core.domain.accountability.HoursPricing.price(book, machine, customer, walkIn, hours))
        assertEquals("Total: TZS 570,000 (6 h × 95,000/h)", line(null, "6"))
        assertEquals("Total: TZS 513,000 (6 h × 95,000/h less 10% discount)", line("acme", "6"))
        assertEquals("Total: TZS 570,000 (6 h × 95,000/h)", line("acme", "6", walkIn = true))
        assertEquals("Total: TZS 1,068,750 (12.5 h × 95,000/h less 10% discount)", line("acme", "12.5"))
        assertEquals("The price is set when the sale reaches the office.", line(null, "6", machine = "other"))
        assertEquals(null, line(null, "", machine = "ex01"))
        assertEquals(null, line(null, "6", machine = null))
    }

    @Test
    fun `sell hours status tells money from credit`() {
        val book = com.asseta.core.domain.accountability.HoursPriceBook(
            prices = mapOf("ex01" to com.asseta.core.domain.accountability.HoursPrice("ex01", java.math.BigDecimal("95000"), java.math.BigDecimal.ZERO, "TZS", 0)),
        )
        val price = com.asseta.core.domain.accountability.HoursPricing.price(book, "ex01", null, false, "10")
        val cash = com.asseta.core.domain.accountability.PaymentMethod.CASH
        val credit = com.asseta.core.domain.accountability.PaymentMethod.CREDIT
        fun status(vararg lines: Pair<com.asseta.core.domain.accountability.PaymentMethod, String>) = FieldAccountabilityTexts.paymentStatus(
            com.asseta.core.domain.accountability.HoursPayments.summary(lines.map { com.asseta.core.domain.accountability.PaymentLine(it.first, it.second) }, price),
        )
        // 950,000: cash 500,000 + credit 450,000 is covered, but not paid in full.
        assertEquals("Paid 500,000 · on credit 450,000", status(cash to "500000", credit to "450000"))
        assertEquals("On credit 950,000", status(credit to "950000"))
        assertEquals("Paid 300,000 · on credit 450,000 · balance 200,000", status(cash to "300000", credit to "450000"))
        assertEquals("On credit 450,000 · balance 500,000", status(credit to "450000"))
        // Without credit, as before.
        assertEquals("Fully paid · balance 0", status(cash to "950000"))
        assertEquals("Part paid · balance 450,000", status(cash to "500000"))
        assertEquals("Not paid yet", status())
        assertEquals("The payments add up to more than the total of TZS 950,000.", status(cash to "500000", credit to "500000"))
    }

    @Test
    fun `hours sale payment wording`() {
        val book = com.asseta.core.domain.accountability.HoursPriceBook(
            prices = mapOf("ex01" to com.asseta.core.domain.accountability.HoursPrice("ex01", java.math.BigDecimal("95000"), java.math.BigDecimal.ZERO, "TZS", 2)),
        )
        val price = com.asseta.core.domain.accountability.HoursPricing.price(book, "ex01", null, false, "6")
        fun lines(vararg amounts: String, p: com.asseta.core.domain.accountability.HoursSalePrice = price) = FieldAccountabilityTexts.paymentSummary(
            com.asseta.core.domain.accountability.HoursPayments.summary(amounts.map { com.asseta.core.domain.accountability.PaymentLine(amountText = it) }, p),
        )
        assertEquals(listOf("Paid TZS 0 of TZS 570,000 · Balance TZS 570,000", "Not paid yet"), lines())
        assertEquals(listOf("Paid TZS 300,000 of TZS 570,000 · Balance TZS 270,000", "Part paid (balance TZS 270,000)"), lines("300000"))
        assertEquals(listOf("Paid TZS 570,000 of TZS 570,000 · Balance TZS 0", "Fully paid"), lines("300000", "270000"))
        assertEquals(
            listOf("Paid TZS 570,000.50 of TZS 570,000 · Balance TZS 0", "The payments add up to more than the total of TZS 570,000."),
            lines("300000", "270000.50"),
        )
        assertEquals(listOf("Paid 300,000"), lines("300000", p = com.asseta.core.domain.accountability.HoursSalePrice.Unpriced))
        assertEquals(listOf("Not paid yet"), lines(p = com.asseta.core.domain.accountability.HoursSalePrice.Unpriced))
        assertEquals("Bank and mobile-money payments are recorded by the office.", FieldAccountabilityTexts.NONCASH_BY_OFFICE)
        assertEquals("Add payment", FieldAccountabilityTexts.ADD_PAYMENT)
        assertEquals("Payment 2", FieldAccountabilityTexts.paymentNumber(2))
        assertEquals("Photo of the slip or message (optional)", FieldAccountabilityTexts.LINE_PHOTO)
    }

    @Test
    fun `hours sale payment footer follows the lines and the cash activation policy`() {
        val cash = com.asseta.core.domain.accountability.PaymentMethod.CASH
        val bank = com.asseta.core.domain.accountability.PaymentMethod.BANK
        val mobile = com.asseta.core.domain.accountability.PaymentMethod.MOBILE_MONEY
        val verify = com.asseta.core.domain.accountability.HoursCashActivation.VERIFY
        val handover = com.asseta.core.domain.accountability.HoursCashActivation.ON_HANDOVER
        val recording = com.asseta.core.domain.accountability.HoursCashActivation.ON_RECORDING
        val verified = "Hours become available only after someone else verifies this payment."
        val withCashParts = "$verified Cash parts: hand them over; the office confirms the handover."
        fun footer(a: com.asseta.core.domain.accountability.HoursCashActivation, vararg m: com.asseta.core.domain.accountability.PaymentMethod) =
            FieldAccountabilityTexts.paymentFooter(m.toList(), a)
        // VERIFY: unchanged for every mix.
        assertEquals(verified, footer(verify, cash))
        assertEquals(verified, footer(verify, cash, cash))
        assertEquals(verified, footer(verify, cash, bank))
        assertEquals(verified, footer(verify, mobile))
        // Only cash.
        assertEquals("The hours are available once this sale syncs. You hold this cash until you hand it over.", footer(recording, cash))
        assertEquals("The hours are available once this sale syncs. You hold this cash until you hand it over.", footer(recording, cash, cash))
        assertEquals("The hours become available when the office confirms your handover of this cash.", footer(handover, cash))
        assertEquals("The hours become available when the office confirms your handover of this cash.", footer(handover, cash, cash))
        // Cash with bank or mobile money.
        assertEquals(withCashParts, footer(recording, cash, bank))
        assertEquals(withCashParts, footer(handover, mobile, cash))
        // No cash: bank and mobile money always wait for verification.
        assertEquals(verified, footer(recording, bank))
        assertEquals(verified, footer(handover, bank, mobile))
    }

    @Test
    fun `hours sale form opens with one cash line that follows the total until typed`() {
        val book = com.asseta.core.domain.accountability.HoursPriceBook(
            prices = mapOf("ex01" to com.asseta.core.domain.accountability.HoursPrice("ex01", java.math.BigDecimal("95000"), java.math.BigDecimal.ZERO, "TZS", 2)),
        )
        val opened = HoursSaleForm()
        val line = opened.payments.single()
        assertEquals(com.asseta.core.domain.accountability.PaymentMethod.CASH, line.method)
        assertEquals("", line.amountText)
        val six = opened.copy(machineId = "ex01", hours = "6").following(book)
        assertEquals("570000", six.payments.single().amountText)
        assertEquals(listOf("Paid TZS 570,000 of TZS 570,000 · Balance TZS 0", "Fully paid"),
            FieldAccountabilityTexts.paymentSummary(com.asseta.core.domain.accountability.HoursPayments.summary(six.payments, six.price(book))))
        assertEquals("380000", six.copy(hours = "4").following(book).payments.single().amountText)
        val typed = six.line(0) { it.typed("500000") }.copy(hours = "4").following(book)
        assertEquals("500000", typed.payments.single().amountText)
        assertEquals(listOf("Not paid yet"), FieldAccountabilityTexts.paymentSummary(
            com.asseta.core.domain.accountability.HoursPayments.summary(emptyList(), com.asseta.core.domain.accountability.HoursSalePrice.Hidden)))
    }

    @Test
    fun `a payment line's photo label changes once a photo is attached`() {
        assertEquals("Photo of the slip or message (optional)", FieldAccountabilityTexts.linePhoto(0))
        assertEquals("Photo of the message attached", FieldAccountabilityTexts.linePhoto(1))
        assertEquals("Photo of the message attached (2)", FieldAccountabilityTexts.linePhoto(2))
    }

    @Test
    fun `hours sale on the sync screen lists its payments`() {
        fun title(json: String?) = com.asseta.supervisor.ui.FieldTexts.outboxTitle(
            AccountabilityOps.HOURS_PURCHASE, json?.let { kotlinx.serialization.json.Json.parseToJsonElement(it) as kotlinx.serialization.json.JsonObject },
        )
        assertEquals("Hours sale", title(null))
        assertEquals("Hours sale · Not paid yet", title("""{"hours":"6"}"""))
        assertEquals("Hours sale · Cash 570,000", title("""{"payment":{"method":"CASH","amount":"570000"}}"""))
        assertEquals(
            "Hours sale · Cash 300,000 + Bank 200,000 + Mobile money 70,000.5",
            title("""{"payments":[{"method":"CASH","amount":"300000"},{"method":"BANK","amount":"200000"},{"method":"MOBILE_MONEY","amount":"70000.50"}]}"""),
        )
    }

    @Test
    fun `credit sale wording`() {
        val T = FieldAccountabilityTexts
        assertEquals(listOf("Cash", "Bank", "M-money", "Credit"), com.asseta.core.domain.accountability.PaymentMethod.entries.map(T::methodChip))
        assertEquals("On credit", T.amountLabel(com.asseta.core.domain.accountability.PaymentMethod.CREDIT))
        assertEquals("Credit is for registered customers. Change the payment to cash, bank or mobile money, or choose a registered customer.", T.conflict("WALK_IN_NO_CREDIT"))
        fun title(json: String) = com.asseta.supervisor.ui.FieldTexts.outboxTitle(
            AccountabilityOps.HOURS_PURCHASE, kotlinx.serialization.json.Json.parseToJsonElement(json) as kotlinx.serialization.json.JsonObject,
        )
        assertEquals("Hours sale · Cash 1,000,000 + Credit 900,000",
            title("""{"payments":[{"method":"CASH","amount":"1000000"},{"method":"CREDIT","amount":"900000"}]}"""))
    }

    @Test
    fun `routes are titled and presented as forms`() {
        assertEquals("Sell hours", Route.HoursSale.title("Acme"))
        assertEquals("Cash float", Route.CashAck("f1", isFloat = true).title("Acme"))
        listOf(Route.HoursTransfer, Route.CashTransfer, Route.Retention, Route.Baseline("m"), Route.Correction("r"))
            .forEach { assertTrue(it.isForm) }
    }
}
