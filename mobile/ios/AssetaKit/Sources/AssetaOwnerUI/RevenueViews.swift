#if os(iOS)
import AssetaAppShell
import AssetaModel
import AssetaOwnerKit
import SwiftUI

/// Revenue (read only; Reports → "Revenue"): sold, earned, collected and still owed for a period, one card per currency,
/// then the same by customer or by machine (same as Android `RevenueScreen`).
struct OwnerRevenueView: View {
    private enum Choice: Hashable { case thisMonth, lastMonth, custom }
    private typealias T = RevenueTexts

    let model: OwnerModel
    let back: () -> Void
    @State private var choice: Choice = .thisMonth
    @State private var from = Calendar.current.dateInterval(of: .month, for: Date())?.start ?? Date()
    @State private var to = Date()
    @State private var segment: RevenueSegment = .customers
    @State private var revenue = Loader<RevenueDTO>()

    private var period: RevenuePeriod {
        switch choice {
        case .thisMonth: .thisMonth
        case .lastMonth: .lastMonth
        case .custom: .custom(from: from, to: to)
        }
    }

    var body: some View {
        let range = period.range()
        VStack(spacing: 0) {
            ShellHeader(T.title, subtitle: T.period(range.from, range.to), action: back) { EmptyView() }
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    ShellSegments([(Choice.thisMonth, T.thisMonth), (.lastMonth, T.lastMonth), (.custom, T.custom)],
                                  selection: $choice).padding(.top, 4)
                    if choice == .custom {
                        HStack {
                            DatePicker(T.from, selection: $from, in: ...Date(), displayedComponents: .date)
                            DatePicker(T.to, selection: $to, in: ...Date(), displayedComponents: .date)
                        }
                        .font(.system(size: 14)).padding(.top, 10)
                    }
                    content
                }
                .padding(.horizontal, 16).padding(.bottom, 16)
            }
            .refreshable { await reload() }
        }
        .background(Shell.background.ignoresSafeArea())
        .toolbar(.hidden, for: .navigationBar)
        .task(id: "\(model.changeTick)-\(range.from)-\(range.to)") { await reload() }
    }

    @ViewBuilder private var content: some View {
        if let value = revenue.value {
            let cards = RevenuePresentation.cards(value)
            if cards.isEmpty {
                note(T.empty).padding(.top, 18)
            } else {
                if cards.count > 1 { note(T.perCurrency).padding(.top, 12) }
                ForEach(cards, id: \.currency) { card in
                    SectionLabel(card.currency).padding(.top, 18).padding(.bottom, 4)
                    ForEach(card.blocks, id: \.title) { block(card.currency, $0) }
                }
            }
            SectionLabel(segment.label.uppercased()).padding(.top, 22).padding(.bottom, 8)
            ShellSegments(RevenueSegment.allCases.map { ($0, $0.label) }, selection: $segment, compact: true)
            let rows = RevenuePresentation.rows(value, segment)
            if rows.isEmpty {
                note(T.noRows).padding(.top, 10)
            } else {
                ForEach(Array(rows.enumerated()), id: \.offset) { _, row in
                    VStack(alignment: .leading, spacing: 0) {
                        Text(row.title).font(.system(size: 15, weight: .semibold)).foregroundStyle(Shell.text)
                            .padding(.horizontal, 16).padding(.top, 12)
                        ForEach(Array(row.lines.enumerated()), id: \.offset) { index, line in
                            ValueRow(line.label, line.value, bold: line.bold, last: index == row.lines.count - 1)
                        }
                    }
                    .background(Shell.card, in: RoundedRectangle(cornerRadius: 18)).padding(.top, 10)
                }
            }
        } else if let error = revenue.error {
            note(error).padding(.top, 18)
        } else {
            ProgressView().frame(maxWidth: .infinity).padding(.top, 30)
        }
    }

    private func block(_ currency: String, _ b: RevenueBlock) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            Text(b.title).font(.system(size: 12, weight: .semibold)).tracking(0.5).foregroundStyle(Shell.muted)
                .padding(.horizontal, 16).padding(.top, 12)
            if let headline = b.headline {
                Text(headline).font(.system(size: 16, weight: .bold)).foregroundStyle(Shell.text)
                    .padding(.horizontal, 16).padding(.top, 4)
            }
            ForEach(Array(b.lines.enumerated()), id: \.offset) { index, line in
                ValueRow(line.label, line.value, bold: line.bold, last: index == b.lines.count - 1)
            }
        }
        .background(Shell.card, in: RoundedRectangle(cornerRadius: 18)).padding(.top, 10)
        .accessibilityIdentifier("revenue.\(currency).\(b.title)")
    }

    private func note(_ text: String) -> some View {
        Text(text).font(.system(size: 14)).foregroundStyle(Shell.muted).frame(maxWidth: .infinity, alignment: .leading)
    }

    private func reload() async {
        guard model.features.revenue else { return }
        let range = period.range()
        await revenue.load(model, .revenue(from: range.from, to: range.to), OwnerAPI.revenue(from: range.from, to: range.to))
    }
}
#endif
