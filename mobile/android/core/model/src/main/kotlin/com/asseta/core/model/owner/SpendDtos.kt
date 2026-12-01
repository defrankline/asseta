package com.asseta.core.model.owner

import com.asseta.core.model.DecimalAmount
import com.asseta.core.model.SerializableUuid
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** `FuelEventDto` (listFuelEvents): a purchase, issue or usage; [attributedCost] is exact money in [currency]. */
@Serializable
data class FuelEventDto(
    val id: SerializableUuid,
    @SerialName("event_type") val eventType: String,
    val litres: DecimalAmount,
    @SerialName("attributed_cost") val attributedCost: DecimalAmount,
    val currency: String,
    @SerialName("occurred_at") val occurredAt: String,
    val source: String,
    @SerialName("client_id") val clientId: SerializableUuid? = null,
    @SerialName("unit_price") val unitPrice: DecimalAmount? = null,
    @SerialName("machine_id") val machineId: SerializableUuid? = null,
    @SerialName("expense_id") val expenseId: SerializableUuid? = null,
    @SerialName("meter_reading") val meterReading: DecimalAmount? = null,
    val supplier: String? = null,
    val note: String? = null,
    @SerialName("recorded_by") val recordedBy: SerializableUuid? = null,
)

/**
 * `CashSupervisorSummaryDto` (listCashSupervisorSummaries): one custodian x currency over a tenant-local period.
 * closing_outstanding = opening + floats_issued + collections - approved_spending - verified_handovers.
 */
@Serializable
data class CashSupervisorSummaryDto(
    @SerialName("staff_member_id") val staffMemberId: SerializableUuid,
    @SerialName("staff_name") val staffName: String,
    val currency: String,
    @SerialName("period_from") val periodFrom: String,
    @SerialName("period_to") val periodTo: String,
    val opening: DecimalAmount,
    @SerialName("floats_issued") val floatsIssued: DecimalAmount,
    val collections: DecimalAmount,
    @SerialName("approved_spending") val approvedSpending: DecimalAmount,
    @SerialName("verified_handovers") val verifiedHandovers: DecimalAmount,
    @SerialName("closing_outstanding") val closingOutstanding: DecimalAmount,
    @SerialName("claimed_unverified_handovers") val claimedUnverifiedHandovers: DecimalAmount,
    @SerialName("pending_spending") val pendingSpending: DecimalAmount,
    @SerialName("unverified_collections") val unverifiedCollections: DecimalAmount,
)

/**
 * `CashHandoverDto` (listCashHandovers / decideCashHandover): cash a supervisor handed to the office; [status] CLAIMED
 * until someone other than the recorder verifies (VERIFIED) or rejects (REJECTED) it.
 */
@Serializable
data class CashHandoverDto(
    val id: SerializableUuid,
    @SerialName("staff_member_id") val staffMemberId: SerializableUuid,
    @SerialName("staff_member_name") val staffMemberName: String? = null,
    val amount: DecimalAmount,
    val currency: String,
    @SerialName("handed_at") val handedAt: String,
    val status: String,
    val source: String,
    @SerialName("recorded_at") val recordedAt: String,
    @SerialName("client_id") val clientId: SerializableUuid? = null,
    val reference: String? = null,
    val note: String? = null,
    @SerialName("recorded_by") val recordedBy: SerializableUuid? = null,
    @SerialName("recorded_by_name") val recordedByName: String? = null,
    @SerialName("verified_by") val verifiedBy: SerializableUuid? = null,
    @SerialName("verified_by_name") val verifiedByName: String? = null,
    @SerialName("verified_at") val verifiedAt: String? = null,
    @SerialName("decision_note") val decisionNote: String? = null,
    /** What the office counted when verifying (null = the declared amount). */
    @SerialName("amount_received") val amountReceived: DecimalAmount? = null,
    /** The custodian's expected balance when the remittance was recorded. */
    @SerialName("expected_balance") val expectedBalance: DecimalAmount? = null,
    /** Unretained balance not remitted (PARTIAL_REMITTANCE); null = not flagged. */
    @SerialName("partial_shortfall") val partialShortfall: DecimalAmount? = null,
    /** DEC-031: CASH_TO_OFFICE | BANK_DEPOSIT | MOBILE_MONEY; null on older remittances (cash to the office). */
    val method: String? = null,
    @SerialName("deposit_account_id") val depositAccountId: String? = null,
    @SerialName("deposit_account_name") val depositAccountName: String? = null,
    @SerialName("evidence_attachment_ids") val evidenceAttachmentIds: List<String> = emptyList(),
    @SerialName("remittance_number") val remittanceNumber: String? = null,
    /** DECLARED, SUPPORTED or CONFIRMED (guideline 4.5); null from older servers. */
    @SerialName("evidence_status") val evidenceStatus: String? = null,
    /** What the office counted differs from the claim by this much, still open; null or 0 = nothing open. */
    @SerialName("outstanding_difference") val outstandingDifference: DecimalAmount? = null,
    @SerialName("partial_approval") val partialApproval: PartialRemittanceApprovalDto? = null,
    /** Part of a split handover: the id every part shares and the whole split's total (null = not split). */
    @SerialName("split_id") val splitId: String? = null,
    @SerialName("split_total") val splitTotal: DecimalAmount? = null,
)

/** `PartialRemittanceApprovalDto`: why a remittance left part of the balance with the custodian, decided by a second person. */
@Serializable
data class PartialRemittanceApprovalDto(
    val id: String,
    val status: String,
    @SerialName("reason_id") val reasonId: String? = null,
    val reason: String = "",
    @SerialName("created_by") val createdBy: String? = null,
    @SerialName("created_by_name") val createdByName: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("decided_by") val decidedBy: String? = null,
    @SerialName("decided_by_name") val decidedByName: String? = null,
    @SerialName("decided_at") val decidedAt: String? = null,
    @SerialName("decision_note") val decisionNote: String? = null,
)

/**
 * `RemittanceDecisionIn` for decideCashHandover: [verified] true confirms the cash was received (with the
 * [amountReceived] actually counted; null = the declared amount), false disputes it.
 */
@Serializable
data class SettlementDecisionIn(
    val verified: Boolean,
    val note: String? = null,
    @SerialName("amount_received") val amountReceived: String? = null,
)

/** `CashFloatIn` for issueCashFloat: [amount] as an exact decimal string; the server stamps the time when absent. */
@Serializable
data class CashFloatIn(
    @SerialName("staff_member_id") val staffMemberId: String,
    val amount: String,
    val currency: String? = null,
    val note: String? = null,
    @SerialName("entry_type") val entryType: String = FLOAT_ISSUED,
) {
    companion object {
        const val FLOAT_ISSUED = "FLOAT_ISSUED"
    }
}

/** `CashCustodyEntryDto` (issueCashFloat). */
@Serializable
data class CashCustodyEntryDto(
    val id: SerializableUuid,
    @SerialName("staff_member_id") val staffMemberId: SerializableUuid,
    @SerialName("staff_member_name") val staffMemberName: String? = null,
    @SerialName("entry_type") val entryType: String,
    val amount: DecimalAmount,
    val currency: String,
    @SerialName("occurred_at") val occurredAt: String,
    val reference: String? = null,
    val note: String? = null,
    /** A float needing acknowledgement counts in custody only once ACKNOWLEDGED (getCashFloat). */
    @SerialName("ack_required") val ackRequired: Boolean = false,
    @SerialName("ack_status") val ackStatus: String = "NOT_REQUIRED",
    @SerialName("acknowledged_at") val acknowledgedAt: String? = null,
    @SerialName("acknowledged_by") val acknowledgedBy: SerializableUuid? = null,
    @SerialName("acknowledged_by_name") val acknowledgedByName: String? = null,
    @SerialName("amount_received") val amountReceived: DecimalAmount? = null,
    @SerialName("created_by") val createdBy: SerializableUuid? = null,
    @SerialName("created_by_name") val createdByName: String? = null,
)
