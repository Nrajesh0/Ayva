package com.focusbyrj.app.ui.screens.bills

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import coil.compose.AsyncImage
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

private val glyphColors = listOf(Color(0xFF2259AD), Color(0xFF08756B), Color(0xFF843C90),
    Color(0xFFAB4130), Color(0xFF5543AC), Color(0xFF22617D), Color(0xFFA02E58))

@Composable
internal fun BillGlyph(kind: BillKind, provider: String = "", name: String = "", size: Int = 42, issuer: String = "") {
    val service = if (kind == BillKind.SUBSCRIPTION) SubscriptionCatalog.forDisplay(provider, name) else null
    val color = kind.ink()
    Box(Modifier.size(size.dp).clip(RoundedCornerShape((size * .28f).dp)).background(color.copy(alpha = 0.13f)),
        contentAlignment = Alignment.Center) {
        val icon = if (kind == BillKind.CARD) bankIcon(issuer) else service?.icon
        if (icon != null) {
            Image(painterResource(icon), null, Modifier.fillMaxSize())
        } else if ((kind == BillKind.SUBSCRIPTION && name.isNotBlank()) ||
            (kind == BillKind.CARD && issuer.isNotBlank())) {
            val label = if (kind == BillKind.CARD) issuer else service?.name ?: name
            val initials = remember(label) {
                val parts = label.trim().split(' ').filter { it.isNotEmpty() }
                if (parts.size > 1) parts.take(2).joinToString("") { it.take(1) }.uppercase()
                else label.take(2).uppercase()
            }
            val shade = glyphColors[Math.floorMod(label.hashCode(), glyphColors.size)]
            Box(Modifier.fillMaxSize().background(shade), contentAlignment = Alignment.Center) {
                Text(initials, color = Color.White, fontSize = (size * .34f).sp, maxLines = 1, fontWeight = FontWeight.Bold)
            }
        } else {
            Icon(painterResource(kind.icon()), null, Modifier.size((size / 2).dp), tint = color)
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
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    service: String = "",
    value: String? = null,
    attention: Boolean = false,
    card: Bill? = null,
    issuer: String = "",
    trailing: @Composable () -> Unit = {},
) {
    Surface(
        modifier = modifier.fillMaxWidth().clip(BillPanelShape).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        shape = BillPanelShape,
        color = MaterialTheme.colorScheme.surface,
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (card == null) BillGlyph(kind, service, if (kind == BillKind.SUBSCRIPTION) title else "", issuer = issuer)
            else BillCardThumb(card)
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

internal fun BillOccurrence.dateLabel(today: LocalDate): String = when {
    isEstimated -> "Estimated · ${shortBillDate(due)}"
    isTrial -> "Trial ends · ${shortBillDate(due)}"
    bill.autoPay && due < today -> "Check autopay · ${shortBillDate(due)}"
    bill.kind == BillKind.SUBSCRIPTION && due < today -> "Renewal to review · ${shortBillDate(due)}"
    else -> dueText(due, today, bill.kind == BillKind.SUBSCRIPTION)
}

internal fun BillKind.recordLabel() = when (this) {
    BillKind.SUBSCRIPTION -> "Confirm renewal"
    BillKind.EMI -> "Record installment"
    BillKind.CARD, BillKind.BILL -> "Mark paid"
}

@Composable
private fun CardFront(art: CardArt, image: Int, modifier: Modifier) {
    // Some issuers centre portrait products on a wide, transparent canvas.
    val portrait = when (art.id) {
        "icici_hpcl", "icici_mmt", "axis_reserve", "axis_magnus" -> true
        else -> false
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        AsyncImage(model = image, contentDescription = "${art.bank} ${art.name} card design",
            modifier = Modifier.aspectRatio(if (portrait) .63f else 1.58f).clip(RoundedCornerShape(6)),
            contentScale = ContentScale.Crop)
    }
}

@Composable
private fun ProductCard(art: CardArt, image: Int, bill: Bill, detail: String?, compact: Boolean) {
    // Display the issuer sample separately from the user's own last four and payment details.
    Row(Modifier.fillMaxSize().background(Color.Black.copy(.35f)).padding(if (compact) 8.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        CardFront(art, image, Modifier.weight(if (compact) .44f else .55f).fillMaxHeight())
        Column(Modifier.weight(if (compact) .56f else .45f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (!compact) Text(art.bank, color = Color.White.copy(.84f), style = MaterialTheme.typography.labelMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(bill.title.ifBlank { art.name }, color = Color.White, fontWeight = FontWeight.SemiBold,
                style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.titleMedium,
                maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis)
            if (bill.lastFour.isNotBlank()) Text("•• ${bill.lastFour}", color = Color.White, style = MaterialTheme.typography.labelMedium)
            if (detail != null) Text(detail, color = Color.White, style = MaterialTheme.typography.bodySmall,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun BillCardThumb(bill: Bill) {
    val art = remember(bill.bank, bill.title, bill.design, bill.cardProduct) { CardArts.resolve(bill) }
    val image = art.front()
    if (image != null) {
        CardFront(art, image, Modifier.size(55.dp, 35.dp))
        return
    }
    Box(Modifier.size(width = 55.dp, height = 35.dp).clip(RoundedCornerShape(6.dp))
        .border(1.dp, Color.White.copy(alpha = 0.2f), RoundedCornerShape(6.dp))) {
        Canvas(Modifier.matchParentSize()) { drawCardArt(art) }
        bankIcon(bill.bank)?.let {
            Image(painterResource(it), null, Modifier.padding(4.dp).size(11.dp).clip(RoundedCornerShape(2.dp)))
        }
    }
}

@Composable
internal fun BillCardFace(bill: Bill, modifier: Modifier = Modifier, detail: String? = null, compact: Boolean = false) {
    val art = remember(bill.bank, bill.title, bill.design, bill.cardProduct) { CardArts.resolve(bill) }
    val ink = if (art.light) Color(0xff15171c) else Color.White
    Box(modifier.clip(BillPanelShape).border(1.dp, ink.copy(alpha = 0.18f), BillPanelShape)) {
        Canvas(Modifier.matchParentSize()) { drawCardArt(art) }
        val image = art.front()
        if (image != null) {
            ProductCard(art, image, bill, detail, compact)
            return@Box
        }
        Column(Modifier.fillMaxSize().padding(if (compact) 13.dp else 20.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Column {
                if (!compact && bill.bank.isNotBlank()) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        bankIcon(bill.bank)?.let {
                            Image(painterResource(it), null, Modifier.size(20.dp).clip(RoundedCornerShape(4.dp)))
                        }
                        Text(bill.bank, color = ink, style = MaterialTheme.typography.labelLarge,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Text(bill.title.ifBlank { "Card preview" }, color = ink,
                    style = if (compact) MaterialTheme.typography.labelLarge else MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold, maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                if (bill.lastFour.isNotBlank()) {
                    Text("•• ${bill.lastFour}", color = ink, style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.width(12.dp))
                }
                if (detail != null) Text(detail, color = ink, style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.weight(1f))
            }
        }
    }
}

internal fun labelMonth(today: LocalDate) =
    YearMonth.from(today).format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault()))
