package com.asseta.owner.ui.money

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.asseta.core.domain.owner.OwnerDestination
import com.asseta.core.model.sync.CreditInvoiceDto
import com.asseta.core.ui.share.InvoicePdfShare
import com.asseta.core.ui.share.InvoicePdfShareEffect
import com.asseta.core.ui.share.InvoicePdfTexts
import com.asseta.core.ui.share.ShareInvoicePdfRowAction
import com.asseta.core.ui.shell.CardRow
import com.asseta.core.ui.shell.PeriodTabs
import com.asseta.core.ui.shell.ShellCard
import com.asseta.core.ui.shell.StatusPill
import com.asseta.core.ui.theme.palette
import com.asseta.owner.data.ActionResult
import com.asseta.owner.data.OwnerData
import com.asseta.owner.ui.OwnerFeatures
import com.asseta.owner.ui.common.Figures
import com.asseta.owner.ui.common.FootNote
import com.asseta.owner.ui.common.Section
import com.asseta.owner.ui.common.StaleBanner
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Credit invoices wording (same as iOS). */
object CreditInvoicesTexts {
    const val TITLE = "Credit invoices"
    const val ROW = "Credit invoices"
    const val EMPTY_ALL = "No credit invoices yet."
    const val EMPTY_FILTERED = "No invoices match this filter."

    /** "Amount TZS 3,800,000 · balance TZS 2,000,000". */
    fun amounts(i: CreditInvoiceDto) =
        "Amount ${Figures.money(Figures.dec(i.amount), i.currency)} · balance ${Figures.money(Figures.dec(i.balance), i.currency)}"
}

/** The list's chips: All, Unpaid (unpaid or part paid, something still owed), Paid. */
enum class InvoiceFilter(val label: String) {
    ALL("All"), UNPAID("Unpaid"), PAID("Paid");

    fun matches(i: CreditInvoiceDto): Boolean = when (this) {
        ALL -> true
        UNPAID -> i.status == CreditInvoiceDto.UNPAID || i.status == CreditInvoiceDto.PART_PAID
        PAID -> i.status == CreditInvoiceDto.PAID
    }

    val empty: String get() = when (this) {
        ALL -> CreditInvoicesTexts.EMPTY_ALL
        UNPAID, PAID -> CreditInvoicesTexts.EMPTY_FILTERED
    }
}

/** Pure list rules (unit-tested). */
object CreditInvoicesPresentation {
    /** Newest issued first, filtered by the chip (cancelled ones only under All). */
    fun rows(all: List<CreditInvoiceDto>, filter: InvoiceFilter): List<CreditInvoiceDto> =
        all.filter(filter::matches).sortedByDescending { it.issuedAt }

    /** Unpaid rows open Record payment (when the role may record one); paid and cancelled rows have no tap. */
    fun payment(i: CreditInvoiceDto, canRecord: Boolean): OwnerDestination.RecordPayment? =
        OwnerDestination.RecordPayment(i.id).takeIf {
            canRecord && i.status != CreditInvoiceDto.CANCELLED && i.status != CreditInvoiceDto.PAID && Figures.dec(i.balance).signum() > 0
        }
}

class CreditInvoicesViewModel(private val data: OwnerData, refreshOn: Flow<Unit>) : ViewModel() {
    val invoices = Section(viewModelScope) { data.creditInvoicesList() }
    private val selected = MutableStateFlow(InvoiceFilter.ALL)
    val filter: StateFlow<InvoiceFilter> = selected.asStateFlow()

    /** "Share invoice PDF" for any row (online only). */
    val pdf = InvoicePdfShare(viewModelScope) { id -> (data.creditInvoicePdf(id) as? ActionResult.Done)?.value }

    init {
        invoices.refresh()
        viewModelScope.launch { refreshOn.collect { invoices.refresh() } }
    }

    fun refresh() = invoices.refresh()

    fun select(f: InvoiceFilter) {
        selected.value = f
    }
}

@Composable
fun CreditInvoicesScreen(vm: CreditInvoicesViewModel, features: OwnerFeatures, online: Boolean, onOpen: (OwnerDestination) -> Unit) {
    val st by vm.invoices.state.collectAsStateWithLifecycle()
    val filter by vm.filter.collectAsStateWithLifecycle()
    InvoicePdfShareEffect(vm.pdf)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)) {
        item { PeriodTabs(InvoiceFilter.entries.map { it to it.label }, filter, vm::select) }
        item {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                StaleBanner(st.snapshot)
                if (!online) FootNote(InvoicePdfTexts.OFFLINE)
            }
        }
        val all = st.data
        val rows = all?.let { CreditInvoicesPresentation.rows(it, filter) }
        when {
            rows == null && st.loading -> Unit
            rows == null -> item { Column(Modifier.padding(horizontal = 20.dp)) { FootNote(st.error?.message.orEmpty()) } }
            rows.isEmpty() -> item { Column(Modifier.padding(horizontal = 20.dp)) { FootNote(filter.empty) } }
            else -> item {
                ShellCard(padding = false) {
                    rows.forEachIndexed { i, inv ->
                        val (pill, tone) = MoneyPresentation.pill(inv)
                        val pay = CreditInvoicesPresentation.payment(inv, features.recordInvoicePayments)
                        CardRow(
                            MoneyPresentation.invoiceTitle(inv), CreditInvoicesTexts.amounts(inv), last = true,
                            onClick = pay?.let { d -> { onOpen(d) } },
                            detail = "Due ${Figures.day(inv.dueDate)}",
                            trailing = { StatusPill(pill, tone) },
                        )
                        ShareInvoicePdfRowAction(vm.pdf, inv.id, inv.invoiceNumber, online, Modifier.padding(start = 4.dp, bottom = 8.dp))
                        if (i != rows.lastIndex) HorizontalDivider(color = palette.separator)
                    }
                }
            }
        }
    }
}
