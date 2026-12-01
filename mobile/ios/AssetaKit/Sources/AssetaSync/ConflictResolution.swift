import AssetaCapture
import AssetaModel
import AssetaStore
import Foundation

/// Words of the sync status screen for records the server did not accept, what the supervisor can do with them, and
/// how the office resolved them (identical wording on Android).
public enum ConflictTexts {
    public static let conflictsTitle = "Needs attention: conflicts"
    public static let rejectedTitle = "Needs attention: rejected"
    public static let resolvedTitle = "Resolved"
    public static let conflictsFooter =
        "The server could not accept these as they are. Nothing was lost: fix and send again, or remove it from this phone. The office can also resolve it."
    public static let rejectedFooter =
        "The server did not accept these. Nothing was lost: fix and send again, or remove it from this phone. The office can also resolve it."
    public static let resolvedFooter = "Resolved in the last 7 days."

    public static let editAndSend = "Edit and send again"
    public static let remove = "Remove from this phone"
    public static let removeConfirm = "Remove this record from this phone? The office still sees it and decides."
    public static let removeAction = "Remove"
    public static let cancel = "Cancel"
    /// Title of the problem card at the top of a form opened by "Edit and send again".
    public static let problemTitle = "Fix and send again"

    /// The old record once its corrected copy is queued (also before the server confirms the resend).
    public static let sentAgainFromPhone = "Sent again from the phone"
    /// An unknown refusal without a message.
    public static let problemFallback = "The server could not accept this record."
    /// Suffix of a walk-in customer in the customer pickers.
    public static let walkInSuffix = " · walk-in"

    /// "Resolved by the office (Neema): Duplicate of MR-2026-00009".
    public static func dismissed(by name: String?, reason: String) -> String {
        let who = name.flatMap { $0.trimmingCharacters(in: .whitespaces).isEmpty ? nil : $0 }
        return withReason(who.map { "Resolved by the office (\($0))" } ?? "Resolved by the office", reason)
    }

    /// "Recorded again by the office: Entered from the slip".
    public static func recaptured(reason: String) -> String { withReason("Recorded again by the office", reason) }

    private static func withReason(_ head: String, _ reason: String) -> String {
        let r = reason.trimmingCharacters(in: .whitespacesAndNewlines)
        return r.isEmpty ? head : "\(head): \(r)"
    }

    /// What the Resolved group shows for a closed record; nil when it is not resolved or sent again.
    public static func resolution(_ op: ClientOperation) -> String? {
        if let r = op.resolution {
            if r.byResend { return sentAgainFromPhone }
            return r.outcome == .dismissed ? dismissed(by: r.resolvedByName, reason: r.reason) : recaptured(reason: r.reason)
        }
        return op.localMark == .sentAgain ? sentAgainFromPhone : nil
    }

    /// Plain words for why the server did not accept a record: the mapped text for the code, else the server's message
    /// without any "CODE: " prefix, else ``problemFallback``. Never a raw code.
    public static func problem(code: String?, message: String?) -> String? {
        if let text = FieldAccountabilityTexts.conflictText(code) { return text }
        let plain = message.map(stripCode)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        return plain.isEmpty ? problemFallback : plain
    }

    public static func problem(_ op: ClientOperation) -> String? { problem(code: op.errorCode, message: op.lastError) }

    /// "DUPLICATE_PAYMENT_REFERENCE: A payment …" → "A payment …" (an upper-case code with underscores before a colon).
    public static func stripCode(_ message: String) -> String {
        guard let colon = message.firstIndex(of: ":") else { return message }
        let head = message[..<colon]
        guard !head.isEmpty, head.allSatisfy({ $0.isUppercase || $0.isNumber || $0 == "_" }), head.contains(where: \.isLetter) else {
            return message
        }
        return String(message[message.index(after: colon)...]).trimmingCharacters(in: .whitespaces)
    }
}

/// The form "Edit and send again" opens for a record the server did not accept.
public enum ResendForm: String, Sendable, Equatable {
    case hoursSale, cashCollection, cashHandover, invoicePayment

    /// The form for `op`, or nil when it cannot be corrected on this phone (only "Remove from this phone"). A part of a
    /// split handover reopens as a single handover.
    public static func of(_ op: ClientOperation) -> ResendForm? {
        guard op.status == .conflict || op.status == .failed, !op.isClosed else { return nil }
        switch OperationType(rawValue: op.opType) {
        case .hoursPurchase: return .hoursSale
        case .cashCollection: return .cashCollection
        case .creditInvoicePayment: return .invoicePayment
        case .cashHandover: return .cashHandover
        default: return nil
        }
    }
}

/// A refused record being corrected: the form starts from its payload and the new record names it in `replaces`.
public struct ResendSource: Sendable, Equatable, Identifiable {
    public let operation: ClientOperation
    public let form: ResendForm
    /// Shown at the top of the form.
    public let problem: String?
    public var id: UUID { operation.id }

    public init?(_ operation: ClientOperation) {
        guard let form = ResendForm.of(operation) else { return nil }
        self.operation = operation
        self.form = form
        problem = ConflictTexts.problem(operation)
    }

    var payload: JSONValue? { try? JSONValue.parse(operation.payloadJSON) }
}

/// A refused cash collection as the form takes it again.
public struct CollectionPrefill: Sendable, Equatable {
    public var customerID: UUID?
    public var amount = ""
    public var currency = ""
    public var reference = ""
    public var note = ""
    public var receivedAt: Date?
    public var holderID: UUID?
    public var purchaseID: UUID?
}

/// A refused (single) cash handover as the form takes it again.
public struct HandoverPrefill: Sendable, Equatable {
    public var amount = ""
    public var currency = ""
    public var note = ""
    public var handedAt: Date?
    public var holderID: UUID?
    public var method: RemittanceMethod?
    public var accountID: UUID?
    public var partialReason = ""
    public var partialReasonID: UUID?
}

/// A refused credit-invoice payment as the form takes it again.
public struct InvoicePaymentPrefill: Sendable, Equatable {
    public var invoiceID: UUID?
    public var amount = ""
    public var method = "CASH"
    public var reference = ""
    public var receivedAt: Date?
}

/// Rebuilds the forms from a stored payload.
public enum ResendPrefill {
    static func text(_ value: JSONValue?) -> String? {
        guard let value, !value.isNull else { return nil }
        return value.stringValue ?? value.decimalValue.map { AccountabilityRules.plain($0) }
    }

    static func uuid(_ value: JSONValue?) -> UUID? { value?.stringValue.flatMap(UUID.init(uuidString:)) }
    static func date(_ value: JSONValue?) -> Date? { value?.stringValue.flatMap(AssetaJSON.parseInstant) }

    /// The hours sale as typed: customer or walk-in, machine, hours, note and the payment lines (credit kept as typed).
    public static func hoursSale(_ payload: JSONValue?) -> HoursSaleDraft {
        var d = HoursSaleDraft()
        guard let payload else { return HoursSaleDraft.newSale() }
        if let walkIn = payload["walk_in"], !walkIn.isNull {
            d.walkIn = true
            d.walkInName = text(walkIn["name"]) ?? ""
            d.walkInPhone = text(walkIn["phone"]) ?? ""
        } else {
            d.customerID = uuid(payload["customer_id"])
        }
        d.machineID = uuid(payload["machine_id"])
        d.hoursText = text(payload["hours"]) ?? ""
        d.note = text(payload["note"]) ?? ""
        d.payments = parts(payload).map { part in
            PaymentLine(method: text(part["method"]) ?? "CASH", amountText: text(part["amount"]) ?? "",
                        reference: text(part["reference"]) ?? "")
        }
        return d
    }

    static func parts(_ payload: JSONValue) -> [JSONValue] {
        if case let .array(list)? = payload["payments"] { return list }
        if let one = payload["payment"], !one.isNull { return [one] }
        return []
    }

    /// Who holds the cash of the sale when it was recorded for another holder (the first cash part's holder).
    public static func cashHolder(_ payload: JSONValue?) -> UUID? {
        guard let payload else { return nil }
        return parts(payload).first { text($0["method"]) == "CASH" }.flatMap { uuid($0["staff_member_id"]) }
    }

    /// The photos of each payment line (by line, as ``hoursSale(_:)`` builds them): a split part names its photos by
    /// upload (or local) id; a single payment carries them all.
    public static func hoursSaleEvidence(_ payload: JSONValue?, attachments: [LocalAttachment]) -> [[LocalAttachment]] {
        guard let payload else { return [] }
        let lines = parts(payload)
        guard lines.count > 1 else { return lines.isEmpty ? [] : [attachments] }
        return lines.map { part in
            guard case let .array(ids)? = part["evidence_upload_ids"] else { return [] }
            let wanted = Set(ids.compactMap { $0.stringValue?.lowercased() })
            return attachments.filter { wanted.contains($0.id.lowercased) || ($0.sessionID.map { wanted.contains($0.lowercased) } ?? false) }
        }
    }

    public static func collection(_ payload: JSONValue?) -> CollectionPrefill {
        var p = CollectionPrefill()
        guard let payload else { return p }
        p.customerID = uuid(payload["customer_id"])
        p.amount = text(payload["amount"]) ?? ""
        p.currency = text(payload["currency"]) ?? ""
        p.reference = text(payload["reference"]) ?? ""
        p.note = text(payload["note"]) ?? ""
        p.receivedAt = date(payload["received_at"])
        p.holderID = uuid(payload["staff_member_id"])
        p.purchaseID = uuid(payload["purchase_id"])
        return p
    }

    public static func handover(_ payload: JSONValue?) -> HandoverPrefill {
        var p = HandoverPrefill()
        guard let payload else { return p }
        p.amount = text(payload["amount"]) ?? ""
        p.currency = text(payload["currency"]) ?? ""
        p.note = text(payload["note"]) ?? ""
        p.handedAt = date(payload["handed_at"])
        p.holderID = uuid(payload["staff_member_id"])
        p.method = text(payload["method"]).flatMap(RemittanceMethod.init(rawValue:))
        p.accountID = uuid(payload["deposit_account_id"])
        p.partialReason = text(payload["partial_reason"]) ?? ""
        p.partialReasonID = uuid(payload["partial_reason_id"])
        return p
    }

    public static func invoicePayment(_ payload: JSONValue?) -> InvoicePaymentPrefill {
        var p = InvoicePaymentPrefill()
        guard let payload else { return p }
        p.invoiceID = uuid(payload["invoice_id"])
        p.amount = text(payload["amount"]) ?? ""
        p.method = text(payload["method"]) ?? "CASH"
        p.reference = text(payload["reference"]) ?? ""
        p.receivedAt = date(payload["received_at"])
        return p
    }

    /// An evidence file kept on this phone, to attach again to the corrected record.
    public static func evidence(_ attachment: LocalAttachment) -> StoredEvidence {
        StoredEvidence(fileName: attachment.fileName, sha256: attachment.sha256, sizeBytes: attachment.sizeBytes,
                       contentType: attachment.contentType)
    }
}

extension ResendSource {
    public var hoursSale: HoursSaleDraft { ResendPrefill.hoursSale(payload) }
    public var collection: CollectionPrefill { ResendPrefill.collection(payload) }
    public var handover: HandoverPrefill { ResendPrefill.handover(payload) }
    public var invoicePayment: InvoicePaymentPrefill { ResendPrefill.invoicePayment(payload) }
}

extension AccountabilityRules {
    /// The chosen existing customer is a walk-in (kind `WALK_IN`; a missing kind is a registered customer).
    public static func isWalkInCustomer(_ customers: [CustomerDTO], id: UUID?) -> Bool {
        guard let id else { return false }
        return customers.first { $0.id == id }?.isWalkIn ?? false
    }

    /// A walk-in never buys on credit: credit lines become cash.
    public static func withoutCredit(_ lines: [PaymentLine]) -> [PaymentLine] {
        lines.map { var l = $0; if l.method == "CREDIT" { l.method = "CASH" }; return l }
    }
}
