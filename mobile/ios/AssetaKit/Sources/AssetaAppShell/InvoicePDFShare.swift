import AssetaNetwork
import Foundation
import Observation

/// A file handed to the share sheet.
public struct SharedFile: Identifiable, Equatable, Sendable {
    public let url: URL
    public var id: URL { url }
    public init(url: URL) { self.url = url }
}

/// "Share invoice PDF" (both apps): online only; downloads the invoice, saves it as `<invoice_number>.pdf` in the
/// temporary folder and presents the share sheet. Offline or a failure shows the message instead.
@MainActor
@Observable
public final class InvoicePDFSharer {
    public private(set) var busy = false
    public private(set) var error: String?
    /// The file to share; the share sheet is presented while set.
    public var file: SharedFile?

    private let directory: URL

    public init(directory: URL = CreditInvoicePDF.directory) {
        self.directory = directory
    }

    /// Downloads and writes the invoice, then sets `file`. `report` sees any failure (e.g. the session ending).
    public func share(invoiceNumber: String?, isOnline: Bool,
                      download: @MainActor () async throws -> Data,
                      report: (@MainActor (any Error) -> Void)? = nil) async {
        guard !busy else { return }
        error = nil
        guard isOnline else { error = CreditInvoicePDF.offline; return }
        busy = true
        defer { busy = false }
        do {
            let data = try await download()
            file = SharedFile(url: try CreditInvoicePDF.write(data, invoiceNumber: invoiceNumber, in: directory))
        } catch {
            self.error = CreditInvoicePDF.failed
            report?(error)
        }
    }
}

#if os(iOS)
import SwiftUI
import UIKit

import LinkPresentation

/// The file handed to the share sheet, titled "Share invoice" in the sheet's header.
final class TitledFileItem: NSObject, UIActivityItemSource {
    let url: URL
    let title: String

    init(url: URL, title: String) {
        self.url = url
        self.title = title
    }

    func activityViewControllerPlaceholderItem(_ controller: UIActivityViewController) -> Any { url }

    func activityViewController(_ controller: UIActivityViewController,
                                itemForActivityType activityType: UIActivity.ActivityType?) -> Any? { url }

    func activityViewController(_ controller: UIActivityViewController,
                                subjectForActivityType activityType: UIActivity.ActivityType?) -> String { url.lastPathComponent }

    func activityViewControllerLinkMetadata(_ controller: UIActivityViewController) -> LPLinkMetadata? {
        let metadata = LPLinkMetadata()
        metadata.title = title
        metadata.originalURL = url
        metadata.url = url
        return metadata
    }
}

/// The iOS share sheet (print, WhatsApp, email, Files) for a downloaded file, titled "Share invoice".
public struct ActivityShareSheet: UIViewControllerRepresentable {
    let url: URL
    let title: String

    public init(url: URL, title: String = CreditInvoicePDF.shareTitle) {
        self.url = url
        self.title = title
    }

    public func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: [TitledFileItem(url: url, title: title)], applicationActivities: nil)
    }

    public func updateUIViewController(_ controller: UIActivityViewController, context: Context) {}
}

extension View {
    /// Presents the share sheet while `sharer.file` is set.
    public func invoicePDFShareSheet(_ sharer: InvoicePDFSharer) -> some View {
        sheet(item: Binding(get: { sharer.file }, set: { sharer.file = $0 })) { file in
            ActivityShareSheet(url: file.url).presentationDetents([.medium, .large]).ignoresSafeArea()
        }
    }
}

/// The "Share invoice PDF" label: a spinner with "Preparing the invoice…" while downloading.
public struct InvoicePDFShareLabel: View {
    let busy: Bool
    public init(busy: Bool) { self.busy = busy }

    public var body: some View {
        if busy {
            HStack(spacing: 8) { ProgressView(); Text(CreditInvoicePDF.downloading) }
        } else {
            Label(CreditInvoicePDF.shareAction, systemImage: "square.and.arrow.up")
        }
    }
}

/// "Share invoice PDF" as an outlined full-width button (Owner shell style).
public struct InvoicePDFOutlineButton: View {
    let busy: Bool
    let action: () -> Void

    public init(busy: Bool, action: @escaping () -> Void) {
        self.busy = busy
        self.action = action
    }

    public var body: some View {
        Button(action: action) {
            InvoicePDFShareLabel(busy: busy).font(.system(size: 14, weight: .semibold)).foregroundStyle(Shell.text)
                .frame(maxWidth: .infinity, minHeight: 48)
                .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(Shell.outline, lineWidth: 1))
        }
        .buttonStyle(.plain)
        .disabled(busy)
        .accessibilityIdentifier("invoice.sharePDF")
    }
}
#endif
