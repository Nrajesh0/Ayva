package com.focusbyrj.app.ui.screens.bills

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.focusbyrj.app.data.bills.Bill
import com.focusbyrj.app.data.bills.BillKind
import com.focusbyrj.app.data.bills.BillOccurrence
import com.focusbyrj.app.data.bills.billAmountInput
import com.focusbyrj.app.data.bills.billMoney
import com.focusbyrj.app.data.bills.parseBillAmount
import java.time.LocalDate

internal enum class BillChange { CYCLE, REVISE, PRICE, END }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BillChangeDialog(
    bill: Bill, change: BillChange, event: BillOccurrence?, today: LocalDate, saving: Boolean,
    close: () -> Unit, save: (Bill) -> Unit,
) {
    val currency = bill.currency
    val initialAmount = when (change) {
        BillChange.REVISE -> bill.amount
        BillChange.END -> null
        else -> event?.amount
    }
    var date by rememberSaveable { mutableStateOf((event?.due ?: today).toString()) }
    var amount by rememberSaveable { mutableStateOf(initialAmount?.let { billAmountInput(it, currency) }.orEmpty()) }
    var finalAmount by rememberSaveable {
        val final = bill.installments?.let { bill.occurrence(it - 1)?.amount }
        mutableStateOf(final?.takeIf { it != bill.amount }?.let { billAmountInput(it, currency) }.orEmpty())
    }
    var count by rememberSaveable {
        mutableStateOf(bill.installments?.let { total -> event?.let { (total - it.number).toString() } }.orEmpty())
    }
    var pickingDate by rememberSaveable { mutableStateOf(false) }
    val due = LocalDate.parse(date)
    val price = parseBillAmount(amount, currency)
    val lastPrice = if (finalAmount.isBlank()) price else parseBillAmount(finalAmount, currency)
    val remainingCount = count.toIntOrNull()
    val revised = if (change == BillChange.REVISE && remainingCount != null && price != null && lastPrice != null && event != null) {
        runCatching { bill.reviseInstallments(event, due, remainingCount, price, lastPrice) }.getOrNull()
    } else null
    var error by rememberSaveable { mutableStateOf<String?>(null) }

    val title = when (change) {
        BillChange.CYCLE -> if (bill.kind == BillKind.CARD) "Change this due date" else "Adjust this installment"
        BillChange.REVISE -> "Revise remaining schedule"
        BillChange.PRICE -> "Change renewal price"
        BillChange.END -> if (bill.kind == BillKind.EMI) "Close loan early?" else "End subscription?"
    }
    val showAmount = change == BillChange.REVISE || change == BillChange.PRICE || bill.kind == BillKind.EMI
    ModalBottomSheet(
        onDismissRequest = { if (!saving) close() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (change) {
                    BillChange.CYCLE -> Text("Only this payment changes.")
                    BillChange.PRICE -> Text("New price from ${shortBillDate(requireNotNull(event).due)}.")
                    BillChange.END -> Text("Future reminders stop. Your history stays.")
                    BillChange.REVISE -> {
                        Text("Use the revised terms from your lender. Recorded payments stay.")
                        if (event != null && bill.adjustments.keys.any { it >= event.number }) {
                            Text("This replaces adjustments to future installments.", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                if (change == BillChange.CYCLE || change == BillChange.REVISE) {
                    EditorOption(if (change == BillChange.REVISE) "Next due date" else "Due date", shortBillDate(due),
                        { pickingDate = true })
                }
                if (showAmount) OutlinedTextField(amount, { amount = it.take(18) }, Modifier.fillMaxWidth(), singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    label = { Text(when (change) {
                        BillChange.END -> "Settlement amount (optional)"
                        BillChange.PRICE -> "Renewal price"
                        else -> "Installment amount"
                    }) }, suffix = { Text(currency) })
                if (change == BillChange.REVISE) {
                    OutlinedTextField(count, { count = it.filter { digit -> digit in '0'..'9' }.take(3) },
                        Modifier.fillMaxWidth(), singleLine = true, label = { Text("Remaining installments") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    OutlinedTextField(finalAmount, { finalAmount = it.take(18) }, Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text("Different final amount (optional)") }, suffix = { Text(currency) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    if (revised != null) {
                        Text("Scheduled remaining · ${billMoney(requireNotNull(revised.remaining), currency)}")
                        revised.installments?.let { total ->
                            revised.occurrence(total - 1)?.let { Text("Expected finish · ${shortBillDate(it.due)}") }
                        }
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(onClick = close, enabled = !saving) { Text("Cancel") }
                Button(modifier = Modifier.weight(1f), enabled = !saving, onClick = {
                    val updated = runCatching {
                        when (change) {
                            BillChange.CYCLE -> bill.adjust(requireNotNull(event), due,
                                if (bill.kind == BillKind.EMI) requireNotNull(price) { "Enter a valid amount." } else null)
                            BillChange.REVISE -> bill.reviseInstallments(requireNotNull(event), due,
                                requireNotNull(remainingCount) { "Enter remaining installments." },
                                requireNotNull(price) { "Enter a valid installment amount." },
                                requireNotNull(lastPrice) { "Enter a valid final installment amount." })
                            BillChange.PRICE -> bill.changeRenewalPrice(requireNotNull(event).number,
                                requireNotNull(price) { "Enter a valid price." })
                            BillChange.END -> bill.copy(endedOn = today, closingAmount =
                                if (amount.isBlank()) null else requireNotNull(price) { "Enter a valid settlement amount." })
                                .also(Bill::validate)
                        }
                    }
                    updated.onSuccess(save).onFailure { error = it.message ?: "Check the details and try again." }
                }) { Text(if (saving) "Saving…" else if (change == BillChange.END) "Confirm" else "Save") }
            }
        }
    }
    if (pickingDate) BillDateDialog(due, false, { pickingDate = false }) { selected ->
        selected?.let { date = it.toString() }
        pickingDate = false
    }
}
