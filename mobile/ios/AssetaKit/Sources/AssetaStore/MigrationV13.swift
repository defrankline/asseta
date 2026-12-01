import Foundation

/// Migration 13 (conflicts the supervisor can act on), additive:
/// - `replaces_id`: the person's own CONFLICT/REJECTED operation a corrected record replaces (sent as `replaces`);
/// - `local_mark`: what the supervisor did with a refused record on this phone (`SENT_AGAIN`, `REMOVED`);
/// - `resolution_*`: the office's (or the phone's own resend) outcome from sync (`resolved_operations`).
/// A refused operation with a local mark or a resolution is closed: it leaves "Needs attention" and the counts.
enum OperationResolutionV13 {
    static let statements: [String] = [
        "ALTER TABLE client_operation ADD COLUMN replaces_id TEXT NULL",
        "ALTER TABLE client_operation ADD COLUMN local_mark TEXT NULL CHECK (local_mark IS NULL OR local_mark IN ('SENT_AGAIN','REMOVED'))",
        "ALTER TABLE client_operation ADD COLUMN resolution_outcome TEXT NULL",
        "ALTER TABLE client_operation ADD COLUMN resolution_reason TEXT NULL",
        "ALTER TABLE client_operation ADD COLUMN resolution_by_name TEXT NULL",
        "ALTER TABLE client_operation ADD COLUMN resolution_by_resend INTEGER NULL",
        "ALTER TABLE client_operation ADD COLUMN resolved_at INTEGER NULL",
    ]
}
