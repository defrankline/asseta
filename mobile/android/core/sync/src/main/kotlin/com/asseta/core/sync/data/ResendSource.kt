package com.asseta.core.sync.data

import com.asseta.core.database.AssetaDatabase
import com.asseta.core.database.ClientOperationEntity
import com.asseta.core.model.ClientOperationStatus
import com.asseta.core.model.SyncAccount
import com.asseta.core.model.sync.AccountabilityOps
import com.asseta.core.model.sync.MachineReportOps
import com.asseta.core.model.sync.OpTypes
import com.asseta.core.sync.evidence.EvidenceFiles
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/** One evidence photo of a stored operation: its local id, its upload id once uploaded, and the original bytes. */
class ResendPhoto(val localId: String, val serverId: String?, val jpeg: ByteArray, val takenAtMs: Long)

/**
 * What "Edit and send again" opens: the conflicted or refused [operation] as stored on this phone, its [payload] (to
 * prefill the form) and its evidence [photos] (taken again into the corrected record, which uploads them anew).
 */
class ResendSource(val operation: ClientOperationEntity, val payload: JsonObject, val photos: List<ResendPhoto>) {
    /** The problem the server gave, as its code (the screens word it plainly). */
    val errorCode: String? get() = operation.errorCode

    /**
     * The photos of each payment line of an hours sale: a split part names its own photos (by local or upload id); a
     * single payment has all of them.
     */
    fun salePhotoLines(): List<List<ResendPhoto>> {
        val parts = payload["payments"] as? JsonArray
        if (parts == null || parts.isEmpty()) return listOf(photos)
        return parts.map { part ->
            val ids = ((part as? JsonObject)?.get("evidence_upload_ids") as? JsonArray).orEmpty()
                .mapNotNull { (it as? JsonPrimitive)?.content }.toSet()
            photos.filter { it.localId in ids || it.serverId in ids }
        }
    }
}

/** Loads a conflicted or refused operation of the signed-in user for "Edit and send again". */
class ResendSources(
    private val db: () -> AssetaDatabase,
    private val files: EvidenceFiles,
    private val json: Json,
    private val account: () -> SyncAccount?,
) {
    /** Null when the operation is not this user's, no longer needs attention, or has no form to edit it. */
    suspend fun load(operationId: String): ResendSource? {
        val op = db().clientOperationDao().findById(operationId) ?: return null
        if (op.ownerSub != ownerSubject(account) || !canResend(op)) return null
        val payload = runCatching { json.parseToJsonElement(op.payloadJson).jsonObject }.getOrNull() ?: return null
        val evidence = db().evidenceDao()
        val photos = db().clientOperationDao().attachmentsOf(op.id).mapNotNull { id ->
            val file = evidence.attachment(id) ?: return@mapNotNull null
            val bytes = runCatching { files.read(file.fileName) }.getOrNull() ?: return@mapNotNull null
            ResendPhoto(file.id, file.serverAttachmentId, bytes, file.createdAt)
        }
        return ResendSource(op, payload, photos)
    }

    companion object {
        /** Operation types with a form that can edit and send them again. */
        val EDITABLE = setOf(AccountabilityOps.HOURS_PURCHASE, OpTypes.CASH_COLLECTION, OpTypes.CASH_HANDOVER, MachineReportOps.CREDIT_INVOICE_PAYMENT)

        /** A conflicted or refused operation, still needing attention, of a type with a form. */
        fun canResend(op: ClientOperationEntity): Boolean = op.opType in EDITABLE && needsAttention(op)

        /** Conflicted or refused and not yet closed (sent again, removed from this phone, resolved by the office). */
        fun needsAttention(op: ClientOperationEntity): Boolean =
            (op.status == ClientOperationStatus.CONFLICT || op.status == ClientOperationStatus.FAILED) && !op.isClosed
    }
}
