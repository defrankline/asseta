import AssetaCapture
import AssetaModel
import AssetaStore
import Foundation

/// CASH_CUSTODY remittance requirements the hand-over form enforces (DEC-031 D2; the server re-checks them).
/// No transaction reference is asked for (`remittance_reference_required` is retired). With `evidence` a bank deposit
/// or mobile-money handover needs a photo of the slip or payment confirmation; cash to the office never does.
public struct RemittanceRequirements: Sendable, Equatable {
    /// A company deposit account must be chosen.
    public var account: Bool
    /// Bank deposits and mobile money need a slip / confirmation photo (the tenant's `remittance_evidence_required`).
    public var evidence: Bool

    public init(account: Bool = false, evidence: Bool = false) {
        self.account = account
        self.evidence = evidence
    }
}

/// Offline checks of the remittance details (same rules, wording and order as Android `RemittanceRules`).
public enum RemittanceRules {
    public static let maxEvidence = 10
    public static let errAccountMismatch = "The account you chose does not match how the money was handed over."
    public static let errAccountCurrency = "The account you chose holds a different currency."
    public static let errAccountGone = "The account you chose is no longer in use. Choose another one."

    /// The account type that matches each method (`CASH_TO_OFFICE` ↔ `CASH_OFFICE`, ...).
    public static func accountType(for method: RemittanceMethod) -> DepositAccountType {
        switch method {
        case .cashToOffice: .cashOffice
        case .bankDeposit: .bank
        case .mobileMoney: .mobileMoney
        }
    }

    /// Picker rows: active accounts of the form's currency (case-insensitive) whose type matches the method, by name.
    public static func accounts(_ all: [DepositAccountDTO], currency: String, method: RemittanceMethod) -> [DepositAccountDTO] {
        all.filter { $0.isActive && $0.type == accountType(for: method) && sameCurrency($0.currency, currency) }
            .sorted { $0.name.lowercased() < $1.name.lowercased() }
    }

    /// Row subtitle: "{institution} · {account_number_masked}", missing parts left out (empty when both are).
    public static func subtitle(_ account: DepositAccountDTO) -> String {
        [account.institution, account.accountNumberMasked]
            .compactMap { $0 }.filter { !$0.trimmingCharacters(in: .whitespaces).isEmpty }.joined(separator: " · ")
    }

    /// A photo of the slip or payment confirmation is needed for bank deposits and mobile money when the tenant asks for
    /// it; cash to the office never needs one.
    public static func evidenceRequired(_ requirements: RemittanceRequirements, method: RemittanceMethod) -> Bool {
        requirements.evidence && method.isNonCash
    }

    /// Why the remittance cannot be saved yet (empty = fine). `account` is the chosen account (nil = none);
    /// `accountID` set with `account` nil means it is no longer on the phone (deactivated).
    public static func check(_ requirements: RemittanceRequirements, method: RemittanceMethod, accountID: UUID?,
                             account: DepositAccountDTO?, currency: String, photoCount: Int) -> [String] {
        typealias T = FieldAccountabilityTexts
        var messages: [String] = []
        if accountID != nil && (account == nil || account?.isActive == false) {
            messages.append(errAccountGone)
        } else if let account, account.type != accountType(for: method) {
            messages.append(errAccountMismatch)
        } else if let account, !sameCurrency(account.currency, currency) {
            messages.append(errAccountCurrency)
        } else if accountID == nil && requirements.account {
            messages.append(T.remitErrAccount)
        }
        if evidenceRequired(requirements, method: method) && photoCount == 0 { messages.append(T.remitErrEvidence) }
        if photoCount > maxEvidence { messages.append("At most \(maxEvidence) photos per handover.") }
        return messages
    }

    static func depositAccount(_ id: UUID, store: LocalStore, tenantID: UUID) throws -> DepositAccountDTO? {
        try store.syncState.entity(type: "deposit_account", id: id, tenantID: tenantID)
            .flatMap { try? AssetaJSON.decoder().decode(DepositAccountDTO.self, from: Data($0.json.utf8)) }
    }

    static func sameCurrency(_ a: String, _ b: String) -> Bool {
        a.caseInsensitiveCompare(b.trimmingCharacters(in: .whitespaces)) == .orderedSame
    }
}

extension FieldDirectory {
    /// Company deposit accounts synced to this phone (active ones), by name.
    public func depositAccounts() throws -> [DepositAccountDTO] {
        try allDepositAccounts().filter(\.isActive)
    }

    /// One synced deposit account (also a deactivated one), or nil when it is not on this phone.
    public func depositAccount(_ id: UUID) throws -> DepositAccountDTO? {
        try RemittanceRules.depositAccount(id, store: store, tenantID: tenantID)
    }

    /// Every synced deposit account, deactivated ones included (a chosen account that was deactivated reads as gone).
    public func allDepositAccounts() throws -> [DepositAccountDTO] {
        try store.syncState.entities(type: "deposit_account", tenantID: tenantID)
            .compactMap { try? AssetaJSON.decoder().decode(DepositAccountDTO.self, from: Data($0.json.utf8)) }
            .sorted { $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending }
    }
}

/// What the hand-over form shows for the remittance details (pure, unit-tested; same as Android `RemittanceForm`).
public enum RemittanceForm {
    typealias T = FieldAccountabilityTexts

    /// Choosing an account sets the method from its type; clearing it keeps the method.
    public static func selectAccount(_ draft: inout RemittanceDraft, accountID: UUID?, accounts: [DepositAccountDTO]) {
        let account = accounts.first { $0.id == accountID }
        draft.accountID = accountID
        if let method = account?.type?.method { draft.method = method }
    }

    /// A new method drops an account of another type.
    public static func selectMethod(_ draft: inout RemittanceDraft, method: RemittanceMethod, accounts: [DepositAccountDTO]) {
        let account = accounts.first { $0.id == draft.accountID }
        draft.method = method
        if let account, account.type != RemittanceRules.accountType(for: method) { draft.accountID = nil }
    }

    public static func issues(_ draft: RemittanceDraft, requirements: RemittanceRequirements, accounts: [DepositAccountDTO],
                              currency: String, photoCount: Int) -> [String] {
        RemittanceRules.check(requirements, method: draft.method, accountID: draft.accountID,
                              account: accounts.first { $0.id == draft.accountID }, currency: currency, photoCount: photoCount)
    }

    public static func accountLabel(_ r: RemittanceRequirements) -> String { r.account ? T.remitAccount : T.remitAccountOptional }

    public static func photosLabel(_ r: RemittanceRequirements, method: RemittanceMethod) -> String {
        RemittanceRules.evidenceRequired(r, method: method) ? T.remitPhotos : T.remitPhotosOptional
    }
}

/// Method and account chosen on the hand-over form.
public struct RemittanceDraft: Sendable, Equatable {
    public var method: RemittanceMethod
    public var accountID: UUID?

    public init(method: RemittanceMethod = .bankDeposit, accountID: UUID? = nil) {
        self.method = method
        self.accountID = accountID
    }
}

/// One part of a split handover on the form: its own method, account, slip photos and amount, and its own client id.
public struct SplitHandoverPart: Sendable, Equatable, Identifiable {
    public var clientID: UUID
    public var amountText: String
    public var method: RemittanceMethod
    public var accountID: UUID?
    public var evidence: [StoredEvidence]

    public var id: UUID { clientID }

    public init(clientID: UUID = UUID(), amountText: String = "", method: RemittanceMethod = .bankDeposit,
                accountID: UUID? = nil, evidence: [StoredEvidence] = []) {
        self.clientID = clientID
        self.amountText = amountText
        self.method = method
        self.accountID = accountID
        self.evidence = evidence
    }
}

/// What the split hand-over form shows (pure, unit-tested; same as Android).
public enum SplitHandover {
    public static let minParts = 2

    /// Two parts to start from, both at the tenant's default method.
    public static func start(method: RemittanceMethod) -> [SplitHandoverPart] {
        [SplitHandoverPart(method: method), SplitHandoverPart(method: method)]
    }

    /// A part's amount, read as the recorder reads it (nil = not a valid amount yet).
    static func amount(_ text: String) -> Decimal? { try? FinanceRules.amount(text) }

    /// The sum of the parts whose amount reads (others count as nothing yet).
    public static func total(_ parts: [SplitHandoverPart]) -> Decimal {
        parts.reduce(Decimal(0)) { $0 + (amount($1.amountText) ?? 0) }
    }

    /// The total as text, for the partial-remittance check (which works on the whole handover).
    public static func totalText(_ parts: [SplitHandoverPart]) -> String {
        let total = total(parts)
        guard total > 0 else { return "" }
        var copy = total
        return NSDecimalString(&copy, Locale(identifier: "en_US_POSIX"))
    }

    /// What stays in hand after the handover (nil when the phone has no estimate).
    public static func remaining(estimate: Decimal?, parts: [SplitHandoverPart]) -> Decimal? {
        estimate.map { $0 - total(parts) }
    }

    /// Why the split cannot be saved yet: "Part 2: Photograph the deposit slip or payment confirmation." (empty = fine).
    public static func issues(_ parts: [SplitHandoverPart], requirements: RemittanceRequirements, accounts: [DepositAccountDTO],
                              currency: String) -> [String] {
        typealias T = FieldAccountabilityTexts
        var messages: [String] = []
        if parts.count < minParts { messages.append(T.splitErrParts) }
        for (index, part) in parts.enumerated() {
            var problems: [String] = []
            if amount(part.amountText) == nil {
                problems.append(T.splitErrAmount)
            }
            problems += RemittanceRules.check(requirements, method: part.method, accountID: part.accountID,
                                              account: accounts.first { $0.id == part.accountID }, currency: currency,
                                              photoCount: part.evidence.count)
            messages += problems.map { T.splitPartIssue(index + 1, $0) }
        }
        return messages
    }
}
