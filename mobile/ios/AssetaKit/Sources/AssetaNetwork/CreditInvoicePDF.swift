import Foundation

/// The printable credit invoice for the customer (`GET /tenant/credit-invoices/{id}.pdf`, `tenant.hours.read`), shared
/// by the Supervisor and Owner apps: downloaded with the signed-in client, saved as `<invoice_number>.pdf` in the
/// temporary folder and handed to the share sheet (print, WhatsApp, email). Same labels and behaviour as Android.
public enum CreditInvoicePDF {
    public static let shareAction = "Share invoice PDF"
    public static let downloading = "Downloading the invoice…"
    public static let shareTitle = "Share invoice"
    public static let offline = "Connect to the internet to share the invoice."
    public static let failed = "The invoice could not be downloaded. Try again."

    /// `GET /api/v1/tenant/credit-invoices/{invoice_id}.pdf` (the raw PDF bytes).
    public static func request(_ invoiceID: UUID) -> APIRequest<RawData> {
        .get("/api/v1/tenant/credit-invoices/\(invoiceID.uuidString.lowercased()).pdf")
    }

    /// `<invoice_number>.pdf`, with characters a file name cannot hold replaced ("CI/1" → "CI-1.pdf"); "invoice.pdf"
    /// when the number is missing or blank.
    public static func fileName(_ invoiceNumber: String?) -> String {
        guard let invoiceNumber else { return "invoice.pdf" }
        let bad = CharacterSet(charactersIn: "/\\:?%*|\"<>").union(.newlines).union(.controlCharacters)
        let cleaned = invoiceNumber.trimmingCharacters(in: .whitespacesAndNewlines)
            .components(separatedBy: bad).joined(separator: "-")
        let base = cleaned.trimmingCharacters(in: CharacterSet(charactersIn: ". "))
        return (base.isEmpty ? "invoice" : base) + ".pdf"
    }

    /// The folder the invoices are written to (one file per invoice number, overwritten on the next share).
    public static var directory: URL {
        FileManager.default.temporaryDirectory.appendingPathComponent("invoices", isDirectory: true)
    }

    /// Writes the PDF as `<invoice_number>.pdf` in `directory` and returns its file URL.
    public static func write(_ data: Data, invoiceNumber: String?, in directory: URL = directory) throws -> URL {
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        let file = directory.appendingPathComponent(fileName(invoiceNumber))
        #if os(iOS)
        try data.write(to: file, options: [.atomic, .completeFileProtectionUnlessOpen])
        #else
        try data.write(to: file, options: .atomic)
        #endif
        return file
    }
}
