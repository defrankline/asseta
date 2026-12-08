#if os(iOS)
import AssetaAppShell
import AssetaModel
import AssetaStore
import AssetaSync
import SwiftUI

/// Everything not yet synced: pending, rejected and conflicts (in plain words, with "Edit and send again" and "Remove
/// from this phone"), items held because the subscription is read-only, and what the office resolved lately.
struct SyncStatusView: View {
    let model: FieldModel
    /// The refused record being corrected ("Edit and send again").
    @State private var editing: ResendSource?
    /// The refused record the supervisor asked to remove (confirmation shown).
    @State private var removing: ClientOperation?

    var body: some View {
        List {
            summary
            group(ConflictTexts.rejectedTitle, .failed, footer: ConflictTexts.rejectedFooter)
            group(ConflictTexts.conflictsTitle, .conflict, footer: ConflictTexts.conflictsFooter)
            group("Held: subscription read-only", .quarantined, footer: "Your company's subscription is read-only. These are kept by the server and re-sent automatically after reactivation.")
            group("Waiting to sync", .pending, footer: nil)
            group("Sending", .sent, footer: nil)
            resolvedGroup
            ForEach(model.overview?.heldAccounts ?? [], id: \.subject) { held in
                Section {
                    Text("\(held.count) item(s) not synced yet").font(.subheadline)
                } header: {
                    Text(Self.heldTitle(held.label))
                } footer: {
                    Text("Saved on this phone by another account. They stay encrypted here and are sent only when that account signs in again.")
                }
            }
            if let failed = model.overview?.failedUploads, !failed.isEmpty {
                Section("Evidence files that cannot be uploaded") {
                    ForEach(failed) { file in
                        VStack(alignment: .leading) {
                            Text(file.purpose == "SIGNATURE" ? "Signature" : file.purpose == "EXPENSE_RECEIPT" ? "Receipt photo" : "Meter photo")
                            Text(file.lastError ?? "").font(.caption).foregroundStyle(Palette.offline)
                        }
                    }
                }
            }
            Section {
                Text("Mzalendo Investment syncs when the app is open and when the connection comes back. iOS may also let it sync occasionally in the background, but that is not guaranteed — open the app to be sure.")
                    .font(.footnote).foregroundStyle(.secondary)
                if let device = model.deviceID {
                    LabeledContent("Device ID", value: String(device.prefix(8))).font(.footnote)
                }
            }
        }
        .navigationTitle("Sync status")
        .refreshable { await model.sync(force: true) }
        .alert(ConflictTexts.removeConfirm, isPresented: Binding(get: { removing != nil }, set: { if !$0 { removing = nil } })) {
            Button(ConflictTexts.cancel, role: .cancel) { removing = nil }
            Button(ConflictTexts.removeAction, role: .destructive) {
                if let op = removing { model.removeFromPhone(op) }
                removing = nil
            }
        }
        .fullScreenCover(item: Binding(get: { editing?.form == .hoursSale ? editing : nil }, set: { editing = $0 })) { source in
            NavigationStack {
                SellHoursView(model: model, close: { editing = nil }, resend: source)
            }
        }
        .sheet(item: Binding(get: { editing?.form == .hoursSale ? nil : editing }, set: { editing = $0 })) { source in
            switch source.form {
            case .cashCollection: CashCollectionFormView(model: model, resend: source)
            case .cashHandover: CashHandoverFormView(model: model, resend: source)
            case .invoicePayment: InvoicePaymentFormView(model: model, invoiceID: nil, resend: source)
            case .hoursSale: EmptyView()
            }
        }
        .onChange(of: editing == nil) { _, closed in if closed { model.refresh() } }
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button("Sync now") { Task { await model.sync(force: true) } }.disabled(model.isSyncing)
                    .accessibilityIdentifier("sync.now")
            }
        }
    }

    /// Another account's unsynced work (identical wording on Android); `label` nil when not known.
    static func heldTitle(_ label: String?) -> String { "Waiting for \(label ?? "a previous account") to sign in again" }

    @ViewBuilder private var summary: some View {
        Section {
            if model.isSyncing { ProgressView("Syncing…") }
            let counts = model.overview?.counts ?? [:]
            LabeledContent("Synced", value: "\(counts[.acked] ?? 0)")
            LabeledContent("Not yet synced", value: "\(model.overview?.unsyncedCount ?? 0)")
            LabeledContent("Files waiting to upload", value: "\(model.overview?.pendingUploads ?? 0)")
            if let last = model.overview?.lastSuccessAt {
                LabeledContent("Last successful sync", value: last.formatted(date: .abbreviated, time: .shortened))
            } else {
                LabeledContent("Last successful sync", value: "Never")
            }
            if let next = model.overview?.nextAttemptAt, next > Date() {
                LabeledContent("Next automatic retry", value: next.formatted(date: .omitted, time: .standard))
            }
            if let grant = model.overview?.offlineGrantUntil {
                LabeledContent("Offline use allowed until", value: grant.formatted(date: .abbreviated, time: .shortened))
            }
        }
    }

    @ViewBuilder private func group(_ title: String, _ status: ClientOperationStatus, footer: String?) -> some View {
        let items = model.overview?.items.filter { $0.operation.status == status } ?? []
        if !items.isEmpty {
            Section {
                ForEach(items) { item in
                    VStack(alignment: .leading, spacing: 3) {
                        HStack {
                            Text(item.title).font(.subheadline)
                            Spacer()
                            SyncStateLabel(status: item.operation.status)
                        }
                        Text(item.operation.createdAtDevice.formatted(date: .abbreviated, time: .standard))
                            .font(.caption).foregroundStyle(.secondary)
                        if let problem = item.problem {
                            // Plain words only: the mapped text, or the server's message without its code.
                            Text(problem).font(.caption).foregroundStyle(Palette.offline)
                        }
                        if let waiting = item.waitingFor { Text(waiting).font(.caption).foregroundStyle(.secondary) }
                        if status == .pending, let next = item.operation.nextAttemptAt, next > Date() {
                            Text("Retry after \(next.formatted(date: .omitted, time: .standard))").font(.caption)
                        }
                        if status == .failed || status == .conflict {
                            actions(item, status: status)
                        }
                    }
                }
            } header: { Text("\(title) (\(items.count))") } footer: { footer.map(Text.init) }
        }
    }

    /// Retry (rejected only), "Edit and send again" (where a form exists) and "Remove from this phone".
    @ViewBuilder private func actions(_ item: OutboxItem, status: ClientOperationStatus) -> some View {
        HStack(spacing: 16) {
            if status == .failed {
                Button("Retry") { model.retry(item.operation) }
            }
            if let source = item.resend {
                Button(ConflictTexts.editAndSend) { editing = source }
                    .accessibilityIdentifier("sync.resend")
            }
            Button(ConflictTexts.remove, role: .destructive) { removing = item.operation }
                .accessibilityIdentifier("sync.remove")
        }
        .font(.caption.bold())
        .buttonStyle(.borderless)
        .padding(.top, 2)
    }

    /// Records the office resolved in the last 7 days, or that were sent again from this phone.
    @ViewBuilder private var resolvedGroup: some View {
        let items = model.overview?.resolved ?? []
        if !items.isEmpty {
            Section {
                ForEach(items) { item in
                    VStack(alignment: .leading, spacing: 3) {
                        Text(item.title).font(.subheadline)
                        Text(item.operation.createdAtDevice.formatted(date: .abbreviated, time: .standard))
                            .font(.caption).foregroundStyle(.secondary)
                        if let text = item.resolutionText { Text(text).font(.caption) }
                    }
                }
            } header: { Text("\(ConflictTexts.resolvedTitle) (\(items.count))") } footer: { Text(ConflictTexts.resolvedFooter) }
        }
    }
}
#endif
