package com.focusbyrj.app.ui.screens.bills

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.focusbyrj.app.data.bills.*
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.coroutines.launch

@Composable
internal fun BillsBar(title: String, search: () -> Unit, add: () -> Unit, select: (Int) -> Unit,
                      library: (BillKind) -> Unit, account: () -> Unit, settings: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp).heightIn(min = 54.dp),
        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = search) { Icon(Icons.Default.Search, "Search all bills") }
        Box {
            Row(Modifier.clip(CircleShape).clickable { menu = true }.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Icon(Icons.Default.KeyboardArrowDown, "Bills views and libraries", Modifier.size(20.dp))
            }
            DropdownMenu(menu, { menu = false }) {
                listOf("Calendar", "Next per item", "Paid history").forEachIndexed { index, name ->
                    DropdownMenuItem(text = { Text(name) }, onClick = { menu = false; select(index) })
                }
                HorizontalDivider()
                BillKind.entries.forEach { kind ->
                    DropdownMenuItem(text = { Text(libraryTitle(kind)) }, onClick = { menu = false; library(kind) })
                }
                HorizontalDivider()
                DropdownMenuItem(text = { Text("Account") }, onClick = { menu = false; account() })
                DropdownMenuItem(text = { Text("Settings") }, onClick = { menu = false; settings() })
            }
        }
        IconButton(onClick = add) { Icon(Icons.Default.Add, "Add bill or card") }
    }
}

// January 1900 through December 2199, inclusive.
internal const val BILL_MONTH_COUNT = 300 * 12
internal fun YearMonth.billPage() = (year - 1900) * 12 + monthValue - 1
internal fun billPageMonth(index: Int): YearMonth = YearMonth.of(1900 + index / 12, index % 12 + 1)

@Composable
private fun MonthSummary(data: BillMonth?, current: Boolean) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(if (current) "Remaining this month" else "Outstanding balance",
            style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
        if (data == null) {
            Box(Modifier.height(46.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(20.dp)) }
            return@Column
        }
        val totals = data.totals.ifEmpty { mapOf("INR" to 0L) }
        totals.forEach { (code, amount) ->
            val label = if (data.totals.isEmpty() && data.missing > 0) "—" else billMoney(amount, code)
            val size = when { label.length > 14 -> 22; label.length > 10 || totals.size > 1 -> 30; else -> 38 }
            Text(label, fontSize = size.sp, lineHeight = (size + 5).sp, textAlign = TextAlign.Center,
                color = colors.onSurface, fontWeight = FontWeight.Bold, letterSpacing = (-0.6).sp)
        }
        val details = buildList {
            add("${data.open.size} unpaid")
            add("${data.paid.size} paid")
            if (data.missing > 0) add(if (data.missing == 1) "1 amount missing" else "${data.missing} amounts missing")
        }
        Text(details.joinToString("  ·  "), color = colors.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
    }
}

@Composable
internal fun MonthCalendar(pager: PagerState, months: Map<YearMonth, BillMonth>, today: LocalDate,
                           selected: LocalDate?, clearDay: () -> Unit, choose: (LocalDate) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val month = billPageMonth(pager.settledPage)
    val current = YearMonth.from(today)
    val scope = rememberCoroutineScope()
    fun browse(target: YearMonth) {
        val index = target.billPage()
        if (index in 0 until BILL_MONTH_COUNT) scope.launch { pager.animateScrollToPage(index) }
    }
    val layer = RoundedCornerShape(24.dp)
    val dark = colors.surface.luminance() < .5f
    val paper = if (dark) colors.onSurface.copy(.09f).compositeOver(colors.surface)
        else Color.White.copy(.78f).compositeOver(colors.surface)
    val edge = colors.onSurface.copy(if (dark) .34f else .38f)
    val muted = colors.onSurface.copy(.76f)
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        MonthSummary(months[month], month == current)
        Box(Modifier.fillMaxWidth().padding(top = 13.dp, bottom = 9.dp)) {
            Box(Modifier.matchParentSize().offset(y = 7.dp).padding(horizontal = 6.dp).background(edge, layer))
            Box(Modifier.matchParentSize().offset(y = 4.dp).padding(horizontal = 3.dp).background(paper, layer)
                .border(1.dp, edge, layer))
            Column(Modifier.fillMaxWidth().shadow(4.dp, layer).background(paper, layer)
                .border(1.dp, edge, layer).padding(start = 8.dp, end = 8.dp, top = 12.dp, bottom = 10.dp)) {
                Row(Modifier.fillMaxWidth().padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        Text(month.month.getDisplayName(TextStyle.FULL, Locale.getDefault()),
                            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        Text(" ${month.year}", style = MaterialTheme.typography.titleLarge, color = muted)
                    }
                    IconButton({ browse(month.minusMonths(1)) }, enabled = month.billPage() > 0) {
                        Icon(Icons.Default.KeyboardArrowLeft, "Previous month")
                    }
                    IconButton({ browse(month.plusMonths(1)) }, enabled = month.billPage() < BILL_MONTH_COUNT - 1) {
                        Icon(Icons.Default.KeyboardArrowRight, "Next month")
                    }
                }
                Row(Modifier.fillMaxWidth().background(colors.onSurface.copy(.08f), RoundedCornerShape(10.dp))
                    .padding(vertical = 7.dp)) {
                    java.time.DayOfWeek.values().forEach { day ->
                        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            Text(day.getDisplayName(TextStyle.SHORT, Locale.getDefault()), color = muted,
                                style = MaterialTheme.typography.labelMedium, maxLines = 1)
                        }
                    }
                }
                HorizontalPager(state = pager, verticalAlignment = Alignment.Top, pageSpacing = 12.dp,
                    modifier = Modifier.fillMaxWidth().animateContentSize().testTag("bill-month-pages")) { index ->
                    val page = months[billPageMonth(index)]
                    if (page == null) {
                        Box(Modifier.fillMaxWidth().height(220.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.size(24.dp))
                        }
                    } else {
                        MonthGrid(page, today, selected, ::browse, choose)
                    }
                }
            }
            Canvas(Modifier.fillMaxWidth().offset(y = (-9).dp).height(22.dp)) {
                val width = 6.dp.toPx()
                for (i in 1..12) {
                    val x = size.width * i / 13f
                    drawCircle(Color.Black.copy(.25f), width, Offset(x, size.height - width * .55f))
                    val brush = Brush.horizontalGradient(listOf(Color(0xff66686b), Color(0xfff5f5f6), Color(0xff84858b)),
                        x - width / 2, x + width / 2)
                    drawRoundRect(brush, Offset(x - width / 2, 0f), Size(width, size.height), CornerRadius(width))
                }
            }
        }
        if (month != current || selected != null) {
            TextButton(onClick = { if (selected != null) clearDay() else browse(current) }) {
                Text(if (selected != null) "Show full month" else "Back to this month")
            }
        }
    }
}

@Composable
private fun MonthGrid(data: BillMonth, today: LocalDate, selected: LocalDate?,
                      browse: (YearMonth) -> Unit, choose: (LocalDate) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val month = data.month
    val weeks = remember(month) { data.cells.chunked(7) }
    val formatter = remember(Locale.getDefault()) { DateTimeFormatter.ofPattern("EEEE d MMMM yyyy") }
    Column(Modifier.fillMaxWidth()) {
        weeks.forEachIndexed { index, week ->
            if (index > 0) HorizontalDivider(color = colors.onSurface.copy(.12f))
            Row(Modifier.fillMaxWidth()) {
                week.forEach { date ->
                    val due = data.dueByDate[date].orEmpty()
                    val paid = data.paidByDate[date].orEmpty()
                    val count = due.size + paid.size
                    val bill = due.firstOrNull()?.bill ?: paid.firstOrNull()?.bill
                    val second = due.getOrNull(1)?.bill ?: paid.getOrNull(if (due.isEmpty()) 1 else 0)?.bill
                    val inMonth = YearMonth.from(date) == month
                    val highlight = inMonth && (date == selected || selected == null && date == today)
                    val description = date.format(formatter) +
                        if (count == 0) "" else ", ${due.size} open, ${paid.size} paid, ${bill?.title}" +
                            (second?.let { ", ${it.title}" } ?: "") + if (count > 2) ", plus ${count - 2} more" else ""
                    Box(Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(10.dp))
                        .clickable { if (inMonth) choose(date) else browse(YearMonth.from(date)) }
                        .semantics { contentDescription = description }, contentAlignment = Alignment.Center) {
                        if (bill == null) {
                            Box(Modifier.size(32.dp).background(if (highlight) colors.onSurface else Color.Transparent, CircleShape),
                                contentAlignment = Alignment.Center) {
                                Text(date.dayOfMonth.toString(), fontWeight = FontWeight.Medium,
                                    color = when { highlight -> colors.surface; !inMonth -> colors.onSurface.copy(.46f); else -> colors.onSurface })
                            }
                        } else {
                            Box(Modifier.size(40.dp).then(if (highlight) Modifier.border(2.dp, colors.onSurface, RoundedCornerShape(12.dp)) else Modifier),
                                contentAlignment = Alignment.Center) {
                                val tilt = if (date.dayOfMonth % 2 == 0) -8f else 7f
                                if (second == null) {
                                    Box(Modifier.rotate(tilt)) {
                                        CalendarIcon(bill, if (bill.kind == BillKind.CARD) 34 else 29)
                                    }
                                } else {
                                    // Keep the lower right free for the date. Unpaid items come first.
                                    Box(Modifier.offset(x = 7.dp, y = (-6).dp).rotate(8f)) {
                                        CalendarIcon(second, 21)
                                    }
                                    Box(Modifier.offset(x = (-7).dp, y = 5.dp).rotate(-8f)) {
                                        CalendarIcon(bill, 22)
                                    }
                                }
                                Surface(Modifier.align(Alignment.BottomEnd), shape = CircleShape, color = colors.surface, shadowElevation = 1.dp) {
                                    Text(date.dayOfMonth.toString(), Modifier.padding(horizontal = 3.dp), fontSize = 10.sp,
                                        lineHeight = 13.sp, fontWeight = FontWeight.Bold)
                                }
                                if (count > 2 || due.isEmpty()) {
                                    Surface(Modifier.align(Alignment.TopStart), shape = CircleShape, color = colors.onSurface) {
                                        Text(if (count > 2) "+${count - 2}" else "✓", Modifier.padding(horizontal = 3.dp),
                                            fontSize = 10.sp, lineHeight = 13.sp, color = colors.surface)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CalendarIcon(bill: Bill, size: Int) {
    if (bill.kind == BillKind.CARD) BillCardThumb(bill, size)
    else BillGlyph(bill.kind, bill.service, bill.title, size)
}

internal enum class BillSort(val label: String) { DATE("By date"), AMOUNT("By amount"), NAME("By name") }

@Composable
internal fun CalendarHeading(title: String, count: Int, urgent: Boolean = false,
                             sort: BillSort? = null, change: (BillSort) -> Unit = {}) {
    val colors = MaterialTheme.colorScheme
    val ink = if (urgent) colors.error else colors.onSurface
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 6.dp).heightIn(min = 40.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleLarge,
                color = ink, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(8.dp))
            Text(count.toString(), Modifier.background(ink.copy(.09f), CircleShape).padding(horizontal = 8.dp, vertical = 3.dp),
                color = if (urgent) ink else colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
        }
        if (sort != null) Box {
            Surface(onClick = { menu = true }, shape = CircleShape, color = colors.onSurface.copy(.07f)) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(sort.label, style = MaterialTheme.typography.labelMedium)
                    Icon(Icons.Default.KeyboardArrowDown, null, Modifier.size(16.dp))
                }
            }
            DropdownMenu(menu, { menu = false }) {
                BillSort.entries.forEach { option ->
                    DropdownMenuItem(text = { Text(option.label) }, onClick = { change(option); menu = false })
                }
            }
        }
    }
}

@Composable
private fun LedgerRow(index: Int, count: Int, open: () -> Unit, content: @Composable RowScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    val top = if (index == 0) 20.dp else 0.dp
    val bottom = if (index == count - 1) 20.dp else 0.dp
    val panel = if (colors.surface.luminance() < .4f) colors.onSurface.copy(.09f).compositeOver(colors.surface)
        else colors.onSurface.copy(.045f).compositeOver(colors.surface)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(top, top, bottom, bottom)).background(panel)) {
        if (index > 0) HorizontalDivider(Modifier.padding(start = 64.dp, end = 14.dp),
            thickness = .5.dp, color = colors.onSurface.copy(.12f))
        Row(Modifier.fillMaxWidth().clickable(onClick = open).heightIn(min = 66.dp)
            .padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            content = content)
    }
}

@Composable
internal fun CalendarRow(item: BillOccurrence, today: LocalDate, index: Int, count: Int,
                         open: () -> Unit, complete: () -> Unit) {
    val bill = item.bill
    val status = when {
        item.isEstimated -> "Estimated"
        item.isTrial -> "Trial ends"
        bill.autoPay && item.due < today -> "Check autopay"
        item.due < today -> "Overdue"
        item.due == today -> "Today"
        item.due == today.plusDays(1) -> "Tomorrow"
        else -> item.due.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault())
    }
    val date = item.due.format(DateTimeFormatter.ofPattern(if (item.due.year == today.year) "d MMM" else "d MMM yyyy"))
    val detail = listOfNotNull("$status · $date", bill.lastFour.takeIf { it.isNotEmpty() }?.let { "•• $it" },
        "Alerts off".takeIf { bill.leads.isEmpty() })
    val manual = !bill.autoPay && !item.isTrial && (bill.kind == BillKind.CARD || bill.kind == BillKind.BILL)
    CalendarPaymentRow(bill, detail.joinToString(" · "), item.amount, index, count, open,
        urgent = item.due < today, complete = if (manual) complete else null)
}

@Composable
internal fun CalendarPaymentRow(bill: Bill, detail: String, amount: Long?, index: Int, count: Int,
                                open: () -> Unit, urgent: Boolean = false, complete: (() -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    LedgerRow(index, count, open) {
        CalendarIcon(bill, 38)
        Column(Modifier.weight(1f)) {
            Text(bill.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(detail, style = MaterialTheme.typography.bodySmall,
                color = if (urgent) colors.error else colors.onSurfaceVariant)
        }
        Column(Modifier.widthIn(max = 132.dp), horizontalAlignment = Alignment.End) {
            Text(amount?.let { billMoney(it, bill.currency) } ?: "—", style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End)
            if (complete != null) {
                Text("Mark paid", Modifier.clip(CircleShape).background(colors.primary.copy(.10f))
                    .clickable(onClick = complete).padding(horizontal = 10.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelMedium, color = colors.primary)
            }
        }
    }
}

@Composable
internal fun BillLibraries(records: List<Bill>, library: (BillKind) -> Unit) {
    Text("Manage bills", Modifier.padding(top = 24.dp, bottom = 12.dp),
        style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
    BillKind.entries.forEachIndexed { index, kind ->
        val count = records.count { it.kind == kind && !it.archived && !it.ended }
        LedgerRow(index, BillKind.entries.size, { library(kind) }) {
            BillGlyph(kind, size = 38)
            Text(libraryTitle(kind), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            Text(count.toString(), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Icon(Icons.Default.KeyboardArrowRight, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
