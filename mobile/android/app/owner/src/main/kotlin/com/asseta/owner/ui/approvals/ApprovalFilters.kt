package com.asseta.owner.ui.approvals

import com.asseta.core.model.owner.ApprovalRequestDto
import com.asseta.core.model.owner.ExpenseDto
import com.asseta.core.model.owner.OwnerHoursPurchaseDto
import com.asseta.owner.data.CreditSale
import com.asseta.owner.ui.common.Figures
import java.math.BigDecimal
import java.math.RoundingMode

/** The Approvals chips (design OwnerApprovals): All, then the three kinds the owner decides most. */
enum class ApprovalFilter(val label: String) {
    ALL("All"), MACHINE_REPORTS("Machine reports"), CREDIT("Credit"), EXPENSES("Expenses");

    /** Which kinds this chip shows: every kind under All. */
    fun shows(kind: ApprovalKind): Boolean = when (this) {
        ALL -> true
        MACHINE_REPORTS -> kind == ApprovalKind.MACHINE_REPORT
        CREDIT -> kind == ApprovalKind.CREDIT
        EXPENSES -> kind == ApprovalKind.EXPENSE
    }
}

/** What a waiting item is; OTHER = petty cash, payments, handovers, meter resets, exceptions, accountability decisions. */
enum class ApprovalKind { MACHINE_REPORT, CREDIT, EXPENSE, OTHER }

/** Waiting items per kind; the chips show "All 5", "Machine reports 2", ... and Home "5 waiting". */
data class ApprovalCounts(val reports: Int = 0, val credit: Int = 0, val expenses: Int = 0, val other: Int = 0) {
    val all: Int get() = reports + credit + expenses + other

    fun of(f: ApprovalFilter): Int = when (f) {
        ApprovalFilter.ALL -> all
        ApprovalFilter.MACHINE_REPORTS -> reports
        ApprovalFilter.CREDIT -> credit
        ApprovalFilter.EXPENSES -> expenses
    }

    /** "Machine reports 2". */
    fun chip(f: ApprovalFilter): String = "${f.label} ${of(f)}"

    /** Home tile badge: "5 waiting" (null when nothing waits). */
    val waiting: String? get() = all.takeIf { it > 0 }?.let { "$it waiting" }
}

/** Approvals wording added by ADR-008 (design OwnerApprovals; same as iOS). */
object ApprovalsTexts {
    const val CREDIT_KIND = "CREDIT SALE"
    const val EXPENSE_KIND = "EXPENSE"
    const val APPROVE_CREDIT = "Approve credit"
    const val REJECT = "Reject"
    const val RECEIPT_PHOTO = "receipt photo"
    const val EMPTY_TITLE = "Nothing waiting"
    const val EMPTY_MESSAGE = "Nothing here needs your decision."
    /** The reason sent with Approve credit (same as iOS; no reason is asked for). */
    const val CREDIT_APPROVED_REASON = "Credit approved in the Owner app"
    const val CREDIT_APPROVED = "Credit approved. The customer can use these hours."
    const val OWN_SALE = "You recorded this sale, so someone else must approve its credit."

    // Reject credit (owner decision): a reason is required; the seller is told it.
    const val REJECT_CREDIT_TITLE = "Reject credit"
    fun rejectCreditMessage(customer: String, amount: String): String =
        "$customer: $amount on credit. The credit invoice is cancelled and these hours will not be usable. Parts already paid stay as they are."
    const val REJECT_REASON_LABEL = "Reason (the seller will see it)"
    const val REJECT_REASON_HINT = "At least 3 characters."
    const val REJECT_CONFIRM = "Reject credit"
    const val CANCEL = "Cancel"
    const val CREDIT_REJECTED = "Credit rejected. The invoice is cancelled and the seller is told why."
    const val REJECT_REASON_MIN = 3

    /** "Hours approved on credit" etc.: refusals of a credit approval in plain words. */
    fun creditRefusal(code: String?, fallback: String): String = when (code) {
        "SEGREGATION_OF_DUTIES" -> "You recorded this sale, so you can't approve its credit. Someone else must."
        "NO_CREDIT_ARRANGEMENT" -> "This customer has no credit limit yet."
        "CREDIT_LIMIT_EXCEEDED" -> "This would take the customer over their credit limit."
        "EXCEEDS_UNACTIVATED_HOURS" -> "Fewer hours are waiting than this; the list has been refreshed."
        "CREDIT_NOT_ALLOWED" -> "Credit is switched off for this company."
        "PURCHASE_CANCELLED" -> "This order was cancelled."
        "CANCELLATION_PENDING" -> "A cancellation is already waiting for this order."
        else -> fallback
    }

    /** A refused approval the owner can fix by setting (or raising) the customer's credit limit. */
    fun limitFixes(code: String?): Boolean = code == "NO_CREDIT_ARRANGEMENT" || code == "CREDIT_LIMIT_EXCEEDED"

    const val SET_LIMIT = "Set credit limit"
    const val SET_LIMIT_TITLE = "Credit limit"
    const val SET_LIMIT_LABEL = "Credit limit"
    const val SET_LIMIT_CONFIRM = "Set limit and approve"
    const val LIMIT_LOADING = "Checking what the customer owes…"
    fun setLimitMessage(customer: String, owes: String, sale: String, current: String?): String =
        "$customer owes $owes on credit now and this sale adds $sale." +
            (current?.let { " Their current limit is $it." } ?: " They have no credit limit yet.") +
            " The new limit applies at once and replaces any current one."
    fun limitTooLow(needed: String): String = "To approve this sale the limit must be at least $needed."
    fun limitSetRefusal(code: String?, fallback: String): String = when (code) {
        "CREDIT_NOT_ALLOWED" -> "Credit is switched off for this company."
        "CUSTOMER_INACTIVE" -> "This customer is deactivated."
        "HOURS_DISABLED" -> "Customer hours are switched off for this company."
        else -> fallback
    }

    /** Refusals of Reject credit in plain words (else [fallback]). */
    fun creditRejectRefusal(code: String?, fallback: String): String = when (code) {
        "SEGREGATION_OF_DUTIES" -> "You recorded this sale, so you can't reject its credit. Someone else must."
        "CREDIT_NOT_AWAITING" -> "This credit is no longer waiting: it was already approved or rejected. The list has been refreshed."
        "CREDIT_INVOICE_HAS_PAYMENTS" -> "Payments are already recorded on this credit invoice, so its credit can't be rejected."
        "NO_CREDIT_PART" -> "This order has no credit part."
        "PURCHASE_CANCELLED" -> "This order was cancelled."
        else -> fallback
    }

    /** The refused rejection reloads the list for these codes (the order moved on). */
    fun creditRejectReloads(code: String?): Boolean =
        code == "CREDIT_NOT_AWAITING" || code == "CREDIT_INVOICE_HAS_PAYMENTS" || code == "PURCHASE_CANCELLED" || code == "NO_CREDIT_PART"

    /** A rejection needs a reason of at least 3 characters (trimmed; as the server). */
    fun rejectReasonValid(text: String): Boolean = text.trim().length >= REJECT_REASON_MIN
}

/** Credit sales: orders with a CREDIT part whose hours still wait to be made usable (pure, unit-tested). */
object CreditSales {
    /** Has a credit part (not rejected) and hours still waiting, not cancelled. */
    fun waiting(p: OwnerHoursPurchaseDto): Boolean =
        p.cancelledAt == null && p.creditStatus != REJECTED && Figures.dec(p.creditAmount).signum() > 0 &&
            Figures.dec(p.totals.awaitingActivation).signum() > 0

    /** `credit_status` of a rejected credit part. */
    const val REJECTED = "REJECTED"

    /**
     * Hours the credit part pays for: credit amount / the order's effective rate (rounded down to 0.01 h), never more
     * than the hours still waiting; the waiting hours when the rate is unknown.
     */
    fun creditHours(p: OwnerHoursPurchaseDto): BigDecimal {
        val waiting = Figures.dec(p.totals.awaitingActivation)
        val rate = Figures.dec(p.effectiveRate)
        if (rate.signum() <= 0) return waiting
        val hours = Figures.dec(p.creditAmount).divide(rate, 2, RoundingMode.DOWN)
        return hours.min(waiting).stripTrailingZeros().let { if (it.scale() < 0) it.setScale(0) else it }
    }

    /** "Msasani Bay · 40 h on credit". */
    fun title(p: OwnerHoursPurchaseDto): String = "${p.customerName ?: p.purchaseNumber} · ${Figures.hours(creditHours(p))} on credit"

    /** "Invoice INV-0042 · TZS 3,800,000 · limit left 6.2M". */
    fun detail(s: CreditSale): String {
        val p = s.purchase
        val currency = p.currency ?: ""
        return listOfNotNull(
            p.creditInvoice?.let { "Invoice ${it.invoiceNumber}" },
            Figures.money(Figures.dec(p.creditAmount), currency).trim(),
            s.limitLeft?.let { "limit left ${Figures.compact(Figures.dec(it))}" },
        ).joinToString(" · ")
    }

    /** What approving adds to the customer's credit: the waiting hours at the order's rate (the credit part if unknown). */
    fun approvalValue(p: OwnerHoursPurchaseDto): BigDecimal {
        val rate = Figures.dec(p.effectiveRate)
        return if (rate.signum() > 0) awaitingHours(p).multiply(rate).setScale(0, RoundingMode.UP) else Figures.dec(p.creditAmount)
    }

    /** The smallest limit that lets this sale be approved: what is owed on credit now plus this sale. */
    fun neededLimit(p: OwnerHoursPurchaseDto, exposure: BigDecimal): BigDecimal = exposure.add(approvalValue(p))

    /** The person who recorded the sale may not approve its credit (the server refuses it too). */
    fun recordedBy(p: OwnerHoursPurchaseDto, me: String?): Boolean =
        me != null && p.createdBy != null && p.createdBy.equals(me, ignoreCase = true)

    /** Hours Approve credit makes usable: everything the order still has waiting (as iOS). */
    fun awaitingHours(p: OwnerHoursPurchaseDto): BigDecimal =
        Figures.dec(p.totals.awaitingActivation).stripTrailingZeros().let { if (it.scale() < 0) it.setScale(0) else it }
}

/** Expense rows: "Hydraulic hose · TZS 185,000" over "receipt photo · Tabata Hydraulics" (pure). */
object ExpenseApprovals {
    fun title(a: ApprovalRequestDto, e: ExpenseDto?): String =
        "${e?.description ?: a.reason} · ${Figures.money(a.amount.value, a.currency)}"

    fun detail(a: ApprovalRequestDto, e: ExpenseDto?): String = listOfNotNull(
        ApprovalsTexts.RECEIPT_PHOTO.takeIf { e?.receiptAttachmentIds?.isNotEmpty() == true },
        e?.supplier?.takeIf { it.isNotBlank() },
        a.reason.takeIf { e == null || it != e.description },
    ).joinToString(" · ")
}
