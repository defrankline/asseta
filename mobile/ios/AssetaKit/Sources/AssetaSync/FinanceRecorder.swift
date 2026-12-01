import AssetaCapture
import AssetaModel
import AssetaStore
import Foundation

/// Gate 5 field finance: expenses (with receipt photos), cash collections, cash handovers and fuel
/// events as durable outbox operations. Each carries a device-generated `client_id` (the server's
/// exactly-once key, besides the operation id). An expense with receipts is never sent before every
/// receipt upload has completed; the upload session ids are then written into `receipt_upload_ids`.
extension FieldRecorder {
    public static let maxReceipts = 10

    /// Records an expense under `snapshot` (the policy the screen enforced). Re-checks the policy so
    /// nothing that breaks it reaches the outbox. `receipts` must already be in the evidence store.
    @discardableResult
    public func recordExpense(_ draft: ExpenseDraft, receipts: [StoredEvidence], snapshot: ExpensePolicySnapshot,
                              baseCurrency: String?, incurredAt: Date, clientID: UUID = UUID()) throws -> ClientOperation {
        guard receipts.count <= Self.maxReceipts else {
            throw FieldRecorderError.invalid("At most \(Self.maxReceipts) receipt photos per expense")
        }
        var checked = draft
        checked.receiptCount = receipts.count
        let assessment = ExpenseRules.assess(checked, policy: snapshot.policy, baseCurrency: baseCurrency)
        if let issue = assessment.issues.first { throw FieldRecorderError.invalid(issue.description) }
        guard let categoryID = draft.categoryID, let amount = assessment.amount, let gps = draft.gps else {
            throw FieldRecorderError.invalid("The expense is incomplete")
        }
        let petty = draft.paidFrom == .pettyCash
        var pettyAdvanceID: UUID?
        if petty {
            // DEC-033: a fund that is on this phone (mine, or the fund of an advance given to me), in its currency.
            try requireCapability(SyncCapability.pettyCash)
            let view = FieldDirectory(store: store, tenantID: tenantID, owner: owner).pettyCash()
            let issues = PettyCashRules.expenseIssues(fundID: draft.pettyCashFundID, advanceID: draft.pettyCashAdvanceID,
                                                      currency: draft.currency, view: view)
            if let issue = issues.first { throw FieldRecorderError.invalid(issue) }
            pettyAdvanceID = draft.pettyCashAdvanceID.flatMap { id in view.advances(of: draft.pettyCashFundID).first { $0.id == id }?.id }
        }
        return try store.database.transaction {
            let locals = try receipts.map { try addAttachment($0, purpose: .expenseReceipt) }
            let payload = ExpensePayload(
                clientID: clientID, categoryID: categoryID,
                description: FinanceRules.clean(draft.description, max: 2000) ?? "",
                amount: amount, currency: assessment.currency, incurredAt: incurredAt, paidFrom: draft.paidFrom,
                supplier: FinanceRules.clean(draft.supplier, max: 200), machineID: draft.machineID,
                gps: gps, deviceID: deviceID,
                pettyCashFundID: petty ? draft.pettyCashFundID : nil, pettyCashAdvanceID: pettyAdvanceID)
            return try enqueue(.expense, entityType: "expense", entityID: clientID, payload: payload, dependsOn: [],
                               attachments: locals.map { ($0, .receiptUploads) }, createdAt: incurredAt)
        }
    }

    /// Cash received from a customer into the supervisor's custody (or, when the tenant lets recorders record for
    /// others, into `custodianID`'s custody).
    @discardableResult
    public func recordCashCollection(customerID: UUID?, amountText: String, currency: String, reference: String?,
                                     note: String?,
                                     custodianID: UUID? = nil, receivedAt: Date, purchaseID: UUID? = nil,
                                     purchaseOperationID: UUID? = nil, linkRequired: Bool = false,
                                     clientID: UUID = UUID(), replaces: UUID? = nil) throws -> ClientOperation {
        guard let customerID else { throw FieldRecorderError.invalid("Choose the customer who paid.") }
        if linkRequired && purchaseID == nil { throw FieldRecorderError.invalid(FieldAccountabilityTexts.collectionErrLink) }
        if purchaseID != nil && serverCapabilities()?.contains(SyncCapability.cashDetailsV2) != true {
            throw FieldRecorderError.notAllowed(FieldAccountabilityTexts.serverTooOld)
        }
        let amount = try FinanceRules.amount(amountText)
        let code = try FinanceRules.currency(currency)
        let purchaseOp = try purchaseOperationID.flatMap { try store.outbox.operation(id: $0) }
        if purchaseOp?.status == .failed || purchaseOp?.status == .conflict {
            throw FieldRecorderError.notAllowed(FieldAccountabilityTexts.collectionPurchaseGone)
        }
        let payload = CashCollectionPayload(
            clientID: clientID, customerID: customerID, amount: amount, currency: code,
            receivedAt: receivedAt, reference: FinanceRules.clean(reference, max: 120),
            note: FinanceRules.clean(note, max: 1000), staffMemberID: custodianID, purchaseID: purchaseID)
        // A purchase still in the outbox: the collection waits for it, so the server can resolve its client id.
        return try enqueue(.cashCollection, entityType: "cash_collection", entityID: clientID, payload: payload,
                           dependsOn: purchaseOp.flatMap { $0.status == .acked ? nil : [$0.id] } ?? [], createdAt: receivedAt,
                           replaces: replaces)
    }

    /// Cash handed to the office; CLAIMED until finance verifies it. `method` (only when the server announces
    /// REMITTANCE_DETAILS_V1) adds how the money reached the company, the company account and the slip photos,
    /// checked against the tenant's `requirements`; the photos upload with purpose REMITTANCE_EVIDENCE and the op
    /// waits for them.
    @discardableResult
    public func recordCashHandover(amountText: String, currency: String, reference: String?, note: String?,
                                   custodianID: UUID? = nil, handedAt: Date, method: RemittanceMethod? = nil,
                                   depositAccountID: UUID? = nil,
                                   requirements: RemittanceRequirements = RemittanceRequirements(),
                                   evidence: [StoredEvidence] = [], partialReason: String? = nil, partialReasonID: UUID? = nil,
                                   partialReasonRequired: Bool = false, clientID: UUID = UUID(),
                                   splitID: UUID? = nil, splitTotal: Decimal? = nil, replaces: UUID? = nil) throws -> ClientOperation {
        let amount = try FinanceRules.amount(amountText)
        let code = try FinanceRules.currency(currency)
        let partial = FinanceRules.clean(partialReason, max: 1000)
        if partialReasonRequired && partial == nil { throw FieldRecorderError.invalid(FieldAccountabilityTexts.handoverPartialError) }
        if let partial, partial.count < PartialRemittance.minReason { throw FieldRecorderError.invalid(FieldAccountabilityTexts.handoverPartialError) }
        if partial != nil && serverCapabilities()?.contains(SyncCapability.cashDetailsV2) != true {
            throw FieldRecorderError.notAllowed(FieldAccountabilityTexts.serverTooOld)
        }
        if let method {
            // Details need a server that takes them (Android: SERVER_TOO_OLD).
            guard serverCapabilities()?.contains(SyncCapability.remittanceDetails) == true else {
                throw FieldRecorderError.notAllowed(FieldAccountabilityTexts.serverTooOld)
            }
            let account = try depositAccountID.flatMap { try RemittanceRules.depositAccount($0, store: store, tenantID: tenantID) }
            let problems = RemittanceRules.check(requirements, method: method, accountID: depositAccountID, account: account,
                                                 currency: code, photoCount: evidence.count)
            if let problem = problems.first { throw FieldRecorderError.invalid(problem) }
        } else if depositAccountID != nil || !evidence.isEmpty {
            throw FieldRecorderError.notAllowed(FieldAccountabilityTexts.serverTooOld)
        }
        if !evidence.isEmpty, try alreadySaved(.cashHandover, clientID: clientID) {
            throw FieldRecorderError.notAllowed(FieldAccountabilityTexts.alreadySaved)
        }
        return try store.database.transaction {
            let locals = try evidence.map { try addAttachment($0, purpose: .remittanceEvidence) }
            let payload = CashHandoverPayload(
                clientID: clientID, amount: amount, currency: code, handedAt: handedAt,
                reference: FinanceRules.clean(reference, max: 120), note: FinanceRules.clean(note, max: 1000),
                staffMemberID: custodianID, method: method, depositAccountID: depositAccountID,
                // With details the key is always sent (empty, filled as each photo upload completes), as Android.
                evidenceUploadIDs: method == nil ? nil : [], partialReason: partial, partialReasonID: partial == nil ? nil : partialReasonID,
                splitID: splitID, splitTotal: splitID == nil ? nil : splitTotal)
            return try enqueue(.cashHandover, entityType: "cash_handover", entityID: clientID, payload: payload,
                               dependsOn: [], attachments: locals.map { ($0, .evidenceUploads) }, createdAt: handedAt,
                               replaces: replaces)
        }
    }

    /// A handover split into parts (2 or more), each with its own method, account, slip photos and amount. Every
    /// part is queued as its own `CASH_HANDOVER` (own client id) carrying the same new `split_id` and `split_total` (the
    /// sum of the parts); the server checks the whole split once. The partial-remittance reason is worked out on the
    /// total by the form and sent on every part. All parts are checked before any is queued; all or none are saved.
    @discardableResult
    public func recordSplitHandover(_ parts: [SplitHandoverPart], currency: String, note: String?, custodianID: UUID? = nil,
                                    handedAt: Date, requirements: RemittanceRequirements = RemittanceRequirements(),
                                    partialReason: String? = nil, partialReasonID: UUID? = nil,
                                    partialReasonRequired: Bool = false, splitID: UUID = UUID(),
                                    replaces: UUID? = nil) throws -> [ClientOperation] {
        guard parts.count >= SplitHandover.minParts else { throw FieldRecorderError.invalid(FieldAccountabilityTexts.splitErrParts) }
        guard serverCapabilities()?.contains(SyncCapability.remittanceDetails) == true else {
            throw FieldRecorderError.notAllowed(FieldAccountabilityTexts.serverTooOld)
        }
        let code = try FinanceRules.currency(currency)
        var total = Decimal(0)
        for part in parts {
            total += try FinanceRules.amount(part.amountText)
            let account = try part.accountID.flatMap { try RemittanceRules.depositAccount($0, store: store, tenantID: tenantID) }
            let problems = RemittanceRules.check(requirements, method: part.method, accountID: part.accountID, account: account,
                                                 currency: code, photoCount: part.evidence.count)
            if let problem = problems.first { throw FieldRecorderError.invalid(problem) }
        }
        return try store.database.transaction {
            // A corrected handover re-split: the first part names the refused record it replaces.
            try parts.enumerated().map { index, part in
                try recordCashHandover(amountText: part.amountText, currency: code, reference: nil, note: note,
                                       custodianID: custodianID, handedAt: handedAt, method: part.method,
                                       depositAccountID: part.accountID, requirements: requirements, evidence: part.evidence,
                                       partialReason: partialReason, partialReasonID: partialReasonID,
                                       partialReasonRequired: partialReasonRequired, clientID: part.clientID,
                                       splitID: splitID, splitTotal: total, replaces: index == 0 ? replaces : nil)
            }
        }
    }

    @discardableResult
    public func recordFuelEvent(type: FuelEventType, litres: String, unitPrice: String, currency: String,
                                machineID: UUID?, meterReading: String, supplier: String?, note: String?,
                                occurredAt: Date, clientID: UUID = UUID()) throws -> ClientOperation {
        let issues = FinanceRules.fuelIssues(type: type, litres: litres, unitPrice: unitPrice, meterReading: meterReading,
                                             machineID: machineID)
        if let issue = issues.first { throw FieldRecorderError.invalid(issue) }
        let litresValue = try FinanceRules.amount(litres, what: "Litres", decimals: FinanceRules.litresDecimals)
        var price: Decimal?
        var currencyCode: String?
        if type != .usage {
            price = try FinanceRules.amount(unitPrice, what: "Unit price", decimals: FinanceRules.unitPriceDecimals,
                                            allowZero: true)
            currencyCode = try FinanceRules.currency(currency)
        }
        var meter: Decimal?
        if !meterReading.trimmingCharacters(in: .whitespaces).isEmpty {
            meter = try FinanceRules.amount(meterReading, what: "Meter reading", decimals: FinanceRules.meterDecimals,
                                            allowZero: true)
        }
        let payload = FuelEventPayload(
            clientID: clientID, eventType: type, litres: litresValue, unitPrice: price,
            currency: currencyCode,
            machineID: machineID, meterReading: meter,
            supplier: FinanceRules.clean(supplier, max: 200), occurredAt: occurredAt, note: FinanceRules.clean(note, max: 1000))
        return try enqueue(.fuelEvent, entityType: "fuel_event", entityID: clientID, payload: payload, dependsOn: [],
                           createdAt: occurredAt)
    }
}
