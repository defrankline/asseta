import AssetaModel
@testable import AssetaStore
import Foundation
import Testing

/// Migration 13 (conflicts the supervisor can act on) upgrades a v12 database in place: queued and refused operations
/// survive untouched, and gain `replaces`, the local mark (sent again / removed) and the office's resolution.
struct MigrationV13Tests {
    let tenant = UUID()

    @Test func addsResolutionColumnsAndKeepsOperations() throws {
        let db = try EncryptedDatabase(url: try temporaryDatabaseURL(), key: Data((0..<32).map { UInt8($0) }))
        #expect(try Migrator(migrations: Array(AssetaSchema.migrations.prefix(12))).migrate(db) == 12)
        let t = tenant.lowercased
        let conflict = UUID(), pending = UUID()
        for (id, status) in [(conflict, "CONFLICT"), (pending, "PENDING")] {
            try db.execute(
                """
                INSERT INTO client_operation (id, tenant_id, op_type, entity_type, entity_id, payload_json, created_at_device,
                    status, attempt_count, error_code, last_error, owner_subject)
                VALUES (?, ?, 'HOURS_PURCHASE', 'hours_purchase', ?, '{"hours":"10"}', 1, ?, 1, ?, ?, 'u1')
                """,
                [.text(id.lowercased), .text(t), .text(UUID().lowercased), .text(status),
                 status == "CONFLICT" ? .text("DUPLICATE_PAYMENT_REFERENCE") : .null,
                 status == "CONFLICT" ? .text("A payment with this method and reference exists") : .null])
        }

        #expect(try Migrator.asseta.migrate(db) == AssetaSchema.migrations.count)
        #expect(AssetaSchema.migrations.last?.name == "operation_resolution")
        let columns = try db.query("SELECT name FROM pragma_table_info('client_operation')") { $0.string(0) ?? "" }
        for column in ["replaces_id", "local_mark", "resolution_outcome", "resolution_reason", "resolution_by_name",
                       "resolution_by_resend", "resolved_at"] {
            #expect(columns.contains(column), "\(column) missing")
        }

        let store = LocalStore(database: db)
        let old = try #require(try store.outbox.operation(id: conflict))
        #expect(old.status == .conflict && old.errorCode == "DUPLICATE_PAYMENT_REFERENCE" && old.payloadJSON == #"{"hours":"10"}"#)
        #expect(old.replaces == nil && old.localMark == nil && old.resolution == nil && !old.isClosed)
        #expect(try store.outbox.statusCounts(tenantID: tenant)[.conflict] == 1)

        // A corrected record names the old one; the old one is closed as sent again.
        let new = try store.outbox.enqueue(NewClientOperation(tenantID: tenant, opType: "HOURS_PURCHASE", entityType: "hours_purchase",
                                                              entityID: UUID(), payloadJSON: "{}", replaces: conflict))
        #expect(try store.outbox.operation(id: new.id)?.replaces == conflict)
        #expect(try store.outbox.operation(id: conflict)?.localMark == .sentAgain)
        #expect(try store.outbox.statusCounts(tenantID: tenant)[.conflict] == 0)
        #expect(try store.outbox.operations(tenantID: tenant, statuses: [.conflict]).isEmpty)
        #expect(try store.outbox.closedOperations(tenantID: tenant, owner: nil).map(\.id) == [conflict])

        // The office's resolution is kept on the record.
        let at = Date(millisecondsSince1970: 1_800_000_000_000)
        let matched = try store.outbox.applyResolutions(
            [OperationResolution(operationID: conflict, outcome: .recaptured, reason: "Sent again", resolvedAt: at,
                                 resolvedByName: "Neema", byResend: true),
             OperationResolution(operationID: UUID(), outcome: .dismissed, reason: "x", resolvedAt: at, resolvedByName: nil,
                                 byResend: false)], tenantID: tenant)
        #expect(matched == 1)
        let resolved = try #require(try store.outbox.operation(id: conflict)?.resolution)
        #expect(resolved == OperationResolution(operationID: conflict, outcome: .recaptured, reason: "Sent again", resolvedAt: at,
                                                resolvedByName: "Neema", byResend: true))

        // A pending record cannot be marked; the untouched one still counts.
        #expect(throws: OutboxError.self) { try store.outbox.markLocal(id: pending, mark: .removed) }
        #expect(try store.outbox.statusCounts(tenantID: tenant)[.pending] == 2)
    }
}
