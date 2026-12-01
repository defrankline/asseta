package com.asseta.owner.ui.approvals

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.asseta.core.model.owner.CreditExposureDto
import com.asseta.owner.data.ActionResult
import com.asseta.owner.data.CreditSale
import com.asseta.owner.ui.common.Figures

/**
 * Set credit limit (owner only, from a credit sale the server refused for a missing or too low limit): shows what the
 * customer owes on credit now and what this sale adds, pre-fills the smallest limit that lets it through, then sets
 * the limit (at once, no second approver) and approves the sale.
 */
@Composable
fun SetCreditLimitDialog(
    sale: CreditSale,
    loadExposure: suspend (String) -> ActionResult<CreditExposureDto>,
    onDismiss: () -> Unit,
    onSet: (String) -> Unit,
) {
    val p = sale.purchase
    val currency = p.currency ?: ""
    var exposure by remember(p.id) { mutableStateOf<CreditExposureDto?>(null) }
    var loadError by remember(p.id) { mutableStateOf<String?>(null) }
    var amount by rememberSaveable(p.id) { mutableStateOf("") }
    LaunchedEffect(p.id) {
        when (val r = loadExposure(p.customerId)) {
            is ActionResult.Done -> {
                exposure = r.value
                if (amount.isEmpty()) amount = CreditSales.neededLimit(p, Figures.dec(r.value.exposure)).toPlainString()
            }
            is ActionResult.Refused -> loadError = r.error.message
        }
    }
    val owes = exposure?.let { Figures.dec(it.exposure) }
    val needed = owes?.let { CreditSales.neededLimit(p, it) }
    val value = amount.replace(",", "").trim().toBigDecimalOrNull()
    val valid = value != null && value.signum() > 0 && (needed == null || value >= needed)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(ApprovalsTexts.SET_LIMIT_TITLE) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    loadError != null -> Text(loadError.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                    owes == null -> Text(ApprovalsTexts.LIMIT_LOADING, style = MaterialTheme.typography.bodyMedium)
                    else -> Text(
                        ApprovalsTexts.setLimitMessage(
                            p.customerName ?: p.purchaseNumber,
                            Figures.money(owes, currency).trim(),
                            Figures.money(CreditSales.approvalValue(p), currency).trim(),
                            exposure?.limitAmount?.let { Figures.money(Figures.dec(it), currency).trim() },
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                OutlinedTextField(
                    amount, { amount = it.filter { c -> c.isDigit() || c == '.' }.take(18) },
                    Modifier.fillMaxWidth().testTag("credit-limit-amount"),
                    label = { Text("${ApprovalsTexts.SET_LIMIT_LABEL} ($currency)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    isError = value != null && !valid,
                    supportingText = needed?.takeIf { value != null && value < it }?.let { n ->
                        { Text(ApprovalsTexts.limitTooLow(Figures.money(n, currency).trim())) }
                    },
                )
            }
        },
        confirmButton = {
            TextButton({ onDismiss(); onSet(value!!.stripTrailingZeros().toPlainString()) }, enabled = valid && owes != null,
                modifier = Modifier.testTag("credit-limit-confirm")) { Text(ApprovalsTexts.SET_LIMIT_CONFIRM) }
        },
        dismissButton = { TextButton(onDismiss) { Text(ApprovalsTexts.CANCEL) } },
    )
}

