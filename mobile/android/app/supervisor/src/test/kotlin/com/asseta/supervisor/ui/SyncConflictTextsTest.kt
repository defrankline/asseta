package com.asseta.supervisor.ui

import com.asseta.core.database.ClientOperationEntity
import com.asseta.core.domain.accountability.PaymentMethod
import com.asseta.core.domain.accountability.RemittanceMethod
import com.asseta.core.model.ClientOperationStatus
import com.asseta.core.model.sync.OpTypes
import com.asseta.core.sync.data.ResendPhoto
import com.asseta.core.sync.data.ResendSource
import com.asseta.supervisor.ui.accountability.FieldAccountabilityTexts
import com.asseta.supervisor.ui.finance.CashForm
import com.asseta.supervisor.ui.home.InvoicePaymentForm
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Sync conflicts in plain words, the actions offered, and "Edit and send again" prefill (same wording as iOS). */
class SyncConflictTextsTest {
    private fun payload(text: String) = Json.parseToJsonElement(text).jsonObject

    private fun op(status: ClientOperationStatus, opType: String = "HOURS_PURCHASE", code: String? = null, message: String? = null) =
        ClientOperationEntity("o1", "t", opType, "e", "x", "{}", null, 1, status, 1, message, null, errorCode = code)

    @Test
    fun conflictsAreInPlainWordsNeverARawCodeOrServerState() {
        assertEquals(
            "This bank or mobile-money reference was already used on another payment. Check the slip, or leave the reference empty.",
            FieldTexts.problem("DUPLICATE_PAYMENT_REFERENCE", "A payment with this method and reference exists"),
        )
        assertEquals(
            "Credit is for registered customers. Change the payment to cash, bank or mobile money, or choose a registered customer.",
            FieldTexts.problem("WALK_IN_NO_CREDIT", "A walk-in customer cannot buy on credit"),
        )
        assertEquals("The payments add up to more than the sale.", FieldAccountabilityTexts.conflict("PAYMENTS_EXCEED_TOTAL"))
        // Unknown codes: the server's message, without the code in front.
        assertEquals("Something new happened", FieldTexts.problem("SOMETHING_NEW", "Something new happened"))
        assertEquals("Something new happened", FieldTexts.problem("SOMETHING_NEW", "SOMETHING_NEW: Something new happened"))
        assertEquals(FieldTexts.PROBLEM_FALLBACK, FieldTexts.problem("SOMETHING_NEW", null))
        val item = OutboxItem(op(ClientOperationStatus.CONFLICT, code = "SOMETHING_NEW", message = "OTHER_CODE: Try again"), "Hours sale", null)
        assertEquals("Try again", item.problem)
        assertEquals(null, OutboxItem(op(ClientOperationStatus.PENDING), "Hours sale", null).problem)
    }

    @Test
    fun groupFootersAndActions() {
        assertEquals(
            "The server could not accept these as they are. Nothing was lost: fix and send again, or remove it from this phone. The office can also resolve it.",
            FieldTexts.CONFLICTS_FOOTER,
        )
        assertEquals("Edit and send again", FieldTexts.EDIT_AND_SEND)
        assertEquals("Remove from this phone", FieldTexts.REMOVE_FROM_PHONE)
        assertEquals("Remove this record from this phone? The office still sees it and decides.", FieldTexts.REMOVE_CONFIRM)
        // Edit is offered for the forms that exist; remove for every conflicted / rejected item.
        assertTrue(OutboxItem(op(ClientOperationStatus.CONFLICT), "", null).canEdit)
        assertTrue(OutboxItem(op(ClientOperationStatus.FAILED, OpTypes.CASH_HANDOVER), "", null).canEdit)
        assertFalse(OutboxItem(op(ClientOperationStatus.CONFLICT, OpTypes.EXPENSE), "", null).canEdit)
        assertTrue(OutboxItem(op(ClientOperationStatus.CONFLICT, OpTypes.EXPENSE), "", null).canRemove)
        assertFalse(OutboxItem(op(ClientOperationStatus.PENDING), "", null).canRemove)
        assertFalse(OutboxItem(op(ClientOperationStatus.CONFLICT).copy(resentAs = "n"), "", null).canEdit)
    }

    @Test
    fun resolutionsSayWhoResolvedItAndWhy() {
        assertEquals("Resolved by the office (Asha): Paid twice", FieldTexts.resolution("DISMISSED", "Paid twice", "Asha", false, false))
        assertEquals("Resolved by the office: Paid twice", FieldTexts.resolution("DISMISSED", "Paid twice", null, false, false))
        assertEquals("Recorded again by the office: From the slip", FieldTexts.resolution("RECAPTURED", "From the slip", "Asha", false, false))
        assertEquals("Sent again from the phone", FieldTexts.resolution("RECAPTURED", "Corrected and sent again from the phone", null, true, true))
        assertEquals("Sent again from the phone", FieldTexts.resolution(null, null, null, false, true))
        val resolved = ResolvedItem(op(ClientOperationStatus.CONFLICT).copy(resolutionOutcome = "DISMISSED", resolutionReason = "Duplicate", resolvedByName = "Asha"), "Hours sale")
        assertEquals("Resolved by the office (Asha): Duplicate", resolved.text)
    }

    @Test
    fun aConflictedSaleOpensPrefilledWithEachLinesPhotos() {
        val p = payload(
            """{"client_id":"c","customer_id":"cu","machine_id":"m","hours":"20","note":"n","payments":[
            {"method":"CASH","amount":"1000","received_at":"2026-10-21T08:00:00Z","staff_member_id":"s2"},
            {"method":"BANK","amount":"500","reference":"SLIP-1","evidence_upload_ids":["srv-1"]},
            {"method":"CREDIT","amount":"300"}]}""",
        )
        val photo = ResendPhoto("loc-1", "srv-1", byteArrayOf(1), 5)
        val source = ResendSource(op(ClientOperationStatus.CONFLICT), p, listOf(photo))
        val lines = source.salePhotoLines()
        assertEquals(listOf(0, 1, 0), lines.map { it.size })
        val form = ResendPrefill.hoursSale(p, lines.map(ResendPrefill::photos))
        assertEquals(listOf(PaymentMethod.CASH, PaymentMethod.BANK, PaymentMethod.CREDIT), form.payments.map { it.method })
        assertEquals(listOf("1000", "500", "300"), form.payments.map { it.amountText })
        assertEquals("SLIP-1", form.payments[1].reference)
        assertEquals("cu" to "s2", form.customerId to form.holderId)
        assertEquals(1, form.photosOf(1).size)
        assertFalse(form.walkIn)
        // A walk-in sale with one payment: all photos belong to it.
        val walkIn = payload("""{"client_id":"c","walk_in":{"name":"Joe","phone":"0700"},"machine_id":"m","hours":"2","payment":{"method":"MOBILE_MONEY","amount":"10"}}""")
        val single = ResendSource(op(ClientOperationStatus.CONFLICT), walkIn, listOf(photo))
        val w = ResendPrefill.hoursSale(walkIn, single.salePhotoLines().map(ResendPrefill::photos))
        assertTrue(w.walkIn)
        assertEquals("Joe" to "0700", w.walkInName to w.walkInPhone)
        assertEquals(1, w.photosOf(0).size)
    }

    @Test
    fun cashAndInvoicePaymentsOpenPrefilled() {
        val collection = ResendPrefill.cashCollection(
            payload("""{"client_id":"c","customer_id":"cu","amount":"50000","currency":"TZS","received_at":"2026-10-21T08:00:00Z","reference":"R","purchase_id":"p1"}"""),
            CashForm(kind = "COLLECTION", atMs = 1),
        )
        assertEquals(listOf("cu", "50000", "TZS", "R", "p1"), listOf(collection.customerId, collection.amount, collection.currency, collection.reference, collection.purchaseId))
        assertEquals(java.time.Instant.parse("2026-10-21T08:00:00Z").toEpochMilli(), collection.atMs)
        val handover = ResendPrefill.cashHandover(
            payload("""{"client_id":"c","amount":"9000","currency":"TZS","handed_at":"2026-10-21T08:00:00Z","method":"MOBILE_MONEY","deposit_account_id":"a1","split_id":"s"}"""),
            emptyList(), CashForm(kind = "HANDOVER", atMs = 1),
        )
        assertEquals(RemittanceMethod.MOBILE_MONEY, handover.method)
        assertEquals("a1" to "9000", handover.depositAccountId to handover.amount)
        assertFalse(handover.split)
        val payment = ResendPrefill.invoicePayment(
            payload("""{"invoice_id":"i1","amount":"700","method":"BANK","reference":"","received_at":"2026-10-21T08:00:00Z"}"""),
            emptyList(), InvoicePaymentForm(atMs = 1),
        )
        assertEquals(listOf("i1", "700"), listOf(payment.invoiceId, payment.amount))
        assertEquals(PaymentMethod.BANK, payment.method)
    }

    @Test
    fun walkInCustomersAreMarkedInThePicker() {
        assertEquals("Joe · walk-in", FieldAccountabilityTexts.customerOption("Joe", true))
        assertEquals("Road Builders", FieldAccountabilityTexts.customerOption("Road Builders", false))
    }
}
