import AssetaCapture
import AssetaModel
@testable import AssetaStore
@testable import AssetaSync
import Foundation
import Testing

/// Records the server did not accept: plain words (never a raw code or "Server state"), "Edit and send again" (a new
/// record naming the old one in `replaces`), "Remove from this phone", and the office's resolutions moving them from
/// "Needs attention" to "Resolved". Walk-in customers on record never buy on credit.
struct ConflictResolutionTests {
    static let walkInCustomer = UUID(uuidString: "eeeeeeee-0000-4000-8000-0000000000aa")!
    static let capabilities = AccountabilityTests.all + [SyncCapability.hoursSaleCredit]

    static let duplicateText =
        "This bank or mobile-money reference was already used on another payment. Check the slip, or leave the reference empty."
    static let walkInText =
        "Credit is for registered customers. Change the payment to cash, bank or mobile money, or choose a registered customer."

    func harness() async throws -> (SyncHarness, SyncEngine) {
        let h = try SyncHarness().withFinanceData()
        h.server.mutate {
            $0.capabilities = Self.capabilities
            $0.customers.append(["id": Self.walkInCustomer.lowercased, "code": "W-1", "name": "Asha Mussa", "is_active": true,
                                 "version": 1, "kind": "WALK_IN"])
        }
        let engine = h.engine()
        _ = try await engine.sync()
        return (h, engine)
    }

    func sale(customer: UUID = FinanceFixtures.customerID, method: String = "CASH") -> HoursSaleDraft {
        var d = HoursSaleDraft()
        d.customerID = customer
        d.machineID = SyncFixtures.machineID
        d.hoursText = "10"
        d.payments = [PaymentLine(method: method, amountText: "250000")]
        return d
    }

    func resolved(_ id: UUID, _ outcome: String, reason: String, by name: String?, resend: Bool, at: Date) -> [String: Any] {
        ["operation_id": id.lowercased, "outcome": outcome, "reason": reason, "resolved_at": AssetaJSON.formatInstant(at),
         "resolved_by_name": name ?? NSNull(), "by_resend": resend]
    }

    // MARK: - Texts

    @Test func plainWordsNeverARawCode() {
        #expect(FieldAccountabilityTexts.conflictText("DUPLICATE_PAYMENT_REFERENCE") == Self.duplicateText)
        #expect(FieldAccountabilityTexts.conflictText("WALK_IN_NO_CREDIT") == Self.walkInText)
        #expect(ConflictTexts.problem(code: "DUPLICATE_PAYMENT_REFERENCE",
                                      message: "A payment with this method and reference exists") == Self.duplicateText)
        // Unknown codes: the server's message, without any code prefix.
        #expect(ConflictTexts.problem(code: "SOMETHING_NEW", message: "SOMETHING_NEW: The machine is parked") == "The machine is parked")
        #expect(ConflictTexts.problem(code: "SOMETHING_NEW", message: "The machine is parked") == "The machine is parked")
        #expect(ConflictTexts.problem(code: "SOMETHING_NEW", message: nil) == "The server could not accept this record.")
        #expect(ConflictTexts.rejectedFooter == "The server did not accept these. Nothing was lost: fix and send again, or remove it from this phone. The office can also resolve it.")
        #expect(ConflictTexts.resolvedFooter == "Resolved in the last 7 days.")
        #expect(ConflictTexts.problemTitle == "Fix and send again")
        #expect(FieldAccountabilityTexts.conflictText("CREDIT_NOT_ALLOWED") == "Your company does not sell on credit now.")
        #expect(ConflictTexts.stripCode("Reading: below the last one") == "Reading: below the last one")
        #expect(ConflictTexts.stripCode("HTTP_409: Busy") == "Busy")
        // No "kept for review" tails any more.
        for code in ["CREDIT_SALES_NOT_ALLOWED", "CREDIT_NOT_ALLOWED", "WALK_IN_NO_CREDIT", "PAYMENTS_EXCEED_TOTAL", "INVOICE_PAID",
                     "INVOICE_OVERPAYMENT", "INVOICE_CANCELLED", "INVOICE_NOT_FOUND", "DUPLICATE_PAYMENT_REFERENCE"] {
            #expect(FieldAccountabilityTexts.conflictText(code)?.contains("kept for review") == false, "\(code)")
        }
        #expect(ConflictTexts.conflictsFooter == "The server could not accept these as they are. Nothing was lost: fix and send again, or remove it from this phone. The office can also resolve it.")
        #expect(ConflictTexts.editAndSend == "Edit and send again")
        #expect(ConflictTexts.remove == "Remove from this phone")
        #expect(ConflictTexts.removeConfirm == "Remove this record from this phone? The office still sees it and decides.")
        #expect(ConflictTexts.dismissed(by: "Neema", reason: "Duplicate of PAY-12") == "Resolved by the office (Neema): Duplicate of PAY-12")
        #expect(ConflictTexts.dismissed(by: nil, reason: "Duplicate") == "Resolved by the office: Duplicate")
        #expect(ConflictTexts.recaptured(reason: "Entered from the slip") == "Recorded again by the office: Entered from the slip")
        #expect(ConflictTexts.sentAgainFromPhone == "Sent again from the phone")
    }

    // MARK: - Wire

    @Test func replacesIsSentOnlyWhenSet() throws {
        let old = UUID(), id = UUID()
        let encoder = AssetaJSON.encoder()
        let with = try JSONValue.parse(String(decoding: try encoder.encode(
            OperationIn(id: id, opType: "HOURS_PURCHASE", createdAtDevice: Date(), dependsOn: [], payload: .object([:]), replaces: old)),
            as: UTF8.self))
        #expect(with["replaces"]?.stringValue == old.lowercased)
        let without = try JSONValue.parse(String(decoding: try encoder.encode(
            OperationIn(id: id, opType: "HOURS_PURCHASE", createdAtDevice: Date(), dependsOn: [], payload: .object([:]))), as: UTF8.self))
        #expect(without["replaces"] == nil)
    }

    @Test func changesDecodeResolvedOperations() throws {
        let id = UUID()
        let json = """
            {"server_time":"2026-11-30T10:00:00Z","cursor":5,"has_more":false,"data":{},"policy_snapshots":[],
             "resolved_operations":[{"operation_id":"\(id.lowercased)","outcome":"DISMISSED","reason":"Duplicate",
               "resolved_at":"2026-11-30T09:00:00Z","resolved_by_name":"Neema","by_resend":false}]}
            """
        let page = try AssetaJSON.decoder().decode(ChangesDTO.self, from: Data(json.utf8))
        #expect(page.resolvedOperations == [ResolvedOperationDTO(operationID: id, outcome: .dismissed, reason: "Duplicate",
                                                                  resolvedAt: AssetaJSON.parseInstant("2026-11-30T09:00:00Z")!,
                                                                  resolvedByName: "Neema", byResend: false)])
    }

    // MARK: - Edit and send again

    @Test func editAndSendAgainQueuesANewRecordThatReplacesTheOld() async throws {
        let (h, engine) = try await harness()
        var draft = sale(method: "BANK")
        draft.payments[0].reference = "SLIP-7"
        let old = try h.recorder.recordHoursSale(draft, walkInAllowed: true, cashHolderID: nil, evidence: [],
                                                 receivedAt: h.clock.wallNow, noncashAllowed: true)
        h.server.mutate { $0.script[old.id] = ["CONFLICT:DUPLICATE_PAYMENT_REFERENCE"] }
        _ = try await engine.sync(force: true)
        #expect(try h.status(old.id) == .conflict)
        var overview = try h.directoryView.overview()
        let item = try #require(overview.items.first { $0.id == old.id })
        #expect(item.problem == Self.duplicateText)
        #expect(overview.counts[.conflict] == 1)

        // The form starts from the stored sale, with the problem shown.
        let source = try #require(item.resend)
        #expect(source.form == .hoursSale && source.problem == Self.duplicateText)
        let prefill = source.hoursSale
        #expect(prefill.customerID == FinanceFixtures.customerID && prefill.machineID == SyncFixtures.machineID)
        #expect(prefill.hoursText == "10" && prefill.payments.map(\.method) == ["BANK"])
        #expect(prefill.payments.map(\.amountText) == ["250000"] && prefill.payments.map(\.reference) == ["SLIP-7"])

        // Saved again without the reference: a new operation and client id, naming the old one.
        var fixed = prefill
        fixed.payments[0].reference = ""
        let newClient = UUID()
        let new = try h.recorder.recordHoursSale(fixed, walkInAllowed: true, cashHolderID: nil, evidence: [],
                                                 receivedAt: h.clock.wallNow, clientID: newClient, noncashAllowed: true,
                                                 replaces: old.id)
        #expect(new.id != old.id && new.entityID == newClient && new.replaces == old.id)
        let marked = try #require(try h.store.outbox.operation(id: old.id))
        #expect(marked.localMark == .sentAgain && marked.isClosed && marked.status == .conflict)
        overview = try h.directoryView.overview()
        #expect(!overview.items.contains { $0.id == old.id })
        #expect(overview.counts[.conflict] == 0)
        #expect(overview.resolved.map(\.id) == [old.id])
        #expect(overview.resolved.first?.resolutionText == "Sent again from the phone")
        #expect(overview.resolved.first?.resend == nil)

        _ = try await engine.sync(force: true)
        #expect(try h.status(new.id) == .acked)
        #expect(h.server.read { $0.replaces[new.id] } == old.id)
        #expect(h.server.read { $0.appliedPayloads[new.id]?["client_id"] as? String } == newClient.lowercased)

        // The server closes the old one as recaptured by the resend.
        h.server.mutate { $0.resolvedOperations = [self.resolved(old.id, "RECAPTURED", reason: "Sent again", by: nil, resend: true,
                                                                  at: h.clock.wallNow)] }
        _ = try await engine.sync(force: true)
        overview = try h.directoryView.overview()
        #expect(overview.resolved.first?.resolutionText == "Sent again from the phone")
    }

    @Test func onlyARefusedRecordCanBeReplaced() async throws {
        let (h, _) = try await harness()
        let pending = try h.recorder.recordHoursSale(sale(), walkInAllowed: true, cashHolderID: nil, evidence: [],
                                                     receivedAt: h.clock.wallNow)
        #expect(throws: OutboxError.self) {
            try h.recorder.recordHoursSale(sale(), walkInAllowed: true, cashHolderID: nil, evidence: [],
                                           receivedAt: h.clock.wallNow, replaces: pending.id)
        }
        #expect(throws: OutboxError.self) { try h.recorder.removeFromPhone(pending.id) }
    }

    @Test func prefillReadsSplitSalesWalkInsAndOtherForms() throws {
        let payload = try JSONValue.parse("""
            {"client_id":"\(UUID().lowercased)","machine_id":"\(SyncFixtures.machineID.lowercased)","hours":"12.5",
             "walk_in":{"name":"Juma","phone":"0712"},"note":"night shift",
             "payments":[{"method":"CASH","amount":"100","staff_member_id":"\(FinanceFixtures.staffID.lowercased)"},
                         {"method":"MOBILE_MONEY","amount":"50","reference":"MP-1","evidence_upload_ids":["\(UUID().lowercased)"]}]}
            """)
        let d = ResendPrefill.hoursSale(payload)
        #expect(d.walkIn && d.walkInName == "Juma" && d.walkInPhone == "0712" && d.customerID == nil)
        #expect(d.hoursText == "12.5" && d.note == "night shift")
        #expect(d.payments.map(\.method) == ["CASH", "MOBILE_MONEY"] && d.payments.map(\.amountText) == ["100", "50"])
        #expect(d.payments.allSatisfy { !$0.followsTotal })
        #expect(ResendPrefill.cashHolder(payload) == FinanceFixtures.staffID)

        let collection = ResendPrefill.collection(try JSONValue.parse("""
            {"client_id":"\(UUID().lowercased)","customer_id":"\(FinanceFixtures.customerID.lowercased)","amount":"300.00",
             "currency":"TZS","reference":"R-9","received_at":"2026-11-30T09:00:00Z"}
            """))
        #expect(collection.customerID == FinanceFixtures.customerID && collection.amount == "300.00" && collection.currency == "TZS")
        #expect(collection.reference == "R-9" && collection.receivedAt != nil)

        let handover = ResendPrefill.handover(try JSONValue.parse("""
            {"client_id":"\(UUID().lowercased)","amount":"500","currency":"TZS","handed_at":"2026-11-30T09:00:00Z",
             "method":"BANK_DEPOSIT","note":"to Neema"}
            """))
        #expect(handover.amount == "500" && handover.method == .bankDeposit && handover.note == "to Neema")

        let invoice = UUID()
        let payment = ResendPrefill.invoicePayment(try JSONValue.parse("""
            {"invoice_id":"\(invoice.lowercased)","amount":"75","method":"BANK","reference":"B-1","received_at":"2026-11-30T09:00:00Z"}
            """))
        #expect(payment.invoiceID == invoice && payment.amount == "75" && payment.method == "BANK" && payment.reference == "B-1")
    }

    @Test func editIsOfferedForSalesCashAndInvoicePayments() {
        func op(_ type: OperationType, _ payload: String = "{}", status: ClientOperationStatus = .conflict) -> ClientOperation {
            ClientOperation(id: UUID(), tenantID: UUID(), opType: type.rawValue, entityType: "x", entityID: UUID(), payloadJSON: payload,
                            dependencies: [], createdAtDevice: Date(), status: status, attemptCount: 1, lastError: nil,
                            errorCode: nil, serverRevision: nil, serverResultJSON: nil, nextAttemptAt: nil)
        }
        #expect(ResendForm.of(op(.hoursPurchase)) == .hoursSale)
        #expect(ResendForm.of(op(.cashCollection, status: .failed)) == .cashCollection)
        #expect(ResendForm.of(op(.creditInvoicePayment)) == .invoicePayment)
        // A split handover part reopens as a single handover.
        #expect(ResendForm.of(op(.cashHandover, #"{"split_id":"\#(UUID().lowercased)","amount":"5"}"#)) == .cashHandover)
        #expect(ResendForm.of(op(.machineReport)) == nil)
        #expect(ResendForm.of(op(.hoursPurchase, status: .pending)) == nil)
    }

    // MARK: - Remove from this phone

    @Test func removeHidesTheRecordOnThisPhone() async throws {
        let (h, engine) = try await harness()
        let op = try h.recorder.recordHoursSale(sale(), walkInAllowed: true, cashHolderID: nil, evidence: [],
                                                receivedAt: h.clock.wallNow)
        h.server.mutate { $0.script[op.id] = ["CONFLICT:PAYMENTS_EXCEED_TOTAL"] }
        _ = try await engine.sync(force: true)
        #expect(try h.directoryView.overview().items.map(\.id) == [op.id])
        try h.recorder.removeFromPhone(op.id)
        let overview = try h.directoryView.overview()
        #expect(overview.items.isEmpty && overview.resolved.isEmpty && overview.unsyncedCount == 0)
        #expect(try h.store.outbox.operation(id: op.id)?.localMark == .removed)
        #expect(try h.store.outbox.hasUnsyncedWork(excluding: "someone-else") == false)
        // Kept in the database (the office still sees it on the server).
        #expect(try h.store.outbox.closedOperations(tenantID: SyncFixtures.tenant, owner: nil).map(\.id) == [op.id])
    }

    // MARK: - Resolutions

    @Test func officeResolutionsMoveItemsToResolved() async throws {
        let (h, engine) = try await harness()
        let dismissed = try h.recorder.recordHoursSale(sale(), walkInAllowed: true, cashHolderID: nil, evidence: [],
                                                       receivedAt: h.clock.wallNow)
        let recaptured = try h.recorder.recordHoursSale(sale(), walkInAllowed: true, cashHolderID: nil, evidence: [],
                                                        receivedAt: h.clock.wallNow.addingTimeInterval(1))
        h.server.mutate {
            $0.script[dismissed.id] = ["CONFLICT:DUPLICATE_PAYMENT_REFERENCE"]
            $0.script[recaptured.id] = ["REJECTED"]
        }
        _ = try await engine.sync(force: true)
        #expect(try h.status(dismissed.id) == .conflict && h.status(recaptured.id) == .failed)
        #expect(try h.directoryView.overview().items.count == 2)

        let now = h.clock.wallNow
        h.server.mutate {
            $0.resolvedOperations = [
                self.resolved(dismissed.id, "DISMISSED", reason: "Duplicate of PAY-12", by: "Neema", resend: false, at: now),
                self.resolved(recaptured.id, "RECAPTURED", reason: "Entered from the slip", by: "Neema", resend: false,
                              at: now.addingTimeInterval(-60)),
                self.resolved(UUID(), "DISMISSED", reason: "Not on this phone", by: nil, resend: false, at: now),
            ]
        }
        _ = try await engine.sync(force: true)
        let overview = try h.directoryView.overview()
        #expect(overview.items.isEmpty)
        #expect(overview.counts[.conflict] == 0 && overview.counts[.failed] == 0)
        #expect(overview.resolved.map(\.id) == [dismissed.id, recaptured.id])
        #expect(overview.resolved.map(\.resolutionText) == ["Resolved by the office (Neema): Duplicate of PAY-12",
                                                            "Recorded again by the office: Entered from the slip"])
        let stored = try #require(try h.store.outbox.operation(id: dismissed.id)?.resolution)
        #expect(stored.outcome == .dismissed && stored.resolvedByName == "Neema" && !stored.byResend)

        // The Resolved group keeps the last 7 days.
        h.clock.advance(8 * 24 * 3600)
        #expect(try h.directoryView.overview().resolved.isEmpty)
    }

    @Test func resolvedWindowAndRemovedRecords() {
        let now = Date(timeIntervalSince1970: 1_800_000_000)
        func op(_ mark: OperationLocalMark?, resolvedDaysAgo days: Double?) -> ClientOperation {
            var o = ClientOperation(id: UUID(), tenantID: UUID(), opType: "HOURS_PURCHASE", entityType: "hours_purchase",
                                    entityID: UUID(), payloadJSON: "{}", dependencies: [], createdAtDevice: now, status: .conflict,
                                    attemptCount: 1, lastError: nil, errorCode: nil, serverRevision: nil, serverResultJSON: nil,
                                    nextAttemptAt: nil)
            o.localMark = mark
            o.resolution = days.map {
                OperationResolution(operationID: o.id, outcome: .dismissed, reason: "x", resolvedAt: now.addingTimeInterval(-$0 * 86400),
                                    resolvedByName: nil, byResend: false)
            }
            return o
        }
        let fresh = op(nil, resolvedDaysAgo: 2), old = op(nil, resolvedDaysAgo: 8), removed = op(.removed, resolvedDaysAgo: 1)
        let sentAgain = op(.sentAgain, resolvedDaysAgo: nil)
        #expect(SyncOverview.resolvedItems([fresh, old, removed, sentAgain], now: now).map(\.id) == [sentAgain.id, fresh.id])
    }

    // MARK: - Walk-in customers on record

    @Test func walkInKindDecodesAndDefaultsToRegistered() throws {
        let decoder = AssetaJSON.decoder()
        let walkIn = try decoder.decode(CustomerDTO.self, from: Data(#"{"id":"\#(UUID().lowercased)","code":"W","name":"A","kind":"WALK_IN"}"#.utf8))
        let registered = try decoder.decode(CustomerDTO.self, from: Data(#"{"id":"\#(UUID().lowercased)","code":"R","name":"B"}"#.utf8))
        #expect(walkIn.isWalkIn && !registered.isWalkIn)
        #expect(AccountabilityRules.isWalkInCustomer([walkIn, registered], id: walkIn.id))
        #expect(!AccountabilityRules.isWalkInCustomer([walkIn, registered], id: registered.id))
        #expect(!AccountabilityRules.isWalkInCustomer([walkIn, registered], id: nil))
        let field = try decoder.decode(FieldCustomerDTO.self, from: Data(#"{"id":"\#(UUID().lowercased)","code":"W","name":"A","kind":"WALK_IN"}"#.utf8))
        #expect(field.kind == "WALK_IN")
    }

    @Test func creditIsNotOfferedToAWalkInOnRecord() {
        let d = sale(customer: Self.walkInCustomer, method: "CREDIT")
        guard case let .failure(problems) = AccountabilityRules.hoursSale(d, walkInAllowed: true, creditAllowed: true,
                                                                         customerWalkIn: true) else {
            Issue.record("credit to a walk-in passed")
            return
        }
        #expect(problems.messages.contains(MachineReportTexts.saleErrCreditWalkIn))
        #expect(AccountabilityRules.hoursSaleBlockers(d, walkInAllowed: true, creditAllowed: true, customerWalkIn: true)
            == "To save: change payment 1 to cash.")
        // A registered customer may still buy on credit.
        if case .failure = AccountabilityRules.hoursSale(d, walkInAllowed: true, creditAllowed: true) { Issue.record("registered refused") }
        #expect(AccountabilityRules.withoutCredit(d.payments).map(\.method) == ["CASH"])
        let access = FieldAccess(capabilities: Set(Self.capabilities), permissions: AccountabilityTests.permissions,
                                 hours: CustomerHoursPolicyValues(enabled: true, walkInAllowed: true, transferRequiresApproval: true,
                                                                  fieldCreditSales: true))
        #expect(access.saleMethods(walkIn: false).contains("CREDIT"))
        #expect(!access.saleMethods(walkIn: true).contains("CREDIT"))
    }

    @Test func recorderRefusesCreditForAWalkInOnRecord() async throws {
        let (h, _) = try await harness()
        #expect(throws: FieldRecorderError.invalid(MachineReportTexts.saleErrCreditWalkIn)) {
            try h.recorder.recordHoursSale(sale(customer: Self.walkInCustomer, method: "CREDIT"), walkInAllowed: true, cashHolderID: nil,
                                           evidence: [], receivedAt: h.clock.wallNow, creditAllowed: true)
        }
        let cash = try h.recorder.recordHoursSale(sale(customer: Self.walkInCustomer), walkInAllowed: true, cashHolderID: nil,
                                                  evidence: [], receivedAt: h.clock.wallNow, creditAllowed: true)
        #expect(cash.opType == "HOURS_PURCHASE")
    }
}
