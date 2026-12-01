import AssetaModel
import AssetaNetwork
@testable import AssetaOwnerKit
import Foundation
import Testing

/// Owner Money → Credit invoices (All / Unpaid / Paid, share each invoice's PDF). Same as Android.
struct CreditInvoiceListTests {
    typealias P = OwnerBusinessParityTests

    @Test func listUsesListCreditInvoices() {
        let request = OwnerAPI.creditInvoices()
        #expect(request.path == "/api/v1/tenant/credit-invoices")
        #expect(request.queryItems.contains(URLQueryItem(name: "page_size", value: "200")))
    }

    @Test func chipsFilterUnpaidAndPaid() throws {
        let unpaid = try P.inv(P.invoiceJSON(id: UUID(), number: "CI-1", paid: "0", balance: "3800000", status: "UNPAID"))
        let part = try P.inv(P.invoiceJSON(id: UUID(), number: "CI-2"))
        let paid = try P.inv(P.invoiceJSON(id: UUID(), number: "CI-3", paid: "3800000", balance: "0", status: "PAID"))
        let cancelled = try P.inv(P.invoiceJSON(id: UUID(), number: "CI-4", status: "CANCELLED"))
        let all = [unpaid, part, paid, cancelled]
        #expect(CreditInvoiceFilter.allCases.map(\.label) == ["All", "Unpaid", "Paid"])
        #expect(Set(CreditInvoiceListParity.filter(all, .all).map(\.invoiceNumber)) == ["CI-1", "CI-2", "CI-3", "CI-4"])
        #expect(Set(CreditInvoiceListParity.filter(all, .unpaid).map(\.invoiceNumber)) == ["CI-1", "CI-2"])
        #expect(CreditInvoiceListParity.filter(all, .paid).map(\.invoiceNumber) == ["CI-3"])
    }

    @Test func rowShowsNumberCustomerAmountBalanceAndStatus() throws {
        let invoice = try P.inv()
        #expect(CreditInvoiceListParity.title(invoice) == "INV-0042 · Msasani Bay")
        #expect(CreditInvoiceListParity.detail(invoice) == "Amount TZS 3,800,000 · balance TZS 2,000,000")
        #expect(CreditInvoiceListParity.status(invoice).label == "Part paid")
        #expect(CreditInvoiceListParity.title == "Credit invoices")
    }
}
