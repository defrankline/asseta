import AssetaAppShell
import AssetaNetwork
import Foundation
import Testing

@MainActor
struct InvoicePDFSharerTests {
    let dir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString, isDirectory: true)

    @Test func offlineShowsTheMessageAndDownloadsNothing() async {
        let sharer = InvoicePDFSharer(directory: dir)
        var called = false
        await sharer.share(invoiceNumber: "CI-1", isOnline: false) { called = true; return Data() }
        #expect(!called)
        #expect(sharer.error == "Connect to the internet to share the invoice.")
        #expect(sharer.file == nil)
    }

    @Test func failureShowsTheMessageAndReportsTheError() async {
        let sharer = InvoicePDFSharer(directory: dir)
        var reported: (any Error)?
        await sharer.share(invoiceNumber: "CI-1", isOnline: true, download: { throw URLError(.timedOut) },
                           report: { reported = $0 })
        #expect(sharer.error == "The invoice could not be downloaded. Try again.")
        #expect(reported != nil)
        #expect(sharer.file == nil)
        #expect(!sharer.busy)
    }

    @Test func successWritesTheInvoiceAndOffersIt() async throws {
        defer { try? FileManager.default.removeItem(at: dir) }
        let sharer = InvoicePDFSharer(directory: dir)
        let pdf = Data("%PDF-1.7".utf8)
        await sharer.share(invoiceNumber: "CI-2026-00042", isOnline: true) { pdf }
        let file = try #require(sharer.file)
        #expect(file.url.lastPathComponent == "CI-2026-00042.pdf")
        #expect(try Data(contentsOf: file.url) == pdf)
        #expect(sharer.error == nil)
        #expect(!sharer.busy)
    }
}
