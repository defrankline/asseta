package com.asseta.core.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.asseta.core.model.ClientOperationStatus

/**
 * Durable offline outbox row. `id` is the device-generated operation UUID and doubles as the server
 * idempotency key, so retries can never duplicate a business record.
 */
@Entity(
    tableName = "client_operation",
    indices = [
        Index(value = ["tenant_id", "status", "created_at_device"]),
        Index(value = ["depends_on"]),
        Index(value = ["entity_type", "entity_id"]),
        Index(value = ["attachment_local_id"]),
    ],
)
data class ClientOperationEntity(
    @PrimaryKey @ColumnInfo(name = "id") val id: String,
    @ColumnInfo(name = "tenant_id") val tenantId: String,
    @ColumnInfo(name = "op_type") val opType: String,
    @ColumnInfo(name = "entity_type") val entityType: String,
    @ColumnInfo(name = "entity_id") val entityId: String,
    @ColumnInfo(name = "payload_json") val payloadJson: String,
    /** Legacy single dependency (v1). v2 dependencies live in `client_operation_dependency`; both are honoured. */
    @ColumnInfo(name = "depends_on") val dependsOn: String?,
    /** UTC epoch milliseconds of local capture; the server records its own receive time separately. */
    @ColumnInfo(name = "created_at_device") val createdAtDevice: Long,
    @ColumnInfo(name = "status") val status: ClientOperationStatus,
    @ColumnInfo(name = "attempt_count") val attemptCount: Int,
    @ColumnInfo(name = "last_error") val lastError: String?,
    @ColumnInfo(name = "server_revision") val serverRevision: Long?,

    /** Server error code of the last outcome (REJECTED/CONFLICT/QUARANTINED/DEFERRED), shown to the user. */
    @ColumnInfo(name = "error_code") val errorCode: String? = null,
    /** Server per-op `result` (entity on ACK, `server_state` on CONFLICT); kept for audit and display. */
    @ColumnInfo(name = "result_json") val resultJson: String? = null,
    /**
     * Legacy single evidence gate (v2-v4). Since v5 the gate lives in `client_operation_attachment` (several files per
     * operation, e.g. up to ten expense receipts); both are honoured, new operations only use the link table.
     */
    @ColumnInfo(name = "attachment_local_id") val attachmentLocalId: String? = null,
    @ColumnInfo(name = "last_attempt_at") val lastAttemptAt: Long? = null,
    /**
     * v6: Keycloak `sub` of the user who queued this operation. It is only ever pushed under that user's token; while
     * another user is signed in it is held (kept, not shown as theirs, not sent). See [com.asseta.core.model.SyncAccount].
     */
    @ColumnInfo(name = "owner_sub") val ownerSub: String? = null,
    /** v6: readable name of [ownerSub] (email/username) for "Waiting for ... to sign in again". */
    @ColumnInfo(name = "owner_label") val ownerLabel: String? = null,
    /**
     * v11: the person's own CONFLICT/REJECTED operation this corrected record replaces (sent as `replaces`; the server
     * closes that one as RECAPTURED once this one is accepted).
     */
    @ColumnInfo(name = "replaces") val replaces: String? = null,
    /** v11: the corrected operation queued in place of this one ("Sent again"); it then leaves "Needs attention". */
    @ColumnInfo(name = "resent_as") val resentAs: String? = null,
    /** v11: when this phone closed it ("Sent again" or "Remove from this phone"), UTC epoch milliseconds. */
    @ColumnInfo(name = "closed_at") val closedAt: Long? = null,
    /** v11: "Remove from this phone": hidden here only (the office still sees it and decides); evidence is kept. */
    @ColumnInfo(name = "removed_locally", defaultValue = "0") val removedLocally: Boolean = false,
    /** v11: the office's resolution (`DISMISSED` / `RECAPTURED`) from `/sync/changes` `resolved_operations`. */
    @ColumnInfo(name = "resolution_outcome") val resolutionOutcome: String? = null,
    @ColumnInfo(name = "resolution_reason") val resolutionReason: String? = null,
    @ColumnInfo(name = "resolved_at") val resolvedAt: Long? = null,
    @ColumnInfo(name = "resolved_by_name") val resolvedByName: String? = null,
    /** v11: closed because the corrected record was sent again from a phone. */
    @ColumnInfo(name = "resolved_by_resend", defaultValue = "0") val resolvedByResend: Boolean = false,
) {
    /** Out of "Needs attention": sent again, removed from this phone, or resolved by the office. */
    val isClosed: Boolean get() = resentAs != null || removedLocally || resolutionOutcome != null
}

/** v2 multi-parent dependency edge: [operationId] may be dispatched only after [dependsOnId] is ACKED. */
@Entity(
    tableName = "client_operation_dependency",
    primaryKeys = ["operation_id", "depends_on_id"],
    indices = [Index(value = ["depends_on_id"])],
)
data class ClientOperationDependencyEntity(
    @ColumnInfo(name = "operation_id") val operationId: String,
    @ColumnInfo(name = "depends_on_id") val dependsOnId: String,
)

/**
 * v5 evidence gate: [operationId] may be dispatched only after every linked local attachment is COMPLETE (its server
 * ids are then already written into the never-sent payload). An expense links one row per receipt photo.
 */
@Entity(
    tableName = "client_operation_attachment",
    primaryKeys = ["operation_id", "attachment_local_id"],
    indices = [Index(value = ["attachment_local_id"])],
)
data class ClientOperationAttachmentEntity(
    @ColumnInfo(name = "operation_id") val operationId: String,
    @ColumnInfo(name = "attachment_local_id") val attachmentLocalId: String,
)
