package com.focusbyrj.app.ui.screens.bills

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.focusbyrj.app.data.bills.*
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal val CardArt.portrait: Boolean get() = when (id) {
    "icici_hpcl", "icici_mmt", "axis_reserve", "axis_magnus", "idfc_millennia",
    "indusind_tiger", "indusind_pinnacle" -> true
    else -> false
}

// The small catalogue images stay in the picker and calendar. Render lettering,
// chip contacts and product patterns at device resolution on the larger surfaces.
internal val CardArt.drawWalletFace: Boolean get() = front() == null || id.startsWith("axis_") ||
    (id.startsWith("indusind_") && id != "indusind_eazydiner_platinum")

@Composable
internal fun Modifier.walletFinish(): Modifier {
    val dark = MaterialTheme.colorScheme.surface.luminance() < .15f
    val shape = RoundedCornerShape(7)
    return shadow(7.dp, shape, clip = true)
        .border(1.dp, Brush.linearGradient(listOf(Color.White.copy(if (dark) .62f else .42f),
            Color.White.copy(if (dark) .24f else .08f),
            if (dark) Color.White.copy(.16f) else Color.Black.copy(.22f), Color.White.copy(.38f))), shape)
        .drawWithCache {
            val sheen = Brush.linearGradient(listOf(Color.White.copy(.12f), Color.Transparent,
                Color.Transparent, Color.Black.copy(.12f)), Offset.Zero, Offset(size.width * .64f, size.height))
            onDrawWithContent {
                drawContent()
                drawRect(sheen)
            }
        }
}

private fun DrawScope.chip() {
    val w = size.width
    val h = size.height
    val radius = CornerRadius(w * .15f)
    val line = Color(0xff704e22).copy(.76f)
    drawRoundRect(Brush.linearGradient(listOf(Color(0xffae8443), Color(0xffffe4a1),
        Color(0xfffff5ca), Color(0xffc59a4b), Color(0xfff9da91))), cornerRadius = radius)
    drawRoundRect(line, cornerRadius = radius, style = Stroke(w * .018f))
    drawRoundRect(line, Offset(w * .31f, h * .21f), Size(w * .38f, h * .58f),
        CornerRadius(w * .08f), style = Stroke(w * .018f))
    for (side in listOf(0f, 1f)) {
        val end = if (side == 0f) .31f else .69f
        for (level in listOf(.33f, .67f)) {
            drawLine(line, Offset(side * w, level * h), Offset(end * w, level * h), w * .018f)
        }
        for (y in listOf(0f, 1f)) {
            drawLine(line, Offset(w * end, y * h), Offset(w * end, (if (y == 0f) .28f else .72f) * h), w * .018f)
        }
    }
}

private fun DrawScope.filaments(id: String) {
    val w = size.width
    val h = size.height
    val ink = when (id) {
        "axis_flipkart" -> listOf(Color(0xff16adff), Color(0xff5268ff), Color(0xfffc317e), Color(0xffffac50))
        "axis_airtel" -> listOf(Color(0xffb7092b), Color.White, Color(0xffadadb7))
        "indusind_tiger" -> listOf(Color(0xff595961), Color.White, Color(0xff74767c))
        else -> listOf(Color(0xff87226c), Color(0xffff458e), Color(0xffb92465))
    }
    val brush = Brush.horizontalGradient(ink)
    repeat(44) { i ->
        val t = i / 43f
        val p = Path()
        when (id) {
            "axis_flipkart" -> {
                p.moveTo(0f, (.58f + t * .14f) * h)
                p.cubicTo(.24f*w, 1.02f*h, (.19f + t*.19f)*w, .02f*h, .49f*w, (.46f + t*.22f)*h)
                p.cubicTo(.74f*w, 1.13f*h, (.64f + t*.23f)*w, .12f*h, w, (.48f + t*.21f)*h)
            }
            "axis_magnus", "indusind_tiger" -> {
                p.moveTo(.12f*w, (.84f - t*.05f)*h)
                p.cubicTo(1.45f*w, .4f*h, -.08f*w, (.69f - t*.26f)*h, .82f*w, .34f*h)
            }
            else -> {
                p.moveTo(0f, (.61f + .15f*t)*h)
                p.cubicTo(.52f*w, (.18f + .86f*t)*h, .61f*w, (.98f - .91f*t)*h, w, (.26f + .23f*t)*h)
            }
        }
        drawPath(p, brush, alpha = .35f + .55f * (i % 5) / 4f, style = Stroke(size.minDimension * .0028f))
    }
}

private fun DrawScope.indusPattern(id: String) {
    val base = when (id) {
        "indusind_eazydiner" -> 0xffb36b30
        "indusind_intermiles_voyage_amex", "indusind_intermiles_voyage_visa",
        "indusind_iconia_visa", "indusind_duo" -> 0xffba2139
        "indusind_nexxt", "indusind_intermiles_odyssey_visa", "indusind_poonawalla_fincorp" -> 0xff2763bc
        "indusind_platinum_rupay", "indusind_platinum_aura_edge" -> 0xff195377
        "indusind_pioneer_legacy" -> 0xff912732
        "indusind_celesta", "indusind_indulge", "indusind_club_vistara_explorer" -> 0xffb89551
        "indusind_epay" -> 0xffed1847
        else -> 0xff858994
    }
    val centre = Offset(size.width * .78f, size.height * .48f)
    drawRect(Brush.radialGradient(listOf(Color(base), Color(0xff12131a)), centre, size.width * .82f))
    if (id == "indusind_tiger") {
        drawRect(Color(0xff101115))
        filaments(id)
        return
    }
    val radius = size.minDimension
    when (id) {
        "indusind_legend", "indusind_solitaire", "indusind_crest" -> {
            val silver = id == "indusind_solitaire"
            val shades = if (silver) listOf(0xff56575b, 0xffa5a6ac, 0xff68696e) else
                listOf(0xff151519, 0xff56565b, 0xff242428, 0xff101012)
            drawRect(Brush.linearGradient(shades.map { Color(it) }))
            repeat(96) { i ->
                val y = size.height * i / 96f
                drawLine(Color.White.copy(.04f), Offset(0f, y), Offset(size.width, y))
            }
            return
        }
        "indusind_nexxt", "indusind_duo", "indusind_poonawalla_fincorp", "indusind_epay" -> {
            repeat(7) { i ->
                val x = size.width * (.49f + i * .08f)
                val arrow = Path().apply {
                    moveTo(x, 0f)
                    lineTo(x + size.width * .19f, size.height / 2)
                    lineTo(x, size.height)
                }
                drawPath(arrow, Color.White.copy(.13f), style = Stroke(radius * .05f))
            }
            return
        }
        "indusind_indulge", "indusind_celesta", "indusind_pioneer_legacy" -> {
            repeat(28) { i ->
                drawLine(Color(0xfff9d691).copy(.24f), Offset(size.width * .75f, size.height * .55f),
                    Offset(size.width * (i % 8) / 7f, size.height * (i / 8) / 3f))
            }
            return
        }
    }
    repeat(52) { i ->
        val angle = i * PI / 104
        val origin = centre + Offset(cos(angle).toFloat(), sin(angle).toFloat()) * (radius * .27f)
        drawCircle(Color.White.copy(.16f), radius * (.22f + i * .008f), origin, style = Stroke(radius * .0017f))
    }
}

@Composable
internal fun WalletFace(art: CardArt, bill: Bill, modifier: Modifier, compact: Boolean) {
    val ink = if (art.light) Color(0xff15171c) else Color.White
    val small = compact || art.portrait
    val product = art.name.ifBlank { CardArts.product(bill)?.name ?: bill.cardType.label }
    Box(modifier.walletFinish().semantics { contentDescription = "${art.bank} ${art.name} card design" }) {
        Canvas(Modifier.matchParentSize()) {
            when {
                art.id.startsWith("indusind_") -> indusPattern(art.id)
                art.id in listOf("axis_flipkart", "axis_magnus", "axis_airtel", "axis_ace") -> {
                    drawRect(Brush.linearGradient(art.colors.map { Color(it) }))
                    filaments(art.id)
                }
                else -> drawCardArt(art)
            }
        }
        Column(Modifier.fillMaxSize().padding(if (small) 12.dp else 20.dp),
            verticalArrangement = Arrangement.SpaceBetween) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (art.id.startsWith("axis_")) {
                    Canvas(Modifier.size(if (small) 13.dp else 19.dp)) {
                        val u = size.width / 24f
                        drawPath(Path().apply {
                            moveTo(12*u, 1*u); lineTo(16*u, 8*u); lineTo(8*u, 22*u); lineTo(0f, 22*u); close()
                            moveTo(12*u, 14*u); lineTo(19*u, 14*u); lineTo(24*u, 22*u); lineTo(17*u, 22*u); close()
                        }, ink)
                    }
                }
                Text(art.bank.takeIf { art.id.startsWith("axis_") }?.uppercase() ?: bill.bank.ifBlank { "Card" },
                    color = ink, fontSize = if (small) 11.sp else 16.sp,
                    fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Canvas(Modifier.width(if (small) 26.dp else 42.dp).aspectRatio(1.3f)) { chip() }
                Spacer(Modifier.width(7.dp))
                Canvas(Modifier.size(if (small) 13.dp else 21.dp)) {
                    repeat(4) { i ->
                        val r = size.width * (.25f + .16f * i)
                        drawArc(ink.copy(.9f), -34f, 68f, false, Offset(0f, size.height / 2 - r),
                            Size(2*r, 2*r), style = Stroke(size.width * .07f, cap = StrokeCap.Round))
                    }
                }
            }
            Text(product, color = ink, fontWeight = FontWeight.SemiBold,
                fontSize = if (small) 13.sp else 21.sp, lineHeight = if (small) 15.sp else 24.sp,
                maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
