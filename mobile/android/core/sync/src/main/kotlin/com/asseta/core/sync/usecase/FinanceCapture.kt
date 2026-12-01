package com.asseta.core.sync.usecase

import com.asseta.core.database.AssetaDatabase
import com.asseta.core.database.AttachmentEntity
import com.asseta.core.database.inTransaction
import com.asseta.core.domain.accountability.AccountabilityMessages
import com.asseta.core.domain.accountability.RemittanceMethod
import com.asseta.core.domain.accountability.RemittanceRequirements
import com.asseta.core.domain.accountability.RemittanceRules
import com.asseta.core.domain.capture.GpsOutcome
import com.asseta.core.domain.finance.AmountParser
import com.asseta.core.domain.finance.CashRules
import com.asseta.core.domain.finance.DecimalLimit
import com.asseta.core.domain.finance.ExpenseDraft
import com.asseta.core.domain.finance.ExpensePolicyDecision
import com.asseta.core.domain.finance.ExpenseRules
import com.asseta.core.domain.finance.FormCheck
import com.asseta.core.domain.finance.FuelEventType
import com.asseta.core.domain.finance.PaidFrom
import com.asseta.core.model.ClientOperationStatus
import com.asseta.core.model.DecimalAmount
import com.asseta.core.model.sync.BlobPurpose
import com.asseta.core.model.sync.CashCollectionPayload
import com.asseta.core.model.sync.CashHandoverPayload
import com.asseta.core.model.sync.ExpensePayload
import com.asseta.core.model.sync.FuelEventPayload
import com.asseta.core.model.sync.OpTypes
import com.asseta.core.model.sync.SyncCapabilities
import com.asseta.core.sync.data.FieldOps
import com.asseta.core.sync.data.FieldOutbox
import com.asseta.core.sync.data.FieldRepository
import com.asseta.core.sync.data.FinanceRepository
import com.asseta.core.sync.data.IsoTime
import com.asseta.core.sync.evidence.EvidenceFiles
import com.asseta.core.sync.evidence.Sha256
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import java.util.UUID

sealed interface FinanceResult {
    data class Saved(val clientId: String, val operationId: String) : FinanceResult
    data object AlreadySaved : FinanceResult
    data class Blocked(val message: String) : FinanceResult
    data class Invalid(val messages: List<String>) : FinanceResult
}

/** One expense as produced by the expense screen. [clientId] is generated once per form visit. */
data class ExpenseRequest(
    val tenantId: String,
    val clientId: String,
    val categoryId: String?,
    val description: String,
    val supplier: String,
    val amountText: String,
    val currency: String,
    val paidFrom: PaidFrom?,
    val machineId: String?,
    /** Original receipt JPEG bytes from the camera, one per photo (encrypted at rest, never re-encoded); at most ten. */
    val receiptJpegs: List<ByteArray>,
    val gps: GpsOutcome?,
    val incurredAtMs: Long,
    /** DEC-033, [paidFrom] PETTY_CASH: the fund that paid and, optionally, the advance given to me (pickers' choices). */
    val pettyFund: com.asseta.core.domain.finance.FundChoice? = null,
    val pettyAdvance: com.asseta.core.domain.finance.AdvanceChoice? = null,
)

data class CashCollectionRequest(
    val tenantId: String,
    val clientId: String,
    val customerId: String?,
    val amountText: String,
    val currency: String,
    val reference: String,
    val note: String,
    val receivedAtMs: Long,
    /** Another custodian holding the cash (recorders may record for others per tenant policy); null = me. */
    val cashHolderId: String? = null,
    /** The purchase this cash pays for, or an unsynced purchase's client id (needs CASH_DETAILS_V2). */
    val purchaseId: String? = null,
    /** The unsynced purchase's outbox operation (the collection waits for it). */
    val purchaseOperationId: String? = null,
    /** The tenant requires a purchase on every collection. */
    val linkRequired: Boolean = false,
    /** "Edit and send again": the conflicted / refused collection this corrected one replaces. */
    val replaces: String? = null,
)

data class CashHandoverRequest(
    val tenantId: String,
    val clientId: String,
    val amountText: String,
    val currency: String,
    val reference: String,
    val note: String,
    val handedAtMs: Long,
    /** Another custodian remitting (recorders may record for others per tenant policy); null = me. */
    val cashHolderId: String? = null,
    /** DEC-031 D2 details, sent only when the server announces REMITTANCE_DETAILS_V1 (null = form without them). */
    val details: RemittanceDetails? = null,
    /** Why part of the balance stays with the custodian (needs CASH_DETAILS_V2). */
    val partialReason: String = "",
    val partialReasonId: String? = null,
    val partialReasonRequired: Boolean = false,
    /** One part of a split handover (see [FinanceCapture.cashHandoverSplit]): the shared id and the whole split's total. */
    val splitId: String? = null,
    val splitTotal: java.math.BigDecimal? = null,
    /** "Edit and send again": the conflicted / refused handover this corrected one replaces. */
    val replaces: String? = null,
)

/** How and where the money went, with the deposit slip photos (original JPEGs, stored encrypted on save). */
class RemittanceDetails(
    val method: RemittanceMethod,
    val depositAccountId: String?,
    val evidenceJpegs: List<ByteArray>,
    val requirements: RemittanceRequirements,
)

data class FuelEventRequest(
    val tenantId: String,
    val clientId: String,
    val eventType: FuelEventType?,
    val litresText: String,
    val unitPriceText: String,
    val currency: String,
    val machineId: String?,
    val meterReadingText: String,
    val supplier: String,
    val note: String,
    val occurredAtMs: Long,
)

/**
 * Offline field finance: expenses (receipt + GPS under the synced EXPENSE_CAPTURE snapshot), cash collections, cash
 * handovers and fuel events. Each is validated with the domain rules, then stored and queued atomically as one outbox
 * operation whose entity id is the form's client id (exactly once per visit; the server dedupes by client id too). An
 * expense with receipts (up to [ExpenseRules.MAX_RECEIPTS]) waits for every receipt upload (attachment gate) and is sent
 * with all their completed upload ids.
 */
class FinanceCapture(
    private val db: () -> AssetaDatabase,
    private val field: FieldRepository,
    private val finance: FinanceRepository,
    private val outbox: FieldOutbox,
    private val files: EvidenceFiles,
    private val deviceId: () -> String,
    private val json: Json,
    private val onQueued: () -> Unit = {},
) {
    suspend fun expense(r: ExpenseRequest): FinanceResult {
        val decision = finance.expensePolicy(r.tenantId)
        if (decision is ExpensePolicyDecision.Blocked) return FinanceResult.Blocked(decision.message)
        decision as ExpensePolicyDecision.Allowed
        val receipts = r.receiptJpegs.filter { it.isNotEmpty() }
        if (receipts.size > ExpenseRules.MAX_RECEIPTS) {
            return FinanceResult.Invalid(listOf("At most ${ExpenseRules.MAX_RECEIPTS} receipt photos per expense."))
        }
        if (r.categoryId != null && finance.category(r.categoryId)?.isActive != true) {
            return FinanceResult.Blocked("This category is no longer available. Choose another one.")
        }
        val machineId = r.machineId
        if (machineId != null && field.machine(machineId) == null) return FinanceResult.Blocked("This machine is not on this device.")
        val draft = ExpenseDraft(
            r.categoryId, r.description, r.supplier, r.amountText, r.currency, r.paidFrom, machineId, receipts.isNotEmpty(), r.gps,
        )
        val assessment = ExpenseRules.assess(draft, decision.policy, finance.baseCurrency(r.tenantId))
        if (!assessment.isValid) return FinanceResult.Invalid(assessment.issues.map { it.message })
        val petty = r.paidFrom == PaidFrom.PETTY_CASH
        if (petty) {
            if (!supports(r.tenantId, SyncCapabilities.OP_PETTY_CASH)) return FinanceResult.Blocked(CaptureMeterReading.SERVER_TOO_OLD)
            val advance = r.pettyAdvance?.takeIf { it.fundId == r.pettyFund?.id }
            val issues = com.asseta.core.domain.finance.PettyCashRules.expenseIssues(r.pettyFund, advance, assessment.currency)
            if (issues.isNotEmpty()) return FinanceResult.Invalid(issues)
        }
        if (alreadySaved(r.tenantId, FieldOps.EXPENSE, r.clientId)) return FinanceResult.AlreadySaved // cheap pre-check

        val stored = receipts.map { bytes -> StoredReceipt(UUID.randomUUID().toString(), files.write(bytes), bytes) }
        val payload = ExpensePayload(
            clientId = r.clientId,
            categoryId = r.categoryId!!,
            supplier = r.supplier.trim().takeIf { it.isNotEmpty() },
            description = r.description.trim(),
            amount = DecimalAmount.of(assessment.amount!!),
            currency = assessment.currency!!,
            incurredAt = IsoTime.format(r.incurredAtMs),
            machineId = machineId,
            paidFrom = r.paidFrom!!.name,
            receiptUploadIds = emptyList(), // filled in as each receipt upload completes, before the op is ever sent
            gps = r.gps!!.toWire(),
            deviceId = deviceId(),
            pettyCashFundId = r.pettyFund?.id?.takeIf { petty },
            pettyCashAdvanceId = r.pettyAdvance?.takeIf { petty && it.fundId == r.pettyFund?.id }?.id,
        )
        val database = db()
        return database.inTransaction {
            if (alreadySaved(r.tenantId, FieldOps.EXPENSE, r.clientId)) { // authoritative check, serialized with writes
                stored.forEach { files.delete(it.fileName) }
                return@inTransaction FinanceResult.AlreadySaved
            }
            stored.forEach { receipt ->
                database.evidenceDao().insertAttachment(
                    AttachmentEntity(receipt.id, r.tenantId, BlobPurpose.EXPENSE_RECEIPT, receipt.fileName, Sha256.hex(receipt.bytes),
                        receipt.bytes.size.toLong(), "image/jpeg", AttachmentEntity.PENDING, createdAt = r.incurredAtMs),
                )
            }
            val opId = enqueue(
                r.tenantId, OpTypes.EXPENSE, FieldOps.EXPENSE, r.clientId, ExpensePayload.serializer(), payload, stored.map { it.id },
            )
            FinanceResult.Saved(r.clientId, opId)
        }.also { if (it is FinanceResult.Saved) onQueued() }
    }

    suspend fun cashCollection(r: CashCollectionRequest): FinanceResult {
        val values = when (val check = CashRules.collection(r.customerId, r.amountText, r.currency, r.reference, r.note)) {
            is FormCheck.Invalid -> return FinanceResult.Invalid(check.messages)
            is FormCheck.Valid -> check.value
        }
        finance.activeCustomer(r.customerId!!) ?: return FinanceResult.Blocked("This customer is no longer active. Choose another one.")
        if (r.linkRequired && r.purchaseId == null) return FinanceResult.Invalid(listOf(AccountabilityMessages.COLLECTION_LINK_REQUIRED))
        if (r.purchaseId != null && !supports(r.tenantId, SyncCapabilities.CASH_DETAILS_V2)) return FinanceResult.Blocked(CaptureMeterReading.SERVER_TOO_OLD)
        val purchaseOp = r.purchaseOperationId?.let { db().clientOperationDao().findById(it) }
        if (purchaseOp != null && (purchaseOp.status == ClientOperationStatus.FAILED || purchaseOp.status == ClientOperationStatus.CONFLICT)) {
            return FinanceResult.Blocked(AccountabilityMessages.PURCHASE_GONE)
        }
        val payload = CashCollectionPayload(
            r.clientId, r.customerId, DecimalAmount.of(values.amount), values.currency, IsoTime.format(r.receivedAtMs), values.reference,
            values.note, r.cashHolderId, r.purchaseId,
        )
        val dependsOn = purchaseOp?.takeIf { it.status != ClientOperationStatus.ACKED }?.let { listOf(it.id) } ?: emptyList()
        return queue(r.tenantId, OpTypes.CASH_COLLECTION, FieldOps.CASH_COLLECTION, r.clientId, CashCollectionPayload.serializer(), payload, dependsOn, r.replaces)
    }

    suspend fun cashHandover(r: CashHandoverRequest): FinanceResult = when (val prep = prepareHandover(r)) {
        is HandoverPrep.Done -> prep.result
        is HandoverPrep.Ready -> storeHandovers(r.tenantId, listOf(prep))
    }

    /**
     * A split handover: every part (2 or more) is queued as its own handover operation (own client id), all in one
     * transaction, with the same split id and the split total (the sum of the parts). Each part is checked like a single
     * handover first; the server checks the whole split once. Saved names the first part.
     */
    suspend fun cashHandoverSplit(parts: List<CashHandoverRequest>): FinanceResult {
        if (parts.size < RemittanceRules.MIN_SPLIT_PARTS) return FinanceResult.Invalid(listOf(AccountabilityMessages.SPLIT_PARTS))
        val splitId = parts.first().splitId
        if (splitId == null || parts.any { it.splitId != splitId || it.details == null || it.tenantId != parts.first().tenantId }) {
            return FinanceResult.Invalid(listOf(AccountabilityMessages.SPLIT_PARTS))
        }
        val total = RemittanceRules.splitTotal(parts.map { AmountParser.valueOrNull(it.amountText, DecimalLimit.MONEY) })
        if (total != null && parts.any { it.splitTotal == null || it.splitTotal.compareTo(total) != 0 }) {
            return FinanceResult.Invalid(listOf(AccountabilityMessages.SPLIT_PARTS))
        }
        val ready = mutableListOf<HandoverPrep.Ready>()
        val messages = mutableListOf<String>()
        parts.forEachIndexed { i, part ->
            when (val prep = prepareHandover(part)) {
                is HandoverPrep.Ready -> ready += prep
                is HandoverPrep.Done -> when (val res = prep.result) {
                    is FinanceResult.Invalid -> messages += res.messages.map { AccountabilityMessages.splitPart(i + 1, it) }
                    else -> return res
                }
            }
        }
        if (messages.isNotEmpty()) return FinanceResult.Invalid(messages)
        return storeHandovers(parts.first().tenantId, ready)
    }

    private sealed interface HandoverPrep {
        class Done(val result: FinanceResult) : HandoverPrep
        class Ready(val clientId: String, val handedAtMs: Long, val payload: CashHandoverPayload, val evidence: List<ByteArray>, val replaces: String? = null) : HandoverPrep
    }

    private suspend fun prepareHandover(r: CashHandoverRequest): HandoverPrep {
        fun done(result: FinanceResult) = HandoverPrep.Done(result)
        val values = when (val check = CashRules.handover(r.amountText, r.currency, r.reference, r.note)) {
            is FormCheck.Invalid -> return done(FinanceResult.Invalid(check.messages))
            is FormCheck.Valid -> check.value
        }
        val d = r.details
        if (d != null && !supports(r.tenantId, SyncCapabilities.REMITTANCE_DETAILS_V1)) {
            return done(FinanceResult.Blocked(CaptureMeterReading.SERVER_TOO_OLD))
        }
        val evidence = d?.evidenceJpegs.orEmpty().filter { it.isNotEmpty() }
        if (d != null) {
            val account = d.depositAccountId?.let { finance.depositAccount(it) }
            val issues = RemittanceRules.check(d.requirements, d.method, d.depositAccountId, account, values.currency, evidence.size)
            if (issues.isNotEmpty()) return done(FinanceResult.Invalid(issues))
        }
        val partial = r.partialReason.trim().takeIf { it.isNotEmpty() }?.take(CashRules.MAX_NOTE)
        if (r.partialReasonRequired && partial == null) return done(FinanceResult.Invalid(listOf(AccountabilityMessages.PARTIAL_REASON)))
        if (partial != null && !RemittanceRules.partialReasonValid(partial)) return done(FinanceResult.Invalid(listOf(AccountabilityMessages.PARTIAL_REASON)))
        if (partial != null && !supports(r.tenantId, SyncCapabilities.CASH_DETAILS_V2)) return done(FinanceResult.Blocked(CaptureMeterReading.SERVER_TOO_OLD))
        val payload = CashHandoverPayload(
            r.clientId, DecimalAmount.of(values.amount), values.currency, IsoTime.format(r.handedAtMs), values.reference, values.note,
            r.cashHolderId,
            method = d?.method?.wire,
            depositAccountId = d?.depositAccountId,
            evidenceUploadIds = d?.let { emptyList() }, // filled in as each photo upload completes, before the op is sent
            partialReason = partial,
            partialReasonId = r.partialReasonId?.takeIf { partial != null },
            splitId = r.splitId,
            splitTotal = r.splitTotal?.takeIf { r.splitId != null }?.let(DecimalAmount::of),
        )
        return HandoverPrep.Ready(r.clientId, r.handedAtMs, payload, evidence, r.replaces)
    }

    /** Stores the photos and queues every handover in one transaction (all or none; a repeat save is AlreadySaved). */
    private suspend fun storeHandovers(tenantId: String, handovers: List<HandoverPrep.Ready>): FinanceResult {
        if (handovers.any { alreadySaved(tenantId, FieldOps.CASH_HANDOVER, it.clientId) }) return FinanceResult.AlreadySaved
        val stored = handovers.map { h -> h.evidence.map { bytes -> StoredReceipt(UUID.randomUUID().toString(), files.write(bytes), bytes) } }
        val database = db()
        return database.inTransaction {
            if (handovers.any { alreadySaved(tenantId, FieldOps.CASH_HANDOVER, it.clientId) }) {
                stored.flatten().forEach { files.delete(it.fileName) }
                return@inTransaction FinanceResult.AlreadySaved
            }
            val opIds = handovers.mapIndexed { i, h ->
                stored[i].forEach { photo ->
                    database.evidenceDao().insertAttachment(
                        AttachmentEntity(photo.id, tenantId, BlobPurpose.REMITTANCE_EVIDENCE, photo.fileName, Sha256.hex(photo.bytes),
                            photo.bytes.size.toLong(), "image/jpeg", AttachmentEntity.PENDING, createdAt = h.handedAtMs),
                    )
                }
                enqueue(tenantId, OpTypes.CASH_HANDOVER, FieldOps.CASH_HANDOVER, h.clientId, CashHandoverPayload.serializer(), h.payload, stored[i].map { it.id },
                    replaces = h.replaces)
            }
            FinanceResult.Saved(handovers.first().clientId, opIds.first())
        }.also { if (it is FinanceResult.Saved) onQueued() }
    }

    private suspend fun supports(tenantId: String, capability: String): Boolean =
        db().syncStateDao().get(tenantId)?.supports(capability) == true

    suspend fun fuelEvent(r: FuelEventRequest): FinanceResult {
        val machineId = r.machineId
        val values = when (
            val check = CashRules.fuel(r.eventType, r.litresText, r.unitPriceText, r.currency, machineId, r.meterReadingText, r.supplier, r.note)
        ) {
            is FormCheck.Invalid -> return FinanceResult.Invalid(check.messages)
            is FormCheck.Valid -> check.value
        }
        if (machineId != null && field.machine(machineId) == null) return FinanceResult.Blocked("This machine is not on this device.")
        val payload = FuelEventPayload(
            clientId = r.clientId,
            eventType = r.eventType!!.name,
            litres = DecimalAmount.of(values.litres),
            unitPrice = values.unitPrice?.let(DecimalAmount::of),
            currency = values.currency,
            machineId = machineId,
            meterReading = values.meterReading?.let(DecimalAmount::of),
            supplier = values.supplier,
            occurredAt = IsoTime.format(r.occurredAtMs),
            note = values.note,
        )
        return queue(r.tenantId, OpTypes.FUEL_EVENT, FieldOps.FUEL_EVENT, r.clientId, FuelEventPayload.serializer(), payload)
    }

    private suspend fun alreadySaved(tenantId: String, entityType: String, clientId: String): Boolean =
        db().clientOperationDao().findByEntity(tenantId, entityType, clientId) != null

    private suspend fun <T> queue(
        tenantId: String,
        opType: String,
        entityType: String,
        clientId: String,
        serializer: KSerializer<T>,
        payload: T,
        dependsOn: List<String> = emptyList(),
        replaces: String? = null,
    ): FinanceResult {
        val database = db()
        return database.inTransaction {
            if (alreadySaved(tenantId, entityType, clientId)) return@inTransaction FinanceResult.AlreadySaved
            FinanceResult.Saved(clientId, enqueue(tenantId, opType, entityType, clientId, serializer, payload, emptyList(), dependsOn, replaces))
        }.also { if (it is FinanceResult.Saved) onQueued() }
    }

    private suspend fun <T> enqueue(
        tenantId: String,
        opType: String,
        entityType: String,
        clientId: String,
        serializer: KSerializer<T>,
        payload: T,
        attachmentIds: List<String>,
        dependsOn: List<String> = emptyList(),
        replaces: String? = null,
    ): String = outbox.enqueueOperation(
        tenantId, opType, entityType, clientId, json.encodeToJsonElement(serializer, payload).jsonObject, attachmentIds, dependsOn,
        replaces = replaces,
    )

    private class StoredReceipt(val id: String, val fileName: String, val bytes: ByteArray)
}
