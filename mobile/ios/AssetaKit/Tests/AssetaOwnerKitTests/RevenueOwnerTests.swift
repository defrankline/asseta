import AssetaModel
import AssetaNetwork
import AssetaOwnerKit
import Foundation
import Testing

/// Owner Revenue: the contract sample decodes, the request and gate, the period, and what the screen shows per currency.
struct RevenueOwnerTests {
    static func summary(_ currency: String, sold: String = "9000000") -> String {
        """
        {"currency":"\(currency)","sold":"\(sold)","sold_hours":"480","earned_used":"6000000","earned_expired":"0",
         "expired":"250000","earned":"6000000","refunded":"100000","collected_verified":"7000000",
         "collected_awaiting":"500000","field_cash_held":"300000","field_cash_handed_over":"200000",
         "unused":{"opening":"1000000","activated":"8000000","corrections":"-50000","cancelled":"0","used":"6000000",
                   "expired":"250000","refunded":"100000","closing":"2600000"},
         "unpaid_credit":{"opening":"400000","invoiced":"1500000","paid":"900000","closing":"1000000"}}
        """
    }

    static func revenue(expiredEarned: Bool = false) -> String {
        """
        {"period_from":"2026-11-01","period_to":"2026-11-20","timezone":"Africa/Dar_es_Salaam",
         "expired_hours_earned":\(expiredEarned),
         "summaries":[\(summary("TZS")),\(summary("USD", sold: "1200.50"))],
         "by_customer":[{"key":"\(UUID().uuidString.lowercased())","label":"Msasani Builders","currency":"TZS","sold":"9000000",
                         "earned_used":"6000000","earned_expired":"0","earned":"6000000","unused_closing":"2600000",
                         "unpaid_credit_closing":"1000000"}],
         "by_machine":[{"key":"\(UUID().uuidString.lowercased())","label":"EX-01","currency":"TZS","sold":"9000000",
                        "earned_used":"6000000","earned_expired":"0","earned":"6000000","unused_closing":"2600000",
                        "unpaid_credit_closing":null}]}
        """
    }

    static func decoded(expiredEarned: Bool = false) throws -> RevenueDTO {
        try AssetaJSON.decoder().decode(RevenueDTO.self, from: Contract.data(revenue(expiredEarned: expiredEarned)))
    }

    @Test func sampleConformsToTheContractAndDecodes() throws {
        #expect(try Contract.missingRequired(schema: "RevenueDto", json: Self.revenue()) == [])
        let r = try Self.decoded()
        #expect(r.periodFrom == "2026-11-01" && r.timezone == "Africa/Dar_es_Salaam" && !r.expiredHoursEarned)
        #expect(r.summaries.map(\.currency) == ["TZS", "USD"])
        #expect(r.summaries[0].unused.corrections.value == -50_000 && r.summaries[0].unpaidCredit.closing.value == 1_000_000)
        #expect(r.summaries[1].sold.value == Decimal(string: "1200.50"))
        #expect(r.byCustomer.first?.unpaidCreditClosing?.value == 1_000_000 && r.byMachine.first?.unpaidCreditClosing == nil)
    }

    @Test func requestAndGate() {
        let request = OwnerAPI.revenue(from: "2026-11-01", to: "2026-11-20")
        #expect(request.path == "/api/v1/tenant/finance/revenue")
        #expect(request.queryItems.map { "\($0.name)=\($0.value ?? "")" } == ["from=2026-11-01", "to=2026-11-20"])
        #expect(OwnerFeatures(permissions: ["tenant.finance.report"]).revenue)
        #expect(!OwnerFeatures(permissions: ["tenant.finance.read"]).revenue)
        #expect(!OwnerFeatures(permissions: ["tenant.finance.report"], disabledCapabilities: [TenantCapability.customerHours]).revenue)
        let f = OwnerFeatures(permissions: ["tenant.finance.report"])
        #expect(f.reportsScreen && OwnerReportsPresentation.links(f).map(\.open) == [.revenue])
        #expect(OwnerReportsPresentation.links(f).map(\.label) == [RevenueTexts.reportRow])
    }

    @Test func periods() {
        var utc = Calendar(identifier: .gregorian)
        utc.timeZone = TimeZone(identifier: "UTC")!
        let today = AssetaJSON.parseInstant("2026-11-20T09:00:00Z")!
        #expect(RevenuePeriod.thisMonth.range(today: today, calendar: utc) == ("2026-11-01", "2026-11-20"))
        #expect(RevenuePeriod.lastMonth.range(today: today, calendar: utc) == ("2026-10-01", "2026-10-31"))
        let jan = AssetaJSON.parseInstant("2027-01-05T09:00:00Z")!
        #expect(RevenuePeriod.lastMonth.range(today: jan, calendar: utc) == ("2026-12-01", "2026-12-31"))
        let a = AssetaJSON.parseInstant("2026-09-03T09:00:00Z")!, b = AssetaJSON.parseInstant("2026-09-10T09:00:00Z")!
        #expect(RevenuePeriod.custom(from: b, to: a).range(today: today, calendar: utc) == ("2026-09-03", "2026-09-10"))
        #expect(RevenuePeriod.thisMonth.label == "This month" && RevenuePeriod.lastMonth.label == "Last month")
    }

    @Test func cardsPerCurrencyNeverAddedTogether() throws {
        let cards = RevenuePresentation.cards(try Self.decoded())
        #expect(cards.map(\.currency) == ["TZS", "USD"])
        let tzs = cards[0]
        #expect(tzs.blocks.map(\.title) == ["SOLD AND EARNED", "COLLECTED", "UNUSED HOURS (OWED AS WORK)", "UNPAID CREDIT (OWED TO US)"])
        #expect(tzs.blocks[0].lines == [
            RevenueLine("Sold", "TZS 9,000,000 · 480 h"),
            RevenueLine("Earned: hours used", "TZS 6,000,000"),
            RevenueLine("Hours expired (not counted as earned)", "TZS 250,000"),
            RevenueLine("Refunded", "TZS 100,000"),
            RevenueLine("Total earned", "TZS 6,000,000", bold: true),
        ])
        #expect(tzs.blocks[1].lines.map(\.label) == ["Collected: verified by the office", "Awaiting verification",
                                                    "Cash still with field staff", "Handed over — not yet checked"])
        #expect(tzs.blocks[1].lines.map(\.value) == ["TZS 7,000,000", "TZS 500,000", "TZS 300,000", "TZS 200,000"])
        #expect(tzs.blocks[2].headline == "Start TZS 1,000,000 → end TZS 2,600,000")
        #expect(tzs.blocks[2].lines.map(\.label) == ["Activated", "Corrections", "Cancelled", "Used", "Expired", "Refunded"])
        #expect(tzs.blocks[2].lines[1].value == "TZS -50,000")
        #expect(tzs.blocks[3].headline == "Start TZS 400,000 → end TZS 1,000,000")
        #expect(tzs.blocks[3].lines == [RevenueLine("Invoiced", "TZS 1,500,000"), RevenueLine("Paid", "TZS 900,000")])
        #expect(cards[1].blocks[0].lines[0].value == "USD 1,200.50 · 480 h")
        // Expired hours counted as earned.
        let earned = RevenuePresentation.cards(try Self.decoded(expiredEarned: true))[0].blocks[0].lines[2]
        #expect(earned == RevenueLine("Earned: hours expired", "TZS 0"))
    }

    @Test func segments() throws {
        let r = try Self.decoded()
        let customers = RevenuePresentation.rows(r, .customers)
        #expect(customers == [RevenueSegmentRow(title: "Msasani Builders", lines: [
            RevenueLine("Sold", "TZS 9,000,000"), RevenueLine("Earned", "TZS 6,000,000"),
            RevenueLine("Unused at the end", "TZS 2,600,000"), RevenueLine("Unpaid credit at the end", "TZS 1,000,000"),
        ])])
        let machines = RevenuePresentation.rows(r, .machines)
        #expect(machines.first?.title == "EX-01" && machines.first?.lines.map(\.label) == ["Sold", "Earned", "Unused at the end"])
        #expect(RevenueSegment.allCases.map(\.label) == ["By customer", "By machine"])
    }
}
