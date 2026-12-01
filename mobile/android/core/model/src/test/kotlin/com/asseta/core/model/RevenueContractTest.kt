package com.asseta.core.model

import com.asseta.core.model.owner.RevenueDto
import com.asseta.core.model.owner.RevenueRowDto
import com.asseta.core.model.owner.RevenueSummaryDto
import com.asseta.core.model.owner.UnpaidCreditMovementDto
import com.asseta.core.model.owner.UnusedHoursMovementDto
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** The owner Revenue screen's DTOs (getRevenue) against contracts/openapi.json and a contract-shaped sample. */
class RevenueContractTest {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    @Test
    fun `revenue DTOs match the contract schemas`() {
        ContractCheck.check("RevenueDto", RevenueDto.serializer().descriptor)
        ContractCheck.check("RevenueSummaryDto", RevenueSummaryDto.serializer().descriptor)
        ContractCheck.check("RevenueRowDto", RevenueRowDto.serializer().descriptor)
        ContractCheck.check("UnusedHoursMovementDto", UnusedHoursMovementDto.serializer().descriptor)
        ContractCheck.check("UnpaidCreditMovementDto", UnpaidCreditMovementDto.serializer().descriptor)
    }

    @Test
    fun `parses a revenue response with exact decimal strings`() {
        val body = """{"period_from":"2026-11-01","period_to":"2026-11-20","timezone":"Africa/Dar_es_Salaam","expired_hours_earned":false,
            "summaries":[{"currency":"TZS","sold":"5700000.00","sold_hours":"60.00","earned_used":"2850000.00","earned_expired":"0.00",
            "expired":"95000.00","earned":"2850000.00","refunded":"0.00","collected_verified":"4000000.00","collected_awaiting":"500000.00",
            "field_cash_held":"300000.00","field_cash_handed_over":"200000.00",
            "unused":{"opening":"1000000.00","activated":"5700000.00","corrections":"0.00","cancelled":"0.00","used":"2850000.00",
            "expired":"95000.00","refunded":"0.00","closing":"3755000.00"},
            "unpaid_credit":{"opening":"0.00","invoiced":"1200000.00","paid":"200000.00","closing":"1000000.00"}}],
            "by_customer":[{"key":"a3c1d1f2-1111-4222-8333-944455556666","label":"Acme Ltd","currency":"TZS","sold":"5700000.00",
            "earned_used":"2850000.00","earned_expired":"0.00","earned":"2850000.00","unused_closing":"3755000.00","unpaid_credit_closing":"1000000.00"}],
            "by_machine":[{"key":"b3c1d1f2-1111-4222-8333-944455556666","label":"EX-01","currency":"TZS","sold":"5700000.00",
            "earned_used":"2850000.00","earned_expired":"0.00","earned":"2850000.00","unused_closing":"3755000.00","unpaid_credit_closing":null}]}"""
        val r = json.decodeFromString(RevenueDto.serializer(), body)
        assertFalse(r.expiredHoursEarned)
        val s = r.summaries.single()
        assertEquals("5700000.00", s.sold)
        assertEquals("95000.00", s.expired)
        assertEquals("3755000.00", s.unused.closing)
        assertEquals("1000000.00", s.unpaidCredit.closing)
        assertEquals("1000000.00", r.byCustomer.single().unpaidCreditClosing)
        assertNull(r.byMachine.single().unpaidCreditClosing)
    }
}
