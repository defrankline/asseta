package com.asseta.core.domain.accountability

import java.math.BigDecimal

/**
 * DEC-031 D2: how a remittance reached the company and the tenant's requirements on it (CASH_CUSTODY policy keys
 * `remittance_account_required`, `remittance_reference_required`, `remittance_evidence_required`; all off by default).
 * The handover form no longer takes a reference (`remittance_reference_required` is retired and ignored). Under
 * `remittance_evidence_required` a deposit slip or payment confirmation photo is required for bank deposits and mobile
 * money, never for cash to the office; when it is off photos are optional.
 * The form enforces the rules so the supervisor fixes the handover before it is saved; the server applies them again.
 */
data class RemittanceRequirements(
    val accountRequired: Boolean = false,
    /** Retired: handovers carry no reference (kept so older settings still parse). */
    val referenceRequired: Boolean = false,
    /** Only for bank deposits and mobile money; cash to the office never needs a photo. */
    val evidenceRequired: Boolean = false,
)

enum class RemittanceMethod(val wire: String, val accountType: String) {
    CASH_TO_OFFICE("CASH_TO_OFFICE", "CASH_OFFICE"),
    BANK_DEPOSIT("BANK_DEPOSIT", "BANK"),
    MOBILE_MONEY("MOBILE_MONEY", "MOBILE_MONEY"),
    ;

    val nonCash: Boolean get() = this != CASH_TO_OFFICE

    companion object {
        fun ofWire(wire: String?): RemittanceMethod? = entries.firstOrNull { it.wire == wire }
        fun ofAccountType(type: String?): RemittanceMethod? = entries.firstOrNull { it.accountType == type }
    }
}

/** A company deposit account as the picker shows it. */
data class DepositAccountOption(
    val id: String,
    val name: String,
    val accountType: String,
    val institution: String?,
    val accountNumberMasked: String?,
    val currency: String,
    val isActive: Boolean,
) {
    /** "{institution} · {masked}" with missing parts left out. */
    val subtitle: String get() = listOfNotNull(institution?.takeIf { it.isNotBlank() }, accountNumberMasked?.takeIf { it.isNotBlank() }).joinToString(" · ")
}

/** Whether the handover form asks why part of the balance stays with the custodian (DEC-032). */
enum class PartialReasonMode { NONE, OPTIONAL, REQUIRED }

object RemittanceRules {
    const val ERR_ACCOUNT = "Choose the company account the money was paid into."
    const val ERR_EVIDENCE = "Photograph the deposit slip or payment confirmation."
    const val ERR_ACCOUNT_MISMATCH = "The account you chose does not match how the money was handed over."
    const val ERR_ACCOUNT_CURRENCY = "The account you chose holds a different currency."
    const val ERR_ACCOUNT_GONE = "The account you chose is no longer in use. Choose another one."
    const val MAX_EVIDENCE = 10
    const val MIN_PARTIAL_REASON = 3

    /** Active accounts in [currency] (case-insensitive) that match [method], by name. */
    fun accountsFor(accounts: List<DepositAccountOption>, method: RemittanceMethod, currency: String): List<DepositAccountOption> =
        accounts.filter { it.isActive && it.accountType == method.accountType && it.currency.equals(currency.trim(), ignoreCase = true) }
            .sortedBy { it.name.lowercase() }

    /**
     * [policyOn]: the full-remittance policy applies; [forOther]: recording for another holder (their balance is
     * unknown here); [balance]: this phone's estimate of the holder's cash in the handover's currency (null = unknown);
     * [amount]: the parsed amount (null while empty or invalid).
     */
    fun partialReasonMode(policyOn: Boolean, forOther: Boolean, balance: BigDecimal?, amount: BigDecimal?): PartialReasonMode = when {
        !policyOn -> PartialReasonMode.NONE
        forOther -> PartialReasonMode.OPTIONAL
        amount != null && balance != null && amount < balance -> PartialReasonMode.REQUIRED
        else -> PartialReasonMode.NONE
    }

    /** At least 3 characters, as the server requires. */
    fun partialReasonValid(reason: String): Boolean = reason.trim().length >= MIN_PARTIAL_REASON

    /** A deposit slip or payment confirmation photo: when the tenant requires it, for bank deposits and mobile money only. */
    fun evidenceRequired(req: RemittanceRequirements, method: RemittanceMethod): Boolean = req.evidenceRequired && method.nonCash

    /** Fewest parts of a split handover. */
    const val MIN_SPLIT_PARTS = 2

    /** The total of a split handover: the sum of its parts' amounts, or null while any part has no valid amount. */
    fun splitTotal(amounts: List<BigDecimal?>): BigDecimal? =
        if (amounts.isEmpty() || amounts.any { it == null || it.signum() <= 0 }) null else amounts.fold(BigDecimal.ZERO) { s, a -> s + a!! }

    /** What stays in hand after a handover of [total] from [balance] (null when either is unknown; never below 0). */
    fun remainingInHand(balance: BigDecimal?, total: BigDecimal?): BigDecimal? =
        if (balance == null || total == null) null else (balance - total).max(BigDecimal.ZERO)

    /**
     * Why the remittance cannot be saved yet (empty = fine). [account] is the chosen account (null = none);
     * [accountId] non-null with [account] null means it is no longer on the phone (deactivated).
     */
    fun check(
        req: RemittanceRequirements,
        method: RemittanceMethod,
        accountId: String?,
        account: DepositAccountOption?,
        currency: String,
        photoCount: Int,
    ): List<String> {
        val messages = mutableListOf<String>()
        when {
            accountId != null && (account == null || !account.isActive) -> messages += ERR_ACCOUNT_GONE
            account != null && account.accountType != method.accountType -> messages += ERR_ACCOUNT_MISMATCH
            account != null && !account.currency.equals(currency.trim(), ignoreCase = true) -> messages += ERR_ACCOUNT_CURRENCY
            accountId == null && req.accountRequired -> messages += ERR_ACCOUNT
        }
        if (evidenceRequired(req, method) && photoCount == 0) messages += ERR_EVIDENCE
        if (photoCount > MAX_EVIDENCE) messages += "At most $MAX_EVIDENCE photos per handover."
        return messages
    }
}
