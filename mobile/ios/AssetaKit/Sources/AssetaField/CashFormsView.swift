#if os(iOS)
import AssetaAppShell
import AssetaCapture
import AssetaModel
import AssetaSync
import SwiftUI

/// Record cash collection (`CASH_COLLECTION`): cash a customer paid the supervisor, entering their
/// custody. The customer comes from synced data (searchable). The client id is fixed per form.
struct CashCollectionFormView: View {
    let model: FieldModel
    /// "Edit and send again": the refused collection this form corrects (saved as a new one that replaces it).
    var resend: ResendSource?
    @Environment(\.dismiss) private var dismiss
    @State private var clientID = UUID()
    @State private var customerID: UUID?
    @State private var amount = ""
    @State private var currency = ""
    @State private var reference = ""
    @State private var note = ""
    @State private var receivedAt = Date()
    @State private var holderID: UUID?
    @State private var linkID: UUID?
    @State private var error: String?

    init(model: FieldModel, resend: ResendSource? = nil) {
        self.model = model
        self.resend = resend
        guard let p = resend?.collection else { return }
        _customerID = State(initialValue: p.customerID)
        _amount = State(initialValue: p.amount)
        _currency = State(initialValue: p.currency)
        _reference = State(initialValue: p.reference)
        _note = State(initialValue: p.note)
        _receivedAt = State(initialValue: min(p.receivedAt ?? Date(), Date()))
        _holderID = State(initialValue: p.holderID)
        _linkID = State(initialValue: p.purchaseID)
    }

    private var links: [CollectionLinkOption] {
        model.accountabilityData?.collectionLinks(customerID: customerID) ?? []
    }
    private var linkMissing: Bool { model.access.collectionLinkRequired && linkID == nil }
    /// Why the required link stops saving (once the rest of the form is filled in, as Android).
    private var showLinkMissing: Bool { linkMissing && customerID != nil && !amount.isEmpty }

    var body: some View {
        NavigationStack {
            Form {
                if let resend { ResendProblemSection(text: resend.problem) }
                Section {
                    SearchablePickerField(label: "Customer", options: model.customerOptions, selection: $customerID,
                                          emptyMessage: "Customers appear here after a sync.",
                                          identifier: "collection.customer")
                        .onChange(of: customerID) { _, _ in linkID = nil }
                    holderPicker
                }
                if model.access.collectionLink {
                    let required = model.access.collectionLinkRequired
                    Section {
                        SearchablePickerField(label: required ? FieldAccountabilityTexts.collectionLink : FieldAccountabilityTexts.collectionLinkOptional,
                                              options: links.map { PickerOption(id: $0.id, title: $0.title, subtitle: $0.subtitle) },
                                              selection: $linkID, noneTitle: required ? nil : FieldAccountabilityTexts.collectionLinkNone,
                                              emptyMessage: FieldAccountabilityTexts.collectionLinkEmpty,
                                              identifier: "collection.link")
                        if showLinkMissing {
                            Text(FieldAccountabilityTexts.collectionErrLink).font(.footnote).foregroundStyle(Palette.warning)
                        }
                    } footer: { Text(FieldAccountabilityTexts.collectionLinkFooter) }
                }
                Section {
                    TextField("Amount", text: $amount).keyboardType(.decimalPad).font(.title3.monospacedDigit())
                        .accessibilityIdentifier("collection.amount")
                    TextField("Currency", text: $currency)
                        .textInputAutocapitalization(.characters).autocorrectionDisabled()
                    TextField("Receipt / reference number (optional)", text: $reference)
                    DatePicker("Received", selection: $receivedAt, in: ...Date())
                    TextField("Note (optional)", text: $note, axis: .vertical)
                } footer: {
                    Text("The cash is added to your custody once the server accepts it. The office verifies it later.")
                }
                if let error { Text(error).foregroundStyle(Palette.offline) }
            }
            .navigationTitle("Cash collection")
            .navigationBarTitleDisplayMode(.inline)
            .onAppear { if currency.isEmpty { currency = model.baseCurrency ?? "" } }
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save", action: save).disabled(customerID == nil || amount.isEmpty || linkMissing)
                        .accessibilityIdentifier("collection.save")
                }
            }
        }
    }

    /// Recorders may record for another cash holder when the company allows it (operators hold cash without a login).
    @ViewBuilder private var holderPicker: some View {
        if model.access.recordForOthers {
            SearchablePickerField(label: FieldAccountabilityTexts.cashHolder, options: model.custodianOptions(),
                                  selection: Binding(get: { holderID ?? model.myStaffID }, set: { holderID = $0 }),
                                  emptyMessage: FieldAccountabilityTexts.cashTransferCustodiansEmpty, identifier: "cash.holder")
        }
    }

    private var holder: UUID? { holderID.flatMap { model.access.recordForOthers && $0 != model.myStaffID ? $0 : nil } }

    private func save() {
        do {
            try model.perform {
                try $0.recordCashCollection(customerID: customerID, amountText: amount, currency: currency,
                                            reference: reference, note: note,
                                            custodianID: holder, receivedAt: receivedAt,
                                            purchaseID: model.access.collectionLink ? linkID : nil,
                                            purchaseOperationID: links.first { $0.id == linkID }?.operationID,
                                            linkRequired: model.access.collectionLinkRequired,
                                            clientID: clientID, replaces: resend?.operation.id)
            }
            dismiss()
        } catch {
            self.error = FieldErrors.describe(error)
        }
    }
}

/// Hand over cash (`CASH_HANDOVER`) to the office; it stays "claimed" until finance verifies it. With the server's
/// REMITTANCE_DETAILS_V1 it also says how the money went (method, starting at the tenant's default), where (company
/// account) and carries deposit slip photos (required for bank deposits and mobile money). "Split into parts" sends one
/// handover in several parts, each with its own method, account, photos and amount (same layout as Android `CashFormScreen`).
struct CashHandoverFormView: View {
    typealias T = FieldAccountabilityTexts
    typealias Photos = [(evidence: StoredEvidence, data: Data)]
    let model: FieldModel
    /// "Edit and send again": the refused handover this form corrects (saved as a new one that replaces it).
    var resend: ResendSource?
    @Environment(\.dismiss) private var dismiss
    @State private var clientID = UUID()
    @State private var amount = ""
    @State private var currency = ""
    @State private var note = ""
    @State private var handedAt = Date()
    @State private var holderID: UUID?
    @State private var remittance = RemittanceDraft()
    @State private var started = false
    @State private var photos: Photos = []
    @State private var split = false
    @State private var splitID = UUID()
    @State private var parts: [SplitHandoverPart] = []
    @State private var partPhotos: [UUID: Photos] = [:]
    @State private var partialReason = ""
    @State private var partialCategoryID: UUID?
    @State private var error: String?

    init(model: FieldModel, resend: ResendSource? = nil) {
        self.model = model
        self.resend = resend
        guard let resend else { return }
        let p = resend.handover
        _amount = State(initialValue: p.amount)
        _currency = State(initialValue: p.currency)
        _note = State(initialValue: p.note)
        _handedAt = State(initialValue: min(p.handedAt ?? Date(), Date()))
        _holderID = State(initialValue: p.holderID)
        if let method = p.method {
            _remittance = State(initialValue: RemittanceDraft(method: method, accountID: p.accountID))
            _started = State(initialValue: true)
        }
        _partialReason = State(initialValue: p.partialReason)
        _partialCategoryID = State(initialValue: p.partialReasonID)
        _photos = State(initialValue: model.copiedEvidence(of: resend.operation))
    }

    /// The amount the partial-remittance check works on: the whole handover (the sum of the parts when split).
    private var handedTotalText: String { split ? SplitHandover.totalText(parts) : amount }

    private var estimate: Decimal? { PartialRemittance.estimate(model.cashSummary(), currency: currency) }

    private var partialNeed: PartialRemittanceNeed {
        PartialRemittance.need(access: model.access, amountText: handedTotalText, estimate: estimate, otherHolder: holder != nil)
    }

    private var hasPhotos: Bool { !photos.isEmpty || partPhotos.values.contains { !$0.isEmpty } }

    var body: some View {
        let details = model.access.remittanceDetails
        let requirements = model.access.remittanceRequirements
        let accounts = model.depositAccounts
        let need = partialNeed
        let issues: [String] = !details ? [] : split
            ? SplitHandover.issues(withEvidence(parts), requirements: requirements, accounts: accounts, currency: currency)
            : RemittanceForm.issues(remittance, requirements: requirements, accounts: accounts, currency: currency, photoCount: photos.count)
        let partialIssues = PartialRemittance.issues(need, reason: partialReason)
        let filled = !handedTotalText.isEmpty
        NavigationStack {
            Form {
                if let resend { ResendProblemSection(text: resend.problem) }
                if let summary = model.cashSummary(), !summary.lines.isEmpty {
                    Section("Your cash") {
                        ForEach(summary.lines) { line in
                            LabeledContent(line.currency.isEmpty ? "Company currency" : line.currency,
                                           value: DecimalInput.format(line.estimatedInHand))
                        }
                    }
                }
                Section {
                    holderPicker
                    if !split {
                        TextField("Amount handed over", text: $amount).keyboardType(.decimalPad)
                            .font(.title3.monospacedDigit()).accessibilityIdentifier("handover.amount")
                    }
                    TextField("Currency", text: $currency)
                        .textInputAutocapitalization(.characters).autocorrectionDisabled()
                    DatePicker("Handed over", selection: $handedAt, in: ...Date())
                    TextField("Note (who received it…)", text: $note, axis: .vertical)
                } footer: {
                    Text("Your custody goes down only when finance verifies the handover.")
                }
                if details {
                    if split {
                        ForEach(Array(parts.enumerated()), id: \.element.id) { index, part in
                            partSection(index, part: part, requirements: requirements, accounts: accounts)
                        }
                        Section {
                            Button(T.splitAddPart, systemImage: "plus.circle") {
                                parts.append(SplitHandoverPart(method: model.access.defaultRemittanceMethod))
                            }.accessibilityIdentifier("handover.split.add")
                            LabeledContent(T.splitTotal, value: money(SplitHandover.total(parts)))
                                .font(.headline).accessibilityIdentifier("handover.split.total")
                            if let left = SplitHandover.remaining(estimate: estimate, parts: parts), holder == nil {
                                LabeledContent(T.splitRemains, value: money(max(left, 0)))
                                    .accessibilityIdentifier("handover.split.remains")
                            }
                            Button(T.splitSingle, systemImage: "rectangle") { leaveSplit() }
                        } footer: { Text(T.splitFooter) }
                    } else {
                        Section(T.remitMethod) {
                            methodPicker(Binding(get: { remittance.method },
                                                 set: { RemittanceForm.selectMethod(&remittance, method: $0, accounts: accounts) }),
                                         identifier: "handover.method")
                            if model.access.depositAccountsOn {
                                SearchablePickerField(label: RemittanceForm.accountLabel(requirements),
                                                      options: model.depositAccountOptions(method: remittance.method, currency: currency),
                                                      selection: Binding(
                                                          get: { remittance.accountID },
                                                          set: { RemittanceForm.selectAccount(&remittance, accountID: $0, accounts: accounts) }),
                                                      noneTitle: T.remitAccountNone, emptyMessage: T.remitAccountsEmpty,
                                                      identifier: "handover.account")
                            }
                            Button(T.splitAction, systemImage: "square.split.2x1") { enterSplit() }
                                .accessibilityIdentifier("handover.split")
                        }
                        EvidencePhotosSection(model: model, photos: $photos, error: $error,
                                              title: RemittanceForm.photosLabel(requirements, method: remittance.method), footer: T.remitPhotosFooter,
                                              photograph: T.remitPhotograph, addPhoto: T.remitAddPhoto, removeLabel: T.remitRemovePhoto)
                    }
                    if !issues.isEmpty && error == nil && filled {
                        Section {
                            ForEach(issues, id: \.self) { Text($0).foregroundStyle(Palette.warning) }
                        }
                    }
                }
                partialSection(need)
                if !partialIssues.isEmpty && error == nil && filled {
                    Section { ForEach(partialIssues, id: \.self) { Text($0).foregroundStyle(Palette.warning) } }
                }
                if let error { Text(error).foregroundStyle(Palette.offline) }
            }
            .navigationTitle("Hand over cash")
            .navigationBarTitleDisplayMode(.inline)
            .onAppear {
                if currency.isEmpty { currency = model.baseCurrency ?? "" }
                if !started {
                    started = true
                    remittance.method = model.access.defaultRemittanceMethod
                }
            }
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { discardPhotos(); dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save", action: save).disabled(!filled || !issues.isEmpty || !partialIssues.isEmpty)
                        .accessibilityIdentifier("handover.save")
                }
            }
        }
        .interactiveDismissDisabled(hasPhotos)
    }

    /// One part of a split handover: amount, method, account and slip photos.
    @ViewBuilder private func partSection(_ index: Int, part: SplitHandoverPart, requirements: RemittanceRequirements,
                                          accounts: [DepositAccountDTO]) -> some View {
        let id = part.id
        Section(T.splitPartTitle(index + 1)) {
            TextField(T.splitAmount, text: partBinding(id, \.amountText)).keyboardType(.decimalPad)
                .font(.title3.monospacedDigit()).accessibilityIdentifier("handover.split.amount.\(index)")
            methodPicker(Binding(get: { part.method }, set: { method in
                update(id) { p in
                    var draft = RemittanceDraft(method: p.method, accountID: p.accountID)
                    RemittanceForm.selectMethod(&draft, method: method, accounts: accounts)
                    p.method = draft.method
                    p.accountID = draft.accountID
                }
            }), identifier: "handover.split.method.\(index)")
            if model.access.depositAccountsOn {
                SearchablePickerField(label: RemittanceForm.accountLabel(requirements),
                                      options: model.depositAccountOptions(method: part.method, currency: currency),
                                      selection: Binding(get: { part.accountID }, set: { accountID in
                                          update(id) { p in
                                              var draft = RemittanceDraft(method: p.method, accountID: p.accountID)
                                              RemittanceForm.selectAccount(&draft, accountID: accountID, accounts: accounts)
                                              p.method = draft.method
                                              p.accountID = draft.accountID
                                          }
                                      }),
                                      noneTitle: T.remitAccountNone, emptyMessage: T.remitAccountsEmpty,
                                      identifier: "handover.split.account.\(index)")
            }
            EvidencePhotosSection(model: model, photos: Binding(get: { partPhotos[id] ?? [] }, set: { partPhotos[id] = $0 }),
                                  error: $error, title: RemittanceForm.photosLabel(requirements, method: part.method), footer: T.remitPhotosFooter,
                                  photograph: T.remitPhotograph, addPhoto: T.remitAddPhoto, removeLabel: T.remitRemovePhoto,
                                  inline: true)
            if parts.count > SplitHandover.minParts {
                Button(T.splitRemovePart, role: .destructive) {
                    partPhotos.removeValue(forKey: id)?.forEach { model.discardEvidence($0.evidence) }
                    parts.removeAll { $0.id == id }
                }
            }
        }
    }

    private func methodPicker(_ selection: Binding<RemittanceMethod>, identifier: String) -> some View {
        Picker(T.remitMethod, selection: selection) {
            ForEach(RemittanceMethod.allCases, id: \.self) { Text(T.remitMethodText($0)).tag($0) }
        }
        .pickerStyle(.segmented).accessibilityIdentifier(identifier)
    }

    private func partBinding(_ id: UUID, _ key: WritableKeyPath<SplitHandoverPart, String>) -> Binding<String> {
        Binding(get: { parts.first { $0.id == id }?[keyPath: key] ?? "" }, set: { value in update(id) { $0[keyPath: key] = value } })
    }

    private func update(_ id: UUID, _ change: (inout SplitHandoverPart) -> Void) {
        guard let index = parts.firstIndex(where: { $0.id == id }) else { return }
        change(&parts[index])
    }

    private func withEvidence(_ parts: [SplitHandoverPart]) -> [SplitHandoverPart] {
        parts.map { p in
            var copy = p
            copy.evidence = (partPhotos[p.id] ?? []).map(\.evidence)
            return copy
        }
    }

    private func money(_ value: Decimal) -> String {
        MyCashView.money(value, currency.trimmingCharacters(in: .whitespaces).uppercased())
    }

    /// The single handover becomes part 1 (amount, method, account and photos kept); part 2 starts at the default method.
    private func enterSplit() {
        let first = SplitHandoverPart(clientID: clientID, amountText: amount, method: remittance.method, accountID: remittance.accountID)
        parts = [first, SplitHandoverPart(method: model.access.defaultRemittanceMethod)]
        partPhotos = [first.id: photos]
        photos = []
        splitID = UUID()
        split = true
    }

    /// Back to one handover: part 1 is kept, the other parts' photos are discarded.
    private func leaveSplit() {
        guard let first = parts.first else { split = false; return }
        amount = first.amountText
        remittance = RemittanceDraft(method: first.method, accountID: first.accountID)
        photos = partPhotos[first.id] ?? []
        for p in parts.dropFirst() { partPhotos[p.id]?.forEach { model.discardEvidence($0.evidence) } }
        partPhotos = [:]
        parts = []
        split = false
    }

    /// The reason for leaving cash behind (DEC-032 Phase 3): required below my own estimate, optional for another holder.
    @ViewBuilder private func partialSection(_ need: PartialRemittanceNeed) -> some View {
        if need != .hidden {
            Section {
                let reasons = (model.accountabilityData?.partialReasons ?? []).map { PickerOption(id: $0.id, title: $0.label, subtitle: $0.description) }
                if !reasons.isEmpty {
                    SearchablePickerField(label: T.handoverPartialCategory, options: reasons, selection: $partialCategoryID,
                                          noneTitle: T.handoverPartialCategoryNone, identifier: "handover.partialCategory")
                }
                TextField(need == .optional ? T.handoverPartialReasonOptional : T.handoverPartialReason,
                          text: Binding(get: { partialReason }, set: { partialReason = String($0.prefix(1000)) }), axis: .vertical)
                    .accessibilityIdentifier("handover.partialReason")
            } header: { Text(T.handoverPartialTitle) } footer: {
                if case let .required(balance) = need {
                    Text(T.handoverPartialFooter(balance: MyCashView.money(balance, currency.trimmingCharacters(in: .whitespaces).uppercased())))
                } else {
                    Text(T.handoverPartialFooterOther)
                }
            }
        }
    }

    private func discardPhotos() {
        photos.forEach { model.discardEvidence($0.evidence) }
        partPhotos.values.forEach { $0.forEach { model.discardEvidence($0.evidence) } }
        photos = []
        partPhotos = [:]
    }

    private func save() {
        let details = model.access.remittanceDetails
        let need = partialNeed
        let required: Bool = { if case .required = need { true } else { false } }()
        do {
            if split && details {
                let ready = withEvidence(parts)
                try model.perform {
                    try $0.recordSplitHandover(ready, currency: currency, note: note, custodianID: holder, handedAt: handedAt,
                                               requirements: model.access.remittanceRequirements,
                                               partialReason: need == .hidden ? nil : partialReason,
                                               partialReasonID: need == .hidden ? nil : partialCategoryID,
                                               partialReasonRequired: required, splitID: splitID,
                                               replaces: resend?.operation.id)
                }
                partPhotos = [:] // now owned by the queued handovers
            } else {
                try model.perform {
                    try $0.recordCashHandover(amountText: amount, currency: currency, reference: nil, note: note,
                                              custodianID: holder, handedAt: handedAt,
                                              method: details ? remittance.method : nil,
                                              depositAccountID: details && model.access.depositAccountsOn ? remittance.accountID : nil,
                                              requirements: model.access.remittanceRequirements,
                                              evidence: details ? photos.map(\.evidence) : [],
                                              partialReason: need == .hidden ? nil : partialReason,
                                              partialReasonID: need == .hidden ? nil : partialCategoryID,
                                              partialReasonRequired: required, clientID: clientID,
                                              replaces: resend?.operation.id)
                }
                photos = [] // now owned by the queued handover
            }
            dismiss()
        } catch {
            self.error = FieldErrors.describe(error)
        }
    }

    /// Recorders may record for another cash holder when the company allows it (operators hold cash without a login).
    @ViewBuilder private var holderPicker: some View {
        if model.access.recordForOthers {
            SearchablePickerField(label: FieldAccountabilityTexts.cashHolder, options: model.custodianOptions(),
                                  selection: Binding(get: { holderID ?? model.myStaffID }, set: { holderID = $0 }),
                                  emptyMessage: FieldAccountabilityTexts.cashTransferCustodiansEmpty, identifier: "cash.holder")
        }
    }

    private var holder: UUID? { holderID.flatMap { model.access.recordForOthers && $0 != model.myStaffID ? $0 : nil } }
}

/// Fuel event (`FUEL_EVENT`): PURCHASE (bought, priced), ISSUE (given to a machine, priced) or
/// USAGE (consumed by a machine, no price), with an optional meter reading.
struct FuelFormView: View {
    let model: FieldModel
    @Environment(\.dismiss) private var dismiss
    @State private var clientID = UUID()
    @State private var type: FuelEventType = .issue
    @State private var litres = ""
    @State private var unitPrice = ""
    @State private var currency = ""
    @State private var machineID: UUID?
    @State private var meterReading = ""
    @State private var supplier = ""
    @State private var note = ""
    @State private var occurredAt = Date()
    @State private var error: String?

    private var issues: [String] {
        FinanceRules.fuelIssues(type: type, litres: litres, unitPrice: unitPrice, meterReading: meterReading,
                                machineID: machineID)
    }

    var body: some View {
        NavigationStack {
            Form {
                Picker("Type", selection: $type) {
                    Text("Purchase").tag(FuelEventType.purchase)
                    Text("Issue").tag(FuelEventType.issue)
                    Text("Usage").tag(FuelEventType.usage)
                }
                .pickerStyle(.segmented)
                Section {
                    TextField("Litres", text: $litres).keyboardType(.decimalPad).font(.title3.monospacedDigit())
                        .accessibilityIdentifier("fuel.litres")
                    if type != .usage {
                        TextField("Price per litre", text: $unitPrice).keyboardType(.decimalPad)
                        TextField("Currency", text: $currency)
                            .textInputAutocapitalization(.characters).autocorrectionDisabled()
                    }
                    if let cost { Text("Cost: \(cost)").accessibilityIdentifier("fuel.cost") }
                    if type == .purchase { TextField("Supplier (optional)", text: $supplier) }
                    DatePicker("When", selection: $occurredAt, in: ...Date())
                } footer: { Text(Self.explain(type)) }
                Section("Machine") {
                    SearchablePickerField(label: "Machine", options: model.machineOptions, selection: $machineID,
                                          noneTitle: type == .purchase ? "No machine (stock)" : nil, identifier: "fuel.machine")
                    TextField("Meter reading (optional)", text: $meterReading).keyboardType(.decimalPad)
                }
                Section { TextField("Note (optional)", text: $note, axis: .vertical) }
                let visible = issues.filter { !$0.hasPrefix("Enter the") }
                if !visible.isEmpty {
                    Section { ForEach(visible, id: \.self) { Text($0).foregroundStyle(Palette.warning) } }
                }
                if let error { Text(error).foregroundStyle(Palette.offline) }
            }
            .navigationTitle("Fuel event")
            .navigationBarTitleDisplayMode(.inline)
            .onAppear { if currency.isEmpty { currency = model.baseCurrency ?? "" } }
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save", action: save).disabled(!issues.isEmpty).accessibilityIdentifier("fuel.save")
                }
            }
        }
    }

    /// Litres × price per litre, exact (shown before saving; the server computes the attributed cost itself).
    private var cost: String? {
        guard type != .usage,
              case let .success(l) = DecimalInput.parse(litres, maxFractionDigits: FinanceRules.litresDecimals),
              case let .success(p) = DecimalInput.parse(unitPrice, maxFractionDigits: FinanceRules.unitPriceDecimals,
                                                        allowZero: true)
        else { return nil }
        let code = currency.trimmingCharacters(in: .whitespaces).uppercased()
        return MyCashView.money(l * p, code.isEmpty ? (model.baseCurrency ?? "") : code)
    }

    static func explain(_ type: FuelEventType) -> String {
        switch type {
        case .purchase: "Fuel bought into stock. Record the money spent as an expense too."
        case .issue: "Fuel given to a machine from stock."
        case .usage: "Fuel a machine consumed (no price)."
        }
    }

    private func save() {
        do {
            try model.perform {
                try $0.recordFuelEvent(type: type, litres: litres, unitPrice: unitPrice, currency: currency,
                                       machineID: machineID, meterReading: meterReading,
                                       supplier: type == .purchase ? supplier : nil, note: note,
                                       occurredAt: occurredAt, clientID: clientID)
            }
            dismiss()
        } catch {
            self.error = FieldErrors.describe(error)
        }
    }
}
#endif
