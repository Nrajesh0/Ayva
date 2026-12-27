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
                    val inMonth = YearMonth.from(date) == month
                    val highlight = inMonth && (date == selected || selected == null && date == today)
                    val description = date.format(formatter) +
                        if (count == 0) "" else ", ${due.size} open, ${paid.size} paid, ${bill?.title}"
                    Box(Modifier.weight(1f).heightIn(min = 44.dp).clip(CircleShape)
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
                                Box(Modifier.rotate(tilt)) {
                                    BillGlyph(bill.kind, bill.service, bill.title, 29, bill.bank)
                                }
                                Surface(Modifier.align(Alignment.BottomEnd), shape = CircleShape, color = colors.surface, shadowElevation = 1.dp) {
                                    Text(date.dayOfMonth.toString(), Modifier.padding(horizontal = 3.dp), fontSize = 10.sp,
                                        lineHeight = 13.sp, fontWeight = FontWeight.Bold)
                                }
                                if (count > 1 || paid.isNotEmpty()) {
                                    Surface(Modifier.align(Alignment.TopStart), shape = CircleShape, color = colors.onSurface) {
                                        Text(if (count > 1) "+${count - 1}" else "✓", Modifier.padding(horizontal = 3.dp),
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

internal enum class BillSort(val label: String) { DATE("By date"), AMOUNT("By amount"), NAME("By name") }

@Composable
internal fun CalendarHeading(title: String, sort: BillSort, change: (BillSort) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Box {
            Surface(onClick = { menu = true }, shape = CircleShape, color = MaterialTheme.colorScheme.onSurface.copy(.06f)) {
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
internal fun CalendarRow(item: BillOccurrence, today: LocalDate, open: () -> Unit, complete: () -> Unit) {
    val bill = item.bill
    val colors = MaterialTheme.colorScheme
    val day = when (item.due) {
        today -> "Today"
        today.plusDays(1) -> "Tomorrow"
        else -> item.due.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())
    }
    val detail = listOfNotNull(when {
        item.isEstimated -> "Estimated"
        item.isTrial -> "Trial ends"
        bill.autoPay && item.due < today -> "Check autopay"
        item.due < today -> "Past due"
        else -> day
    } + ", " + item.due.format(DateTimeFormatter.ofPattern("d MMM")),
        bill.lastFour.takeIf { it.isNotEmpty() }?.let { "•• $it" }, "Alerts off".takeIf { bill.leads.isEmpty() })
    Row(Modifier.fillMaxWidth().clickable(onClick = open).padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        BillGlyph(bill.kind, bill.service, bill.title, 38, bill.bank)
        Column(Modifier.weight(1f)) {
            Text(bill.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(detail.joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                color = if (item.due < today) colors.error else colors.onSurfaceVariant)
        }
        Column(horizontalAlignment = Alignment.End) {
            item.amount?.let { Text(billMoney(it, bill.currency), fontWeight = FontWeight.SemiBold) }
            if (!bill.autoPay && !item.isTrial && bill.kind in listOf(BillKind.CARD, BillKind.BILL)) {
                Text("Mark paid", Modifier.clickable(onClick = complete).padding(vertical = 6.dp),
                    style = MaterialTheme.typography.labelMedium, color = colors.primary)
            }
        }
    }
}
