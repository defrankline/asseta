package com.asseta.supervisor.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.asseta.core.sync.data.ResendSources

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.asseta.core.ui.theme.palette
import com.asseta.core.database.AttachmentEntity
import com.asseta.core.database.ClientOperationEntity
import com.asseta.core.database.HeldOwner
import com.asseta.core.database.SyncStateEntity
import com.asseta.core.model.ClientOperationStatus
import com.asseta.core.model.sync.BlobPurpose
import com.asseta.core.sync.data.WaitingReason
import com.asseta.supervisor.FieldGraph
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** One unsynced operation as shown on the sync status screen. */
data class OutboxItem(
    val operation: ClientOperationEntity,
    val title: String,
    val waiting: WaitingReason?,
) {
    /** "Edit and send again" is offered (a conflicted or refused operation whose form exists). */
    val canEdit: Boolean get() = ResendSources.canResend(operation)

    /** "Remove from this phone" is offered (conflicted or refused). */
    val canRemove: Boolean get() = ResendSources.needsAttention(operation)

    /** The problem in plain words (conflicted or refused items); never a raw code or the server's state. */
    val problem: String?
        get() = operation.takeIf { it.status == ClientOperationStatus.CONFLICT || it.status == ClientOperationStatus.FAILED }
            ?.let { FieldTexts.problem(it.errorCode, it.lastError) }
}

/** A conflicted or refused operation that was sent again from this phone or resolved by the office. */
data class ResolvedItem(val operation: ClientOperationEntity, val title: String) {
    val text: String
        get() = FieldTexts.resolution(
            operation.resolutionOutcome, operation.resolutionReason, operation.resolvedByName, operation.resolvedByResend, operation.resentAs != null,
        )
}

data class SyncStatusUi(
    val items: List<OutboxItem> = emptyList(),
    /** Sent again or resolved by the office in the last 7 days. */
    val resolved: List<ResolvedItem> = emptyList(),
    val counts: Map<ClientOperationStatus, Int> = emptyMap(),
    val state: SyncStateEntity? = null,
    val pendingUploads: Int = 0,
    /** Evidence files that can never be uploaded (missing or changed on this phone, refused for good). */
    val failedUploads: List<AttachmentEntity> = emptyList(),
    /** Unsynced work of other accounts on this phone, held until they sign in again (never sent under this user). */
    val held: List<HeldOwner> = emptyList(),
) {
    val unsynced: Int get() = counts.filterKeys { it != ClientOperationStatus.ACKED }.values.sum()
}

class SyncStatusViewModel(private val field: FieldGraph, private val tenantId: String) : ViewModel() {
    val deviceId: String by lazy { field.deviceId }

    val ui: StateFlow<SyncStatusUi> = combine(
        combine(field.repository.observeUnsynced(tenantId), field.repository.observeHeld(tenantId), field.repository.observeResolved(tenantId)) { o, h, r -> Triple(o, h, r) },
        field.repository.observeStatusCounts(tenantId),
        field.repository.observeSyncState(tenantId),
        combine(field.repository.observePendingUploads(tenantId), field.repository.observeFailedUploads(tenantId)) { p, f -> p to f },
    ) { (ops, held, closed), counts, state, (uploads, failed) ->
        val byId = ops.associateBy { it.id }
        val items = ops.map { op ->
            OutboxItem(op, FieldTexts.outboxTitle(op.opType, payload(op)), field.repository.waitingReason(op, byId))
        }
        val resolved = closed.map { ResolvedItem(it, FieldTexts.outboxTitle(it.opType, payload(it))) }
        SyncStatusUi(items, resolved, counts, state, uploads, failed, held)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SyncStatusUi())

    /** "Retry" on a rejected item: queued again and sent on the next sync. */
    fun retry(op: ClientOperationEntity) {
        viewModelScope.launch { if (field.repository.requeue(op.id)) field.scheduler.syncNow() }
    }

    /** "Remove from this phone": hidden here only; the office still sees it and decides. */
    fun remove(op: ClientOperationEntity) {
        viewModelScope.launch { field.repository.removeLocally(op.id) }
    }

    private fun payload(op: ClientOperationEntity): JsonObject? = runCatching { Json.parseToJsonElement(op.payloadJson).jsonObject }.getOrNull()
}

/**
 * Everything not yet synced: rejected and conflicted items (the problem in plain words, with "Edit and send again" and
 * "Remove from this phone"), items held because the subscription is read-only, what is still waiting or being sent, and
 * what was resolved in the last 7 days. [onEdit] opens the item's form prefilled.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SyncStatusScreen(vm: SyncStatusViewModel, syncing: Boolean, onRefresh: () -> Unit, onEdit: (ClientOperationEntity) -> Unit = {}) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    var removing by remember { mutableStateOf<ClientOperationEntity?>(null) }
    removing?.let { op ->
        AlertDialog(
            onDismissRequest = { removing = null },
            text = { Text(FieldTexts.REMOVE_CONFIRM) },
            confirmButton = { TextButton(onClick = { vm.remove(op); removing = null }) { Text(FieldTexts.REMOVE) } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text(FieldTexts.CANCEL) } },
        )
    }
    PullToRefreshBox(isRefreshing = syncing, onRefresh = onRefresh, modifier = Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Section(null) {
                    if (syncing) Busy("Syncing…")
                    LabeledRow("Synced", "${ui.counts[ClientOperationStatus.ACKED] ?: 0}")
                    LabeledRow("Not yet synced", "${ui.unsynced}")
                    LabeledRow("Files waiting to upload", "${ui.pendingUploads}")
                    LabeledRow("Last successful sync", ui.state?.lastSyncAt?.let(LocalTime::format) ?: "Never")
                    ui.state?.nextSyncAt?.takeIf { it > System.currentTimeMillis() }?.let {
                        LabeledRow("Next automatic retry", LocalTime.formatTimeSeconds(it))
                    }
                    ui.state?.offlineGrantUntil?.let { LabeledRow("Offline use allowed until", LocalTime.format(it)) }
                }
            }
            GROUPS.forEach { (title, status, footer) ->
                val items = ui.items.filter { it.operation.status == status }
                if (items.isNotEmpty()) {
                    item(key = "group-$status") {
                        Section("$title (${items.size})", footer = footer) {
                            items.forEach { ItemRow(it, onRetry = vm::retry, onEdit = onEdit, onRemove = { op -> removing = op }) }
                        }
                    }
                }
            }
            if (ui.resolved.isNotEmpty()) {
                item(key = "group-resolved") {
                    Section("${FieldTexts.GROUP_RESOLVED} (${ui.resolved.size})", footer = FieldTexts.RESOLVED_FOOTER) {
                        ui.resolved.forEach { ResolvedRow(it) }
                    }
                }
            }
            ui.held.forEach { held ->
                item(key = "held-${held.ownerSub}") {
                    Section(FieldTexts.heldTitle(held.ownerLabel), footer = FieldTexts.HELD_FOOTER) {
                        Text(FieldTexts.heldCount(held.count), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            if (ui.failedUploads.isNotEmpty()) {
                item(key = "failed-uploads") {
                    Section("Evidence files that cannot be uploaded") {
                        ui.failedUploads.forEach { FailedUploadRow(it) }
                    }
                }
            }
            item {
                Section(null) {
                    Text(
                        "Mzalendo Investment syncs when the app is open and when the connection comes back. Android also syncs in the " +
                            "background about every 15 minutes while a network is available.",
                        style = MaterialTheme.typography.bodySmall, color = palette.secondaryText,
                    )
                    LabeledRow("Device ID", vm.deviceId.take(8))
                }
            }
        }
    }
}

@Composable
private fun ItemRow(
    item: OutboxItem,
    onRetry: (ClientOperationEntity) -> Unit,
    onEdit: (ClientOperationEntity) -> Unit,
    onRemove: (ClientOperationEntity) -> Unit,
) {
    val op = item.operation
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(item.title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            SyncStateLabel(op.status)
        }
        Text(LocalTime.formatSeconds(op.createdAtDevice), style = MaterialTheme.typography.bodySmall, color = palette.secondaryText)
        item.problem?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = palette.offline) }
        item.waiting?.let { Text(FieldTexts.waiting(it, op.opType), style = MaterialTheme.typography.bodySmall, color = palette.secondaryText) }
        if (item.canEdit || item.canRemove || op.status == ClientOperationStatus.FAILED) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                if (item.canEdit) TextButton(onClick = { onEdit(op) }, contentPadding = PaddingValues(0.dp)) { Text(FieldTexts.EDIT_AND_SEND) }
                if (op.status == ClientOperationStatus.FAILED) {
                    TextButton(onClick = { onRetry(op) }, contentPadding = PaddingValues(0.dp)) { Text("Retry") }
                }
                if (item.canRemove) {
                    TextButton(onClick = { onRemove(op) }, contentPadding = PaddingValues(0.dp)) { Text(FieldTexts.REMOVE_FROM_PHONE, color = palette.secondaryText) }
                }
            }
        }
    }
}

@Composable
private fun ResolvedRow(item: ResolvedItem) {
    val op = item.operation
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(item.title, style = MaterialTheme.typography.bodyMedium)
        Text(LocalTime.formatSeconds(op.createdAtDevice), style = MaterialTheme.typography.bodySmall, color = palette.secondaryText)
        Text(item.text, style = MaterialTheme.typography.bodySmall, color = palette.secondaryText)
    }
}

@Composable
private fun FailedUploadRow(file: AttachmentEntity) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(evidenceLabel(file.purpose), style = MaterialTheme.typography.bodyMedium)
        Text(file.lastError.orEmpty(), style = MaterialTheme.typography.bodySmall, color = palette.offline)
    }
}

private fun evidenceLabel(purpose: String) = when (purpose) {
    BlobPurpose.EXPENSE_RECEIPT -> "Receipt photo"
    else -> "Meter photo"
}

private val GROUPS = listOf(
    Triple(FieldTexts.GROUP_REJECTED, ClientOperationStatus.FAILED, FieldTexts.REJECTED_FOOTER),
    Triple(FieldTexts.GROUP_CONFLICTS, ClientOperationStatus.CONFLICT, FieldTexts.CONFLICTS_FOOTER),
    Triple(
        "Held: subscription read-only", ClientOperationStatus.QUARANTINED,
        "Your company's subscription is read-only. These are kept by the server and re-sent automatically after reactivation.",
    ),
    Triple("Waiting to sync", ClientOperationStatus.PENDING, null),
    Triple("Sending", ClientOperationStatus.SENT, null),
)
