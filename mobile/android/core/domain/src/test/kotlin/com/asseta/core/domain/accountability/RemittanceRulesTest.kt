package com.asseta.core.domain.accountability

import com.asseta.core.model.TenantAccess
import com.asseta.core.model.sync.SyncCapabilities
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemittanceRulesTest {
    private fun policy(extra: Map<String, Boolean> = emptyMap()) = CashCustodyPolicy.fromValues(
        buildJsonObject {
            listOf("recorders_may_record_for_others", "transfer_ack_required", "recorder_receiver_counts_as_ack", "float_ack_required",
                "remit_full_balance", "retention_allowed").forEach { put(it, false) }
            extra.forEach { (k, v) -> put(k, JsonPrimitive(v)) }
        },
    )!!

    @Test
    fun `a missing evidence key means the slip photo is required, nothing else is`() {
        assertEquals(RemittanceRequirements(evidenceRequired = true), policy().remittanceRequirements)
        assertFalse(policy(mapOf("remittance_evidence_required" to false)).remittanceRequirements.evidenceRequired)
        val strict = policy(mapOf("remittance_reference_required" to true, "remittance_evidence_required" to true, "remittance_account_required" to true))
        assertEquals(RemittanceRequirements(accountRequired = true, referenceRequired = true, evidenceRequired = true), strict.remittanceRequirements)
    }

    @Test
    fun `requirements apply only with the capability and while cash custody is on`() {
        val strict = policy(mapOf("remittance_evidence_required" to true))
        val caps = setOf(SyncCapabilities.REMITTANCE_DETAILS_V1)
        assertTrue(FieldAccess(caps, emptySet(), strict).remittanceDetails)
        assertTrue(FieldAccess(caps, emptySet(), strict).remittanceRequirements.evidenceRequired)
        assertFalse(FieldAccess(caps, emptySet(), strict, disabled = setOf(TenantAccess.CASH_CUSTODY)).remittanceRequirements.evidenceRequired)
        assertFalse(FieldAccess(emptySet(), emptySet(), strict).remittanceDetails)
        assertFalse(FieldAccess(emptySet(), emptySet(), strict).remittanceRequirements.evidenceRequired)
        assertEquals(RemittanceRequirements(), FieldAccess(caps, emptySet(), null).remittanceRequirements)
    }

    @Test
    fun `method follows the account type and only bank and mobile money need a slip photo`() {
        assertEquals(RemittanceMethod.BANK_DEPOSIT, RemittanceMethod.ofAccountType("BANK"))
        assertEquals(RemittanceMethod.CASH_TO_OFFICE, RemittanceMethod.ofAccountType("CASH_OFFICE"))
        assertEquals(RemittanceMethod.MOBILE_MONEY, RemittanceMethod.ofWire("MOBILE_MONEY"))
        // No reference any more; when required, the photo is for bank deposits and mobile money only.
        val none = RemittanceRequirements()
        val photo = RemittanceRequirements(evidenceRequired = true, referenceRequired = true)
        assertTrue(RemittanceRules.check(photo, RemittanceMethod.CASH_TO_OFFICE, null, null, "TZS", 0).isEmpty())
        assertEquals(listOf(RemittanceRules.ERR_EVIDENCE), RemittanceRules.check(photo, RemittanceMethod.MOBILE_MONEY, null, null, "TZS", 0))
        assertEquals(listOf(RemittanceRules.ERR_EVIDENCE), RemittanceRules.check(photo, RemittanceMethod.BANK_DEPOSIT, null, null, "TZS", 0))
        assertTrue(RemittanceRules.check(photo, RemittanceMethod.BANK_DEPOSIT, null, null, "TZS", 1).isEmpty())
        // Not required: photos are optional.
        assertTrue(RemittanceRules.check(none, RemittanceMethod.BANK_DEPOSIT, null, null, "TZS", 0).isEmpty())
        assertEquals(listOf("At most 10 photos per handover."), RemittanceRules.check(none, RemittanceMethod.CASH_TO_OFFICE, null, null, "TZS", 11))
    }

    @Test
    fun `the handover starts at the tenant's default method, bank deposit when missing or unknown`() {
        assertEquals(RemittanceMethod.BANK_DEPOSIT, policy().defaultRemittanceMethod)
        fun withDefault(v: String) = CashCustodyPolicy.fromValues(
            buildJsonObject {
                listOf("recorders_may_record_for_others", "transfer_ack_required", "recorder_receiver_counts_as_ack", "float_ack_required",
                    "remit_full_balance", "retention_allowed").forEach { put(it, false) }
                put("default_remittance_method", v)
            },
        )!!.defaultRemittanceMethod
        assertEquals(RemittanceMethod.CASH_TO_OFFICE, withDefault("CASH_TO_OFFICE"))
        assertEquals(RemittanceMethod.MOBILE_MONEY, withDefault("MOBILE_MONEY"))
        assertEquals(RemittanceMethod.BANK_DEPOSIT, withDefault("CHEQUE"))
        assertEquals(RemittanceMethod.BANK_DEPOSIT, FieldAccess(emptySet(), emptySet(), null).defaultRemittanceMethod)
        assertEquals(RemittanceMethod.MOBILE_MONEY, FieldAccess(emptySet(), emptySet(), policy().copy(defaultRemittanceMethod = RemittanceMethod.MOBILE_MONEY)).defaultRemittanceMethod)
    }

    @Test
    fun `split total is the sum of the parts and what stays in hand never goes below zero`() {
        assertEquals(java.math.BigDecimal("150000.50"), RemittanceRules.splitTotal(listOf(java.math.BigDecimal("100000"), java.math.BigDecimal("50000.50"))))
        assertEquals(null, RemittanceRules.splitTotal(listOf(java.math.BigDecimal("1"), null)))
        assertEquals(null, RemittanceRules.splitTotal(emptyList()))
        assertEquals(java.math.BigDecimal("50000"), RemittanceRules.remainingInHand(java.math.BigDecimal("200000"), java.math.BigDecimal("150000")))
        assertEquals(java.math.BigDecimal.ZERO, RemittanceRules.remainingInHand(java.math.BigDecimal("100"), java.math.BigDecimal("150")))
        assertEquals(null, RemittanceRules.remainingInHand(null, java.math.BigDecimal("1")))
    }
}
