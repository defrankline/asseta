package com.asseta.core.model.owner

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * `RevenueDto` (getRevenue, tenant.finance.report): sold, earned, collected and still owed for a tenant-local period.
 * Money stays decimal strings, one summary per currency (currencies are never added together).
 */
@Serializable
data class RevenueDto(
    @SerialName("period_from") val periodFrom: String,
    @SerialName("period_to") val periodTo: String,
    val timezone: String,
    /** The company counts hours that expired unused as earned. */
    @SerialName("expired_hours_earned") val expiredHoursEarned: Boolean,
    val summaries: List<RevenueSummaryDto> = emptyList(),
    @SerialName("by_customer") val byCustomer: List<RevenueRowDto> = emptyList(),
    @SerialName("by_machine") val byMachine: List<RevenueRowDto> = emptyList(),
)

/** `RevenueSummaryDto`: one currency's figures. */
@Serializable
data class RevenueSummaryDto(
    val currency: String,
    val sold: String,
    @SerialName("sold_hours") val soldHours: String,
    @SerialName("earned_used") val earnedUsed: String,
    /** 0 when expired hours are not counted as earned (see [expired]). */
    @SerialName("earned_expired") val earnedExpired: String,
    /** Value of hours that expired, counted as earned or not. */
    val expired: String,
    val earned: String,
    val refunded: String,
    @SerialName("collected_verified") val collectedVerified: String,
    @SerialName("collected_awaiting") val collectedAwaiting: String,
    @SerialName("field_cash_held") val fieldCashHeld: String,
    @SerialName("field_cash_handed_over") val fieldCashHandedOver: String,
    val unused: UnusedHoursMovementDto,
    @SerialName("unpaid_credit") val unpaidCredit: UnpaidCreditMovementDto,
)

/** `UnusedHoursMovementDto`: hours paid for and not yet used (owed as work), as money. */
@Serializable
data class UnusedHoursMovementDto(
    val opening: String,
    val activated: String,
    val corrections: String,
    val cancelled: String,
    val used: String,
    val expired: String,
    val refunded: String,
    val closing: String,
)

/** `UnpaidCreditMovementDto`: credit invoiced and not yet paid (owed to the company). */
@Serializable
data class UnpaidCreditMovementDto(
    val opening: String,
    val invoiced: String,
    val paid: String,
    val closing: String,
)

/** `RevenueRowDto`: one customer or machine. */
@Serializable
data class RevenueRowDto(
    val key: String,
    val label: String,
    val currency: String,
    val sold: String,
    @SerialName("earned_used") val earnedUsed: String,
    @SerialName("earned_expired") val earnedExpired: String,
    val earned: String,
    @SerialName("unused_closing") val unusedClosing: String,
    /** Customers only; null by machine. */
    @SerialName("unpaid_credit_closing") val unpaidCreditClosing: String? = null,
)
