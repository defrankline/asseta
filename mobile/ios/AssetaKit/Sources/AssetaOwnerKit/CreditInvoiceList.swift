import AssetaModel
import Foundation

/// The chips of the Owner "Credit invoices" list (Money → Credit invoices), as Android.
public enum CreditInvoiceFilter: String, CaseIterable, Sendable, Hashable {
    case all, unpaid, paid

    public var label: String {
        switch self {
        case .all: "All"
        case .unpaid: "Unpaid"
        case .paid: "Paid"
        }
    }
}

/// Owner "Credit invoices" (`GET /credit-invoices`, one page of up to 200 filtered on the phone): every invoice, paid ones too, each with "Share invoice PDF".
public enum CreditInvoiceListParity {
    public static let title = "Credit invoices"
    public static let entry = "Credit invoices"
    public static let empty = "No credit invoices yet."
    public static let noMatch = "No invoices match this filter."

    /// The invoices under `filter` (cancelled ones only under All), newest issued first.
    public static func filter(_ all: [CreditInvoiceDTO], _ filter: CreditInvoiceFilter) -> [CreditInvoiceDTO] {
        let kept: [CreditInvoiceDTO]
        switch filter {
        case .all: kept = all
        case .unpaid: kept = all.filter { $0.status == "UNPAID" || $0.status == "PART_PAID" }
        case .paid: kept = all.filter { $0.status == "PAID" }
        }
        return kept.sorted { ($0.issuedAt ?? .distantPast, $0.invoiceNumber) > ($1.issuedAt ?? .distantPast, $1.invoiceNumber) }
    }

    /// "CI-2026-00042 · Msasani Bay".
    public static func title(_ i: CreditInvoiceDTO) -> String { OwnerMoneyParity.invoiceTitle(i) }

    /// "Amount TZS 3,800,000 · balance TZS 2,000,000".
    public static func detail(_ i: CreditInvoiceDTO) -> String {
        "Amount \(OwnerFigures.money(i.amount.value, currency: i.currency)) · balance \(OwnerFigures.money(i.balance.value, currency: i.currency))"
    }

    /// The status pill (Unpaid / Part paid / Paid / Overdue / Cancelled).
    public static func status(_ i: CreditInvoiceDTO) -> (label: String, tone: OwnerPillTone) { OwnerMoneyParity.pill(i) }
}
