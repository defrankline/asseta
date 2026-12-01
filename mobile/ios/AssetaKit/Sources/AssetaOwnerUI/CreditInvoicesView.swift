#if os(iOS)
import AssetaAppShell
import AssetaModel
import AssetaNetwork
import AssetaOwnerKit
import SwiftUI

private typealias L = CreditInvoiceListParity

/// Credit invoices (Money → Credit invoices, Android `CreditInvoicesScreen`): every invoice with All / Unpaid / Paid
/// chips; each row shows number, customer, amount, balance and status, with "Share invoice PDF" (paid ones too).
struct OwnerCreditInvoicesView: View {
    let model: OwnerModel
    @Environment(\.dismiss) private var dismiss
    @State private var invoices = Loader<Page<CreditInvoiceDTO>>()
    @State private var filter: CreditInvoiceFilter = .all
    @State private var pdf = InvoicePDFSharer()
    @State private var sharingID: UUID?

    var body: some View {
        let all = invoices.value?.items ?? []
        let rows = L.filter(all, filter)
        VStack(spacing: 0) {
            ShellHeader(L.title, action: { dismiss() })
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    ShellSegments(CreditInvoiceFilter.allCases.map { ($0, $0.label) }, selection: $filter)
                    if let message = pdf.error {
                        Text(message).font(.system(size: 13)).foregroundStyle(Shell.badText)
                            .accessibilityIdentifier("invoice.sharePDF.error")
                    }
                    if invoices.value != nil {
                        if rows.isEmpty {
                            Text(all.isEmpty ? L.empty : L.noMatch).font(.system(size: 14)).foregroundStyle(Shell.muted)
                        }
                        ForEach(rows) { row($0) }
                    } else if let error = invoices.error {
                        LoadFailure(message: error) { await reload() }
                    } else {
                        ProgressView().frame(maxWidth: .infinity)
                    }
                }
                .padding(.horizontal, 16).padding(.bottom, 16)
            }
            .refreshable { await reload() }
        }
        .background(Shell.background.ignoresSafeArea())
        .toolbar(.hidden, for: .navigationBar)
        .task(id: model.changeTick) { await reload() }
        .invoicePDFShareSheet(pdf)
    }

    private func row(_ invoice: CreditInvoiceDTO) -> some View {
        let status = L.status(invoice)
        return VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .top) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(L.title(invoice)).font(.system(size: 15, weight: .semibold)).foregroundStyle(Shell.text)
                    Text(L.detail(invoice)).font(.system(size: 13)).foregroundStyle(Shell.muted)
                }
                Spacer(minLength: 8)
                ShellPill(status.label, tone: status.tone.shell)
            }
            Button { Task { await share(invoice) } } label: {
                InvoicePDFShareLabel(busy: pdf.busy && sharingID == invoice.id)
                    .font(.system(size: 14, weight: .semibold)).foregroundStyle(Shell.accent)
            }
            .buttonStyle(.plain)
            .disabled(pdf.busy)
            .accessibilityIdentifier("invoice.sharePDF")
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading)
        .background(Shell.card, in: RoundedRectangle(cornerRadius: 18))
    }

    private func reload() async {
        await invoices.load(model, .creditInvoices, OwnerAPI.creditInvoices())
    }

    /// "Share invoice PDF": online only; downloads the invoice and opens the share sheet.
    private func share(_ invoice: CreditInvoiceDTO) async {
        sharingID = invoice.id
        let repository = model.repository
        await pdf.share(invoiceNumber: invoice.invoiceNumber, isOnline: model.isOnline && repository != nil, download: {
            guard let repository else { throw URLError(.notConnectedToInternet) }
            return try await repository.send(CreditInvoicePDF.request(invoice.id)).data
        }, report: { model.handle($0) })
    }
}
#endif
