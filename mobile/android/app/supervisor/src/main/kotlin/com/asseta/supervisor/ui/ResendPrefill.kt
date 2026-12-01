package com.asseta.supervisor.ui

import com.asseta.core.domain.accountability.PaymentLine
import com.asseta.core.domain.accountability.PaymentMethod
import com.asseta.core.domain.accountability.RemittanceMethod
import com.asseta.core.sync.data.IsoTime
import com.asseta.core.sync.data.ResendPhoto
import com.asseta.supervisor.capture.CapturedPhoto
import com.asseta.supervisor.ui.accountability.HoursSaleForm
import com.asseta.supervisor.ui.finance.CashForm
import com.asseta.supervisor.ui.home.InvoicePaymentForm
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * "Edit and send again": the stored payload of a conflicted or refused operation turned back into its form, as it was
 * typed (pure, unit-tested; same on iOS). Saving the form queues a new operation that replaces the old one.
 */
object ResendPrefill {
    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }
    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
    private fun time(raw: String?, fallback: Long): Long = raw?.let { runCatching { IsoTime.parse(it).toEpochMilli() }.getOrNull() } ?: fallback

    fun photos(list: List<ResendPhoto>): List<CapturedPhoto> = list.map { CapturedPhoto(it.jpeg, 0, it.takenAtMs) }

    /** An HOURS_PURCHASE payload as the sale form ([photoLines]: each payment line's photos). */
    fun hoursSale(p: JsonObject, photoLines: List<List<CapturedPhoto>>): HoursSaleForm {
        val walkIn = p.obj("walk_in")
        val parts = (p["payments"] as? JsonArray)?.mapNotNull { it as? JsonObject }?.takeIf { it.isNotEmpty() }
            ?: listOfNotNull(p.obj("payment"))
        val lines = parts.map { part ->
            val method = PaymentMethod.entries.firstOrNull { it.wire == part.text("method") } ?: PaymentMethod.CASH
            PaymentLine(method = method, amountText = part.text("amount").orEmpty(), reference = part.text("reference").orEmpty())
        }
        return HoursSaleForm(
            walkIn = walkIn != null,
            customerId = p.text("customer_id"),
            walkInName = walkIn?.text("name").orEmpty(),
            walkInPhone = walkIn?.text("phone").orEmpty(),
            machineId = p.text("machine_id"),
            hours = p.text("hours").orEmpty(),
            payments = lines,
            note = p.text("note").orEmpty(),
            holderId = parts.firstNotNullOfOrNull { it.text("staff_member_id") },
            photos = lines.indices.map { photoLines.getOrNull(it).orEmpty() },
        )
    }

    /** A CASH_COLLECTION payload as the collection form. */
    fun cashCollection(p: JsonObject, base: CashForm): CashForm = base.copy(
        customerId = p.text("customer_id"),
        amount = p.text("amount").orEmpty(),
        currency = p.text("currency") ?: base.currency,
        reference = p.text("reference").orEmpty(),
        note = p.text("note").orEmpty(),
        atMs = time(p.text("received_at"), base.atMs),
        holderId = p.text("staff_member_id"),
        purchaseId = p.text("purchase_id"),
    )

    /**
     * A CASH_HANDOVER payload as the handover form. A part of a split handover opens as one handover of that part
     * (its own amount, method, account and photos).
     */
    fun cashHandover(p: JsonObject, photos: List<CapturedPhoto>, base: CashForm): CashForm = base.copy(
        amount = p.text("amount").orEmpty(),
        currency = p.text("currency") ?: base.currency,
        note = p.text("note").orEmpty(),
        atMs = time(p.text("handed_at"), base.atMs),
        holderId = p.text("staff_member_id"),
        method = RemittanceMethod.ofWire(p.text("method")) ?: base.method,
        depositAccountId = p.text("deposit_account_id"),
        photos = photos,
        partialReason = p.text("partial_reason").orEmpty(),
        partialReasonId = p.text("partial_reason_id"),
    )

    /** A CREDIT_INVOICE_PAYMENT payload as the invoice payment form. */
    fun invoicePayment(p: JsonObject, photos: List<CapturedPhoto>, base: InvoicePaymentForm): InvoicePaymentForm = base.copy(
        invoiceId = p.text("invoice_id") ?: base.invoiceId,
        amount = p.text("amount").orEmpty(),
        method = PaymentMethod.entries.firstOrNull { it.wire == p.text("method") && it != PaymentMethod.CREDIT } ?: PaymentMethod.CASH,
        reference = p.text("reference").orEmpty(),
        atMs = time(p.text("received_at"), base.atMs),
        photos = photos,
    )
}
