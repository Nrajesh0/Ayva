package com.focusbyrj.app.ui.screens.bills

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.focusbyrj.app.data.bills.*
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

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

@Composable
internal fun MonthCalendar(data: BillMonth, today: LocalDate, selected: LocalDate?,
                           browse: (YearMonth) -> Unit, choose: (LocalDate) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val month = data.month
    val current = YearMonth.from(today)
    val layer = RoundedCornerShape(24.dp)
    val muted = colors.onSurfaceVariant
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(10.dp))
        val totals = data.totals.ifEmpty { mapOf("INR" to 0L) }
        totals.forEach { (code, amount) ->
            val label = if (data.totals.isEmpty() && data.missing > 0) "—" else billMoney(amount, code)
            val size = when { label.length > 14 -> 25; label.length > 10 -> 34; else -> 46 }
            Text(label, fontSize = size.sp, lineHeight = (size + 6).sp,
                fontWeight = FontWeight.SemiBold, letterSpacing = (-1).sp)
        }
        Text(if (month == current) "Remaining this month" else "Outstanding in ${labelMonth(month.atDay(1))}",
            color = muted, style = MaterialTheme.typography.bodyMedium)
        if (data.missing > 0) Text("${data.missing} without amounts", color = muted, style = MaterialTheme.typography.labelSmall)
        Spacer(Modifier.height(18.dp))
        Box(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 9.dp)) {
            Box(Modifier.matchParentSize().offset(y = 7.dp).padding(horizontal = 4.dp).background(colors.onSurface.copy(.08f), layer))
            Box(Modifier.matchParentSize().offset(y = 4.dp).padding(horizontal = 2.dp).background(colors.surface, layer)
                .border(1.dp, colors.onSurface.copy(.10f), layer))
            Column(Modifier.fillMaxWidth().shadow(3.dp, layer).background(colors.surface, layer)
                .border(1.dp, colors.onSurface.copy(.07f), layer).padding(start = 8.dp, end = 8.dp, top = 12.dp, bottom = 10.dp)) {
                Row(Modifier.fillMaxWidth().padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Text(month.month.getDisplayName(TextStyle.FULL, Locale.getDefault()),
                        style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    Text(" ${month.year}", style = MaterialTheme.typography.titleLarge, color = muted.copy(.72f))
                    }
                    IconButton({ browse(month.minusMonths(1)) }, enabled = month > YearMonth.of(1900, 1)) {
                        Icon(Icons.Default.KeyboardArrowLeft, "Previous month")
                    }
                    IconButton({ browse(month.plusMonths(1)) }, enabled = month < YearMonth.of(2199, 12)) {
                        Icon(Icons.Default.KeyboardArrowRight, "Next month")
                    }
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                    java.time.DayOfWeek.values().forEach { day ->
                        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            Text(day.getDisplayName(TextStyle.SHORT, Locale.getDefault()), color = muted.copy(.8f),
                                style = MaterialTheme.typography.labelMedium, maxLines = 1)
                        }
                    }
                }
                data.cells.chunked(7).forEach { week ->
                    Row(Modifier.fillMaxWidth()) {
                        week.forEach { date ->
                            val due = data.dueByDate[date].orEmpty()
                            val paid = data.paidByDate[date].orEmpty()
                            val count = due.size + paid.size
                            val bill = due.firstOrNull()?.bill ?: paid.firstOrNull()?.bill
                            val inMonth = YearMonth.from(date) == month
                            val highlight = date == selected || selected == null && date == today
                            val description = date.format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy")) +
                                if (count == 0) "" else ", ${due.size} open, ${paid.size} paid, ${bill?.title}"
                            Box(Modifier.weight(1f).heightIn(min = 44.dp).clip(CircleShape)
                                .clickable { if (inMonth) choose(date) else browse(YearMonth.from(date)) }
                                .semantics { contentDescription = description }, contentAlignment = Alignment.Center) {
                                if (bill == null) {
                                    Box(Modifier.size(32.dp).background(if (highlight) colors.onSurface else Color.Transparent, CircleShape),
                                        contentAlignment = Alignment.Center) {
                                        Text(date.dayOfMonth.toString(), fontWeight = FontWeight.Medium,
                                            color = when { highlight -> colors.surface; !inMonth -> muted.copy(.38f); else -> colors.onSurface })
                                    }
                                } else {
                                    Box(Modifier.size(40.dp).then(if (highlight) Modifier.border(2.dp, colors.onSurface, RoundedCornerShape(12.dp)) else Modifier),
                                        contentAlignment = Alignment.Center) {
                                        BillGlyph(bill.kind, bill.service, bill.title, 29)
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
            TextButton(onClick = { browse(if (selected != null) month else current) }) {
                Text(if (selected != null) "Show full month" else "Back to this month")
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
        item.isTrial -> "Trial ends"
        bill.autoPay && item.due < today -> "Check autopay"
        item.due < today -> "Past due"
        else -> day
    } + ", " + item.due.format(DateTimeFormatter.ofPattern("d MMM")),
        bill.lastFour.takeIf { it.isNotEmpty() }?.let { "•• $it" }, "Alerts off".takeIf { bill.leads.isEmpty() })
    Row(Modifier.fillMaxWidth().clickable(onClick = open).padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        BillGlyph(bill.kind, bill.service, bill.title, 38)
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
