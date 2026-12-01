package com.asseta.supervisor.ui.accountability

import android.Manifest
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.LaunchedEffect
import com.asseta.core.ui.shell.ChoiceChip
import com.asseta.core.ui.shell.PrimaryAction
import com.asseta.core.ui.shell.SectionLabel
import com.asseta.core.ui.shell.ShellCard
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.asseta.core.domain.accountability.AccountabilityMessages
import com.asseta.core.domain.accountability.AccountabilityRules
import com.asseta.core.domain.accountability.FieldAccess
import com.asseta.core.domain.accountability.HoursPayments
import com.asseta.core.domain.accountability.HoursPriceBook
import com.asseta.core.domain.accountability.HoursPricing
import com.asseta.core.domain.accountability.HoursSaleDraft
import com.asseta.core.domain.accountability.HoursSalePrice
import com.asseta.core.domain.accountability.PaymentLine
import com.asseta.core.domain.accountability.PaymentMethod
import com.asseta.core.domain.finance.FormCheck
import com.asseta.core.domain.forms.FormLeave
import com.asseta.core.domain.forms.LeaveAction
import com.asseta.core.model.sync.CustodianDto
import com.asseta.core.model.sync.FieldHoursPurchaseDto
import com.asseta.core.sync.data.FieldAccountabilityCache
import com.asseta.core.sync.data.RetentionResult
import com.asseta.core.sync.usecase.CashAckRequest
import com.asseta.core.sync.usecase.CashTransferRequest
import com.asseta.core.sync.usecase.HoursSaleRequest
import com.asseta.core.sync.usecase.HoursTransferRequest
import com.asseta.core.sync.usecase.RetentionRequest
import com.asseta.core.ui.theme.palette
import com.asseta.supervisor.FieldGraph
import com.asseta.supervisor.capture.CameraCapture
import com.asseta.supervisor.capture.CapturedPhoto
import com.asseta.supervisor.capture.MeterOcr
import com.asseta.supervisor.capture.PermissionRationale
import com.asseta.supervisor.capture.hasAllPermissions
import com.asseta.supervisor.ui.DateTimeField
import com.asseta.supervisor.ui.DiscardDialog
import com.asseta.supervisor.ui.GuardLeave
import com.asseta.supervisor.ui.EmptyState
import com.asseta.supervisor.ui.FormSaveAction
import com.asseta.supervisor.ui.LabeledRow
import com.asseta.supervisor.ui.LocalTime
import com.asseta.supervisor.ui.NoticeCard
import com.asseta.supervisor.ui.Section
import com.asseta.supervisor.ui.WarningColor
import com.asseta.supervisor.ui.finance.DecimalField
import com.asseta.supervisor.ui.finance.PickerOption
import com.asseta.supervisor.ui.finance.SaveSection
import com.asseta.supervisor.ui.finance.SaveState
import com.asseta.supervisor.ui.finance.SearchablePickerField
import com.asseta.supervisor.ui.finance.SegmentedChoice
import com.asseta.supervisor.ui.finance.TextInput
import com.asseta.supervisor.ui.finance.after
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

private val T = FieldAccountabilityTexts

/** Cash holders as picker options; [me] is listed first as "Me". */
fun custodianOptions(custodians: List<CustodianDto>, me: String?): List<PickerOption> {
    val mine = listOfNotNull(me?.let { PickerOption(it, T.ME, custodians.firstOrNull { c -> c.staffMemberId == it }?.fullName) })
    return mine + custodians.filter { it.staffMemberId != me }.sortedBy { it.fullName.lowercase() }
        .map { PickerOption(it.staffMemberId, it.fullName, it.employeeCode) }
}

/** Purchases with hours left, as picker options ("HP-2026-00012 · 12.5 h left", customer below). */
fun purchaseOptions(purchases: List<FieldHoursPurchaseDto>): List<PickerOption> = purchases.map {
    PickerOption(it.id, T.purchaseOption(it.purchaseNumber, it.totals.remaining), it.customerName, it.purchaseNumber)
}

/** Base for the accountability forms: the user's access (capabilities + permissions + saved policies) and saved data. */
abstract class AccountabilityFormViewModel(protected val field: FieldGraph, protected val tenantId: String, protected val permissions: Set<String>) : ViewModel() {
    protected val clientId: String = UUID.randomUUID().toString()
    private val _access = MutableStateFlow<FieldAccess?>(null)
    val access: StateFlow<FieldAccess?> = _access.asStateFlow()
    val cache: StateFlow<FieldAccountabilityCache> = field.accountability.cache
    protected val _save = MutableStateFlow(SaveState())
    val save: StateFlow<SaveState> = _save.asStateFlow()
    private val _me = MutableStateFlow<String?>(null)
    val me: StateFlow<String?> = _me.asStateFlow()

    init {
        viewModelScope.launch {
            _me.value = field.accountability.myStaffId(tenantId)
            _access.value = field.accountability.access(tenantId, permissions)
            // Fresh lists when online; the saved copy keeps the form usable offline.
            if (field.accountability.refresh(tenantId, permissions)) _access.value = field.accountability.access(tenantId, permissions)
        }
    }

    protected fun saving(): Boolean {
        if (_save.value.saving || _save.value.saved) return true
        _save.update { it.copy(saving = true, messages = emptyList()) }
        return false
    }
}

// --- Sell customer hours -----------------------------------------------------------------------------------------

data class HoursSaleForm(
    val walkIn: Boolean = false,
    val customerId: String? = null,
    val walkInName: String = "",
    val walkInPhone: String = "",
    val machineId: String? = null,
    val hours: String = "",
    /** Payment lines as typed; opens with one Cash line that follows the total; none = not paid yet. */
    val payments: List<PaymentLine> = HoursPayments.opening(),
    val note: String = "",
    val holderId: String? = null,
    /** Photos per payment line, by line index (a line without photos may have no entry yet). */
    val photos: List<List<CapturedPhoto>> = emptyList(),
) {
    /** The sale as typed. */
    fun draft(): HoursSaleDraft = HoursSaleDraft(walkIn, customerId, walkInName, walkInPhone, machineId, hours, payments, note)

    fun line(index: Int, change: (PaymentLine) -> PaymentLine) = copy(payments = payments.mapIndexed { i, l -> if (i == index) change(l) else l })

    fun photosOf(index: Int): List<CapturedPhoto> = photos.getOrNull(index).orEmpty()

    /** The sale total on this phone for what is entered so far. */
    fun price(book: HoursPriceBook): HoursSalePrice = HoursPricing.price(book, machineId, customerId, walkIn, hours)

    /** A line not typed into yet keeps the total's amount ([HoursPayments.follow]). */
    fun following(book: HoursPriceBook) = copy(payments = HoursPayments.follow(payments, price(book)))

    fun photos(index: Int, change: (List<CapturedPhoto>) -> List<CapturedPhoto>) =
        copy(photos = payments.indices.map { i -> if (i == index) change(photosOf(i)) else photosOf(i) })
}

/**
 * The hours sale form. [resendOf]: "Edit and send again" on a conflicted or refused sale: the form opens prefilled from
 * it with the problem on top, and saving queues a new sale (new ids) that replaces it.
 */
class HoursSaleViewModel(field: FieldGraph, tenantId: String, permissions: Set<String>, private val resendOf: String? = null) :
    AccountabilityFormViewModel(field, tenantId, permissions) {
    val form = MutableStateFlow(HoursSaleForm())
    /** Synced customers; walk-ins already on record are marked and never sold on credit. */
    private val customerList: StateFlow<List<com.asseta.core.sync.data.CustomerOption>> = field.financeRepository.observeCustomers(tenantId)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val customers: StateFlow<List<PickerOption>> = customerList
        .map { list -> list.map { PickerOption(it.id, T.customerOption(it.name, it.walkIn), it.code, it.contactName) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    /** The server's problem with the sale being sent again, in plain words (null on a new sale). */
    private val _problem = MutableStateFlow<String?>(null)
    val problem: StateFlow<String?> = _problem.asStateFlow()
    val machines: StateFlow<List<PickerOption>> = field.financeRepository.observeMachines(tenantId)
        .map { list -> list.map { PickerOption(it.id, it.assetCode, it.name) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    /** Machine rates and customer discounts saved from sync: the total shows as the hours are typed, offline. */
    val prices: StateFlow<HoursPriceBook> = field.financeRepository.observeHoursPrices(tenantId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HoursPriceBook())

    init {
        // The opening Cash line follows the total as the prices arrive or change.
        viewModelScope.launch { prices.collect { book -> form.update { it.following(book) } } }
        resendOf?.let { id ->
            viewModelScope.launch {
                val source = field.resend.load(id) ?: return@launch
                _problem.value = com.asseta.supervisor.ui.FieldTexts.problem(source.errorCode, source.operation.lastError)
                val lines = source.salePhotoLines().map(com.asseta.supervisor.ui.ResendPrefill::photos)
                form.value = com.asseta.supervisor.ui.ResendPrefill.hoursSale(source.payload, lines)
            }
        }
    }

    /** Whether [customerId] is a walk-in already on record (sync `kind` WALK_IN). */
    fun isWalkInCustomer(customerId: String?): Boolean = customerId != null && customerList.value.any { it.id == customerId && it.walkIn }

    /** The draft to check and save (an existing walk-in customer is never sold on credit). */
    @Suppress("UNUSED_PARAMETER")
    fun draft(f: HoursSaleForm = form.value, a: FieldAccess? = access.value): HoursSaleDraft =
        f.draft().copy(customerWalkIn = !f.walkIn && isWalkInCustomer(f.customerId))

    /** Choosing a customer; a walk-in already on record never buys on credit, so a credit line turns back into cash. */
    fun selectCustomer(id: String?) = edit { f ->
        val walkIn = isWalkInCustomer(id)
        f.copy(customerId = id, payments = if (walkIn) f.payments.map { l -> if (l.method == PaymentMethod.CREDIT) l.copy(method = PaymentMethod.CASH) else l } else f.payments)
    }

    fun edit(change: (HoursSaleForm) -> HoursSaleForm) {
        form.update { change(it).following(prices.value) }
        _save.update { it.copy(messages = emptyList()) }
    }

    fun onPhotoError(message: String) = _save.update { it.copy(messages = listOf("The photo could not be saved: $message")) }

    /** Leaving was asked with entered data: "Discard this sale?" is shown. */
    val confirmDiscard = MutableStateFlow(false)

    /** Leaving (system Back, the bar's Back) with entered data asks first; true when handled here (stay). */
    fun onLeave(): Boolean {
        val f = form.value
        val entered = FormLeave.saleEntered(f.draft(), f.photos.sumOf { it.size }, f.holderId != null)
        return when (FormLeave.decide(_save.value.saving, _save.value.saved, entered)) {
            LeaveAction.LEAVE -> false
            LeaveAction.STAY -> true
            LeaveAction.ASK -> { confirmDiscard.value = true; true }
        }
    }

    fun keepEditing() { confirmDiscard.value = false }

    /** A new payment line: cash, its amount set once to what is still owed (when the total is known). */
    fun addPayment() = edit { f ->
        if (f.payments.size >= HoursPayments.MAX) return@edit f
        f.copy(payments = f.payments + HoursPayments.newLine(f.payments, f.price(prices.value)))
    }

    /** Removes the line and its photos. */
    fun removePayment(index: Int) = edit { f ->
        f.copy(payments = f.payments.filterIndexed { i, _ -> i != index }, photos = f.photos.filterIndexed { i, _ -> i != index })
    }

    fun save() {
        if (saving()) return
        val f = form.value
        val a = access.value
        viewModelScope.launch {
            val result = field.accountabilityCapture.hoursSale(
                HoursSaleRequest(
                    tenantId, clientId, draft(f, a), walkInAllowed = a?.walkIn == true,
                    cashHolderId = f.holderId?.takeIf { a?.recordForOthers == true && it != me.value },
                    // No received date/time on the form (design SellHours): the lines are received now.
                    receivedAtMs = field.clock.nowMs(),
                    paymentEvidence = f.payments.indices.map { i -> f.photosOf(i).map { it.jpeg } },
                    noncashAllowed = a?.noncashPayments == true,
                    creditAllowed = a?.creditSales == true,
                    replaces = resendOf,
                ),
            )
            _save.update { it.after(result) }
        }
    }
}

/**
 * Sell hours (approved design SellHours): registered or walk-in customer, machine, hours with the live total, then the
 * payment lines (Cash by default, Bank and Mobile money per policy, Credit for registered customers when allowed), and
 * "Save sale". No job is created; queued offline as HOURS_PURCHASE.
 */
@Composable
fun HoursSaleScreen(vm: HoursSaleViewModel, onDone: () -> Unit) {
    val form by vm.form.collectAsStateWithLifecycle()
    val save by vm.save.collectAsStateWithLifecycle()
    val access by vm.access.collectAsStateWithLifecycle()
    val cache by vm.cache.collectAsStateWithLifecycle()
    val me by vm.me.collectAsStateWithLifecycle()
    val customers by vm.customers.collectAsStateWithLifecycle()
    val machines by vm.machines.collectAsStateWithLifecycle()
    val prices by vm.prices.collectAsStateWithLifecycle()
    val problem by vm.problem.collectAsStateWithLifecycle()
    val confirmDiscard by vm.confirmDiscard.collectAsStateWithLifecycle()
    GuardLeave { vm.onLeave() }
    if (confirmDiscard) {
        DiscardDialog(FormLeave.SALE_TITLE, FormLeave.SALE_BODY, onKeepEditing = vm::keepEditing) { vm.keepEditing(); onDone() }
    }
    val a = access ?: return
    val draft = vm.draft(form, a)
    val editable = !save.saving && !save.saved
    val price = HoursPricing.price(prices, form.machineId, form.customerId, form.walkIn, form.hours)
    val methods = a.saleMethods(draft.noCredit)
    LaunchedEffect(save.saved) { if (save.saved) onDone() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!a.sellHours) {
            Column(Modifier.padding(horizontal = 16.dp)) { NoticeCard(T.TITLE_HOURS_SALE, if (a.hours == null) T.NEEDS_RULES else T.HOURS_OFF, isError = true) }
            return@Column
        }
        problem?.let { Column(Modifier.padding(horizontal = 16.dp)) { NoticeCard(com.asseta.supervisor.ui.FieldTexts.RESEND_TITLE, it, isError = true) } }
        if (a.walkIn) {
            Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ChoiceChip(T.REGISTERED_CUSTOMER, !form.walkIn, editable, Modifier.weight(1f)) { vm.edit { it.copy(walkIn = false) } }
                ChoiceChip(T.WALK_IN, form.walkIn, editable, Modifier.weight(1f)) {
                    // A walk-in never buys on credit: a credit line turns back into cash.
                    vm.edit { f -> f.copy(walkIn = true, payments = f.payments.map { l -> if (l.method == PaymentMethod.CREDIT) l.copy(method = PaymentMethod.CASH) else l }) }
                }
            }
        }
        ShellCard {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (form.walkIn) {
                    TextInput(T.WALK_IN_NAME, form.walkInName, { v -> vm.edit { it.copy(walkInName = v) } }, editable)
                    TextInput(T.WALK_IN_PHONE, form.walkInPhone, { v -> vm.edit { it.copy(walkInPhone = v) } }, editable)
                    Text(T.WALK_IN_FOOTER, style = MaterialTheme.typography.bodySmall, color = palette.secondaryText)
                } else {
                    SearchablePickerField(T.CUSTOMER, customers, form.customerId, { id -> vm.selectCustomer(id) }, emptyText = T.CUSTOMER_EMPTY, enabled = editable)
                }
                SearchablePickerField(T.MACHINE, machines, form.machineId, { id -> vm.edit { it.copy(machineId = id) } }, enabled = editable)
                DecimalField(T.HOURS, form.hours, { v -> vm.edit { it.copy(hours = v) } }, editable)
            }
        }
        SaleTotal(price)
        SectionLabel(T.SECTION_PAYMENT, Modifier)
        form.payments.forEachIndexed { index, line ->
            ShellCard {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    // The method chips are always shown, even with a single method (design SellHours).
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        methods.forEach { m ->
                            ChoiceChip(T.methodChip(m), line.method == m, editable, Modifier.weight(1f)) { vm.edit { it.line(index) { l -> l.copy(method = m) } } }
                        }
                    }
                    DecimalField(T.amountLabel(line.method), line.amountText, { v -> vm.edit { it.line(index) { l -> l.typed(v) } } }, editable)
                    if (line.method.needsReference) {
                        TextInput(T.REFERENCE, line.reference, { v -> vm.edit { it.line(index) { l -> l.copy(reference = v) } } }, editable)
                        // The line's own photos (the bank slip, the mobile-money message), sent with that payment.
                        EvidencePhotos(form.photosOf(index), { p -> vm.edit { it.photos(index) { l -> l + p } } },
                            { i -> vm.edit { it.photos(index) { l -> l.filterIndexed { j, _ -> j != i } } } }, vm::onPhotoError, editable,
                            title = T.linePhoto(form.photosOf(index).size), inline = true)
                    }
                    if (line.method == PaymentMethod.CREDIT) Text(T.CREDIT_LINE_NOTE, style = MaterialTheme.typography.bodySmall, color = palette.secondaryText)
                    if (editable) TextButton(onClick = { vm.removePayment(index) }) { Text(T.REMOVE_PAYMENT, color = palette.offline) }
                }
            }
        }
        Row(Modifier.padding(horizontal = 20.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (editable && form.payments.size < HoursPayments.MAX) {
                TextButton(onClick = vm::addPayment) { Text(T.ADD_PAYMENT_PLUS, color = palette.accent) }
            }
            Spacer(Modifier.weight(1f))
            Text(T.paymentStatus(HoursPayments.summary(form.payments, price)), style = MaterialTheme.typography.bodyMedium, color = palette.secondaryText)
        }
        if (form.payments.any { it.method == PaymentMethod.CASH } && a.recordForOthers) {
            Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SearchablePickerField(T.CASH_HOLDER, custodianOptions(cache.custodians, me), form.holderId ?: me, { id -> vm.edit { it.copy(holderId = id) } },
                    emptyText = T.CUSTODIANS_EMPTY, enabled = editable)
            }
        }
        // Why Save is off, in one line (Save is disabled, so no save attempt would show it).
        Column(Modifier.padding(horizontal = 20.dp)) {
            AccountabilityRules.hoursSaleBlockers(draft, a.walkIn, a.noncashPayments, price, a.creditSales)?.let {
                Text(it, color = palette.offline, style = MaterialTheme.typography.bodyMedium)
            }
            save.messages.forEach { Text(it, color = palette.offline) }
        }
        val check = AccountabilityRules.hoursSale(draft, a.walkIn, a.noncashPayments, price, a.creditSales)
        PrimaryAction(if (save.saving) T.SAVING else T.SAVE_SALE, enabled = check is FormCheck.Valid && editable, onClick = vm::save)
        Text(T.SELL_FOOTER, style = MaterialTheme.typography.bodySmall, color = palette.secondaryText, modifier = Modifier.padding(horizontal = 20.dp))
    }
}

/** The total card: "Total", the amount, and "20 h × 95,000 · rate card"; the office prices an unpriced machine. */
@Composable
private fun SaleTotal(price: HoursSalePrice) {
    when (price) {
        HoursSalePrice.Hidden -> Unit
        HoursSalePrice.Unpriced -> ShellCard { Text(T.HOURS_PRICE_LATER, color = palette.secondaryText) }
        is HoursSalePrice.Priced -> ShellCard {
            Text(T.TOTAL, style = MaterialTheme.typography.bodySmall, color = palette.secondaryText)
            Text(HoursPricing.money(price.quote.amount, price.quote.currency, price.quote.minorUnits), style = MaterialTheme.typography.headlineSmall)
            Text(T.totalDetail(price.quote), style = MaterialTheme.typography.bodySmall, color = palette.secondaryText)
        }
    }
}

/** Payment evidence photos through the in-app camera (originals stored encrypted on save; at most ten). */
@Composable
fun EvidencePhotos(
    photos: List<CapturedPhoto>,
    onAdd: (CapturedPhoto) -> Unit,
    onRemove: (Int) -> Unit,
    onError: (String) -> Unit,
    enabled: Boolean,
    canAdd: Boolean = true,
    title: String = T.EVIDENCE,
    footer: String = T.EVIDENCE_FOOTER,
    photograph: String = T.PHOTOGRAPH,
    addPhoto: String = T.ADD_PHOTO,
    remove: String = "Remove",
    /** True: inside another section (a payment line), titled and footed in place instead of a section of its own. */
    inline: Boolean = false,
) {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(context.hasAllPermissions(arrayOf(Manifest.permission.CAMERA))) }
    var open by remember { mutableStateOf(false) }
    val wrap: @Composable (@Composable () -> Unit) -> Unit = if (inline) {
        { content ->
            Text(title, style = MaterialTheme.typography.labelLarge)
            content()
            Text(footer, style = MaterialTheme.typography.bodySmall, color = palette.secondaryText)
        }
    } else {
        { content -> Section(title, footer = footer, content = content) }
    }
    wrap {
        photos.forEachIndexed { index, photo ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                val preview = remember(photo) { MeterOcr.decodeForOcr(photo.jpeg, photo.rotationDegrees)?.asImageBitmap() }
                preview?.let { Image(it, "$title ${index + 1}", Modifier.weight(1f).heightIn(max = 120.dp), contentScale = ContentScale.Fit, alignment = Alignment.CenterStart) }
                if (enabled) TextButton(onClick = { onRemove(index) }) { Text(remove, color = palette.offline) }
            }
        }
        when {
            !enabled || !canAdd -> Unit
            open && !granted -> PermissionRationale(
                title = "Camera",
                rationale = footer,
                permissions = arrayOf(Manifest.permission.CAMERA),
                onResult = { granted = it; if (!it) open = false },
            )
            open -> CameraCapture(buttonLabel = photograph, onCaptured = { onAdd(it); open = false }, onError = { onError(it); open = false })
            photos.size < MAX_PHOTOS -> OutlinedButton(onClick = { open = true }) { Text(if (photos.isEmpty()) photograph else addPhoto) }
        }
    }
}

private const val MAX_PHOTOS = 10

@Composable
fun FormColumn(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
}

// --- Request hours transfer --------------------------------------------------------------------------------------

data class HoursTransferForm(
    val purchaseId: String? = null,
    val fromMachineId: String? = null,
    val toMachineId: String? = null,
    val hours: String = "",
    val reasonCodeId: String? = null,
    val reason: String = "",
    val photos: List<CapturedPhoto> = emptyList(),
)

class HoursTransferViewModel(field: FieldGraph, tenantId: String, permissions: Set<String>) : AccountabilityFormViewModel(field, tenantId, permissions) {
    val form = MutableStateFlow(HoursTransferForm())
    val machines: StateFlow<List<PickerOption>> = field.financeRepository.observeMachines(tenantId)
        .map { list -> list.map { PickerOption(it.id, it.assetCode, it.name) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun edit(change: (HoursTransferForm) -> HoursTransferForm) {
        form.update(change)
        _save.update { it.copy(messages = emptyList()) }
    }

    /** A purchase pre-selects the machine its hours are on. */
    fun selectPurchase(id: String?) = edit { f ->
        val p = cache.value.purchases.firstOrNull { it.id == id }
        f.copy(purchaseId = id, fromMachineId = p?.let(::defaultFrom))
    }

    fun purchase(): FieldHoursPurchaseDto? = cache.value.purchases.firstOrNull { it.id == form.value.purchaseId }

    fun onPhotoError(message: String) = _save.update { it.copy(messages = listOf("The photo could not be saved: $message")) }

    fun remaining() = purchase()?.let { p -> AccountabilityRules.remainingOn(form.value.fromMachineId, p.machines.associate { it.machineId to it.remaining }, p.totals.remaining) }

    fun save() {
        if (saving()) return
        val f = form.value
        viewModelScope.launch {
            val a = access.value
            val result = field.accountabilityCapture.hoursTransfer(
                HoursTransferRequest(tenantId, clientId, f.purchaseId, f.fromMachineId, f.toMachineId, f.hours, remaining(), f.reason,
                    f.reasonCodeId, a?.hours?.reasonCodeRequired == true, f.photos.map { it.jpeg }, a?.transferEvidenceRequired == true, field.clock.nowMs()),
            )
            _save.update { it.after(result) }
        }
    }

    companion object {
        /** The purchase's own machine when hours are left on it, else the first machine holding hours. */
        fun defaultFrom(p: FieldHoursPurchaseDto): String {
            val withHours = p.machines.filter { (it.remaining.toBigDecimalOrNull()?.signum() ?: 0) > 0 }.map { it.machineId }
            return if (withHours.isEmpty() || p.machineId in withHours) p.machineId else withHours.first()
        }
    }
}

@Composable
fun HoursTransferScreen(vm: HoursTransferViewModel, onDone: () -> Unit) {
    val form by vm.form.collectAsStateWithLifecycle()
    val save by vm.save.collectAsStateWithLifecycle()
    val access by vm.access.collectAsStateWithLifecycle()
    val cache by vm.cache.collectAsStateWithLifecycle()
    val machines by vm.machines.collectAsStateWithLifecycle()
    val a = access ?: return
    val editable = !save.saving && !save.saved
    FormColumn {
        if (!a.requestHoursTransfer) {
            NoticeCard(T.TITLE_HOURS_TRANSFER, if (a.hours == null) T.NEEDS_RULES else T.HOURS_OFF, isError = true)
            return@FormColumn
        }
        val purchases = cache.purchasesWithHours()
        val p = purchases.firstOrNull { it.id == form.purchaseId }
        val requiresApproval = a.hours?.transferRequiresApproval != false
        Section(null, footer = if (requiresApproval) T.TRANSFER_FOOTER_APPROVAL else T.TRANSFER_FOOTER_DIRECT) {
            if (purchases.isEmpty()) Text(T.PURCHASES_EMPTY, color = palette.secondaryText)
            SearchablePickerField(T.PURCHASE, purchaseOptions(purchases), form.purchaseId, vm::selectPurchase, emptyText = T.PURCHASES_EMPTY, enabled = editable)
            if (p != null) {
                val holding = p.machines.filter { (it.remaining.toBigDecimalOrNull()?.signum() ?: 0) > 0 }.map { it.machineId }.ifEmpty { listOf(p.machineId) }
                val fromOptions = machines.filter { it.id in holding }.ifEmpty { holding.map { PickerOption(it, it.take(8)) } }
                SearchablePickerField(T.FROM_MACHINE, fromOptions, form.fromMachineId, { id -> vm.edit { it.copy(fromMachineId = id) } }, enabled = editable && holding.size > 1)
            }
            SearchablePickerField(T.TO_MACHINE, machines.filter { it.id != form.fromMachineId }, form.toMachineId, { id -> vm.edit { it.copy(toMachineId = id) } }, enabled = editable)
            DecimalField(T.HOURS_TO_MOVE, form.hours, { v -> vm.edit { it.copy(hours = v) } }, editable)
        }
        Section(T.REASON) {
            val reasons = cache.transferReasons.map { PickerOption(it.id, it.label, it.code) }
            if (reasons.isNotEmpty() || a.hours?.reasonCodeRequired == true) {
                val required = a.hours?.reasonCodeRequired == true
                SearchablePickerField(if (required) T.REASON_CATEGORY else T.REASON_CATEGORY_OPTIONAL, reasons, form.reasonCodeId,
                    { id -> vm.edit { it.copy(reasonCodeId = id) } }, noneLabel = if (required) null else T.NO_CATEGORY, enabled = editable)
            }
            TextInput(T.REASON, form.reason, { v -> vm.edit { it.copy(reason = v) } }, editable, singleLine = false)
        }
        if (a.transferEvidence) {
            EvidencePhotos(form.photos, { p -> vm.edit { it.copy(photos = it.photos + p) } },
                { i -> vm.edit { it.copy(photos = it.photos.filterIndexed { j, _ -> j != i }) } }, vm::onPhotoError, editable,
                title = if (a.transferEvidenceRequired) T.TRANSFER_EVIDENCE_TITLE_REQUIRED else T.TRANSFER_EVIDENCE_TITLE,
                footer = T.TRANSFER_EVIDENCE_FOOTER, photograph = T.TRANSFER_PHOTOGRAPH, addPhoto = T.TRANSFER_ADD_PHOTO, remove = T.TRANSFER_REMOVE_PHOTO)
        }
        val evidenceOk = !a.transferEvidenceRequired || form.photos.isNotEmpty()
        if (!evidenceOk && save.messages.isEmpty()) Section(null) { Text(T.TRANSFER_EVIDENCE_REQUIRED, color = WarningColor) }
        val check = AccountabilityRules.hoursTransfer(form.purchaseId, form.fromMachineId, form.toMachineId, form.hours, vm.remaining(), form.reason,
            form.reasonCodeId, a.hours?.reasonCodeRequired == true)
        (check as? FormCheck.Invalid)?.messages?.filter { it.startsWith("Only") || it.startsWith("Choose a different") }?.takeIf { it.isNotEmpty() && save.messages.isEmpty() }
            ?.let { msgs -> Section(null) { msgs.forEach { Text(it, color = WarningColor) } } }
        SaveSection(save, vm::save, onDone, enabled = check is FormCheck.Valid && evidenceOk)
    }
}

// --- Transfer cash -----------------------------------------------------------------------------------------------

data class CashTransferForm(
    val fromId: String? = null,
    val toId: String? = null,
    val amount: String = "",
    val currency: String = "",
    val received: String = "",
    val note: String = "",
    val atMs: Long = 0,
)

class CashTransferViewModel(field: FieldGraph, tenantId: String, permissions: Set<String>) : AccountabilityFormViewModel(field, tenantId, permissions) {
    val form = MutableStateFlow(CashTransferForm(atMs = field.clock.nowMs()))

    init {
        viewModelScope.launch { field.financeRepository.baseCurrency(tenantId)?.let { c -> form.update { it.copy(currency = c) } } }
    }

    fun edit(change: (CashTransferForm) -> CashTransferForm) {
        form.update(change)
        _save.update { it.copy(messages = emptyList()) }
    }

    fun selfAck(): Boolean = access.value?.cash?.recorderReceiverCountsAsAck == true

    fun save() {
        if (saving()) return
        val f = form.value
        viewModelScope.launch {
            val result = field.accountabilityCapture.cashTransfer(
                CashTransferRequest(tenantId, clientId, f.fromId, f.toId, me.value, f.amount, f.currency, selfAck(), f.received, f.note,
                    f.atMs.coerceAtMost(field.clock.nowMs())),
            )
            _save.update { it.after(result) }
        }
    }
}

@Composable
fun CashTransferScreen(vm: CashTransferViewModel, onDone: () -> Unit) {
    val form by vm.form.collectAsStateWithLifecycle()
    val save by vm.save.collectAsStateWithLifecycle()
    val access by vm.access.collectAsStateWithLifecycle()
    val cache by vm.cache.collectAsStateWithLifecycle()
    val me by vm.me.collectAsStateWithLifecycle()
    val a = access ?: return
    val editable = !save.saving && !save.saved
    val now = System.currentTimeMillis()
    val from = form.fromId ?: me
    val receiverIsMe = form.toId != null && form.toId == me
    val selfAck = receiverIsMe && vm.selfAck()
    FormColumn {
        if (!a.transferCash) {
            NoticeCard(T.TITLE_CASH_TRANSFER, unavailableMessage(a), isError = true)
            return@FormColumn
        }
        val footer = when {
            selfAck -> T.CASH_FOOTER_SELF
            a.cash?.transferAckRequired == false -> T.CASH_FOOTER_NO_ACK
            else -> T.CASH_FOOTER_ACK
        }
        val options = custodianOptions(cache.custodians, me)
        Section(null, footer = footer) {
            SearchablePickerField(T.FROM, options, from, { id -> vm.edit { it.copy(fromId = id) } }, emptyText = T.CUSTODIANS_EMPTY,
                enabled = editable && a.recordForOthers)
            SearchablePickerField(T.TO, options.filter { it.id != from }, form.toId, { id -> vm.edit { it.copy(toId = id) } },
                emptyText = T.CUSTODIANS_EMPTY, enabled = editable)
            DecimalField(T.AMOUNT_HANDED, form.amount, { v -> vm.edit { it.copy(amount = v) } }, editable)
            TextInput(T.CURRENCY, form.currency, { v -> vm.edit { it.copy(currency = v.uppercase().take(3)) } }, editable)
            if (selfAck) DecimalField(T.AMOUNT_YOU_RECEIVED, form.received, { v -> vm.edit { it.copy(received = v) } }, editable)
            DateTimeField(T.TRANSFERRED, form.atMs, { v -> vm.edit { it.copy(atMs = v) } }, editable, notAfter = now)
            TextInput(T.NOTE_OPTIONAL, form.note, { v -> vm.edit { it.copy(note = v) } }, editable, singleLine = false)
        }
        val check = AccountabilityRules.cashTransfer(from, form.toId, form.amount, form.currency, receiverIsMe, vm.selfAck(), form.received, form.note)
        SaveSection(save, vm::save, onDone, enabled = check is FormCheck.Valid)
    }
}

private fun unavailableMessage(a: FieldAccess): String = if (a.capabilities == null) T.NEEDS_RULES else com.asseta.core.sync.usecase.CaptureMeterReading.SERVER_TOO_OLD

// --- Acknowledge a transfer or a float ---------------------------------------------------------------------------

class CashAckViewModel(field: FieldGraph, tenantId: String, permissions: Set<String>, val targetId: String, val isFloat: Boolean) :
    AccountabilityFormViewModel(field, tenantId, permissions) {
    val received = MutableStateFlow<String?>(null)
    val note = MutableStateFlow("")
    private val _waiting = MutableStateFlow(false)

    /** This phone already answered (waiting to sync). */
    val waiting: StateFlow<Boolean> = _waiting.asStateFlow()

    init {
        viewModelScope.launch { _waiting.value = field.accountabilityCapture.answered(tenantId, targetId, isFloat) }
    }

    fun answer(acknowledge: Boolean, declared: String) {
        if (saving()) return
        viewModelScope.launch {
            val result = field.accountabilityCapture.acknowledge(
                CashAckRequest(tenantId, targetId, isFloat, acknowledge, received.value ?: declared, note.value),
            )
            _save.update { it.after(result) }
        }
    }
}

@Composable
fun CashAckScreen(vm: CashAckViewModel, onDone: () -> Unit) {
    val save by vm.save.collectAsStateWithLifecycle()
    val cache by vm.cache.collectAsStateWithLifecycle()
    val access by vm.access.collectAsStateWithLifecycle()
    val waiting by vm.waiting.collectAsStateWithLifecycle()
    val receivedText by vm.received.collectAsStateWithLifecycle()
    val note by vm.note.collectAsStateWithLifecycle()
    val a = access ?: return
    val transfer = if (vm.isFloat) null else cache.transfers.firstOrNull { it.id == vm.targetId }
    val float = if (vm.isFloat) cache.floats.firstOrNull { it.id == vm.targetId } else null
    val declared = transfer?.amountDeclared ?: float?.amount
    val currency = transfer?.currency ?: float?.currency.orEmpty()
    val editable = !save.saving && !save.saved && !waiting
    FormColumn {
        if (declared == null) {
            EmptyState(if (vm.isFloat) T.TITLE_ACK_FLOAT else T.TITLE_ACK_TRANSFER, T.ACK_NOT_FOUND)
            return@FormColumn
        }
        if (!a.acknowledgeCash) {
            NoticeCard(if (vm.isFloat) T.TITLE_ACK_FLOAT else T.TITLE_ACK_TRANSFER, unavailableMessage(a), isError = true)
            return@FormColumn
        }
        Section(null) {
            Text(if (float != null) T.FLOAT_FROM_OFFICE else T.transferFrom(T.colleague(transfer?.fromStaffName, cache.custodianName(transfer?.fromStaffId), transfer?.fromStaffId)))
            LabeledRow(T.DECLARED, "$declared $currency")
            LabeledRow(if (float != null) T.ISSUED else T.SENT, LocalTime.formatIso(transfer?.transferredAt ?: float!!.occurredAt))
            (transfer?.note ?: float?.note)?.takeIf { it.isNotBlank() }?.let { Text(it, color = palette.secondaryText) }
        }
        if (waiting) {
            Section(null) { Text(T.ACK_WAITING, color = WarningColor) }
            return@FormColumn
        }
        Section(null, footer = T.ACK_FOOTER) {
            DecimalField(T.ACK_AMOUNT, receivedText ?: declared, { v -> vm.received.value = v }, editable)
            TextInput(T.NOTE_OPTIONAL, note, { v -> vm.note.value = v }, editable, singleLine = false)
        }
        SaveSection(save, { vm.answer(true, declared) }, onDone, enabled = editable, label = T.ACKNOWLEDGE)
        OutlinedButton(onClick = { vm.answer(false, declared) }, enabled = editable && note.isNotBlank()) { Text(T.DISPUTE, color = palette.offline) }
        if (note.isBlank()) Text(T.DISPUTE_REASON, color = palette.secondaryText)
    }
}

// --- Ask to keep cash (online) ------------------------------------------------------------------------------------

data class RetentionForm(
    val holderId: String? = null,
    val amount: String = "",
    val currency: String = "",
    val reasonId: String? = null,
    val reason: String = "",
)

class RetentionViewModel(field: FieldGraph, tenantId: String, permissions: Set<String>) : AccountabilityFormViewModel(field, tenantId, permissions) {
    val form = MutableStateFlow(RetentionForm())
    private val _sent = MutableStateFlow<String?>(null)
    val sent: StateFlow<String?> = _sent.asStateFlow()

    init {
        viewModelScope.launch { field.financeRepository.baseCurrency(tenantId)?.let { c -> form.update { it.copy(currency = c) } } }
    }

    fun edit(change: (RetentionForm) -> RetentionForm) {
        form.update(change)
        _save.update { it.copy(messages = emptyList()) }
    }

    fun send() {
        val f = form.value
        val values = when (val check = AccountabilityRules.retention(f.amount, f.currency, f.reason)) {
            is FormCheck.Invalid -> return _save.update { it.copy(messages = check.messages) }
            is FormCheck.Valid -> check.value
        }
        if (saving()) return
        viewModelScope.launch {
            val holder = f.holderId?.takeIf { access.value?.recordForOthers == true && it != me.value }
            if (access.value?.retentionOffline == true) {
                // Offline-capable: queued in the outbox (CASH_RETENTION_REQUEST, idempotent by this visit's client id).
                val result = field.accountabilityCapture.retention(
                    RetentionRequest(tenantId, clientId, f.amount, f.currency, f.reason, f.reasonId, holder),
                )
                _save.update { it.after(result) }
                if (_save.value.saved) _sent.value = T.RETENTION_SAVED
                return@launch
            }
            when (val r = field.accountability.requestRetention(values.amount, values.currency, values.reason, f.reasonId, holder, clientId)) {
                is RetentionResult.Sent -> {
                    _sent.value = T.RETENTION_SENT
                    _save.value = SaveState()
                }
                is RetentionResult.Refused -> _save.value = SaveState(messages = listOf(r.message))
            }
        }
    }

    /** The key the status screen opens: this visit's client id (queued) or the server id (sent online). */
    val statusKey: String get() = clientId
}

@Composable
fun RetentionScreen(vm: RetentionViewModel, onDone: () -> Unit, onStatus: (String) -> Unit = {}) {
    val form by vm.form.collectAsStateWithLifecycle()
    val save by vm.save.collectAsStateWithLifecycle()
    val access by vm.access.collectAsStateWithLifecycle()
    val cache by vm.cache.collectAsStateWithLifecycle()
    val me by vm.me.collectAsStateWithLifecycle()
    val a = access ?: return
    val editable = !save.saving && !save.saved
    FormColumn {
        if (!a.askToKeepCash) {
            NoticeCard(T.TITLE_RETENTION, if (a.cash == null) T.NEEDS_RULES else T.RETENTION_OFF, isError = true)
            return@FormColumn
        }
        Section(null, footer = T.RETENTION_FOOTER) {
            if (a.recordForOthers) {
                SearchablePickerField(T.CASH_HOLDER, custodianOptions(cache.custodians, me), form.holderId ?: me, { id -> vm.edit { it.copy(holderId = id) } },
                    emptyText = T.CUSTODIANS_EMPTY, enabled = editable)
            }
            DecimalField(T.RETENTION_AMOUNT, form.amount, { v -> vm.edit { it.copy(amount = v) } }, editable)
            TextInput(T.CURRENCY, form.currency, { v -> vm.edit { it.copy(currency = v.uppercase().take(3)) } }, editable)
        }
        Section(T.REASON) {
            val reasons = cache.retentionReasons.map { PickerOption(it.id, it.label, it.description) }
            if (reasons.isNotEmpty()) {
                SearchablePickerField(T.REASON_CATEGORY_OPTIONAL, reasons, form.reasonId, { id -> vm.edit { it.copy(reasonId = id) } },
                    noneLabel = T.NO_CATEGORY, enabled = editable)
            }
            TextInput(T.REASON, form.reason, { v -> vm.edit { it.copy(reason = v) } }, editable, singleLine = false)
        }
        val sent by vm.sent.collectAsStateWithLifecycle()
        if (sent != null) {
            Section(null) { Text(sent!!, color = palette.accent) }
            if (a.retentionOffline) TextButton(onClick = { onStatus(vm.statusKey) }) { Text(T.RETENTION_VIEW_STATUS) }
            return@FormColumn
        }
        if (!a.retentionOffline) Text(T.ONLINE_ONLY, color = palette.secondaryText)
        save.messages.forEach { Text(it, color = palette.offline) }
        FormSaveAction(
            enabled = AccountabilityRules.retention(form.amount, form.currency, form.reason) is FormCheck.Valid && editable,
            saving = save.saving, label = T.SEND, onSave = vm::send,
        )
    }
}

// --- Status of a request to keep cash ----------------------------------------------------------------------------

/** [key]: this phone's form id (outbox entity) or the server's request id (notification). Read online when possible. */
class RetentionStatusViewModel(private val field: FieldGraph, private val tenantId: String, private val key: String) : ViewModel() {
    private val _status = MutableStateFlow<com.asseta.core.sync.data.RetentionStatus?>(null)
    val status: StateFlow<com.asseta.core.sync.data.RetentionStatus?> = _status.asStateFlow()

    init { refresh() }

    fun refresh() {
        viewModelScope.launch { _status.value = field.accountability.retentionStatus(tenantId, key) }
    }
}

/** Pure wording of the retention status screen (unit-tested; same lines on iOS). */
object RetentionStatusText {
    /** The status line: the server's decision, else why it is not known yet. */
    fun line(s: com.asseta.core.sync.data.RetentionStatus): String {
        val server = s.server
        val op = s.operation
        return when {
            server != null -> T.retentionStatus(server.status)
            op != null && s.retentionId == null -> T.conflict(op.errorCode) ?: T.RETENTION_NOT_SYNCED
            s.offline -> T.RETENTION_OFFLINE
            else -> T.RETENTION_NOT_FOUND
        }
    }
}

@Composable
fun RetentionStatusScreen(vm: RetentionStatusViewModel) {
    val status by vm.status.collectAsStateWithLifecycle()
    val s = status ?: return
    val server = s.server
    val payload = s.operation?.payloadJson?.let { raw ->
        runCatching { kotlinx.serialization.json.Json.parseToJsonElement(raw) as kotlinx.serialization.json.JsonObject }.getOrNull()
    }
    fun text(key: String) = (payload?.get(key) as? kotlinx.serialization.json.JsonPrimitive)?.content
    FormColumn {
        if (server == null && s.operation == null && !s.offline) {
            EmptyState(T.TITLE_RETENTION_STATUS, T.RETENTION_NOT_FOUND)
            return@FormColumn
        }
        Section(null) {
            val amount = server?.amount ?: text("amount")
            val currency = server?.currency ?: text("currency")
            if (amount != null) LabeledRow(T.AMOUNT, "$amount ${currency.orEmpty()}".trim())
            server?.retentionNumber?.let { LabeledRow(T.RETENTION_NUMBER, it) }
            (server?.reason ?: text("reason"))?.let { LabeledRow(T.REASON, it) }
            server?.createdAt?.let { LabeledRow(T.RETENTION_REQUESTED, LocalTime.formatIso(it)) }
                ?: s.operation?.let { LabeledRow(T.RETENTION_REQUESTED, LocalTime.format(it.createdAtDevice)) }
            LabeledRow(T.RETENTION_STATUS, RetentionStatusText.line(s))
            server?.let { r ->
                com.asseta.core.domain.accountability.DisplayNames.of(r.decidedByName, r.decidedBy)?.let { LabeledRow(T.RETENTION_DECIDED_BY, it) }
                r.decisionNote?.takeIf { it.isNotBlank() }?.let { LabeledRow(T.RETENTION_DECISION_NOTE, it) }
            }
        }
        if (server == null && s.retentionId != null) OutlinedButton(onClick = vm::refresh) { Text("Retry") }
    }
}
