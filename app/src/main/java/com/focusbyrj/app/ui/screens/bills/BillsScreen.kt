package com.focusbyrj.app.ui.screens.bills

import android.Manifest
import android.app.NotificationManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
internal fun BillsScreen(open: (String, BillCycle?) -> Unit, library: (BillKind) -> Unit, add: (BillKind) -> Unit) {
    var nextPerItem by rememberSaveable { mutableStateOf(false) }
    var addSheet by rememberSaveable { mutableStateOf(false) }
    var showDone by rememberSaveable { mutableStateOf(false) }
    val today = todayForBills()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var payment by remember { mutableStateOf<BillPaymentReceipt?>(null) }
    val manager = context.getSystemService(NotificationManager::class.java)
    var notificationRefresh by remember { mutableIntStateOf(0) }
    val notificationsAllowed = remember(notificationRefresh) { manager.areNotificationsEnabled() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        notificationRefresh++
        runCatching { BillReminders.enqueue(context) }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        notificationRefresh++
        runCatching { BillReminders.enqueue(context) }
    }

    BillItems { records ->
        var agenda by remember { mutableStateOf<List<BillOccurrence>?>(null) }
        LaunchedEffect(records, today, nextPerItem) {
            agenda = withContext(Dispatchers.Default) { BillsAgenda.open(records, today, !nextPerItem) }
        }
        val activeKinds = remember(records) {
            records.filter { !it.ended && !it.paused && !it.archived && it.start != null &&
                it.leads.isNotEmpty() && it.next() != null }.map(Bill::kind).distinct()
        }
        val blockedKinds = remember(activeKinds, notificationRefresh) {
            if (!notificationsAllowed) emptyList() else activeKinds.filter { BillReminders.notificationsBlocked(context, it) }
        }
        val monthEnd = YearMonth.from(today).atEndOfMonth()
        val currentAgenda = agenda.orEmpty()
        val visibleAgenda = if (nextPerItem) currentAgenda else currentAgenda.takeWhile { it.due <= monthEnd }
        val confirmedPayment = payment?.takeIf { entry ->
            records.any { bill -> bill.id == entry.bill.id && !bill.archived && !bill.ended && entry.completion in bill.completions }
        }
        val overdue = visibleAgenda.takeWhile { it.due.isBefore(today) }
        val upcoming = visibleAgenda.drop(overdue.size)
        val spotlight = overdue.firstOrNull() ?: upcoming.firstOrNull()
        val done = remember(records, today) {
            records.flatMap { bill ->
                bill.completions.filter { YearMonth.from(it.recorded) == YearMonth.from(today) }.map { bill to it }
            }.sortedByDescending { it.second.recorded }
        }

        fun complete(item: BillOccurrence) {
            scope.launch(Dispatchers.Main.immediate) {
                recordBillPayment(context, item, today)?.let { payment = it }
            }
        }

        Box(Modifier.fillMaxSize()) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 84.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!notificationsAllowed && activeKinds.isNotEmpty()) {
                    item("notifications") {
                        BillRow("Notifications are off", "Saved dates still appear in Bills", BillKind.BILL, onClick = {
                            if (Build.VERSION.SDK_INT >= 33 && !context.getSharedPreferences("bills_ui", 0).getBoolean("asked", false)) {
                                context.getSharedPreferences("bills_ui", 0).edit().putBoolean("asked", true).apply()
                                permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else BillReminders.openNotificationSettings(context)
                        }) { Icon(Icons.Default.KeyboardArrowRight, null) }
                    }
                }

                items(blockedKinds, key = { "channel-${it.name}" }) { kind ->
                    BillRow("Notifications off for ${libraryTitle(kind).lowercase()}", "Open Android settings", kind,
                        { BillReminders.openNotificationSettings(context, kind) }) { Icon(Icons.Default.KeyboardArrowRight, null) }
                }
                item("spotlight") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        AnimatedVisibility(
                            visible = confirmedPayment != null,
                            enter = expandVertically(tween(220)) + fadeIn(tween(180)),
                            exit = shrinkVertically(tween(160)) + fadeOut(tween(120)),
                        ) {
                            confirmedPayment?.let { confirmed ->
                                val next = confirmed.nextDue(today)?.takeIf { nextPerItem || YearMonth.from(it) == YearMonth.from(today) }
                                BillPaymentConfirmation(confirmed, next, showBillName = true, onUndo = {
                                    scope.launch {
                                        if (billWrite(context) { BillsStore.undo(context, confirmed.bill.id, confirmed.completion) } &&
                                            payment == confirmed) payment = null
                                    }
                                }, onDismiss = { payment = null })
                            }
                        }
                        val ready = agenda != null
                        if (spotlight == null && ready) {
                            Surface(shape = BillPanelShape, color = MaterialTheme.colorScheme.surface) {
                                Column(Modifier.padding(20.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    BillGlyph(BillKind.BILL)
                                    val title = when {
                                        records.isEmpty() -> "Keep track of what’s due"
                                        nextPerItem -> "Nothing upcoming"
                                        done.isNotEmpty() -> "All caught up this month"
                                        else -> "Nothing due this month"
                                    }
                                    Text(title, style = MaterialTheme.typography.titleLarge)
                                    if (records.isEmpty()) {
                                        FilledTonalButton(onClick = { addSheet = true }) { Text("Add your first item") }
                                    } else if (!nextPerItem) TextButton(onClick = { nextPerItem = true }) { Text("See next per item") }
                                }
                            }
                        } else if (spotlight != null) {
                            AgendaSpotlight(spotlight, today, overdue.size, { open(spotlight.bill.id, spotlight.cycle) }) { complete(spotlight) }
                        }
                    }
                }
                item("libraries") {
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        BillKind.entries.forEach { kind ->
                            Column(Modifier.weight(if (kind == BillKind.SUBSCRIPTION) 1.28f else 1f)
                                .clip(BillPanelShape).clickable { library(kind) }.padding(vertical = 7.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                BillGlyph(kind)
                                Text(if (kind == BillKind.EMI) "EMIs" else libraryTitle(kind),
                                    style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.sp),
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
                if (records.isNotEmpty()) item("period") {
                    BillSection("Agenda")
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        listOf("This month", "Next per item").forEachIndexed { index, name ->
                            SegmentedButton(
                                selected = nextPerItem == (index == 1),
                                onClick = { nextPerItem = index == 1 },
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
                val remainingOverdue = overdue.filterNot { it.key == spotlight?.key }
                if (remainingOverdue.isNotEmpty()) item("more-overdue") { BillSection("Also needs attention") }
                items(remainingOverdue, key = { it.key }) { item ->
                    AgendaRow(item, today, { open(item.bill.id, item.cycle) }, modifier = Modifier.animateItem())
                }
                val remainingUpcoming = upcoming.filterNot { it.key == spotlight?.key }
                if (remainingUpcoming.isNotEmpty()) item("upcoming-title") { BillSection("Upcoming") }
                if (nextPerItem) {
                    remainingUpcoming.groupBy { YearMonth.from(it.due) }.forEach { (month, group) ->
                        item("month-$month") {
                            Text(labelMonth(month.atDay(1)), color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(4.dp))
                        }
                        items(group, key = { it.key }) { item ->
                            AgendaRow(item, today, { open(item.bill.id, item.cycle) }, modifier = Modifier.animateItem())
                        }
                    }
                } else {
                    items(remainingUpcoming, key = { it.key }) { item ->
                        AgendaRow(item, today, { open(item.bill.id, item.cycle) }, modifier = Modifier.animateItem())
                    }
                }
                if (!nextPerItem && done.isNotEmpty()) {
                    item("done") {
                        TextButton(onClick = { showDone = !showDone }) {
                            Text(if (showDone) "Hide done this month" else "Done this month · ${done.size}")
                        }
                    }
                    if (showDone) items(done, key = { "done-${it.first.id}-${it.second.number}" }) { (bill, receipt) ->
                        BillRow(bill.title, "Done · ${shortBillDate(receipt.recorded)}", bill.kind, { open(bill.id, null) },
                            service = bill.service, modifier = Modifier.animateItem(), card = bill.takeIf { it.kind == BillKind.CARD })
                    }
                }
                if (!nextPerItem) {
                    val pinned = records.filter { it.kind == BillKind.CARD && it.pinned && !it.archived }.take(2)
                    if (pinned.isNotEmpty()) item("pinned") {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            pinned.forEach { card ->
                                BillCardFace(card, Modifier.weight(1f).height(96.dp).clip(BillPanelShape).clickable { open(card.id, null) },
                                    compact = true)
                            }
                        }
                    }
                }
            }
            if (records.isNotEmpty()) FloatingActionButton(
                onClick = { addSheet = true },
                modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
                shape = CircleShape,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ) { Icon(Icons.Default.Add, "Add bill or card") }
        }
    }
    if (addSheet) ModalBottomSheet(onDismissRequest = { addSheet = false }) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 24.dp)
            .heightIn(max = 440.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            BillSection("Add to Bills")
            BillKind.entries.forEach { kind ->
                val description = when (kind) {
                    BillKind.CARD -> "Card wallet and credit card due dates"
                    BillKind.SUBSCRIPTION -> "Renewals and free trials"
                    BillKind.BILL -> "Rent, utilities, and other due dates"
                    BillKind.EMI -> "Installments and repayment progress"
                }
                BillRow(kind.label, description, kind, onClick = {
                    addSheet = false
                    add(kind)
                }) { Icon(Icons.Default.KeyboardArrowRight, null) }
            }
        }
    }
}

@Composable
private fun AgendaSpotlight(item: BillOccurrence, today: LocalDate, overdue: Int, open: () -> Unit, complete: () -> Unit) {
    val bill = item.bill
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth(), shape = BillPanelShape, color = colors.surfaceContainerHigh) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(if (overdue == 0) "Next due" else "Needs attention · $overdue",
                style = MaterialTheme.typography.labelLarge, color = if (overdue == 0) colors.primary else colors.error)
            Row(Modifier.fillMaxWidth().clickable(onClick = open), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (bill.kind == BillKind.CARD) BillCardThumb(bill) else BillGlyph(bill.kind, bill.service, bill.title)
                Column(Modifier.weight(1f)) {
                    Text(bill.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    val date = item.dateLabel(today)
                    val supporting = if (bill.lastFour.isBlank()) date else "$date · •• ${bill.lastFour}"
                    Text(supporting, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                }
                item.amount?.let { Text(billMoney(it, bill.currency), style = MaterialTheme.typography.titleMedium) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                val review = item.isTrial || bill.autoPay || bill.kind == BillKind.SUBSCRIPTION || bill.kind == BillKind.EMI
                FilledTonalButton(onClick = if (review) open else complete) {
                    Text(when {
                        item.isTrial -> "Review trial"
                        bill.autoPay -> "Check payment"
                        bill.kind == BillKind.SUBSCRIPTION -> "Review renewal"
                        else -> bill.kind.recordLabel()
                    })
                }
            }
        }
    }
}

@Composable
private fun AgendaRow(
    item: BillOccurrence, today: LocalDate, open: () -> Unit, modifier: Modifier = Modifier,
) {
    val bill = item.bill
    val meta = item.dateLabel(today) +
        if (bill.lastFour.isBlank()) "" else " · •• ${bill.lastFour}"
    val amount = item.amount?.let { billMoney(it, bill.currency) }?.let {
        if (bill.kind == BillKind.SUBSCRIPTION) it + billPeriod(bill.repeat) else it
    }
    BillRow(bill.title, meta, bill.kind, open, modifier, bill.service, amount,
        attention = item.due.isBefore(today), card = bill.takeIf { it.kind == BillKind.CARD })

}

internal fun libraryTitle(kind: BillKind) = when (kind) {
    BillKind.CARD -> "Cards"
    BillKind.SUBSCRIPTION -> "Subscriptions"
    BillKind.BILL -> "Other bills"
    BillKind.EMI -> "EMIs & loans"
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun BillsLibrary(kind: BillKind, back: () -> Unit, add: () -> Unit, open: (String) -> Unit,
    cardTransition: (@Composable (String) -> Modifier)? = null,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var search by rememberSaveable { mutableStateOf(false) }
    var view by rememberSaveable { mutableStateOf("Active") }
    val today = todayForBills()
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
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
                    "Paused" -> bill.paused && !bill.archived && !bill.ended
                    "Finished" -> !bill.archived && (bill.ended || bill.kind == BillKind.EMI && bill.paidCount == bill.installments)
                    else -> !bill.archived && !bill.paused && !bill.ended &&
                        !(bill.kind == BillKind.EMI && bill.paidCount == bill.installments)
                }
                inView && (query.isBlank() || listOf(bill.title, bill.bank, bill.lastFour)
                    .any { it.contains(query.trim(), ignoreCase = true) })
            }.sortedWith(compareByDescending<Bill> { it.pinned }
                .thenBy { it.next(if (kind == BillKind.SUBSCRIPTION) today else null)?.due ?: LocalDate.MAX }
                .thenBy { it.title })
            LazyColumn(state = listState, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                if (kind == BillKind.EMI || kind == BillKind.SUBSCRIPTION) item("finished-filter") {
                    TextButton(onClick = { view = if (view == "Finished") "Active" else "Finished" }) {
                        Text(if (view == "Finished") "Back to active" else "View finished")
                    }
                }
                if (filtered.isEmpty()) item("empty") {
                    Column(Modifier.padding(12.dp)) {
                        Text(if (query.isNotBlank()) "No matching items" else "No ${view.lowercase()} items")
                        if (view == "Active" && query.isBlank()) TextButton(onClick = add) { Text("Add ${kind.label.lowercase()}") }
                    }
                }
                if (kind == BillKind.CARD && filtered.isNotEmpty() && query.isBlank() && view == "Active") {
                    item("wallet") {
                        BillCardStack(filtered.take(5), today, open, cardTransition) {
                            scope.launch { listState.animateScrollToItem(if (search) 3 else 2) }
                        }
                    }
                    item("list-title") { BillSection("All cards") }
                }
                if (kind == BillKind.SUBSCRIPTION && view == "Active" && query.isBlank() && filtered.isNotEmpty()) {
                    val annual = filtered.filterNot { it.ended }.groupBy { it.currency }
                    if (annual.isNotEmpty()) item("annual") {
                        Surface(shape = BillPanelShape, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Estimated per year", style = MaterialTheme.typography.labelLarge)
                                annual.toSortedMap().forEach { (currency, plans) ->
                                    val cost = plans.sumOf { plan -> (plan.next(today)?.amount ?: plan.amount ?: 0) * when (plan.repeat) {
                                        BillRepeat.WEEKLY -> 52
                                        BillRepeat.MONTHLY -> 12
                                        else -> 1
                                    } }
                                    Text(billMoney(cost, currency), style = MaterialTheme.typography.titleLarge)
                                }
                            }
                        }
                    }
                }
                items(filtered, key = { it.id }) { bill ->
                    val next = bill.recentRenewal(today).takeIf { bill.autoPay }
                        ?: bill.next(today.takeIf { bill.kind == BillKind.SUBSCRIPTION })
                    val detail = when {
                        bill.ended -> if (kind == BillKind.EMI) "Closed" else "Ended"
                        bill.kind == BillKind.EMI && bill.paidCount == bill.installments -> "Completed"
                        next != null -> next.dateLabel(today)
                        bill.kind == BillKind.CARD && bill.start != null && bill.completions.isNotEmpty() ->
                            "Paid · ${shortBillDate(bill.completions.maxOf { it.recorded })}"
                        bill.kind == BillKind.CARD -> "No due date"
                        else -> "Done"
                    }
                    BillRow(bill.title, detail + if (bill.lastFour.isBlank()) "" else " · •• ${bill.lastFour}", kind,
                        { open(bill.id) }, Modifier.animateItem(), bill.service,
                        if (kind == BillKind.SUBSCRIPTION) (next?.amount ?: bill.amount)?.let { billMoney(it, bill.currency) + billPeriod(bill.repeat) } else null,
                        card = bill.takeIf { kind == BillKind.CARD })
                }
            }
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun SharedTransitionScope.walletCardTransition(id: String, visibility: AnimatedVisibilityScope): Modifier =
    Modifier.sharedBounds(rememberSharedContentState(key = "bills-wallet-$id"), visibility)

@Composable
private fun BillCardStack(cards: List<Bill>, today: LocalDate, open: (String) -> Unit,
    cardTransition: (@Composable (String) -> Modifier)?, showAll: () -> Unit,
) {
    var spread by rememberSaveable { mutableStateOf(false) }
    var frontId by rememberSaveable { mutableStateOf<String?>(null) }
    val frontIndex = cards.indexOfFirst { it.id == frontId }.coerceAtLeast(0)
    val front = cards[frontIndex]
    val ordered = if (spread) cards else cards.drop(frontIndex) + cards.take(frontIndex)
    val stackHeight by animateDpAsState(if (spread) (ordered.size * 162 - 10).dp
        else (154 + (ordered.size - 1) * 24).dp, tween(240), label = "card stack size")
    val threshold = LocalViewConfiguration.current.touchSlop * 3
    val haptics = LocalHapticFeedback.current
    var drag by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    val displacement by animateFloatAsState(drag, if (dragging) snap() else spring(), label = "wallet drag")
    Column(Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().height(stackHeight).pointerInput(ordered.map { it.id }, spread, threshold) {
            if (ordered.size < 2 || spread) return@pointerInput
            detectHorizontalDragGestures(
                onDragStart = { dragging = true; drag = 0f },
                onHorizontalDrag = { change, distance ->
                    change.consume()
                    drag = (drag + distance).coerceIn(-threshold * 3, threshold * 3)
                },
                onDragCancel = { dragging = false; drag = 0f },
                onDragEnd = {
                    if (kotlin.math.abs(drag) > threshold) {
                        val step = if (drag < 0f) 1 else -1
                        frontId = cards[Math.floorMod(frontIndex + step, cards.size)].id
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                    dragging = false
                    drag = 0f
                },
            )
        }) {
            ordered.asReversed().forEachIndexed { backIndex, card ->
                key(card.id) {
                    val index = ordered.indexOf(card)
                    val offset by animateDpAsState(if (spread) (index * 162).dp else (backIndex * 24).dp,
                        tween(240), label = "card position")
                    val scale by animateFloatAsState(if (spread) 1f else 1f - index * 0.035f,
                        tween(240), label = "card depth")
                    val shared = cardTransition?.invoke(card.id) ?: Modifier
                    BillCardFace(card, Modifier.fillMaxWidth().scale(scale).offset {
                        IntOffset(0, offset.roundToPx())
                    }.graphicsLayer {
                        translationX = displacement * if (index == 0) 0.65f else 0.14f
                        rotationZ = if (index == 0) (displacement / (threshold * 3)) * 3f else 0f
                    }.height(154.dp).then(shared)
                        .zIndex(backIndex.toFloat()).clip(BillPanelShape)
                        .clickable(onClickLabel = if (card.id == front.id || spread) "Open ${card.title}" else "Bring ${card.title} forward") {
                            if (card.id == front.id || spread) open(card.id) else frontId = card.id
                        }, detail = card.next()?.let { dueText(it.due, today) })
                }
            }
        }
        AnimatedVisibility(cards.size > 1 && !spread) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                cards.forEachIndexed { index, card ->
                    val selected = index == frontIndex
                    Box(Modifier.size(48.dp)
                        .semantics { contentDescription = "Show ${card.title}" }
                        .selectable(selected, role = Role.Button, onClick = { frontId = card.id }),
                        contentAlignment = Alignment.Center) {
                        Box(Modifier.size(width = if (selected) 16.dp else 6.dp, height = 6.dp)
                            .background(if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f), CircleShape))
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            AnimatedVisibility(ordered.size > 1) {
                TextButton(onClick = { spread = !spread }) { Text(if (spread) "Stack cards" else "Spread cards") }
            }
            TextButton(onClick = showAll) { Text("Show all cards") }
        }
    }
}
