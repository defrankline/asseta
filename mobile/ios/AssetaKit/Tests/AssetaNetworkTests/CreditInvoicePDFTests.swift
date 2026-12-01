@testable import AssetaNetwork
import AssetaTestSupport
import Foundation
import Testing

struct CreditInvoicePDFTests {
    let invoiceID = UUID(uuidString: "ABCDEF01-2345-4678-89AB-CDEF01234567")!

    @Test func requestIsTheInvoicePDFPath() {
        let request = CreditInvoicePDF.request(invoiceID)
        #expect(request.path == "/api/v1/tenant/credit-invoices/abcdef01-2345-4678-89ab-cdef01234567.pdf")
        #expect(request.method == .get)
    }

    @Test func downloadsTheBytesWithTheSignedInClient() async throws {
        let pdf = Data("%PDF-1.7 invoice".utf8)
        let transport = MockTransport { _ in (200, pdf) }
        let client = APIClient(baseURL: URL(string: "https://api.example.test")!, transport: transport,
                               tokens: StaticTokenProvider(token: "t"), tenantID: UUID())
        let raw = try await client.send(CreditInvoicePDF.request(invoiceID))
        #expect(raw.data == pdf)
        let sent = try #require(transport.requests.first)
        #expect(sent.value(forHTTPHeaderField: "Authorization") == "Bearer t")
        #expect(sent.url?.path == "/api/v1/tenant/credit-invoices/abcdef01-2345-4678-89ab-cdef01234567.pdf")
    }

    @Test func fileNameIsTheInvoiceNumber() {
        #expect(CreditInvoicePDF.fileName("CI-2026-00042") == "CI-2026-00042.pdf")
        #expect(CreditInvoicePDF.fileName(" CI/2026:7 ") == "CI-2026-7.pdf")
        #expect(CreditInvoicePDF.fileName("  ") == "invoice.pdf")
        #expect(CreditInvoicePDF.fileName(nil) == "invoice.pdf")
    }

    @Test func writesTheFileNamedAfterTheInvoice() throws {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString, isDirectory: true)
        defer { try? FileManager.default.removeItem(at: dir) }
        let data = Data("%PDF".utf8)
        let url = try CreditInvoicePDF.write(data, invoiceNumber: "CI-2026-00042", in: dir)
        #expect(url.lastPathComponent == "CI-2026-00042.pdf")
        #expect(try Data(contentsOf: url) == data)
    }

    @Test func messages() {
        #expect(CreditInvoicePDF.shareAction == "Share invoice PDF")
        #expect(CreditInvoicePDF.downloading == "Downloading the invoice…")
        #expect(CreditInvoicePDF.shareTitle == "Share invoice")
        #expect(CreditInvoicePDF.offline == "Connect to the internet to share the invoice.")
        #expect(CreditInvoicePDF.failed == "The invoice could not be downloaded. Try again.")
    }
}
