package com.asseta.supervisor.ui.finance

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.asseta.core.domain.accountability.CollectionLinkOption
import com.asseta.core.domain.accountability.CollectionLinks
import com.asseta.core.domain.accountability.DepositAccountOption
import com.asseta.core.domain.accountability.LinkablePurchase
import com.asseta.core.domain.accountability.PartialReasonMode
import com.asseta.core.domain.accountability.RemittanceMethod
import com.asseta.core.domain.accountability.RemittanceRequirements
import com.asseta.core.domain.accountability.RemittanceRules
import com.asseta.core.domain.finance.AmountParser
import com.asseta.core.domain.finance.CashRules
import com.asseta.core.domain.finance.CustodyLine
import com.asseta.core.domain.finance.DecimalLimit
import com.asseta.core.domain.finance.FormCheck
import com.asseta.core.domain.finance.FuelEventType
import com.asseta.core.domain.finance.formatMoney
import com.asseta.core.sync.usecase.CashCollectionRequest
import com.asseta.core.sync.usecase.CashHandoverRequest
import com.asseta.core.sync.usecase.FinanceResult
import com.asseta.core.sync.usecase.FuelEventRequest
import com.asseta.core.sync.usecase.RemittanceDetails
import com.asseta.supervisor.capture.CapturedPhoto
import com.asseta.supervisor.ui.accountability.EvidencePhotos
import com.asseta.supervisor.FieldGraph
import com.asseta.supervisor.ui.DateTimeField
import com.asseta.supervisor.ui.LabeledRow
import com.asseta.supervisor.ui.Section
import com.asseta.supervisor.ui.WarningColor
import com.asseta.supervisor.ui.accountability.FieldAccountabilityTexts
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.util.UUID

private val T = FieldAccountabilityTexts

/** Plain text fields of a cash/fuel form (validated by `CashRules` in the use case). */
data class CashForm(
    val kind: String = "", // COLLECTION | HANDOVER | FUEL
    val customerId: String? = null,
    val machineId: String? = null,
    val fuelType: FuelEventType? = FuelEventType.ISSUE,
    val amount: String = "",
    val unitPrice: String = "",
    val meter: String = "",
    val currency: String = "",
    val reference: String = "",
    val supplier: String = "",
    val note: String = "",
    /** When the cash was received / handed over or the fuel event happened (device time, not in the future). */
    val atMs: Long = 0,
    /** Another cash holder (recorders may record for others per tenant policy); null = me. */
    val holderId: String? = null,
    /** Remittance details (REMITTANCE_DETAILS_V1): how and where the money went, with deposit slip photos. */
    val method: RemittanceMethod = RemittanceMethod.BANK_DEPOSIT,
    val depositAccountId: String? = null,
    val photos: List<CapturedPhoto> = emptyList(),
    /** The purchase this collection pays for (id, or an unsynced purchase's client id). */
    val purchaseId: String? = null,
    /** Why part of the balance stays with the holder (DEC-032, full-remittance policy). */
    val partialReason: String = "",
    val partialReasonId: String? = null,
    /** A split handover: [parts] (2 or more) replace the single amount, method, account and photos. */
    val split: Boolean = false,
    val parts: List<HandoverPart> = emptyList(),
)

/** One part of a split handover; [key] is generated once and becomes the part's client id. */
data class HandoverPart(
    val key: String = UUID.randomUUID().toString(),
    val amount: String = "",
    val method: RemittanceMethod = RemittanceMethod.BANK_DEPOSIT,
    val depositAccountId: String? = null,
    val photos: List<CapturedPhoto> = emptyList(),
)

/** What the handover form shows for the remittance details (pure, unit-tested; same rules on iOS). */
object RemittanceForm {
    /** Picker rows: active accounts in the form's currency matching the method. */
    fun accountOptions(accounts: List<DepositAccountOption>, method: RemittanceMethod, currency: String): List<PickerOption> =
        RemittanceRules.accountsFor(accounts, method, currency).map { PickerOption(it.id, it.name, it.subtitle.takeIf { s -> s.isNotEmpty() }) }

    /** Choosing an account sets the method from its type; clearing it keeps the method. */
    fun selectAccount(form: CashForm, accountId: String?, accounts: List<DepositAccountOption>): CashForm {
        val account = accounts.firstOrNull { it.id == accountId }
        return form.copy(depositAccountId = accountId, method = RemittanceMethod.ofAccountType(account?.accountType) ?: form.method)
    }

    /** A new method drops an account of another type. */
    fun selectMethod(form: CashForm, method: RemittanceMethod, accounts: List<DepositAccountOption>): CashForm {
        val account = accounts.firstOrNull { it.id == form.depositAccountId }
        return form.copy(method = method, depositAccountId = form.depositAccountId.takeIf { account == null || account.accountType == method.accountType })
    }

    /** The same two rules for one part of a split handover. */
    fun selectAccount(part: HandoverPart, accountId: String?, accounts: List<DepositAccountOption>): HandoverPart {
        val account = accounts.firstOrNull { it.id == accountId }
        return part.copy(depositAccountId = accountId, method = RemittanceMethod.ofAccountType(account?.accountType) ?: part.method)
    }

    fun selectMethod(part: HandoverPart, method: RemittanceMethod, accounts: List<DepositAccountOption>): HandoverPart {
        val account = accounts.firstOrNull { it.id == part.depositAccountId }
        return part.copy(method = method, depositAccountId = part.depositAccountId.takeIf { account == null || account.accountType == method.accountType })
    }

    fun issues(form: CashForm, req: RemittanceRequirements, accounts: List<DepositAccountOption>): List<String> =
        RemittanceRules.check(req, form.method, form.depositAccountId, accounts.firstOrNull { it.id == form.depositAccountId }, form.currency, form.photos.size)

    fun issues(part: HandoverPart, currency: String, req: RemittanceRequirements, accounts: List<DepositAccountOption>): List<String> =
        RemittanceRules.check(req, part.method, part.depositAccountId, accounts.firstOrNull { it.id == part.depositAccountId }, currency, part.photos.size)

    fun accountLabel(req: RemittanceRequirements): String = if (req.accountRequired) T.REMIT_ACCOUNT else T.REMIT_ACCOUNT_OPTIONAL

    /** The slip photo is required (when the tenant requires it) for bank deposits and mobile money, never for cash to the office. */
    fun photosLabel(req: RemittanceRequirements, method: RemittanceMethod): String =
        if (RemittanceRules.evidenceRequired(req, method)) T.REMIT_PHOTOS else T.REMIT_PHOTOS_OPTIONAL

    // --- Split handover -------------------------------------------------------------------------------------------

    /** Splitting keeps what was typed as part 1 and adds an empty part 2 at the tenant's default method. */
    fun startSplit(form: CashForm, defaultMethod: RemittanceMethod): CashForm = form.copy(
        split = true,
        parts = listOf(HandoverPart(amount = form.amount, method = form.method, depositAccountId = form.depositAccountId, photos = form.photos),
            HandoverPart(method = defaultMethod)),
    )

    /** Back to one part: part 1 becomes the single handover. */
    fun endSplit(form: CashForm): CashForm {
        val first = form.parts.firstOrNull() ?: return form.copy(split = false, parts = emptyList())
        return form.copy(split = false, parts = emptyList(), amount = first.amount, method = first.method, depositAccountId = first.depositAccountId, photos = first.photos)
    }

    fun addPart(form: CashForm, defaultMethod: RemittanceMethod): CashForm = form.copy(parts = form.parts + HandoverPart(method = defaultMethod))

    /** A split keeps at least 2 parts. */
    fun removePart(form: CashForm, index: Int): CashForm =
        if (form.parts.size <= RemittanceRules.MIN_SPLIT_PARTS) form else form.copy(parts = form.parts.filterIndexed { i, _ -> i != index })

    fun editPart(form: CashForm, index: Int, change: (HandoverPart) -> HandoverPart): CashForm =
        form.copy(parts = form.parts.mapIndexed { i, p -> if (i == index) change(p) else p })

    /** What is handed over in all: the split's sum, or the single amount (null while an amount is missing or invalid). */
    fun total(form: CashForm): BigDecimal? =
        if (form.split) RemittanceRules.splitTotal(form.parts.map { AmountParser.valueOrNull(it.amount, DecimalLimit.MONEY) })
        else AmountParser.valueOrNull(form.amount, DecimalLimit.MONEY)

    /** Every part's issues, "Part 2: …" (empty = fine). */
    fun splitIssues(form: CashForm, req: RemittanceRequirements, accounts: List<DepositAccountOption>): List<String> =
        form.parts.flatMapIndexed { i, part -> issues(part, form.currency, req, accounts).map { "${T.splitPartTitle(i + 1)}: $it" } }

    /**
     * One request per part, each with its own client id (the part's key), the same [splitId] and the split total; the
     * partial reason (worked out on the total) goes on every part.
     */
    fun splitRequests(
        tenantId: String,
        splitId: String,
        form: CashForm,
        atMs: Long,
        holderId: String?,
        access: RemittanceAccess,
        mode: PartialReasonMode,
        photoBytes: (CapturedPhoto) -> ByteArray = { it.jpeg },
    ): List<CashHandoverRequest> {
        val total = total(form)
        return form.parts.map { part ->
            CashHandoverRequest(
                tenantId, part.key, part.amount, form.currency, "", form.note, atMs, holderId,
                RemittanceDetails(part.method, part.depositAccountId.takeIf { access.depositAccounts }, part.photos.map(photoBytes), access.requirements),
                partialReason = form.partialReason.takeIf { mode != PartialReasonMode.NONE }.orEmpty(),
                partialReasonId = form.partialReasonId.takeIf { mode != PartialReasonMode.NONE },
                partialReasonRequired = mode == PartialReasonMode.REQUIRED,
                splitId = splitId,
                splitTotal = total,
            )
        }
    }

    /** "Pays for" rows of the customer chosen on the collection form. */
    fun linkOptions(links: List<CollectionLinkOption>): List<PickerOption> = links.map { PickerOption(it.id, it.title, it.subtitle) }

    /** What the collection form may not save yet about its link (empty = fine). */
    fun linkIssue(access: RemittanceAccess, form: CashForm): String? =
        T.COLLECTION_LINK_REQUIRED.takeIf { access.linkRequired && form.purchaseId == null }

    /** Valid when the reason is optional and left empty, or at least 3 characters. */
    fun partialReasonOk(mode: PartialReasonMode, reason: String): Boolean =
        if (mode == PartialReasonMode.NONE || (mode == PartialReasonMode.OPTIONAL && reason.isBlank())) true else RemittanceRules.partialReasonValid(reason)
}

/** Wording of the cash and fuel forms shared with iOS. */
object CashTexts {
    fun fuelType(type: FuelEventType): String = when (type) {
        FuelEventType.PURCHASE -> "Purchase"
        FuelEventType.ISSUE -> "Issue"
        FuelEventType.USAGE -> "Usage"
    }

    fun fuelExplanation(type: FuelEventType?): String = when (type) {
        FuelEventType.PURCHASE -> "Fuel bought into stock. Record the money spent as an expense too."
        FuelEventType.ISSUE -> "Fuel given to a machine from stock."
        FuelEventType.USAGE, null -> "Fuel a machine consumed (no price)."
    }

    /** "Cost: X CUR" for priced fuel events when litres, price and currency are all valid; else null. */
    fun fuelCost(type: FuelEventType?, litres: String, unitPrice: String, currency: String): String? {
        if (type == FuelEventType.USAGE || type == null || currency.length != 3) return null
        val l = AmountParser.valueOrNull(litres, DecimalLimit.LITRES) ?: return null
        val p = AmountParser.valueOrNull(unitPrice, DecimalLimit.MONEY, allowZero = true) ?: return null
        return "Cost: ${formatMoney(CashRules.fuelCost(l, p).stripTrailingZeros().let { if (it.scale() < 0) it.setScale(0) else it }, currency)}"
    }
}

/**
 * [enabled]: the server announced REMITTANCE_DETAILS_V1; [requirements]: the tenant's CASH_CUSTODY requirements;
 * [depositAccounts]: the account picker is on; [linkOffered] / [linkRequired]: "Pays for" on a collection (CASH_DETAILS_V2);
 * [partial]: the full-remittance policy applies, so the handover asks why part of the balance stays.
 */
data class RemittanceAccess(
    val enabled: Boolean,
    val requirements: RemittanceRequirements,
    val depositAccounts: Boolean = true,
    val linkOffered: Boolean = false,
    val linkRequired: Boolean = false,
    val partial: Boolean = false,
)

/** Collection, handover and fuel forms share one view model; the client id is generated once per visit. */
class CashFormViewModel(
    private val field: FieldGraph,
    private val tenantId: String,
    kind: String,
    private val permissions: Set<String> = emptySet(),
    /** "Edit and send again" on a conflicted or refused collection / handover: prefilled from it, replaced on save. */
    private val resendOf: String? = null,
) : ViewModel() {
    /** The server's problem with the record being sent again, in plain words (null on a new record). */
    val problem = MutableStateFlow<String?>(null)
    private var prefilled = false
    private val clientId = UUID.randomUUID().toString()
    /** Shared by every part of a split handover (generated once per visit). */
    private val splitId = UUID.randomUUID().toString()
    val form = MutableStateFlow(CashForm(kind = kind, atMs = field.clock.nowMs()))
    val save = MutableStateFlow(SaveState())
    private val repo = field.financeRepository

    val customers: StateFlow<List<PickerOption>> = repo.observeCustomers(tenantId)
        .map { list -> list.map { PickerOption(it.id, it.name, it.code, it.contactName) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val machines: StateFlow<List<PickerOption>> = repo.observeMachines(tenantId)
        .map { list -> list.map { PickerOption(it.id, it.assetCode, it.name) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** "Your cash" on the handover form: the estimated cash in hand per currency. */
    val custody: StateFlow<List<CustodyLine>> = repo.observeCashView(tenantId).map { it.lines }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Company deposit accounts saved from sync (picker filters active ones of the form's currency and method). */
    val depositAccounts: StateFlow<List<DepositAccountOption>> = repo.observeDepositAccounts(tenantId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Whether the server takes remittance details, and the tenant's requirements on them. */
    val remittance = MutableStateFlow(RemittanceAccess(false, RemittanceRequirements()))

    /** The method a handover (and each new part) starts with: the tenant's default, bank deposit when not set. */
    var defaultMethod: RemittanceMethod = RemittanceMethod.BANK_DEPOSIT
        private set

    /** "Pays for" options of the chosen customer: cached open purchases and this phone's unsynced ones. */
    val purchaseLinks: StateFlow<List<CollectionLinkOption>> = combine(
        field.accountability.cache, repo.observeUnsyncedPurchases(tenantId), form.map { it.customerId }.distinctUntilChanged(),
    ) { cache, unsynced, customer ->
        CollectionLinks.options(
            customer, cache.purchases.map { LinkablePurchase(it.id, it.purchaseNumber, it.customerId, it.status, it.totals.remaining, it.clientId) }, unsynced,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** The tenant's reasons for leaving part of the balance (cached on the phone). */
    val partialReasons: StateFlow<List<PickerOption>> = field.accountability.cache.map { c -> c.partialReasons.map { PickerOption(it.id, it.label, it.description) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** The cash holders a recorder may record for (empty unless the tenant policy allows it). */
    val holders = MutableStateFlow<List<PickerOption>>(emptyList())
    val me = MutableStateFlow<String?>(null)

    init {
        viewModelScope.launch { repo.baseCurrency(tenantId)?.let { c -> form.update { if (prefilled && it.currency.isNotEmpty()) it else it.copy(currency = c) } } }
        resendOf?.let { id ->
            viewModelScope.launch {
                val source = field.resend.load(id) ?: return@launch
                problem.value = com.asseta.supervisor.ui.FieldTexts.problem(source.errorCode, source.operation.lastError)
                prefilled = true
                form.update { f ->
                    if (f.kind == COLLECTION) com.asseta.supervisor.ui.ResendPrefill.cashCollection(source.payload, f)
                    else com.asseta.supervisor.ui.ResendPrefill.cashHandover(source.payload, com.asseta.supervisor.ui.ResendPrefill.photos(source.photos), f)
                }
            }
        }
        viewModelScope.launch {
            me.value = field.accountability.myStaffId(tenantId)
            val access = field.accountability.access(tenantId, permissions)
            remittance.value = RemittanceAccess(access.remittanceDetails, access.remittanceRequirements, access.depositAccounts,
                access.collectionLink, access.collectionLinkRequired, access.partialReason)
            defaultMethod = access.defaultRemittanceMethod
            form.update { f -> if (!prefilled && f.depositAccountId == null && !f.split) f.copy(method = defaultMethod) else f }
            if (access.recordForOthers) {
                holders.value = com.asseta.supervisor.ui.accountability.custodianOptions(field.accountability.cache.value.custodians, me.value)
            }
        }
    }

    private fun holder(): String? = form.value.holderId?.takeIf { holders.value.isNotEmpty() && it != me.value }

    /** Whether the handover asks why part of the cash stays: the phone's estimate against the total handed over. */
    fun partialMode(): PartialReasonMode {
        val f = form.value
        return RemittanceRules.partialReasonMode(remittance.value.partial, holder() != null, balance(), RemittanceForm.total(f))
    }

    /** The phone's estimate of my cash in the form's currency (null = unknown). */
    fun balance(): BigDecimal? = form.value.let { f -> custody.value.firstOrNull { it.currency.equals(f.currency, ignoreCase = true) }?.estimatedInHand }

    /** Choosing another customer drops a purchase of the previous one. */
    fun selectCustomer(id: String?) = edit { it.copy(customerId = id, purchaseId = null) }

    fun edit(change: (CashForm) -> CashForm) {
        form.update(change)
        save.update { it.copy(messages = emptyList()) }
    }

    fun save() {
        if (save.value.saving || save.value.saved) return
        viewModelScope.launch {
            save.update { it.copy(saving = true, messages = emptyList()) }
            val f = form.value
            val at = f.atMs.coerceAtMost(field.clock.nowMs())
            val result: FinanceResult = when (f.kind) {
                COLLECTION -> field.finance.cashCollection(
                    CashCollectionRequest(tenantId, clientId, f.customerId, f.amount, f.currency, f.reference, f.note, at, holder(),
                        purchaseId = f.purchaseId, purchaseOperationId = purchaseLinks.value.firstOrNull { it.id == f.purchaseId }?.operationId,
                        linkRequired = remittance.value.linkRequired, replaces = resendOf),
                )
                HANDOVER if f.split -> field.finance.cashHandoverSplit(
                    // Sent again as a split: the first part replaces the old record.
                    RemittanceForm.splitRequests(tenantId, splitId, f, at, holder(), remittance.value, partialMode())
                        .mapIndexed { i, part -> if (i == 0) part.copy(replaces = resendOf) else part },
                )
                HANDOVER -> {
                    val r = remittance.value
                    val details = if (r.enabled) RemittanceDetails(f.method, f.depositAccountId, f.photos.map { it.jpeg }, r.requirements) else null
                    val mode = partialMode()
                    field.finance.cashHandover(
                        CashHandoverRequest(tenantId, clientId, f.amount, f.currency, "", f.note, at, holder(), details,
                            partialReason = f.partialReason.takeIf { mode != PartialReasonMode.NONE }.orEmpty(),
                            partialReasonId = f.partialReasonId.takeIf { mode != PartialReasonMode.NONE },
                            partialReasonRequired = mode == PartialReasonMode.REQUIRED, replaces = resendOf),
                    )
                }
                else -> field.finance.fuelEvent(
                    FuelEventRequest(tenantId, clientId, f.fuelType, f.amount, f.unitPrice, f.currency, f.machineId,
                        f.meter, if (f.fuelType == FuelEventType.PURCHASE) f.supplier else "", f.note, at),
                )
            }
            save.update { it.after(result) }
        }
    }

    fun onPhotoError(message: String) = save.update { it.copy(messages = listOf("The photo could not be saved: $message")) }

    companion object {
        const val COLLECTION = "COLLECTION"
        const val HANDOVER = "HANDOVER"
        const val FUEL = "FUEL"
    }
}

@Composable
fun CashFormScreen(vm: CashFormViewModel, onDone: () -> Unit) {
    val form by vm.form.collectAsStateWithLifecycle()
    val save by vm.save.collectAsStateWithLifecycle()
    val customers by vm.customers.collectAsStateWithLifecycle()
    val machines by vm.machines.collectAsStateWithLifecycle()
    val custody by vm.custody.collectAsStateWithLifecycle()
    val holders by vm.holders.collectAsStateWithLifecycle()
    val me by vm.me.collectAsStateWithLifecycle()
    val accounts by vm.depositAccounts.collectAsStateWithLifecycle()
    val remittance by vm.remittance.collectAsStateWithLifecycle()
    val links by vm.purchaseLinks.collectAsStateWithLifecycle()
    val partialReasons by vm.partialReasons.collectAsStateWithLifecycle()
    val problem by vm.problem.collectAsStateWithLifecycle()
    val editable = !save.saved && !save.saving
    // Recorders may record for another cash holder when the company allows it (operators hold cash without a login).
    val holderPicker: @Composable () -> Unit = {
        if (holders.isNotEmpty()) {
            SearchablePickerField(FieldAccountabilityTexts.CASH_HOLDER, holders, form.holderId ?: me, { id -> vm.edit { it.copy(holderId = id) } },
                emptyText = FieldAccountabilityTexts.CUSTODIANS_EMPTY, enabled = editable)
        }
    }
    val now = System.currentTimeMillis()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        problem?.let { com.asseta.supervisor.ui.NoticeCard(com.asseta.supervisor.ui.FieldTexts.RESEND_TITLE, it, isError = true) }
        when (form.kind) {
            CashFormViewModel.COLLECTION -> {
                Section(null) {
                    SearchablePickerField("Customer", customers, form.customerId, { id -> vm.selectCustomer(id) },
                        emptyText = "Customers appear here after a sync.", enabled = editable)
                    holderPicker()
                    if (remittance.linkOffered) {
                        SearchablePickerField(if (remittance.linkRequired) T.COLLECTION_LINK else T.COLLECTION_LINK_OPTIONAL, RemittanceForm.linkOptions(links), form.purchaseId,
                            { id -> vm.edit { it.copy(purchaseId = id) } }, noneLabel = T.COLLECTION_LINK_NONE.takeIf { !remittance.linkRequired },
                            emptyText = T.COLLECTION_LINK_EMPTY, enabled = editable)
                        Text(T.COLLECTION_LINK_FOOTER, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Section(null, footer = "The cash is added to your custody once the server accepts it. The office verifies it later.") {
                    DecimalField("Amount", form.amount, { v -> vm.edit { it.copy(amount = v) } }, editable)
                    TextInput("Currency", form.currency, { v -> vm.edit { it.copy(currency = v.uppercase().take(3)) } }, editable)
                    TextInput("Receipt / reference number (optional)", form.reference, { v -> vm.edit { it.copy(reference = v) } }, editable)
                    DateTimeField("Received", form.atMs, { v -> vm.edit { it.copy(atMs = v) } }, editable, notAfter = now)
                    TextInput("Note (optional)", form.note, { v -> vm.edit { it.copy(note = v) } }, editable, singleLine = false)
                }
                val linkIssue = RemittanceForm.linkIssue(remittance, form)
                linkIssue?.takeIf { form.customerId != null && form.amount.isNotEmpty() && save.messages.isEmpty() }?.let { Section(null) { Text(it, color = WarningColor) } }
                SaveSection(save, vm::save, onDone, enabled = form.customerId != null && form.amount.isNotEmpty() && linkIssue == null)
            }
            CashFormViewModel.HANDOVER -> {
                if (custody.isNotEmpty()) {
                    Section("Your cash") {
                        custody.forEach { LabeledRow(it.currency, it.estimatedInHand.plainText()) }
                    }
                }
                val details = remittance.enabled
                val req = remittance.requirements
                val split = details && form.split
                Section(null, footer = "Your custody goes down only when finance verifies the handover.") {
                    holderPicker()
                    if (!split) DecimalField("Amount handed over", form.amount, { v -> vm.edit { it.copy(amount = v) } }, editable)
                    TextInput("Currency", form.currency, { v -> vm.edit { it.copy(currency = v.uppercase().take(3)) } }, editable)
                    DateTimeField("Handed over", form.atMs, { v -> vm.edit { it.copy(atMs = v) } }, editable, notAfter = now)
                    TextInput("Note (who received it…)", form.note, { v -> vm.edit { it.copy(note = v) } }, editable, singleLine = false)
                }
                var issues = emptyList<String>()
                if (details && !split) {
                    Section(T.REMIT_METHOD) {
                        SegmentedChoice(RemittanceMethod.entries, form.method, T::remitMethod,
                            { m -> vm.edit { RemittanceForm.selectMethod(it, m, accounts) } }, editable)
                        if (remittance.depositAccounts) {
                            SearchablePickerField(RemittanceForm.accountLabel(req), RemittanceForm.accountOptions(accounts, form.method, form.currency),
                                form.depositAccountId, { id -> vm.edit { RemittanceForm.selectAccount(it, id, accounts) } },
                                noneLabel = T.REMIT_ACCOUNT_NONE, emptyText = T.REMIT_ACCOUNTS_EMPTY, enabled = editable)
                        }
                    }
                    EvidencePhotos(form.photos, { p -> vm.edit { it.copy(photos = it.photos + p) } },
                        { i -> vm.edit { it.copy(photos = it.photos.filterIndexed { j, _ -> j != i }) } }, vm::onPhotoError, editable,
                        title = RemittanceForm.photosLabel(req, form.method), footer = T.REMIT_PHOTOS_FOOTER, photograph = T.REMIT_PHOTOGRAPH,
                        addPhoto = T.REMIT_ADD_PHOTO, remove = T.REMIT_REMOVE_PHOTO)
                    Section(null, footer = T.SPLIT_FOOTER) {
                        TextButton(onClick = { vm.edit { RemittanceForm.startSplit(it, vm.defaultMethod) } }, enabled = editable) { Text(T.SPLIT_START) }
                    }
                    issues = RemittanceForm.issues(form, req, accounts)
                    if (issues.isNotEmpty() && save.messages.isEmpty() && form.amount.isNotEmpty()) Section(null) { issues.forEach { Text(it, color = WarningColor) } }
                }
                if (split) {
                    form.parts.forEachIndexed { index, part ->
                        Section(T.splitPartTitle(index + 1)) {
                            DecimalField(T.SPLIT_AMOUNT, part.amount, { v -> vm.edit { RemittanceForm.editPart(it, index) { p -> p.copy(amount = v) } } }, editable)
                            SegmentedChoice(RemittanceMethod.entries, part.method, T::remitMethod,
                                { m -> vm.edit { RemittanceForm.editPart(it, index) { p -> RemittanceForm.selectMethod(p, m, accounts) } } }, editable)
                            if (remittance.depositAccounts) {
                                SearchablePickerField(RemittanceForm.accountLabel(req), RemittanceForm.accountOptions(accounts, part.method, form.currency),
                                    part.depositAccountId, { id -> vm.edit { RemittanceForm.editPart(it, index) { p -> RemittanceForm.selectAccount(p, id, accounts) } } },
                                    noneLabel = T.REMIT_ACCOUNT_NONE, emptyText = T.REMIT_ACCOUNTS_EMPTY, enabled = editable)
                            }
                            EvidencePhotos(part.photos, { ph -> vm.edit { RemittanceForm.editPart(it, index) { p -> p.copy(photos = p.photos + ph) } } },
                                { i -> vm.edit { RemittanceForm.editPart(it, index) { p -> p.copy(photos = p.photos.filterIndexed { j, _ -> j != i }) } } },
                                vm::onPhotoError, editable, title = RemittanceForm.photosLabel(req, part.method), footer = T.REMIT_PHOTOS_FOOTER,
                                photograph = T.REMIT_PHOTOGRAPH, addPhoto = T.REMIT_ADD_PHOTO, remove = T.REMIT_REMOVE_PHOTO, inline = true)
                            if (form.parts.size > RemittanceRules.MIN_SPLIT_PARTS) {
                                TextButton(onClick = { vm.edit { RemittanceForm.removePart(it, index) } }, enabled = editable) { Text(T.SPLIT_REMOVE, color = WarningColor) }
                            }
                        }
                    }
                    val total = RemittanceForm.total(form)
                    Section(null) {
                        TextButton(onClick = { vm.edit { RemittanceForm.addPart(it, vm.defaultMethod) } }, enabled = editable) { Text(T.SPLIT_ADD) }
                        LabeledRow(T.SPLIT_TOTAL, total?.let { formatMoney(it, form.currency) } ?: "—")
                        RemittanceRules.remainingInHand(vm.balance(), total)?.let { LabeledRow(T.SPLIT_REMAINS, formatMoney(it, form.currency)) }
                        TextButton(onClick = { vm.edit { RemittanceForm.endSplit(it) } }, enabled = editable) { Text(T.SPLIT_END) }
                    }
                    issues = RemittanceForm.splitIssues(form, req, accounts)
                    if (issues.isNotEmpty() && save.messages.isEmpty() && total != null) Section(null) { issues.forEach { Text(it, color = WarningColor) } }
                }
                val hasAmount = if (split) RemittanceForm.total(form) != null else form.amount.isNotEmpty()
                val partialMode = vm.partialMode()
                if (partialMode != PartialReasonMode.NONE) {
                    val balance = custody.firstOrNull { it.currency.equals(form.currency, ignoreCase = true) }?.estimatedInHand?.plainText().orEmpty()
                    Section(T.HANDOVER_PARTIAL_TITLE, footer = if (partialMode == PartialReasonMode.REQUIRED) T.handoverPartialFooter(balance, form.currency) else T.HANDOVER_PARTIAL_FOOTER_OTHER) {
                        if (partialReasons.isNotEmpty()) {
                            SearchablePickerField(T.HANDOVER_PARTIAL_CATEGORY, partialReasons, form.partialReasonId, { id -> vm.edit { it.copy(partialReasonId = id) } },
                                noneLabel = T.HANDOVER_PARTIAL_CATEGORY_NONE, enabled = editable)
                        }
                        TextInput(if (partialMode == PartialReasonMode.REQUIRED) T.HANDOVER_PARTIAL_REASON else T.HANDOVER_PARTIAL_REASON_OPTIONAL, form.partialReason,
                            { v -> vm.edit { it.copy(partialReason = v.take(1000)) } }, editable, singleLine = false)
                    }
                }
                val partialOk = RemittanceForm.partialReasonOk(partialMode, form.partialReason)
                if (!partialOk && save.messages.isEmpty() && hasAmount) Section(null) { Text(T.HANDOVER_PARTIAL_ERROR, color = WarningColor) }
                SaveSection(save, vm::save, onDone, enabled = hasAmount && issues.isEmpty() && partialOk)
            }
            else -> FuelFields(vm, form, save, machines, editable, now, onDone)
        }
    }
}

@Composable
private fun FuelFields(
    vm: CashFormViewModel,
    form: CashForm,
    save: SaveState,
    machines: List<PickerOption>,
    editable: Boolean,
    now: Long,
    onDone: () -> Unit,
) {
    SegmentedChoice(FuelEventType.entries, form.fuelType, CashTexts::fuelType, { t -> vm.edit { it.copy(fuelType = t) } }, editable)
    Section(null, footer = CashTexts.fuelExplanation(form.fuelType)) {
        DecimalField("Litres", form.amount, { v -> vm.edit { it.copy(amount = v) } }, editable)
        if (form.fuelType != FuelEventType.USAGE) {
            DecimalField("Price per litre", form.unitPrice, { v -> vm.edit { it.copy(unitPrice = v) } }, editable)
            TextInput("Currency", form.currency, { v -> vm.edit { it.copy(currency = v.uppercase().take(3)) } }, editable)
            CashTexts.fuelCost(form.fuelType, form.amount, form.unitPrice, form.currency)?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (form.fuelType == FuelEventType.PURCHASE) {
            TextInput("Supplier (optional)", form.supplier, { v -> vm.edit { it.copy(supplier = v) } }, editable)
        }
        DateTimeField("When", form.atMs, { v -> vm.edit { it.copy(atMs = v) } }, editable, notAfter = now)
    }
    Section("Machine") {
        SearchablePickerField(
            "Machine", machines, form.machineId, { id -> vm.edit { it.copy(machineId = id) } },
            noneLabel = if (form.fuelType == FuelEventType.PURCHASE) "No machine (stock)" else null, enabled = editable,
        )
        DecimalField("Meter reading (optional)", form.meter, { v -> vm.edit { it.copy(meter = v) } }, editable)
    }
    Section(null) { TextInput("Note (optional)", form.note, { v -> vm.edit { it.copy(note = v) } }, editable, singleLine = false) }
    val issues = CashRules.fuel(form.fuelType, form.amount, form.unitPrice, form.currency, form.machineId, form.meter, form.supplier, form.note)
    val visible = (issues as? FormCheck.Invalid)?.messages.orEmpty().filterNot { it.startsWith("Enter the") }
    if (visible.isNotEmpty() && save.messages.isEmpty()) Section(null) { visible.forEach { Text(it, color = WarningColor) } }
    SaveSection(save, vm::save, onDone, enabled = issues is FormCheck.Valid)
}

/** Plain digits for amounts (never localized grouping, which could be misread). */
fun BigDecimal.plainText(): String = stripTrailingZeros().let { if (it.scale() < 0) it.setScale(0) else it }.toPlainString()
