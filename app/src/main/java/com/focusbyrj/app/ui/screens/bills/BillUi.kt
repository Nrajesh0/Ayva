package com.focusbyrj.app.ui.screens.bills

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.focusbyrj.app.R
import com.focusbyrj.app.data.bills.*
import com.focusbyrj.app.service.BillReminders
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal val BillPanelShape = RoundedCornerShape(22.dp)

@Composable
internal fun billChipColors() = FilterChipDefaults.filterChipColors(
    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
    selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
)

@Composable
internal fun BillItems(onReady: @Composable (List<Bill>) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current.applicationContext
    var retry by remember { mutableIntStateOf(0) }
    val result by remember(context, retry) { BillsStore.observe(context) }.collectAsStateWithLifecycle(null)
    val current = result
    when {
        current == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        current.isFailure -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Couldn’t open Bills", style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = { retry++ }) { Text("Try again") }
            }
        }
        else -> onReady(current.getOrThrow())
    }
}

@Composable
internal fun todayForBills(): LocalDate {
    var today by remember { mutableStateOf(LocalDate.now()) }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { today = LocalDate.now() }
    LaunchedEffect(Unit) {
        while (true) {
            delay(15_000)
            today = LocalDate.now()
        }
    }
    return today
}

internal fun dueText(date: LocalDate, today: LocalDate, renewal: Boolean = false): String {
    val days = ChronoUnit.DAYS.between(today, date)
    return when (days) {
        0L -> if (renewal) "Renews today" else "Due today"
        1L -> if (renewal) "Renews tomorrow" else "Due tomorrow"
        in 2L..14L -> if (renewal) "Renews in $days days" else "Due in $days days"
        else -> if (days < 0) "Overdue · ${shortBillDate(date)}" else
            if (renewal) "Renews ${shortBillDate(date)}" else "Due ${shortBillDate(date)}"
    }
}

internal fun shortBillDate(date: LocalDate): String =
    if (date.year == LocalDate.now().year) DateTimeFormatter.ofPattern("d MMM", Locale.getDefault()).format(date)
    else DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(date)

internal fun billPeriod(repeat: BillRepeat) = when (repeat) {
    BillRepeat.WEEKLY -> "/week"
    BillRepeat.MONTHLY -> "/month"
    BillRepeat.YEARLY -> "/year"
    BillRepeat.ONCE -> ""
}

internal suspend fun billWrite(context: Context, write: () -> Unit): Boolean = try {
    withContext(Dispatchers.IO) { write() }
    runCatching { BillReminders.enqueue(context.applicationContext) }
    true
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (failure: Exception) {
    val message = if (failure is IllegalArgumentException || failure is IllegalStateException) failure.message
        else null
    withContext(Dispatchers.Main.immediate) {
        Toast.makeText(context, message ?: "Couldn’t save. Try again.", Toast.LENGTH_SHORT).show()
    }
    false
}

internal fun BillKind.icon() = when (this) {
    BillKind.CARD -> R.drawable.ic_bills_card
    BillKind.SUBSCRIPTION -> R.drawable.ic_bills_renew
    BillKind.BILL -> R.drawable.ic_bills_receipt
    BillKind.EMI -> R.drawable.ic_bills_installment
}

@Composable
private fun BillKind.ink(): Color {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.45f
    return when (this) {
        BillKind.CARD -> if (dark) Color(0xff91b7d7) else Color(0xff355d82)
        BillKind.SUBSCRIPTION -> if (dark) Color(0xff96beab) else Color(0xff366653)
        BillKind.BILL -> if (dark) Color(0xffddbb91) else Color(0xff77532b)
        BillKind.EMI -> if (dark) Color(0xffc4aed2) else Color(0xff684879)
    }
}

@Composable
internal fun BillGlyph(kind: BillKind, provider: String = "", name: String = "") {
    val service = SubscriptionCatalog.find(provider)
    val color = kind.ink()
    Box(Modifier.size(42.dp).clip(RoundedCornerShape(13.dp)).background(color.copy(alpha = 0.13f)),
        contentAlignment = Alignment.Center) {
        val icon = service?.icon
        if (icon != null) {
            Image(painterResource(icon), null, Modifier.padding(7.dp).fillMaxSize())
        } else if (kind == BillKind.SUBSCRIPTION && name.isNotBlank()) {
            Text((service?.name ?: name).trim().take(1).uppercase(), color = color, fontWeight = FontWeight.Bold)
        } else {
            Icon(painterResource(kind.icon()), null, Modifier.size(21.dp), tint = color)
        }
    }
}

@Composable
internal fun BillSection(title: String) {
    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(start = 2.dp, top = 8.dp, bottom = 2.dp))
}

@Composable
internal fun BillRow(
    title: String,
    supporting: String?,
    kind: BillKind,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    service: String = "",
    value: String? = null,
    attention: Boolean = false,
    trailing: @Composable () -> Unit = {},
) {
    Surface(
        modifier = modifier.fillMaxWidth().clip(BillPanelShape).clickable(onClick = onClick),
        shape = BillPanelShape,
        color = MaterialTheme.colorScheme.surface,
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            BillGlyph(kind, service, if (kind == BillKind.SUBSCRIPTION) title else "")
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (supporting != null) Text(supporting, style = MaterialTheme.typography.bodySmall,
                    color = if (attention) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (value != null) {
                Spacer(Modifier.width(8.dp))
                Text(value, style = MaterialTheme.typography.labelLarge)
            }
            trailing()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BillPage(title: String, back: () -> Unit, actions: @Composable RowScope.() -> Unit = {},
                      content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold) },
            navigationIcon = { IconButton(onClick = back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            windowInsets = WindowInsets(0, 0, 0, 0),
            actions = actions,
        )
        content()
    }
}

private val cardPalettes = listOf(
    listOf(Color(0xff0c1725), Color(0xff233b61), Color(0xff567da7)),
    listOf(Color(0xff0b1d19), Color(0xff194a40), Color(0xff539883)),
    listOf(Color(0xff27191a), Color(0xff53313a), Color(0xffa77974)),
    listOf(Color(0xff271d13), Color(0xff5c4831), Color(0xffbe9e63)),
    listOf(Color(0xff1d152c), Color(0xff45355c), Color(0xff9282b3)),
)

internal data class CardProduct(
    val id: String, val bank: String, val name: String, val palette: List<Color>, val motif: Int,
)

private val cardProducts = listOf(
    CardProduct("millennia", "HDFC Bank", "HDFC Millennia", listOf(Color(0xff253e97), Color(0xff25305f)), 0),
    CardProduct("regalia_gold", "HDFC Bank", "HDFC Regalia Gold", listOf(Color(0xff59432a), Color(0xff242121)), 2),
    CardProduct("sbi_cashback", "SBI Card", "SBI Cashback", listOf(Color(0xff007d78), Color(0xff17364b)), 1),
    CardProduct("simplyclick", "SBI Card", "SBI SimplyCLICK", listOf(Color(0xff325f9a), Color(0xff43285b)), 3),
    CardProduct("axis_ace", "Axis Bank", "Axis ACE", listOf(Color(0xff80324f), Color(0xff2f243f)), 2),
    CardProduct("amazon_pay", "ICICI Bank", "Amazon Pay ICICI", listOf(Color(0xff54432d), Color(0xff27262e)), 3),
    CardProduct("coral", "ICICI Bank", "ICICI Coral", listOf(Color(0xff923b35), Color(0xff432340)), 1),
)

internal fun cardProductsFor(bank: String) = cardProducts.filter { it.bank.equals(bank, ignoreCase = true) }

internal fun BillOccurrence.dateLabel(today: LocalDate): String = when {
    isTrial -> "Trial ends · ${shortBillDate(due)}"
    bill.autoPay && due < today -> "Check autopay · ${shortBillDate(due)}"
    else -> dueText(due, today, bill.kind == BillKind.SUBSCRIPTION)
}

internal fun BillKind.recordLabel() = when (this) {
    BillKind.SUBSCRIPTION -> "Confirm renewal"
    BillKind.EMI -> "Record installment"
    BillKind.CARD, BillKind.BILL -> "Mark paid"
}

@Composable
internal fun BillCardFace(bill: Bill, modifier: Modifier = Modifier, detail: String? = null, compact: Boolean = false) {
    val paletteIndex = when {
        bill.bank.contains("HDFC", true) -> 0
        bill.bank.contains("SBI", true) -> 1
        bill.bank.contains("Axis", true) -> 2
        bill.bank.contains("ICICI", true) || bill.bank.contains("Amex", true) -> 3
        bill.bank.contains("Kotak", true) -> 4
        else -> Math.floorMod(bill.bank.lowercase().hashCode(), cardPalettes.size)
    }
    val product = cardProductsFor(bill.bank).firstOrNull {
        it.id == bill.cardProduct || bill.cardProduct.isEmpty() && it.name.equals(bill.title, ignoreCase = true)
    }
    val palette = if (bill.design == 0 && product != null) product.palette
        else cardPalettes[(paletteIndex + bill.design) % cardPalettes.size]
    val motif = product?.motif ?: paletteIndex
    Box(
        modifier.clip(BillPanelShape).background(Brush.linearGradient(palette))
            .border(1.dp, Color.White.copy(alpha = 0.18f), BillPanelShape),
    ) {
        Canvas(Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height
            drawRect(Brush.linearGradient(listOf(Color.White.copy(alpha = 0.04f), Color.Transparent, Color.Black.copy(alpha = 0.16f))))
            for (line in 0..20) {
                val offset = line * h / 22
                val curve = Path().apply {
                    moveTo(w * (0.3f + paletteIndex * 0.04f), h + offset)
                    when (motif) {
                        1 -> quadraticTo(w * 0.68f, -h * 0.35f + offset, w * 1.1f, h * 0.34f + offset)
                        2 -> {
                            lineTo(w * 0.74f, h * 0.42f + offset)
                            lineTo(w * 1.08f, h * 0.65f + offset)
                        }
                        3 -> quadraticTo(w * 0.89f, h * 0.78f + offset, w * 0.94f, -h * 0.4f + offset)
                        else -> cubicTo(w * 0.65f, h * (0.85f - bill.design * 0.1f) + offset,
                            w * 0.74f, h * 0.18f + offset, w * 1.08f, -h * 0.24f + offset)
                    }
                }
                drawPath(curve, Color.White.copy(alpha = if (line % 6 == 0) 0.16f else 0.065f),
                    style = Stroke(if (line % 6 == 0) 1.5.dp.toPx() else 0.65.dp.toPx()))
            }
            drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.11f), Color.Transparent),
                center = Offset(w * 0.79f, h * 0.02f), radius = w * 0.45f),
                radius = w * 0.45f, center = Offset(w * 0.79f, h * 0.02f))
        }
        Column(Modifier.fillMaxSize().padding(if (compact) 13.dp else 20.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Column {
                if (!compact && bill.bank.isNotBlank()) Text(bill.bank, color = Color.White.copy(alpha = 0.8f),
                    style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(bill.title.ifBlank { "Card preview" }, color = Color.White,
                    style = if (compact) MaterialTheme.typography.labelLarge else MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold, maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                if (bill.lastFour.isNotBlank()) {
                    Text("•• ${bill.lastFour}", color = Color.White, style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.width(12.dp))
                }
                if (detail != null) Text(detail, color = Color.White, style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.weight(1f))
            }
        }
    }
}

internal fun labelMonth(today: LocalDate) =
    YearMonth.from(today).format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault()))
