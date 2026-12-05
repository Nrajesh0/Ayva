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
import java.time.YearMonth
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.launch

@Composable
internal fun BillDetail(id: String, back: () -> Unit, edit: () -> Unit, open: (String) -> Unit,
    cardTransition: (@Composable (String) -> Modifier)? = null,
) {
    BillItems { items ->
        val bill = items.firstOrNull { it.id == id }
        if (bill == null) BillPage("Bills", back) { Text("This item is unavailable.", Modifier.padding(20.dp)) }
        else BillDetailContent(bill, items, back, edit, open, cardTransition)
    }
}

@Composable
private fun BillDetailContent(bill: Bill, records: List<Bill>, back: () -> Unit, edit: () -> Unit, open: (String) -> Unit,
    cardTransition: (@Composable (String) -> Modifier)?,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val today = todayForBills()
    val snackbars = remember { SnackbarHostState() }
    var payment by remember(bill.id) { mutableStateOf<BillPaymentReceipt?>(null) }
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }

    var operation by rememberSaveable(bill.id) { mutableStateOf<BillChange?>(null) }
    var adjustmentNumber by rememberSaveable(bill.id) { mutableIntStateOf(-1) }
    var confirmRenewal by rememberSaveable(bill.id) { mutableStateOf(false) }
    var updating by remember { mutableStateOf(false) }

    fun modify(updated: Bill) {
        if (updating) return
        updating = true
        scope.launch(Dispatchers.Main.immediate) {
            try {
                if (billWrite(context) { BillsStore.save(context, updated, bill) }) operation = null
            } finally {
                updating = false
            }
        }
    }

    fun record(item: BillOccurrence) {
        scope.launch(Dispatchers.Main.immediate) {
            recordBillPayment(context, item, today)?.let { payment = it }
        }
    }

    val first = bill.next(if (bill.kind == BillKind.SUBSCRIPTION) bill.subscriptionWindow(today) else null)
    val active = !bill.ended && !bill.archived && !bill.paused
    var showSchedule by rememberSaveable(bill.id) { mutableStateOf(false) }
    val events = remember(bill, today, showSchedule) {
        when (bill.kind) {
            BillKind.EMI -> if (showSchedule) bill.openThrough(LocalDate.MAX).drop(1).toList() else emptyList()
            BillKind.SUBSCRIPTION, BillKind.CARD -> emptyList()
            BillKind.BILL -> (bill.openThrough(today.minusDays(1)).toList() + listOfNotNull(bill.next(today))).distinctBy { it.number }
        }
    }
    fun changeCycle(item: BillOccurrence) {
        adjustmentNumber = item.number
        operation = BillChange.CYCLE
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
                if (active && first != null && bill.kind == BillKind.CARD) {
                    DropdownMenuItem(text = { Text("Change this due date") }, onClick = { menu = false; changeCycle(first) })
                    DropdownMenuItem(text = { Text("Change future dates") }, onClick = { menu = false; edit() })
                }
                if (active && first != null && bill.kind == BillKind.EMI) {
                    DropdownMenuItem(text = { Text("Revise remaining schedule") }, onClick = { menu = false; operation = BillChange.REVISE })
                    DropdownMenuItem(text = { Text("Close loan early") }, onClick = { menu = false; operation = BillChange.END })
                }
                if (!bill.ended && !bill.archived && bill.kind == BillKind.SUBSCRIPTION) {
                    if (bill.next(today) != null) DropdownMenuItem(text = { Text("Change renewal price") }, onClick = {
                        menu = false
                        operation = BillChange.PRICE
                    })
                    DropdownMenuItem(text = { Text("End subscription") }, onClick = { menu = false; operation = BillChange.END })
                }
                if (!bill.ended && !bill.archived && bill.start != null) {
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
                        BillCardFace(bill, Modifier.fillMaxWidth().height(178.dp).then(cardTransition?.invoke(bill.id) ?: Modifier),
                            detail = first?.dateLabel(today))
                    } else {
                        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            BillGlyph(bill.kind, bill.service, bill.title)
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(bill.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                                if (bill.kind == BillKind.SUBSCRIPTION) (bill.next(today)?.amount ?: bill.amount)?.let {
                                    Text(billMoney(it, bill.currency) + billPeriod(bill.repeat),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
                if (bill.ended) item("ended") {
                    val status = if (bill.kind == BillKind.EMI) "Loan closed" else "Subscription ended"
                    BillRow(status, bill.endedOn?.let(::shortBillDate), bill.kind, {},
                        value = bill.closingAmount?.let { billMoney(it, bill.currency) })
                }
                if (bill.archived || bill.paused) item("state") {
                    BillRow(if (bill.archived) "Archived" else "Reminders paused", null, bill.kind, {
                        modify(bill.copy(archived = false, paused = if (bill.archived) bill.paused else false))
                    }) { Text(if (bill.archived) "Restore" else "Resume", color = MaterialTheme.colorScheme.primary) }
                }
                val linked = records.firstOrNull { it.id == bill.linkedCard && it.kind == BillKind.CARD }
                if (linked != null) item("billing-card") {
                    BillRow(linked.title, "Billing card", BillKind.CARD, { open(linked.id) }, card = linked)
                }
                val linkedSubscriptions = records.filter { it.linkedCard == bill.id && !it.archived }
                if (linkedSubscriptions.isNotEmpty()) item("linked-title") { BillSection("Subscriptions") }
                items(linkedSubscriptions, key = { "linked-${it.id}" }) { subscription ->
                    BillRow(subscription.title, subscription.next(today)?.dateLabel(today),
                        BillKind.SUBSCRIPTION, { open(subscription.id) }, service = subscription.service,
                        value = (subscription.next(today)?.amount ?: subscription.amount)?.let { billMoney(it, subscription.currency) + billPeriod(subscription.repeat) })
                }
                if (bill.kind == BillKind.EMI) item("progress") { InstallmentProgress(bill) }
                payment?.let { confirmed ->
                    item("confirmed-payment") {
                        BillPaymentConfirmation(confirmed, confirmed.nextDue(today), showBillName = false, onUndo = {
                            scope.launch {
                                if (billWrite(context) { BillsStore.undo(context, bill.id, confirmed.completion) } &&
                                    payment == confirmed) payment = null
                            }
                        }, onDismiss = { payment = null })
                    }
                }
                if (first != null && bill.kind != BillKind.BILL) item("next-payment") {
                    NextPayment(bill, first, today, active, onRecord = {
                        if (bill.kind == BillKind.SUBSCRIPTION) confirmRenewal = true else record(first)
                    }, onChange = { changeCycle(first) })
                }
                if (payment == null && first == null && bill.kind == BillKind.CARD && bill.start != null && bill.completions.isNotEmpty()) {
                    item("settled") { BillRow("Last payment recorded", shortBillDate(bill.completions.maxOf { it.recorded }), bill.kind, {}) }
                }
                if (events.isEmpty() && bill.start == null && bill.cardType == SavedCardType.CREDIT) item("date") {
                    EditorOption("Next due date", "Add a date", edit)
                }
                if (bill.kind == BillKind.EMI && first != null) item("schedule-toggle") {
                    TextButton(onClick = { showSchedule = !showSchedule }) {
                        Text(if (showSchedule) "Hide remaining schedule" else "Show full schedule")
                    }
                }
                if (events.isNotEmpty()) {
                    if (bill.kind == BillKind.EMI) {
                        events.groupBy { YearMonth.from(it.due) }.forEach { (month, group) ->
                            item("emi-month-$month") { BillSection(labelMonth(month.atDay(1))) }
                            items(group, key = { it.key }) { item ->
                                BillRow(shortBillDate(item.due), "Installment ${item.number + 1} of ${bill.installments}",
                                    bill.kind, { if (active) changeCycle(item) }, Modifier.animateItem(),
                                    value = item.amount?.let { billMoney(it, bill.currency) })
                            }
                        }
                    } else {
                        item("due-title") { BillSection("Due dates") }
                        items(events, key = { it.key }) { item ->
                            BillRow(item.dateLabel(today), shortBillDate(item.due), bill.kind, edit, Modifier.animateItem(),
                                attention = item.due.isBefore(today)) {
                                if (active) TextButton(onClick = { record(item) }) { Text("Mark paid") }
                            }
                        }
                    }
                }
                if (bill.start != null && !bill.ended) item("reminders") {
                    val now = ZonedDateTime.now()
                    val alert = remember(bill, now.toLocalDate(), now.hour, now.minute) { BillReminders.nextAlert(context, bill, now) }
                    val label = when {
                        !active || bill.leads.isEmpty() -> "Off"
                        BillReminders.notificationsBlocked(context, bill.kind) -> "Notifications are off"
                        alert == null -> "No upcoming alerts"
                        else -> "${shortBillDate(alert.toLocalDate())} · ${alert.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))}"
                    }
                    EditorOption("Next alert", label, edit)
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
                if (bill.completions.isNotEmpty()) item("history-title") { BillSection("History") }
                items(bill.completions.sortedByDescending { it.recorded }, key = { "history-${it.number}" }) { receipt ->
                    BillRow(when (bill.kind) {
                            BillKind.EMI -> "Installment ${receipt.number + 1}"
                            BillKind.SUBSCRIPTION -> "Renewal confirmed"
                            else -> "Payment recorded"
                        },
                        "Recorded ${shortBillDate(receipt.recorded)}", bill.kind, {}, Modifier.animateItem(),
                        value = receipt.amount?.let { billMoney(it, bill.currency) },
                        card = bill.takeIf { it.kind == BillKind.CARD }) {
                        if (!bill.ended && !bill.archived && bill.occurrence(receipt.number)?.due == receipt.due) {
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

    if (confirmRenewal && active && first != null) AlertDialog(
        onDismissRequest = { confirmRenewal = false },
        title = { Text("Confirm renewal?") },
        text = { Text("${bill.title} · ${shortBillDate(first.due)}") },
        dismissButton = { TextButton(onClick = { confirmRenewal = false }) { Text("Cancel") } },
        confirmButton = { TextButton(onClick = { confirmRenewal = false; record(first) }) { Text("Confirm") } },
    )
    operation?.let { action ->
        val cycle = when (action) {
            BillChange.CYCLE -> bill.occurrence(adjustmentNumber)
                ?.takeUnless { candidate -> bill.completions.any { it.number == candidate.number } }
            BillChange.PRICE -> bill.next(today)
            else -> first
        }
        if (cycle != null || action == BillChange.END) key(action, cycle?.number) {
            BillChangeDialog(bill, action, cycle, today, updating, { operation = null }, ::modify)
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
private fun NextPayment(bill: Bill, event: BillOccurrence, today: LocalDate, active: Boolean,
    onRecord: () -> Unit, onChange: () -> Unit,
) {
    AnimatedContent(event, contentKey = { it.key }, label = "next payment") { event ->
        Surface(Modifier.fillMaxWidth(), shape = BillPanelShape, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(when {
                    event.isTrial -> "First charge"
                    bill.kind == BillKind.EMI -> "Installment ${event.number + 1} of ${bill.installments}"
                    bill.kind == BillKind.SUBSCRIPTION -> "Next renewal"
                    else -> "Next due"
                }, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(event.dateLabel(today), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    event.amount?.let { Text(billMoney(it, bill.currency), style = MaterialTheme.typography.titleMedium) }
                }
                if (active) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = onRecord, enabled = !(event.isTrial && event.due > today) &&
                        !(bill.autoPay && event.due > today)) { Text(bill.kind.recordLabel()) }
                    if (bill.kind != BillKind.SUBSCRIPTION) {
                        TextButton(onClick = onChange) { Text(if (bill.kind == BillKind.CARD) "Edit date" else "Adjust") }
                    }
                }
            }
        }
    }
}

@Composable
private fun InstallmentProgress(bill: Bill) {
    val count = requireNotNull(bill.installments)
    val progress by animateFloatAsState((bill.paidCount.toFloat() / count).coerceIn(0f, 1f),
        animationSpec = tween(280), label = "installments completed")
    Surface(shape = BillPanelShape, color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(if (bill.ended) "Closed early" else if (bill.paidCount == count) "Completed" else "Scheduled remaining",
                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            AnimatedContent(bill.remaining ?: 0L, label = "scheduled amount remaining") { amount ->
                Text(billMoney(amount, bill.currency), style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.SemiBold)
            }
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.primary, trackColor = MaterialTheme.colorScheme.primaryContainer)
            Text("${bill.paidCount} of $count installments paid", style = MaterialTheme.typography.bodyMedium)
            if (!bill.ended && bill.paidCount < count) bill.occurrence(count - 1)?.let { final ->
                Text("Expected finish · ${shortBillDate(final.due)}", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
