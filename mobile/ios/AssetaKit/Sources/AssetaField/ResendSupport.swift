#if os(iOS)
import AssetaAppShell
import AssetaCapture
import AssetaModel
import AssetaStore
import AssetaSync
import SwiftUI

/// "Edit and send again" / "Remove from this phone" for records the server did not accept.
extension FieldModel {
    /// Hides a refused record on this phone; the office still sees it and decides.
    func removeFromPhone(_ operation: ClientOperation) {
        try? services?.recorder.removeFromPhone(operation.id)
        refresh()
    }

    /// Fresh copies of a refused record's photos for the corrected record (the old record keeps its own files, so removing
    /// a photo on the form never touches them). Photos no longer on this phone are left out.
    func copiedEvidence(_ attachments: [LocalAttachment]) -> [(evidence: StoredEvidence, data: Data)] {
        attachments.compactMap { attachment in
            guard let data = localEvidence(attachment) else { return nil }
            let ext = (attachment.fileName as NSString).pathExtension
            guard let copy = try? storeEvidence(data, fileExtension: ext.isEmpty ? "jpg" : ext, contentType: attachment.contentType)
            else { return nil }
            return (copy, data)
        }
    }

    /// The photos of a refused record, copied for its corrected record.
    func copiedEvidence(of operation: ClientOperation) -> [(evidence: StoredEvidence, data: Data)] {
        copiedEvidence(evidenceFiles(of: operation))
    }
}

/// The problem shown at the top of a form opened by "Edit and send again".
struct ResendProblemCard: View {
    let text: String?

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(ConflictTexts.problemTitle).font(.system(size: 14, weight: .semibold)).foregroundStyle(Shell.badText)
            if let text { Text(text).font(.system(size: 14)).foregroundStyle(Shell.text) }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(14)
        .background(Shell.card, in: RoundedRectangle(cornerRadius: 18))
        .accessibilityIdentifier("resend.problem")
    }
}

/// The same problem as a Form section (cash and invoice forms).
struct ResendProblemSection: View {
    let text: String?

    var body: some View {
        Section {
            if let text { Text(text).accessibilityIdentifier("resend.problem") }
        } header: { Text(ConflictTexts.problemTitle) }
    }
}
#endif
