package com.asseta.owner.ui.reports

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asseta.core.model.owner.RevenueDto
import com.asseta.core.model.owner.RevenueRowDto
import com.asseta.core.model.owner.RevenueSummaryDto
import com.asseta.core.ui.components.FilterChipRow
import com.asseta.core.ui.theme.AssetaType
import com.asseta.core.ui.theme.palette
import com.asseta.owner.data.OwnerData
import com.asseta.owner.ui.common.EmptyState
import com.asseta.owner.ui.common.Figures
import com.asseta.owner.ui.common.SectionCard
import com.asseta.owner.ui.common.SnapshotScaffold
import com.asseta.owner.ui.common.SnapshotViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Revenue wording (same as iOS). */
object RevenueTexts {
    const val TITLE = "Revenue"
    const val REPORT_ROW = "Revenue: sold, earned and still owed"
    const val THIS_MONTH = "This month"
    const val LAST_MONTH = "Last month"
    const val CUSTOM = "Choose dates"
    const val PICK_TITLE = "Choose the period"
    const val PICK_OK = "OK"
    const val PICK_CANCEL = "Cancel"

    const val SOLD = "Sold (with hours)"
    const val EARNED_USED = "Earned: hours used"
    const val EARNED_EXPIRED = "Earned: hours expired"
    const val EXPIRED_NOT_EARNED = "Hours expired (not counted as earned)"
    const val REFUNDED = "Refunded"
    const val TOTAL_EARNED = "Total earned"

    const val COLLECTED = "Collected"
    const val COLLECTED_VERIFIED = "Verified by the office"
    const val COLLECTED_AWAITING = "Awaiting verification"
    const val FIELD_CASH_HELD = "Cash still with field staff"
    const val FIELD_CASH_HANDED_OVER = "Handed over — not yet checked"

    const val UNUSED = "Unused hours (owed as work)"
    const val START_END = "Start → end"
    const val ACTIVATED = "Activated"
    const val CORRECTIONS = "Corrections"
    const val CANCELLED = "Cancelled"
    const val USED = "Used"
    const val EXPIRED = "Expired"

    const val CREDIT = "Unpaid credit (owed to us)"
    const val INVOICED = "Invoiced"
    const val PAID = "Paid"

    const val BY_CUSTOMER = "By customer"
    const val BY_MACHINE = "By machine"
    const val ROW_SOLD = "Sold"
    const val ROW_EARNED = "Earned"
    const val ROW_UNUSED = "Unused at the end"
    const val ROW_CREDIT = "Unpaid credit at the end"

    const val EMPTY = "Nothing sold or earned in this period."
    const val NO_ROWS = "No figures for this period."

    private val DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.US)

    /** "1 Nov 2026 – 20 Nov 2026". */
    fun period(from: LocalDate, to: LocalDate): String = "${DAY.format(from)} – ${DAY.format(to)}"
}

/** The period picker: this month (default), last month, or dates the owner chooses. */
enum class RevenuePeriod(val label: String) {
    THIS_MONTH(RevenueTexts.THIS_MONTH), LAST_MONTH(RevenueTexts.LAST_MONTH), CUSTOM(RevenueTexts.CUSTOM);

    /** Tenant-local days (THIS_MONTH up to today); CUSTOM uses [custom] or falls back to this month. */
    fun range(today: LocalDate, custom: Pair<LocalDate, LocalDate>? = null): Pair<LocalDate, LocalDate> = when (this) {
        THIS_MONTH -> today.withDayOfMonth(1) to today
        LAST_MONTH -> today.withDayOfMonth(1).minusMonths(1).let { it to it.withDayOfMonth(it.lengthOfMonth()) }
        CUSTOM -> custom ?: THIS_MONTH.range(today)
    }
}

/** One labelled figure; [bold] for totals. */
data class RevenueLine(val label: String, val value: String, val bold: Boolean = false)

/** One customer or machine row. */
data class RevenueRowView(val key: String, val title: String, val lines: List<RevenueLine>)

/** Segments of the per-customer / per-machine list. */
enum class RevenueSegment(val label: String) { CUSTOMER(RevenueTexts.BY_CUSTOMER), MACHINE(RevenueTexts.BY_MACHINE) }

/** Pure Revenue presentation (unit-tested; same rules as iOS). Every figure stays in its own currency. */
object RevenuePresentation {
    private val T = RevenueTexts

    fun money(raw: String?, currency: String): String = Figures.money(Figures.dec(raw), currency)

    /** Sold, earned (used, expired), refunded and the bold total. Expired hours not counted as earned are labelled so. */
    fun earned(s: RevenueSummaryDto, expiredHoursEarned: Boolean): List<RevenueLine> {
        val c = s.currency
        return listOf(
            RevenueLine(T.SOLD, money(s.sold, c)),
            RevenueLine(T.EARNED_USED, money(s.earnedUsed, c)),
            if (expiredHoursEarned) RevenueLine(T.EARNED_EXPIRED, money(s.earnedExpired, c)) else RevenueLine(T.EXPIRED_NOT_EARNED, money(s.expired, c)),
            RevenueLine(T.REFUNDED, money(s.refunded, c)),
            RevenueLine(T.TOTAL_EARNED, money(s.earned, c), bold = true),
        )
    }

    fun collected(s: RevenueSummaryDto): List<RevenueLine> = listOf(
        RevenueLine(T.COLLECTED_VERIFIED, money(s.collectedVerified, s.currency)),
        RevenueLine(T.COLLECTED_AWAITING, money(s.collectedAwaiting, s.currency)),
        RevenueLine(T.FIELD_CASH_HELD, money(s.fieldCashHeld, s.currency)),
        RevenueLine(T.FIELD_CASH_HANDED_OVER, money(s.fieldCashHandedOver, s.currency)),
    )

    fun unused(s: RevenueSummaryDto): List<RevenueLine> {
        val u = s.unused
        val c = s.currency
        return listOf(
            RevenueLine(T.START_END, "${money(u.opening, c)} → ${money(u.closing, c)}", bold = true),
            RevenueLine(T.ACTIVATED, money(u.activated, c)),
            RevenueLine(T.CORRECTIONS, money(u.corrections, c)),
            RevenueLine(T.CANCELLED, money(u.cancelled, c)),
            RevenueLine(T.USED, money(u.used, c)),
            RevenueLine(T.EXPIRED, money(u.expired, c)),
            RevenueLine(T.REFUNDED, money(u.refunded, c)),
        )
    }

    fun credit(s: RevenueSummaryDto): List<RevenueLine> {
        val p = s.unpaidCredit
        val c = s.currency
        return listOf(
            RevenueLine(T.START_END, "${money(p.opening, c)} → ${money(p.closing, c)}", bold = true),
            RevenueLine(T.INVOICED, money(p.invoiced, c)),
            RevenueLine(T.PAID, money(p.paid, c)),
        )
    }

    /** Customer rows carry the unpaid credit at the end; machine rows do not. */
    fun rows(r: RevenueDto, segment: RevenueSegment): List<RevenueRowView> {
        val list = if (segment == RevenueSegment.CUSTOMER) r.byCustomer else r.byMachine
        return list.map { row -> row(row, segment == RevenueSegment.CUSTOMER) }
    }

    fun row(row: RevenueRowDto, customer: Boolean): RevenueRowView {
        val c = row.currency
        return RevenueRowView(
            "${row.key}-$c", row.label,
            listOfNotNull(
                RevenueLine(T.ROW_SOLD, money(row.sold, c)),
                RevenueLine(T.ROW_EARNED, money(row.earned, c)),
                RevenueLine(T.ROW_UNUSED, money(row.unusedClosing, c)),
                RevenueLine(T.ROW_CREDIT, money(row.unpaidCreditClosing, c)).takeIf { customer },
            ),
        )
    }
}

class RevenueViewModel private constructor(
    data: OwnerData,
    private val selected: MutableStateFlow<RevenuePeriod>,
    private val custom: MutableStateFlow<Pair<LocalDate, LocalDate>?>,
    private val today: () -> LocalDate,
    refreshOn: Flow<Unit>,
) : SnapshotViewModel<RevenueDto>({ selected.value.range(today(), custom.value).let { (f, t) -> data.revenue(f, t) } }, refreshOn) {
    constructor(data: OwnerData, refreshOn: Flow<Unit>, today: () -> LocalDate = { LocalDate.now() }) :
        this(data, MutableStateFlow(RevenuePeriod.THIS_MONTH), MutableStateFlow(null), today, refreshOn)

    val period: StateFlow<RevenuePeriod> get() = selected
    val segment = MutableStateFlow(RevenueSegment.CUSTOMER)

    fun range(): Pair<LocalDate, LocalDate> = selected.value.range(today(), custom.value)

    fun select(p: RevenuePeriod) {
        if (selected.value == p) return
        selected.value = p
        refresh()
    }

    fun choose(from: LocalDate, to: LocalDate) {
        custom.value = if (to.isBefore(from)) to to from else from to to
        selected.value = RevenuePeriod.CUSTOM
        refresh()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RevenueScreen(vm: RevenueViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    val period by vm.period.collectAsStateWithLifecycle()
    val segment by vm.segment.collectAsStateWithLifecycle()
    var picking by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        FilterChipRow(RevenuePeriod.entries.map { it to it.label }, period, { p -> if (p == RevenuePeriod.CUSTOM) picking = true else vm.select(p) })
        SnapshotScaffold(state, vm::refresh) { r ->
            val (from, to) = vm.range()
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp)) {
                item(key = "period") {
                    Text(RevenueTexts.period(from, to), style = AssetaType.subheadline, color = palette.secondaryText,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
                }
                if (r.summaries.isEmpty()) item(key = "empty") { EmptyState(RevenueTexts.EMPTY) }
                r.summaries.forEach { s ->
                    item(key = "earned-${s.currency}") { Lines(s.currency, RevenuePresentation.earned(s, r.expiredHoursEarned)) }
                    item(key = "collected-${s.currency}") { Lines("${RevenueTexts.COLLECTED} · ${s.currency}", RevenuePresentation.collected(s)) }
                    item(key = "unused-${s.currency}") { Lines("${RevenueTexts.UNUSED} · ${s.currency}", RevenuePresentation.unused(s)) }
                    item(key = "credit-${s.currency}") { Lines("${RevenueTexts.CREDIT} · ${s.currency}", RevenuePresentation.credit(s)) }
                }
                item(key = "segments") { FilterChipRow(RevenueSegment.entries.map { it to it.label }, segment, { vm.segment.value = it }) }
                val rows = RevenuePresentation.rows(r, segment)
                if (rows.isEmpty()) item(key = "no-rows") { EmptyState(RevenueTexts.NO_ROWS) }
                rows.forEach { row -> item(key = "row-${segment.name}-${row.key}") { Lines(row.title, row.lines) } }
            }
        }
    }
    if (picking) {
        val (from, to) = vm.range()
        val utc = { d: LocalDate -> d.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() }
        val today = LocalDate.now()
        val state = rememberDateRangePickerState(
            initialSelectedStartDateMillis = utc(from), initialSelectedEndDateMillis = utc(to),
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long): Boolean = !Instant.ofEpochMilli(utcTimeMillis).atZone(ZoneOffset.UTC).toLocalDate().isAfter(today)
            },
        )
        val day = { ms: Long -> Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate() }
        DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = {
                TextButton(onClick = {
                    val start = state.selectedStartDateMillis
                    if (start != null) vm.choose(day(start), day(state.selectedEndDateMillis ?: start))
                    picking = false
                }) { Text(RevenueTexts.PICK_OK) }
            },
            dismissButton = { TextButton(onClick = { picking = false }) { Text(RevenueTexts.PICK_CANCEL) } },
        ) {
            DateRangePicker(state, title = { Text(RevenueTexts.PICK_TITLE, modifier = Modifier.padding(start = 24.dp, top = 16.dp)) }, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun Lines(title: String, lines: List<RevenueLine>) {
    SectionCard(title) {
        lines.forEach { l ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                val weight = if (l.bold) FontWeight.Bold else FontWeight.Normal
                Text(l.label, style = AssetaType.subheadline, fontWeight = weight, modifier = Modifier.weight(1f))
                Text(l.value, style = AssetaType.subheadline, fontWeight = weight)
            }
        }
    }
}
