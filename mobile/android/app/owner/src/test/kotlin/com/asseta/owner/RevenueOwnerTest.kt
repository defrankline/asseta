package com.asseta.owner

import com.asseta.core.domain.owner.OwnerDestination
import com.asseta.core.model.TenantAccess
import com.asseta.core.model.owner.RevenueDto
import com.asseta.owner.ui.OwnerNavigation
import com.asseta.owner.ui.OwnerFeatures
import com.asseta.owner.ui.reports.OwnerReportsPresentation
import com.asseta.owner.ui.reports.RevenueLine
import com.asseta.owner.ui.reports.RevenuePeriod
import com.asseta.owner.ui.reports.RevenuePresentation
import com.asseta.owner.ui.reports.RevenueSegment
import com.asseta.owner.ui.reports.RevenueTexts
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** The read-only Revenue screen: decoding, figures per currency, segments, period and gating (same as iOS). */
class RevenueOwnerTest {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    private fun summary(currency: String, sold: String) = """{"currency":"$currency","sold":"$sold","sold_hours":"60","earned_used":"2850000.00",
        "earned_expired":"0.00","expired":"95000.00","earned":"2850000.00","refunded":"10000.00","collected_verified":"4000000.00",
        "collected_awaiting":"500000.00","field_cash_held":"300000.00","field_cash_handed_over":"200000.00",
        "unused":{"opening":"1000000","activated":"5700000","corrections":"0","cancelled":"0","used":"2850000","expired":"95000","refunded":"10000","closing":"3745000"},
        "unpaid_credit":{"opening":"0","invoiced":"1200000","paid":"200000","closing":"1000000"}}"""

    private fun revenue(expiredEarned: Boolean) = json.decodeFromString(RevenueDto.serializer(), """{"period_from":"2026-11-01","period_to":"2026-11-20",
        "timezone":"Africa/Dar_es_Salaam","expired_hours_earned":$expiredEarned,
        "summaries":[${summary("TZS", "5700000.00")},${summary("USD", "1200.50")}],
        "by_customer":[{"key":"c1","label":"Acme Ltd","currency":"TZS","sold":"5700000","earned_used":"2850000","earned_expired":"0","earned":"2850000",
            "unused_closing":"3745000","unpaid_credit_closing":"1000000"}],
        "by_machine":[{"key":"m1","label":"EX-01","currency":"TZS","sold":"5700000","earned_used":"2850000","earned_expired":"0","earned":"2850000",
            "unused_closing":"3745000","unpaid_credit_closing":null}]}""")

    @Test
    fun `figures stay per currency and the total earned is bold`() {
        val r = revenue(expiredEarned = false)
        assertEquals(listOf("TZS", "USD"), r.summaries.map { it.currency })
        val tzs = RevenuePresentation.earned(r.summaries[0], r.expiredHoursEarned)
        assertEquals(
            listOf(
                RevenueLine("Sold (with hours)", "TZS 5,700,000"),
                RevenueLine("Earned: hours used", "TZS 2,850,000"),
                RevenueLine("Hours expired (not counted as earned)", "TZS 95,000"),
                RevenueLine("Refunded", "TZS 10,000"),
                RevenueLine("Total earned", "TZS 2,850,000", bold = true),
            ),
            tzs,
        )
        assertEquals("USD 1,200.50", RevenuePresentation.earned(r.summaries[1], false).first().value)
        // Counted as earned: the earned part of expired hours.
        val counted = RevenuePresentation.earned(revenue(expiredEarned = true).summaries[0], true)
        assertEquals(RevenueLine("Earned: hours expired", "TZS 0"), counted[2])
    }

    @Test
    fun `collected, unused hours and unpaid credit read plainly`() {
        val s = revenue(false).summaries[0]
        assertEquals(
            listOf("Verified by the office", "Awaiting verification", "Cash still with field staff", "Handed over — not yet checked"),
            RevenuePresentation.collected(s).map { it.label },
        )
        val unused = RevenuePresentation.unused(s)
        assertEquals(RevenueLine("Start → end", "TZS 1,000,000 → TZS 3,745,000", bold = true), unused[0])
        assertEquals(listOf("Activated", "Corrections", "Cancelled", "Used", "Expired", "Refunded"), unused.drop(1).map { it.label })
        assertEquals(
            listOf(RevenueLine("Start → end", "TZS 0 → TZS 1,000,000", bold = true), RevenueLine("Invoiced", "TZS 1,200,000"), RevenueLine("Paid", "TZS 200,000")),
            RevenuePresentation.credit(s),
        )
    }

    @Test
    fun `customer rows carry unpaid credit, machine rows do not`() {
        val r = revenue(false)
        val customer = RevenuePresentation.rows(r, RevenueSegment.CUSTOMER).single()
        assertEquals("Acme Ltd", customer.title)
        assertEquals(listOf("Sold", "Earned", "Unused at the end", "Unpaid credit at the end"), customer.lines.map { it.label })
        val machine = RevenuePresentation.rows(r, RevenueSegment.MACHINE).single()
        assertEquals(listOf("Sold", "Earned", "Unused at the end"), machine.lines.map { it.label })
    }

    @Test
    fun `period is this month by default, last month, or chosen dates`() {
        val today = LocalDate.of(2026, 11, 20)
        assertEquals(LocalDate.of(2026, 11, 1) to today, RevenuePeriod.THIS_MONTH.range(today))
        assertEquals(LocalDate.of(2026, 10, 1) to LocalDate.of(2026, 10, 31), RevenuePeriod.LAST_MONTH.range(today))
        val chosen = LocalDate.of(2026, 9, 3) to LocalDate.of(2026, 9, 9)
        assertEquals(chosen, RevenuePeriod.CUSTOM.range(today, chosen))
        assertEquals("1 Nov 2026 – 20 Nov 2026", RevenueTexts.period(LocalDate.of(2026, 11, 1), today))
    }

    @Test
    fun `revenue shows only with tenant finance report and customer hours on`() {
        val f = OwnerFeatures(setOf("tenant.finance.report"))
        assertTrue(f.revenue)
        assertTrue(f.reports)
        assertEquals(OwnerDestination.Revenue, OwnerReportsPresentation.links(f).first().open)
        assertEquals(OwnerDestination.Revenue, f.route(OwnerDestination.Revenue))
        val off = OwnerFeatures(setOf("tenant.finance.report"), disabled = setOf(TenantAccess.CUSTOMER_HOURS))
        assertFalse(off.revenue)
        assertEquals(OwnerDestination.Home, off.route(OwnerDestination.Revenue))
        assertFalse(OwnerFeatures(setOf("tenant.finance.read")).revenue)
        assertTrue(OwnerReportsPresentation.links(OwnerFeatures(setOf("tenant.finance.read"))).none { it.open == OwnerDestination.Revenue })
        assertEquals("Revenue", OwnerNavigation.title(OwnerDestination.Revenue))
    }

    @Test
    fun `a handover that is one part of a split says so with the split total`() {
        fun handover(extra: String) = json.decodeFromString(com.asseta.core.model.owner.CashHandoverDto.serializer(),
            """{"id":"11111111-1111-4111-8111-111111111111","staff_member_id":"22222222-2222-4222-8222-222222222222","amount":"100000",
            "currency":"TZS","handed_at":"2026-11-09T08:00:00Z","status":"CLAIMED","source":"FIELD","recorded_at":"2026-11-09T08:01:00Z"$extra}""")
        val part = handover(""","split_id":"33333333-3333-4333-8333-333333333333","split_total":"150000"""")
        val text = com.asseta.owner.ui.cash.HandoverText.split(part)!!
        assertTrue(text, text.startsWith("Part of a split handover · total TZS 150,000"))
        assertEquals(text.substringAfter("total "), com.asseta.owner.ui.cash.HandoverText.details(part).toMap()["Split handover total"])
        assertEquals(null, com.asseta.owner.ui.cash.HandoverText.split(handover("")))
    }
}
