package com.focusbyrj.app.ui.screens.bills

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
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
    reminderCycle: BillCycle? = null,
) {
    BillItems { items ->
        val bill = items.firstOrNull { it.id == id }
        if (bill == null) BillPage("Bills", back) { Text("This item is unavailable.", Modifier.padding(20.dp)) }
        else BillDetailContent(bill, items, back, edit, open, cardTransition, reminderCycle)
    }
}

@Composable
private fun BillDetailContent(bill: Bill, records: List<Bill>, back: () -> Unit, edit: () -> Unit, open: (String) -> Unit,
    cardTransition: (@Composable (String) -> Modifier)?,
    reminderCycle: BillCycle?,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val today = todayForBills()
    var alertRefresh by remember { mutableIntStateOf(0) }
    var showReminderSettings by rememberSaveable(bill.id) { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { alertRefresh++ }
    var payment by remember(bill.id) { mutableStateOf<BillPaymentReceipt?>(null) }
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }

    var operation by rememberSaveable(bill.id) { mutableStateOf<BillChange?>(null) }
    var adjustmentNumber by rememberSaveable(bill.id) { mutableIntStateOf(-1) }
    var renewalToken by rememberSaveable(bill.id) { mutableStateOf<String?>(null) }
    var updating by remember { mutableStateOf(false) }

    fun modify(updated: Bill, reviewed: Bill = bill, onSaved: () -> Unit = { operation = null }) {
        if (updating) return
        updating = true
        scope.launch(Dispatchers.Main.immediate) {
            try {
                if (billWrite(context) { BillsStore.save(context, updated, reviewed) }) onSaved()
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

    val reminder = reminderCycle?.let(bill::openOccurrence)
    val recent = bill.recentRenewal(today)
    val first = reminder ?: recent?.takeIf { bill.autoPay }
        ?: bill.next(today.takeIf { bill.kind == BillKind.SUBSCRIPTION })
    val active = !bill.ended && !bill.archived && !bill.paused
    val confirmed = payment?.takeIf { it.completion in bill.completions && !bill.archived && !bill.ended }
    var showSchedule by rememberSaveable(bill.id) { mutableStateOf(false) }
    val events = remember(bill, today, showSchedule, reminderCycle) {
        when (bill.kind) {
            BillKind.EMI -> if (showSchedule) bill.openThrough(LocalDate.MAX).filter { it.number != first?.number }.toList() else emptyList()
            BillKind.SUBSCRIPTION, BillKind.CARD -> emptyList()
            BillKind.BILL -> (bill.openThrough(today.minusDays(1)).toList() + listOfNotNull(bill.next(today)))
                .filter { it.number != first?.number }.distinctBy { it.number }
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
                    BillRow(status, bill.endedOn?.let(::shortBillDate), bill.kind, null,
                        value = bill.closingAmount?.let { billMoney(it, bill.currency) })
                }
                if (bill.archived || bill.paused) item("state") {
                    BillRow(if (bill.archived) "Archived" else "Reminders paused", null, bill.kind, {
                        modify(bill.copy(archived = false, paused = if (bill.archived) bill.paused else false))
                    }) { Text(if (bill.archived) "Restore" else "Resume", color = MaterialTheme.colorScheme.primary) }
                }
                if (bill.kind == BillKind.EMI) item("progress") { InstallmentProgress(bill) }
                confirmed?.let {
                    item("confirmed-payment") {
                        BillPaymentConfirmation(confirmed, confirmed.nextDue(today), showBillName = false, onUndo = {
                            scope.launch {
                                if (billWrite(context) { BillsStore.undo(context, bill.id, confirmed.completion) } &&
                                    payment == confirmed) payment = null
                            }
                        }, onDismiss = { payment = null })
                    }
                }
                if (reminderCycle != null && reminder == null && confirmed == null) item("inactive-reminder") {
                    Text("This reminder is no longer active", Modifier.padding(8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (first != null) item("next-payment") {
                    NextPayment(bill, first, today, active, onRecord = {
                        if (bill.kind == BillKind.SUBSCRIPTION) renewalToken = first.cycle.token else record(first)
                    }, onChange = { changeCycle(first) })
                }
                if (active && recent != null && recent.number != first?.number) item("recent-renewal") {
                    BillRow("Recent renewal", shortBillDate(recent.due), bill.kind, { renewalToken = recent.cycle.token },
                        service = bill.service, value = recent.amount?.let { billMoney(it, bill.currency) }) {
                        TextButton(onClick = { renewalToken = recent.cycle.token }) { Text("Review") }
                    }
                }
                if (confirmed == null && first == null && bill.kind == BillKind.CARD && bill.start != null && bill.completions.isNotEmpty()) {
                    item("settled") { BillRow("Last payment recorded", shortBillDate(bill.completions.maxOf { it.recorded }), bill.kind, null) }
                }
                if (events.isEmpty() && bill.start == null && bill.cardType == SavedCardType.CREDIT) item("date") {
                    EditorOption("Next due date", "Add a date", edit)
                }
                if (bill.start != null && !bill.ended && !bill.archived) item("reminders") {
                    val now = ZonedDateTime.now()
                    val (alert, blocked) = remember(bill, now.toLocalDate(), now.hour, now.minute, alertRefresh) {
                        BillReminders.nextAlert(context, bill, now) to BillReminders.notificationsBlocked(context, bill.kind)
                    }
                    val label = when {
                        bill.paused -> "Paused"
                        bill.leads.isEmpty() -> "Off"
                        blocked -> "Notifications are off"
                        alert == null -> "No upcoming alerts"
                        else -> formatBillAlert(alert)
                    }
                    EditorOption("Reminders", label, onClick = { showReminderSettings = true })
                }
                val snoozeItem = first?.takeIf { BillReminders.canSnooze(it) }
                if (snoozeItem != null && active) item("snooze") {
                    var snoozeMessage by remember(snoozeItem.key) { mutableStateOf<String?>(null) }
                    var choosing by remember(snoozeItem.key) { mutableStateOf(false) }
                    EditorOption("Snooze", snoozeMessage ?: "Choose a time", onClick = { choosing = true })
                    fun postpone(choice: BillReminders.Snooze) {
                        choosing = false
                        scope.launch(Dispatchers.Main.immediate) {
                            try {
                                val until = BillReminders.snooze(context, snoozeItem, choice)
                                alertRefresh++
                                snoozeMessage = if (until != null) "Snoozed · ${formatBillAlert(until)}" else "Reminder unavailable"
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                snoozeMessage = "Couldn’t snooze. Try again."
                            }
                        }
                    }
                    if (choosing) AlertDialog(
                        onDismissRequest = { choosing = false },
                        title = { Text("Remind me again") },
                        text = {
                            Column {
                                TextButton(onClick = { postpone(BillReminders.Snooze.HOUR) }) { Text("In 1 hour") }
                                TextButton(onClick = { postpone(BillReminders.Snooze.TOMORROW) }) { Text("Tomorrow at 9 AM") }
                            }
                        },
                        confirmButton = { TextButton(onClick = { choosing = false }) { Text("Cancel") } },
                    )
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
                if (bill.completions.isNotEmpty()) item("history-title") { BillSection("History") }
                items(bill.completions.sortedByDescending { it.recorded }, key = { "history-${it.number}" }) { receipt ->
                    BillRow(when (bill.kind) {
                            BillKind.EMI -> "Installment ${receipt.number + 1}"
                            BillKind.SUBSCRIPTION -> "Renewal confirmed"
                            else -> "Payment recorded"
                        },
                        "Due ${shortBillDate(receipt.due)} · recorded ${shortBillDate(receipt.recorded)}", bill.kind, null, Modifier.animateItem(),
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
        }
    }

    if (showReminderSettings) {
        val reviewed = remember(bill.id) { bill }
        BillReminderSheet(reviewed, close = { showReminderSettings = false }, saving = updating) { leads, time ->
            modify(reviewed.copy(leads = leads, remindAt = time), reviewed) {
                showReminderSettings = false
                alertRefresh++
            }
        }
    }

    val renewal = renewalToken?.let(BillCycle::parse)?.let(bill::openOccurrence)
    if (active && renewal != null) AlertDialog(
        onDismissRequest = { renewalToken = null },
        title = { Text("Confirm renewal?") },
        text = {
            val price = renewal.amount?.let { " · ${billMoney(it, bill.currency)}" }.orEmpty()
            Text("${bill.title} · ${shortBillDate(renewal.due)}$price")
        },
        dismissButton = { TextButton(onClick = { renewalToken = null }) { Text("Cancel") } },
        confirmButton = { TextButton(onClick = { renewalToken = null; record(renewal) }) { Text("Confirm") } },
    )
    operation?.let { action ->
        val reviewed = remember(action, adjustmentNumber) { bill }
        val cycle = when (action) {
            BillChange.CYCLE -> reviewed.occurrence(adjustmentNumber)
                ?.takeUnless { candidate -> reviewed.completions.any { it.number == candidate.number } }
            BillChange.PRICE -> reviewed.next(today)
            BillChange.REVISE, BillChange.END -> reviewed.next()
        }
        if (cycle != null || action == BillChange.END) key(action, cycle?.number) {
            BillChangeDialog(reviewed, action, cycle, today, updating, { operation = null }) {
                modify(it, reviewed)
            }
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

private fun formatBillAlert(alert: ZonedDateTime): String =
    "${shortBillDate(alert.toLocalDate())} · ${alert.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))}"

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
                    bill.kind == BillKind.SUBSCRIPTION -> if (event.due < today) "Review renewal" else "Next renewal"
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
                    if (bill.kind == BillKind.CARD || bill.kind == BillKind.EMI) {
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
