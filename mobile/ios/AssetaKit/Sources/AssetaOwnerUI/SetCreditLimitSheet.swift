#if os(iOS)
import AssetaAppShell
import AssetaModel
import AssetaOwnerKit
import SwiftUI

/// Set credit limit (owner only; Android `SetCreditLimitDialog`): from a credit sale refused for a missing or too low
/// limit. Shows what the customer owes on credit now and what this sale adds, pre-fills the smallest limit that lets
/// it through, then sets the limit (at once, no second approver) and approves the sale.
struct SetCreditLimitSheet: View {
    let sale: CreditSale
    let loadExposure: (UUID) async throws -> CreditExposureDTO
    let onSet: (Decimal) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var exposure: CreditExposureDTO?
    @State private var loadError: String?
    @State private var amount = ""

    var body: some View {
        let order = sale.purchase
        let owes = exposure?.exposure.value
        let needed = owes.map { CreditSales.neededLimit(order, exposure: $0) }
        let value = DecimalString(string: amount.replacingOccurrences(of: ",", with: "").trimmingCharacters(in: .whitespaces))?.value
        let valid = value.map { $0 > 0 && (needed == nil || $0 >= needed!) } ?? false
        NavigationStack {
            Form {
                Section {
                    if let loadError {
                        Text(loadError).font(.system(size: 15)).foregroundStyle(Shell.badText)
                    } else if let owes {
                        Text(ApprovalsTexts.setLimitMessage(
                            order.customerName ?? order.purchaseNumber,
                            owes: money(owes, order.currency),
                            sale: money(CreditSales.approvalValue(order), order.currency),
                            current: exposure?.limitAmount.map { money($0.value, order.currency) }))
                            .font(.system(size: 15))
                    } else {
                        Text(ApprovalsTexts.limitLoading).font(.system(size: 15)).foregroundStyle(Shell.muted)
                    }
                }
                Section {
                    TextField("\(ApprovalsTexts.setLimitLabel) (\(order.currency ?? ""))", text: $amount)
                        .keyboardType(.decimalPad)
                        .accessibilityIdentifier("approvals.credit.limitAmount")
                } footer: {
                    if let needed, let value, value < needed {
                        Text(ApprovalsTexts.limitTooLow(money(needed, order.currency))).foregroundStyle(Shell.badText)
                    }
                }
            }
            .navigationTitle(ApprovalsTexts.setLimitTitle)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(ApprovalsTexts.cancel) { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(ApprovalsTexts.setLimitConfirm) {
                        guard let value else { return }
                        dismiss()
                        onSet(value)
                    }
                    .disabled(!valid || owes == nil)
                    .accessibilityIdentifier("approvals.credit.limitConfirm")
                }
            }
            .task(id: order.id) {
                do {
                    let e = try await loadExposure(order.customerID)
                    exposure = e
                    if amount.isEmpty { amount = "\(CreditSales.neededLimit(order, exposure: e.exposure.value))" }
                } catch {
                    loadError = DecisionErrorText.message(for: error)
                }
            }
        }
        .presentationDetents([.medium, .large])
    }

    private func money(_ value: Decimal, _ currency: String?) -> String {
        OwnerFigures.money(value, currency: currency ?? "").trimmingCharacters(in: .whitespaces)
    }
}
#endif
