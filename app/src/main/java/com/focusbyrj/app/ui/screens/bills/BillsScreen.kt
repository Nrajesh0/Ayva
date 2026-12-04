package com.focusbyrj.app.ui.screens.bills

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.focusbyrj.app.data.bills.*
import com.focusbyrj.app.service.BillReminders
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BillsScreen(open: (String) -> Unit, library: (BillKind) -> Unit, add: (BillKind) -> Unit) {
    var allUpcoming by rememberSaveable { mutableStateOf(false) }
    var addSheet by rememberSaveable { mutableStateOf(false) }
    var showDone by rememberSaveable { mutableStateOf(false) }
    val today = todayForBills()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbars = remember { SnackbarHostState() }
    val manager = context.getSystemService(NotificationManager::class.java)
    var notificationsAllowed by remember { mutableStateOf(manager.areNotificationsEnabled()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        notificationsAllowed = manager.areNotificationsEnabled()
        runCatching { BillReminders.enqueue(context) }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        notificationsAllowed = manager.areNotificationsEnabled()
        runCatching { BillReminders.enqueue(context) }
    }

    BillItems { records ->
        var agenda by remember { mutableStateOf(emptyList<BillOccurrence>()) }
        LaunchedEffect(records, today, allUpcoming) {
            agenda = withContext(Dispatchers.Default) { BillsAgenda.open(records, today, !allUpcoming) }
        }
        val overdue = agenda.takeWhile { it.due.isBefore(today) }
        val upcoming = agenda.drop(overdue.size)
        val spotlight = overdue.firstOrNull() ?: upcoming.firstOrNull()
        val done = remember(records, today) {
            records.flatMap { bill ->
                bill.completions.filter { YearMonth.from(it.recorded) == YearMonth.from(today) }.map { bill to it }
            }.sortedByDescending { it.second.recorded }
        }

        fun complete(item: BillOccurrence) {
            scope.launch(Dispatchers.Main.immediate) {
                var receipt: BillCompletion? = null
                if (!billWrite(context) {
                    receipt = BillsStore.complete(context, item.bill.id, item.number, item.due, today)
                }) return@launch
                val saved = receipt ?: return@launch
                val message = if (item.bill.kind == BillKind.EMI) "Installment recorded" else "Done for this cycle"
                if (snackbars.showSnackbar(message, actionLabel = "Undo", duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) {
                    billWrite(context) { BillsStore.undo(context, item.bill.id, saved) }
                }
            }
        }

        Box(Modifier.fillMaxSize()) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 84.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item("period") {
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        listOf("This month", "All upcoming").forEachIndexed { index, name ->
                            SegmentedButton(
                                selected = allUpcoming == (index == 1),
                                onClick = { allUpcoming = index == 1 },
                                shape = SegmentedButtonDefaults.itemShape(index, 2),
                                colors = SegmentedButtonDefaults.colors(
                                    activeContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    activeContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    inactiveContainerColor = MaterialTheme.colorScheme.surface,
                                ),
                            ) { Text(name) }
                        }
                    }
                }
                if (!allUpcoming) item("month") {
                    Text(labelMonth(today), color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 4.dp))
                }
                if (!notificationsAllowed && records.any { !it.paused && !it.archived && it.start != null && it.leads.isNotEmpty() }) {
                    item("notifications") {
                        BillRow("Notifications are off", "Saved dates still appear in Bills", BillKind.BILL, onClick = {
                            if (Build.VERSION.SDK_INT >= 33 && !context.getSharedPreferences("bills_ui", 0).getBoolean("asked", false)) {
                                context.getSharedPreferences("bills_ui", 0).edit().putBoolean("asked", true).apply()
                                permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                        }) { Icon(Icons.Default.KeyboardArrowRight, null) }
                    }
                }

                if (spotlight == null) {
                    item("empty") {
                        Surface(shape = BillPanelShape, color = MaterialTheme.colorScheme.surface) {
                            Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                BillGlyph(BillKind.BILL)
                                Text(if (records.isEmpty()) "Keep track of what’s due" else "Nothing due in this view",
                                    style = MaterialTheme.typography.titleLarge)
                                if (records.isEmpty()) Text("Add a card, subscription, bill, or installment.",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                else if (!allUpcoming) TextButton(onClick = { allUpcoming = true }) { Text("See all upcoming") }
                            }
                        }
                    }
                } else {
                    item("spotlight-title") { BillSection(if (overdue.isNotEmpty()) "Needs attention" else "Next due") }
                    item("spotlight-${spotlight.key}") {
                        AgendaRow(spotlight, today, { open(spotlight.bill.id) }, complete = { complete(spotlight) })
                    }
                }
                val remainingOverdue = overdue.filterNot { it.key == spotlight?.key }
                items(remainingOverdue, key = { it.key }) { item ->
                    AgendaRow(item, today, { open(item.bill.id) }, modifier = Modifier.animateItem())
                }
                val remainingUpcoming = upcoming.filterNot { it.key == spotlight?.key }
                if (remainingUpcoming.isNotEmpty()) item("upcoming-title") { BillSection("Upcoming") }
                if (allUpcoming) {
                    remainingUpcoming.groupBy { YearMonth.from(it.due) }.forEach { (month, group) ->
                        item("month-$month") {
                            Text(labelMonth(month.atDay(1)), color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(4.dp))
                        }
                        items(group, key = { it.key }) { item ->
                            AgendaRow(item, today, { open(item.bill.id) }, modifier = Modifier.animateItem())
                        }
                    }
                } else {
                    items(remainingUpcoming, key = { it.key }) { item ->
                        AgendaRow(item, today, { open(item.bill.id) }, modifier = Modifier.animateItem())
                    }
                }
                if (!allUpcoming && done.isNotEmpty()) {
                    item("done") {
                        TextButton(onClick = { showDone = !showDone }) {
                            Text(if (showDone) "Hide done this month" else "Done this month · ${done.size}")
                        }
                    }
                    if (showDone) items(done, key = { "done-${it.first.id}-${it.second.number}" }) { (bill, receipt) ->
                        BillRow(bill.title, "Done · ${shortBillDate(receipt.recorded)}", bill.kind, { open(bill.id) },
                            service = bill.service, modifier = Modifier.animateItem())
                    }
                }
                if (!allUpcoming) {
                    val pinned = records.filter { it.kind == BillKind.CARD && it.pinned && !it.archived }.take(2)
                    if (pinned.isNotEmpty()) item("pinned") {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            pinned.forEach { card ->
                                BillCardFace(card, Modifier.weight(1f).height(96.dp).clip(BillPanelShape).clickable { open(card.id) },
                                    compact = true)
                            }
                        }
                    }
                }
                item("manage-title") { BillSection("Manage") }
                items(BillKind.entries.filter { kind ->
                    kind == BillKind.CARD || kind == BillKind.SUBSCRIPTION || records.any { it.kind == kind }
                }, key = { "section-${it.name}" }) { kind ->
                    BillRow(libraryTitle(kind), null, kind, { library(kind) }) { Icon(Icons.Default.KeyboardArrowRight, null) }
                }
            }
            FloatingActionButton(
                onClick = { addSheet = true },
                modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
                shape = CircleShape,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ) { Icon(Icons.Default.Add, "Add bill or card") }
            SnackbarHost(snackbars, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 78.dp))
        }
    }
    if (addSheet) ModalBottomSheet(onDismissRequest = { addSheet = false }) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            BillSection("Add")
            BillKind.entries.forEach { kind ->
                BillRow(kind.label, null, kind, onClick = {
                    addSheet = false
                    add(kind)
                }) { Icon(Icons.Default.KeyboardArrowRight, null) }
            }
        }
    }
}

@Composable
private fun AgendaRow(
    item: BillOccurrence, today: LocalDate, open: () -> Unit, modifier: Modifier = Modifier, complete: (() -> Unit)? = null,
) {
    val bill = item.bill
    val meta = dueText(item.due, today, bill.kind == BillKind.SUBSCRIPTION) +
        if (bill.lastFour.isBlank()) "" else " · •• ${bill.lastFour}"
    val amount = item.amount?.let { billMoney(it, bill.currency) }?.let {
        if (bill.kind == BillKind.SUBSCRIPTION) it + billPeriod(bill.repeat) else it
    }
    BillRow(bill.title, meta, bill.kind, open, modifier, bill.service, amount,
        attention = item.due.isBefore(today)) {
        if (complete != null && bill.kind != BillKind.SUBSCRIPTION) {
            Spacer(Modifier.width(5.dp))
            FilledTonalButton(onClick = complete, contentPadding = PaddingValues(horizontal = 12.dp),
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                )) {
                Text("Done")
            }
        }
    }
}

internal fun libraryTitle(kind: BillKind) = when (kind) {
    BillKind.CARD -> "Cards"
    BillKind.SUBSCRIPTION -> "Subscriptions"
    BillKind.BILL -> "Other bills"
    BillKind.EMI -> "EMIs & loans"
}

@Composable
internal fun BillsLibrary(kind: BillKind, back: () -> Unit, add: () -> Unit, open: (String) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var search by rememberSaveable { mutableStateOf(false) }
    var view by rememberSaveable { mutableStateOf("Active") }
    val today = todayForBills()
    BillPage(libraryTitle(kind), back, actions = {
        IconButton(onClick = { search = !search; if (!search) query = "" }) {
            Icon(if (search) Icons.Default.Clear else Icons.Default.Search, if (search) "Close search" else "Search")
        }
        IconButton(onClick = add) { Icon(Icons.Default.Add, "Add ${kind.label.lowercase()}") }
    }) {
        BillItems { records ->
            val types = records.filter { it.kind == kind }
            val filtered = types.filter { bill ->
                val inView = when (view) {
                    "Archived" -> bill.archived
                    "Paused" -> bill.paused && !bill.archived
                    else -> !bill.archived && !bill.paused
                }
                inView && (query.isBlank() || listOf(bill.title, bill.bank, bill.lastFour)
                    .any { it.contains(query.trim(), ignoreCase = true) })
            }.sortedWith(compareByDescending<Bill> { it.pinned }
                .thenBy { it.next(if (kind == BillKind.SUBSCRIPTION) today else null)?.due ?: LocalDate.MAX }
                .thenBy { it.title })
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (search) item("search") {
                    OutlinedTextField(query, { query = it.take(100) }, Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text("Search ${libraryTitle(kind).lowercase()}") })
                }
                item("views") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Active", "Paused", "Archived").forEach { choice ->
                            FilterChip(selected = view == choice, onClick = { view = choice }, label = { Text(choice) }, colors = billChipColors())
                        }
                    }
                }
                if (filtered.isEmpty()) item("empty") {
                    Column(Modifier.padding(12.dp)) {
                        Text(if (query.isNotBlank()) "No matching items" else "No ${view.lowercase()} items")
                        if (view == "Active" && query.isBlank()) TextButton(onClick = add) { Text("Add ${kind.label.lowercase()}") }
                    }
                }
                if (kind == BillKind.CARD && filtered.isNotEmpty() && query.isBlank() && view == "Active") {
                    item("wallet") { BillCardStack(filtered.take(3), today, open) }
                    item("list-title") { BillSection("All cards") }
                }
                items(filtered, key = { it.id }) { bill ->
                    val next = bill.next(if (bill.kind == BillKind.SUBSCRIPTION) today else null)
                    val detail = when {
                        bill.kind == BillKind.EMI && bill.paidCount == bill.installments -> "Completed"
                        next != null -> dueText(next.due, today, bill.kind == BillKind.SUBSCRIPTION)
                        bill.kind == BillKind.CARD -> "No due date"
                        else -> "Done"
                    }
                    BillRow(bill.title, detail + if (bill.lastFour.isBlank()) "" else " · •• ${bill.lastFour}", kind,
                        { open(bill.id) }, Modifier.animateItem(), bill.service,
                        if (kind == BillKind.SUBSCRIPTION) bill.amount?.let { billMoney(it, bill.currency) + billPeriod(bill.repeat) } else null)
                }
            }
        }
    }
}

@Composable
private fun BillCardStack(cards: List<Bill>, today: LocalDate, open: (String) -> Unit) {
    var spread by rememberSaveable { mutableStateOf(false) }
    var frontId by rememberSaveable { mutableStateOf<String?>(null) }
    val front = cards.firstOrNull { it.id == frontId } ?: cards.first()
    val ordered = listOf(front) + cards.filter { it.id != front.id }
    val stackHeight by animateDpAsState(if (spread) (ordered.size * 162 - 10).dp
        else (154 + (ordered.size - 1) * 24).dp, tween(240), label = "card stack size")
    val threshold = LocalViewConfiguration.current.touchSlop * 2
    Column(Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().height(stackHeight).pointerInput(ordered.size, spread, threshold) {
            if (ordered.size < 2 || spread) return@pointerInput
            var travel = 0f
            detectVerticalDragGestures(
                onDragStart = { travel = 0f },
                onVerticalDrag = { change, distance -> change.consume(); travel += distance },
                onDragEnd = { if (kotlin.math.abs(travel) > threshold) spread = true },
            )
        }) {
            ordered.asReversed().forEachIndexed { backIndex, card ->
                key(card.id) {
                    val index = ordered.indexOf(card)
                    val offset by animateDpAsState(if (spread) (index * 162).dp else (backIndex * 24).dp,
                        tween(240), label = "card position")
                    BillCardFace(card, Modifier.fillMaxWidth().offset { IntOffset(0, offset.roundToPx()) }.height(154.dp)
                        .zIndex(backIndex.toFloat()).clip(BillPanelShape)
                        .clickable(onClickLabel = if (card.id == front.id || spread) "Open ${card.title}" else "Bring ${card.title} forward") {
                            if (card.id == front.id || spread) open(card.id) else frontId = card.id
                        }, detail = card.next()?.let { dueText(it.due, today) })
                }
            }
        }
        AnimatedVisibility(ordered.size > 1) {
            TextButton(onClick = { spread = !spread }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text(if (spread) "Stack cards" else "Spread cards")
            }
        }
    }
}
