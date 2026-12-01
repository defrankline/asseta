import AssetaCapture
import AssetaModel
import AssetaStore
@testable import AssetaSync
import Foundation
import Testing

/// Cash handover split into parts (each with its own method, account, slip photos and amount), the default method from
/// CASH_CUSTODY, and the Money screen's cash-in-hand lines. Same rules as Android.
struct SplitHandoverTests {
    typealias T = FieldAccountabilityTexts

    @Test func twoPartsAreQueuedWithTheSameSplitIDAndTotal() throws {
        let h = try SyncHarness()
        try AccountabilityTests.supported(h.store, CashDetailsTests.all)
        let slip = try h.evidence.store(Data(repeating: 7, count: 300), fileExtension: "jpg", contentType: "image/jpeg")
        let split = UUID()
        let bank = SplitHandoverPart(amountText: "100000", method: .bankDeposit, evidence: [slip])
        let office = SplitHandoverPart(amountText: "50000.50", method: .cashToOffice)
        let ops = try h.recorder.recordSplitHandover([bank, office], currency: "tzs", note: "Week 47", handedAt: h.clock.wallNow,
                                                     requirements: RemittanceRequirements(evidence: true), splitID: split)
        #expect(ops.count == 2 && ops[0].id != ops[1].id)
        let p = try ops.map { try JSONValue.parse($0.payloadJSON) }
        #expect(p.map { $0["split_id"]?.stringValue } == [split.lowercased, split.lowercased])
        #expect(p.map { $0["split_total"]?.stringValue } == ["150000.5", "150000.5"])
        #expect(p.map { $0["amount"]?.stringValue } == ["100000", "50000.5"])
        #expect(p.map { $0["method"]?.stringValue } == ["BANK_DEPOSIT", "CASH_TO_OFFICE"])
        #expect(p.map { $0["client_id"]?.stringValue } == [bank.clientID.lowercased, office.clientID.lowercased])
        #expect(p.allSatisfy { $0["reference"] == nil && $0["currency"]?.stringValue == "TZS" && $0["note"]?.stringValue == "Week 47" })
        // The bank part waits for its slip photo; the cash part is ready.
        let ready = try h.store.outbox.readyToSend(tenantID: SyncFixtures.tenant, now: h.clock.wallNow, limit: 10).map(\.id)
        #expect(ready == [ops[1].id])

        // Both appear in the handovers list as parts of a split handover.
        let items = try InboxDirectory(store: h.store, tenantID: SyncFixtures.tenant).snapshot().handovers
        #expect(items.count == 2 && items.allSatisfy { $0.splitTotal == "150000.5" })
        #expect(InboxTexts.splitPart(total: "150000.5", currency: "TZS") == "Part of a split handover · total 150000.5 TZS")
        #expect(items.compactMap(InboxTexts.handoverDetail).allSatisfy { $0.contains("Part of a split handover · total 150000.5 TZS") })
    }

    @Test func thePartialReasonIsWorkedOutOnTheTotalAndSentOnEveryPart() throws {
        let h = try SyncHarness()
        try AccountabilityTests.supported(h.store, CashDetailsTests.all)
        let access = CashDetailsTests.access()
        let parts = [SplitHandoverPart(amountText: "300", method: .cashToOffice),
                     SplitHandoverPart(amountText: "200", method: .cashToOffice)]
        // 500 handed over of 600 held: a reason is needed; 600 (or more) is the full balance.
        let total = SplitHandover.totalText(parts)
        #expect(total == "500")
        #expect(PartialRemittance.need(access: access, amountText: total, estimate: 600, otherHolder: false) == .required(balance: 600))
        #expect(PartialRemittance.need(access: access, amountText: total, estimate: 500, otherHolder: false) == .hidden)
        // Each part alone is below the balance, but the check is on the total.
        #expect(PartialRemittance.need(access: access, amountText: SplitHandover.totalText(parts + [SplitHandoverPart(amountText: "100", method: .cashToOffice)]),
                                       estimate: 600, otherHolder: false) == .hidden)
        #expect(throws: FieldRecorderError.invalid(T.handoverPartialError)) {
            try h.recorder.recordSplitHandover(parts, currency: "TZS", note: nil, handedAt: h.clock.wallNow, partialReasonRequired: true)
        }
        #expect(try h.store.outbox.operations(tenantID: SyncFixtures.tenant, statuses: [.pending]).isEmpty)
        let reasonID = UUID()
        let ops = try h.recorder.recordSplitHandover(parts, currency: "TZS", note: nil, handedAt: h.clock.wallNow,
                                                     partialReason: " Kept for fuel ", partialReasonID: reasonID,
                                                     partialReasonRequired: true)
        let p = try ops.map { try JSONValue.parse($0.payloadJSON) }
        #expect(p.map { $0["partial_reason"]?.stringValue } == ["Kept for fuel", "Kept for fuel"])
        #expect(p.map { $0["partial_reason_id"]?.stringValue } == [reasonID.lowercased, reasonID.lowercased])
        #expect(p.map { $0["split_total"]?.stringValue } == ["500", "500"])
    }

    @Test func everyPartIsCheckedBeforeAnyIsQueued() throws {
        let h = try SyncHarness()
        try AccountabilityTests.supported(h.store, CashDetailsTests.all)
        // One part only.
        #expect(throws: FieldRecorderError.invalid(T.splitErrParts)) {
            try h.recorder.recordSplitHandover([SplitHandoverPart(amountText: "5", method: .cashToOffice)], currency: "TZS",
                                               note: nil, handedAt: h.clock.wallNow)
        }
        // The tenant requires slip photos and the mobile-money part has none: nothing is saved.
        #expect(throws: FieldRecorderError.invalid(T.remitErrEvidence)) {
            try h.recorder.recordSplitHandover([SplitHandoverPart(amountText: "5", method: .cashToOffice),
                                                SplitHandoverPart(amountText: "5", method: .mobileMoney)],
                                               currency: "TZS", note: nil, handedAt: h.clock.wallNow,
                                               requirements: RemittanceRequirements(evidence: true))
        }
        #expect(try h.store.outbox.operations(tenantID: SyncFixtures.tenant, statuses: [.pending]).isEmpty)
        // A server without remittance details cannot take parts.
        let old = try SyncHarness()
        #expect(throws: FieldRecorderError.notAllowed(T.serverTooOld)) {
            try old.recorder.recordSplitHandover(SplitHandover.start(method: .cashToOffice).map { var p = $0; p.amountText = "1"; return p },
                                                 currency: "TZS", note: nil, handedAt: old.clock.wallNow)
        }
    }

    @Test func formTotalsRemainderAndPartIssues() throws {
        let start = SplitHandover.start(method: .bankDeposit)
        #expect(start.count == 2 && start.allSatisfy { $0.method == .bankDeposit } && start[0].clientID != start[1].clientID)
        var parts = start
        parts[0].amountText = "120000"
        parts[1].amountText = "30000"
        parts[1].method = .cashToOffice
        #expect(SplitHandover.total(parts) == 150_000)
        #expect(SplitHandover.remaining(estimate: 200_000, parts: parts) == 50_000)
        #expect(SplitHandover.remaining(estimate: nil, parts: parts) == nil)
        let photos = RemittanceRequirements(evidence: true)
        #expect(SplitHandover.issues(parts, requirements: photos, accounts: [], currency: "TZS")
            == ["Part 1: Photograph the deposit slip or payment confirmation."])
        // Photos optional for this tenant: the parts are fine without them.
        #expect(SplitHandover.issues(parts, requirements: RemittanceRequirements(), accounts: [], currency: "TZS").isEmpty)
        parts[1].amountText = ""
        #expect(SplitHandover.issues(parts, requirements: photos, accounts: [], currency: "TZS")
            == ["Part 1: Photograph the deposit slip or payment confirmation.", "Part 2: Enter the amount."])
        #expect(SplitHandover.issues([parts[1]], requirements: RemittanceRequirements(), accounts: [], currency: "TZS").first
            == T.splitErrParts)
        #expect(T.splitAction == "Split into parts")
    }

    @Test func moneyScreenCashLinesAddUp() {
        typealias M = MachineReportTexts
        // In hand 120,000; today collected 50,000, handed over 20,000, expenses 5,000 → 95,000 from earlier days.
        #expect(M.moneyEarlier(inHand: 120_000, cash: 50_000, handed: 20_000, expenses: 5_000) == 95_000)
        #expect(M.moneyEarlier(inHand: 10_000, cash: 50_000, handed: 0, expenses: 0) == 0) // never below 0
        #expect(M.moneyEarlierLine("95,000") == "From earlier days 95,000")
        #expect(M.moneyCashLine(period: .today, cash: "50,000", handed: "20,000", expenses: "5,000")
            == "Today: cash collected 50,000 − handed over 20,000 − expenses 5,000")
        #expect(M.moneyCashLine(period: .week, cash: "0", handed: "0", expenses: "0").hasPrefix("This week: "))
        #expect(M.moneyCashLine(period: .month, cash: "0", handed: "0", expenses: "0").hasPrefix("This month: "))
    }
}
