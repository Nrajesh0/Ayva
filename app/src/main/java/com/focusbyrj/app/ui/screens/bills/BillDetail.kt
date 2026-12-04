package com.focusbyrj.app.ui.screens.bills

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.focusbyrj.app.data.bills.*
import com.focusbyrj.app.service.BillReminders
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.launch

@Composable
internal fun BillDetail(id: String, back: () -> Unit, edit: () -> Unit, open: (String) -> Unit) {
    BillItems { items ->
        val bill = items.firstOrNull { it.id == id }
        if (bill == null) BillPage("Bills", back) { Text("This item is unavailable.", Modifier.padding(20.dp)) }
        else BillDetailContent(bill, items, back, edit, open)
    }
}

@Composable
private fun BillDetailContent(bill: Bill, records: List<Bill>, back: () -> Unit, edit: () -> Unit, open: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val today = todayForBills()
    val snackbars = remember { SnackbarHostState() }
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }

    fun modify(updated: Bill) {
        scope.launch(Dispatchers.Main.immediate) { billWrite(context) { BillsStore.save(context, updated, bill) } }
    }

    fun record(item: BillOccurrence) {
        scope.launch(Dispatchers.Main.immediate) {
            var receipt: BillCompletion? = null
            if (!billWrite(context) { receipt = BillsStore.complete(context, bill.id, item.number, item.due, today) }) return@launch
            val saved = receipt ?: return@launch
            if (snackbars.showSnackbar(if (bill.kind == BillKind.EMI) "Installment recorded" else "Done for this cycle",
                    "Undo", duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) {
                billWrite(context) { BillsStore.undo(context, bill.id, saved) }
            }
        }
    }

    val first = bill.next(if (bill.kind == BillKind.SUBSCRIPTION) today else null)
    val events = remember(bill, today) {
        val previous = if (bill.kind == BillKind.SUBSCRIPTION) emptyList() else bill.openThrough(today.minusDays(1)).toList()
        (previous + listOfNotNull(bill.next(today))).distinctBy { it.number }
    }

    BillPage(libraryTitle(bill.kind), back, actions = {
        IconButton(onClick = edit) { Icon(Icons.Default.Edit, "Edit") }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "More actions") }
            DropdownMenu(menu, onDismissRequest = { menu = false }) {
                if (bill.kind == BillKind.CARD && !bill.archived) {
                    DropdownMenuItem(text = { Text(if (bill.pinned) "Unpin card" else "Pin card") }, onClick = {
                        menu = false
                        modify(bill.copy(pinned = !bill.pinned))
                    })
                }
                if (!bill.archived && bill.start != null) {
                    DropdownMenuItem(text = { Text(if (bill.paused) "Resume reminders" else "Pause reminders") }, onClick = {
                        menu = false
                        modify(bill.copy(paused = !bill.paused))
                    })
                }
                DropdownMenuItem(text = { Text(if (bill.archived) "Restore item" else "Archive item") }, onClick = {
                    menu = false
                    modify(bill.copy(archived = !bill.archived, pinned = false))
                })
                DropdownMenuItem(text = { Text("Delete item") }, onClick = {
                    menu = false
                    confirmDelete = true
                })
            }
        }
    }) {
        Box(Modifier.fillMaxSize()) {
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item("hero") {
                    if (bill.kind == BillKind.CARD) {
                        BillCardFace(bill, Modifier.fillMaxWidth().height(178.dp), detail = first?.let { dueText(it.due, today) })
                    } else {
                        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            BillGlyph(bill.kind, bill.service, bill.title)
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(bill.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                                if (bill.kind == BillKind.SUBSCRIPTION) bill.amount?.let {
                                    Text(billMoney(it, bill.currency) + billPeriod(bill.repeat),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
                if (bill.archived || bill.paused) item("state") {
                    BillRow(if (bill.archived) "Archived" else "Reminders paused", null, bill.kind, {
                        modify(bill.copy(archived = false, paused = if (bill.archived) bill.paused else false))
                    }) { Text(if (bill.archived) "Restore" else "Resume", color = MaterialTheme.colorScheme.primary) }
                }
                val linked = records.firstOrNull { it.id == bill.linkedCard && it.kind == BillKind.CARD }
                if (linked != null) item("billing-card") {
                    BillRow(linked.title, "Billing card", BillKind.CARD, { open(linked.id) })
                }
                val linkedSubscriptions = records.filter { it.linkedCard == bill.id && !it.archived }
                if (linkedSubscriptions.isNotEmpty()) item("linked-title") { BillSection("Subscriptions") }
                items(linkedSubscriptions, key = { "linked-${it.id}" }) { subscription ->
                    BillRow(subscription.title, subscription.next(today)?.let { dueText(it.due, today, true) },
                        BillKind.SUBSCRIPTION, { open(subscription.id) }, service = subscription.service,
                        value = subscription.amount?.let { billMoney(it, subscription.currency) + billPeriod(subscription.repeat) })
                }
                if (bill.kind == BillKind.EMI) item("progress") { InstallmentProgress(bill) }
                if (events.isEmpty() && bill.start == null && bill.cardType == SavedCardType.CREDIT) item("date") {
                    EditorOption("Next due date", "Add a date", edit)
                }
                if (events.isNotEmpty()) item("due-title") {
                    BillSection(if (bill.kind == BillKind.SUBSCRIPTION) "Next renewal" else "Due dates")
                }
                items(events, key = { it.key }) { item ->
                    val amount = item.amount?.let { billMoney(it, bill.currency) }
                    BillRow(dueText(item.due, today, bill.kind == BillKind.SUBSCRIPTION),
                        if (bill.kind == BillKind.EMI) "Installment ${item.number + 1} of ${bill.installments} · ${shortBillDate(item.due)}"
                        else shortBillDate(item.due), bill.kind, edit, Modifier.animateItem(),
                        service = bill.service, value = amount, attention = item.due.isBefore(today)) {
                        if (bill.kind != BillKind.SUBSCRIPTION && !bill.paused && !bill.archived) {
                            TextButton(onClick = { record(item) }) { Text("Done") }
                        }
                    }
                }
                if (bill.start != null) item("reminders") {
                    val label = if (bill.leads.isEmpty()) "Off" else {
                        val clock = bill.remindAt.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
                        "${bill.leads.size} scheduled · $clock"
                    }
                    EditorOption("Reminders", label, edit)
                }
                if (first != null && !bill.paused && !bill.archived && bill.leads.isNotEmpty() &&
                    !first.due.isAfter(today)) item("snooze") {
                    val until = BillReminders.snoozeUntil()
                    val clock = until.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
                    EditorOption("Snooze", "${shortBillDate(until.toLocalDate())} · $clock", onClick = {
                        scope.launch(Dispatchers.Main.immediate) {
                            try {
                                if (BillReminders.snooze(context, first)) snackbars.showSnackbar("Reminder snoozed")
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                snackbars.showSnackbar("Couldn’t snooze. Try again.")
                            }
                        }
                    })
                }
                if (bill.kind == BillKind.EMI && bill.installments != null) {
                    val finalDue = bill.occurrence(bill.installments - 1)?.due
                    if (finalDue != null) item("end") {
                        Text("Final installment · ${shortBillDate(finalDue)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(8.dp))
                    }
                }
                if (bill.completions.isNotEmpty()) item("history-title") { BillSection("History") }
                items(bill.completions.sortedByDescending { it.recorded }, key = { "history-${it.number}" }) { receipt ->
                    BillRow(if (bill.kind == BillKind.EMI) "Installment ${receipt.number + 1}" else "Done",
                        "Recorded ${shortBillDate(receipt.recorded)}", bill.kind, {}, Modifier.animateItem(),
                        value = receipt.amount?.let { billMoney(it, bill.currency) }) {
                        if (!bill.archived && bill.occurrence(receipt.number)?.due == receipt.due) {
                            TextButton(onClick = { scope.launch(Dispatchers.Main.immediate) { billWrite(context) { BillsStore.undo(context, bill.id, receipt) } } }) {
                                Text("Undo")
                            }
                        }
                    }
                }
            }
            SnackbarHost(snackbars, Modifier.align(Alignment.BottomCenter))
        }
    }

    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false }, title = { Text("Delete this item?") },
        text = { Text("You can archive it to keep its history.") },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        confirmButton = { TextButton(onClick = {
            confirmDelete = false
            scope.launch(Dispatchers.Main.immediate) { if (billWrite(context) { BillsStore.remove(context, bill) }) back() }
        }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
    )
}

@Composable
private fun InstallmentProgress(bill: Bill) {
    val count = requireNotNull(bill.installments)
    val progress by animateFloatAsState((bill.paidCount.toFloat() / count).coerceIn(0f, 1f),
        animationSpec = tween(280), label = "installments completed")
    Surface(shape = BillPanelShape, color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(if (bill.paidCount == count) "Completed" else "Left to pay",
                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            AnimatedContent(bill.remaining ?: 0L, label = "scheduled amount remaining") { amount ->
                Text(billMoney(amount, bill.currency), style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.SemiBold)
            }
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.primary, trackColor = MaterialTheme.colorScheme.primaryContainer)
            Text("${bill.paidCount} of $count installments paid", style = MaterialTheme.typography.bodyMedium)
        }
    }
}
