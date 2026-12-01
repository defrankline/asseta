package com.asseta.core.sync.data

import com.asseta.core.database.AssetaDatabase
import com.asseta.core.database.ClientOperationEntity
import com.asseta.core.domain.policy.ReadingKind
import com.asseta.core.model.ClientOperationStatus
import com.asseta.core.model.SyncAccount
import com.asseta.core.model.sync.OpTypes
import com.asseta.core.sync.SyncClock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.util.UUID

/** Outbox entity-type tags (what each queued operation records). */
object FieldOps {
    fun captureEntityType(kind: ReadingKind) = "meter_capture.${kind.name}"
    const val EXPENSE = "expense"
    const val CASH_COLLECTION = "cash_collection"
    const val CASH_HANDOVER = "cash_handover"
    const val FUEL_EVENT = "fuel_event"
    const val BASELINE = "meter_baseline"
    const val CORRECTION = "meter_correction"
    const val HOURS_PURCHASE = "hours_purchase"
    const val HOURS_TRANSFER = "hours_transfer"
    const val CASH_TRANSFER = "cash_transfer"
    const val CASH_TRANSFER_ACK = "cash_transfer_ack"
    const val CASH_FLOAT_ACK = "cash_float_ack"
    const val CASH_RETENTION = "cash_retention"
    const val MACHINE_REPORT = "machine_report"
    const val CREDIT_INVOICE_PAYMENT = "credit_invoice_payment"

    /** Field-finance op types. */
    val FINANCE_OP_TYPES = listOf(OpTypes.EXPENSE, OpTypes.CASH_COLLECTION, OpTypes.CASH_HANDOVER, OpTypes.FUEL_EVENT)
}

/**
 * The single place that turns a field action into an outbox operation with its explicit dependencies and evidence gate
 * (an expense waits for all of its receipt uploads; a machine report waits for its reading). Must be called inside the
 * caller's transaction so the domain record and its operation are written atomically.
 *
 * Every operation and its evidence files are recorded with the signed-in [account] (their owner): they are only ever
 * pushed under that user's token.
 */
class FieldOutbox(
    private val db: () -> AssetaDatabase,
    private val json: Json,
    private val clock: SyncClock,
    private val account: () -> SyncAccount?,
) {
    /**
     * Enqueues one operation. [attachmentLocalIds] gate dispatch until every one of those evidence uploads completed
     * (their server ids are then written into the never-sent payload; an expense may carry up to ten receipts);
     * [dependsOn] are parent operations that must be ACKED first.
     */
    suspend fun enqueueOperation(
        tenantId: String,
        opType: String,
        entityType: String,
        entityId: String,
        payload: JsonObject,
        attachmentLocalIds: List<String> = emptyList(),
        dependsOn: List<String> = emptyList(),
        /** The operation id when the server uses it as the record's id (MACHINE_REPORT, CREDIT_INVOICE_PAYMENT). */
        operationId: String? = null,
        /**
         * "Edit and send again": the person's own CONFLICT/REJECTED operation this corrected record replaces. It is sent
         * as `replaces` and the old one is marked "Sent again" here, in the caller's transaction.
         */
        replaces: String? = null,
    ): String {
        require(dependsOn.size <= MAX_DEPENDENCIES) { "Too many dependencies" }
        val owner = checkNotNull(account()) { "Sign in to record field work" }
        val op = ClientOperationEntity(
            id = operationId ?: UUID.randomUUID().toString(),
            tenantId = tenantId,
            opType = opType,
            entityType = entityType,
            entityId = entityId,
            payloadJson = json.encodeToString(payload),
            dependsOn = null,
            createdAtDevice = clock.nowMs(),
            status = ClientOperationStatus.PENDING,
            attemptCount = 0,
            lastError = null,
            serverRevision = null,
            ownerSub = owner.subject,
            ownerLabel = owner.label,
            replaces = replaces,
        )
        check(db().clientOperationDao().enqueueWithDependencies(op, dependsOn, attachmentLocalIds) != -1L) { "Operation id collision" }
        if (replaces != null) db().clientOperationDao().markResent(replaces, op.id, op.createdAtDevice)
        if (attachmentLocalIds.isNotEmpty()) db().evidenceDao().assignOwner(attachmentLocalIds.distinct(), owner.subject)
        return op.id
    }

    companion object {
        /** The contract's limit of parents per operation (`OperationIn.depends_on` maxItems). */
        const val MAX_DEPENDENCIES = 20
    }
}

/** Owner filter for local reads: the signed-in user's subject, or a value no row has when nobody is signed in. */
internal fun ownerSubject(account: () -> SyncAccount?): String = account()?.subject ?: NO_OWNER

private const val NO_OWNER = ""
