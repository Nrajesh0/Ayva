package com.focusbyrj.app.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.*
import android.content.res.ColorStateList
import android.graphics.*
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.TextPaint
import android.text.StaticLayout
import android.text.style.TypefaceSpan
import android.text.style.RelativeSizeSpan
import android.view.View
import android.view.Gravity
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import com.focusbyrj.app.R
import java.time.*
import java.time.temporal.ChronoUnit

class ExamCountdownProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) { ids.forEach { update(context, it) }; schedule(context) }
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) { update(context, id) }
    override fun onDeleted(context: Context, ids: IntArray) { ids.forEach { ExamCountdownStore(context).removeWidget(it) }; schedule(context) }
    override fun onDisabled(context: Context) { (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(tick(context)) }
    override fun onRestored(context: Context, oldWidgetIds: IntArray, newWidgetIds: IntArray) {
        ExamCountdownStore(context).rebindAll(oldWidgetIds.zip(newWidgetIds))
        updateAll(context)
    }
    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val manager = AppWidgetManager.getInstance(context)
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val ours = id != AppWidgetManager.INVALID_APPWIDGET_ID && manager.getAppWidgetInfo(id)?.provider?.className == javaClass.name
        if (intent.action == PINNED && ours) {
            runCatching { ExamCountdownStore(context).save(id, ExamCountdown.read(intent.getStringExtra("configuration") ?: return)) }
            configurationChanged(context, id)
        }
        if (intent.action in setOf(NEXT, PREVIOUS) && ours) {
            val store = ExamCountdownStore(context)
            store.get(id)?.let { value ->
                val size = ExamWidgetSizes.current(context, manager.getAppWidgetOptions(id))
                // A launcher may display a different size pair from the orientation estimate.
                val page = ExamWidgetPresentation.page(value, store.activeExam(id),
                    intent.getIntExtra("renderHeight", size.height.toInt()).coerceIn(110, 2000),
                    fontScale = context.resources.configuration.fontScale,
                    width = intent.getIntExtra("renderWidth", size.width.toInt()).coerceIn(140, 2000))
                store.setActiveExam(id, page.adjacentId(intent.action == NEXT))
                update(context, id)
            }
        }
        if (intent.action in setOf(TICK, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_TIME_CHANGED,
                Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_DATE_CHANGED, Intent.ACTION_MY_PACKAGE_REPLACED)) updateAll(context)
    }
    companion object {
        const val PINNED = "com.focusbyrj.app.EXAM_COUNTDOWN_PINNED"
        const val NEXT = "com.focusbyrj.app.EXAM_COUNTDOWN_NEXT"
        const val PREVIOUS = "com.focusbyrj.app.EXAM_COUNTDOWN_PREVIOUS"
        private const val TICK = "com.focusbyrj.app.EXAM_COUNTDOWN_TICK"
        private fun tick(context: Context) = PendingIntent.getBroadcast(context, 0, Intent(context, ExamCountdownProvider::class.java).setAction(TICK), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        fun updateAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            manager.getAppWidgetIds(ComponentName(context, ExamCountdownProvider::class.java)).forEach { update(context, it) }
            schedule(context)
        }
        private fun schedule(context: Context) {
            val ids = AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, ExamCountdownProvider::class.java))
            val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            if (ids.isEmpty()) { alarm.cancel(tick(context)); return }
            val now = Instant.now()
            val next = ids.toList().mapNotNull { ExamCountdownStore(context).get(it) }.flatMap { config ->
                config.exams().flatMap { event ->
                    val midnight = now.atZone(ZoneId.of(event.zone)).toLocalDate().plusDays(1).atStartOfDay(ZoneId.of(event.zone)).toInstant()
                    val target = event.target().toInstant()
                    val hourly = config.format in setOf("HOURS", "SMART") && (now < target || config.countUp)
                    if (hourly) {
                        val boundary = Math.floorMod(Duration.between(now, target).seconds, 3600L)
                        listOf(midnight, target, now.plusSeconds(boundary + 1))
                    } else listOf(midnight, target)
                }
            }.filter { it.isAfter(now) }.minOrNull() ?: now.plusSeconds(1800)
            // Non-wakeup, inexact refresh. Countdown visuals never schedule exam notifications.
            alarm.set(AlarmManager.RTC, minOf(next.toEpochMilli(), now.plusSeconds(1800).toEpochMilli()), tick(context))
        }
        fun colors(context: Context, value: ExamCountdown): IntArray = when (value.palette) {
            "LIGHT" -> palette("#F4F2ED", "#22242A", "#596A84")
            "CUSTOM" -> palette(value.background, value.foreground, value.accent)
            "OCEAN" -> palette("#19222C", "#EFF3F8", "#B3CCE3")
            "FOREST" -> palette("#18221E", "#EDF1E9", "#B5CBB4")
            "ROSE" -> palette("#261D1B", "#F5EEEA", "#D6B7A6")
            "AMBER" -> palette("#292111", "#FFF3D9", "#EBC478")
            "LAVENDER" -> palette("#211C31", "#F0EBFF", "#BFB0EF")
            "SLATE" -> palette("#1B2028", "#E9EDF4", "#ADBDD3")
            "CITRUS" -> palette("#151613", "#F5F5EC", "#DFFF54")
            "IRIS" -> palette("#181624", "#F4F0FF", "#BAAAFF")
            "CORAL" -> palette("#211C1B", "#FFF4ED", "#FF946F")
            "THEME" -> {
                val mode = com.focusbyrj.app.util.AppThemeManager.themeModeFlow.value
                val dark = mode.isDarkTheme ?: (context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES)
                val primary = com.focusbyrj.app.util.AppThemeManager.themeFlow.value.primary.toArgb()
                if (dark) intArrayOf(if (mode == com.focusbyrj.app.util.ThemeMode.OLED) Color.BLACK else Color.parseColor("#151619"), Color.parseColor("#F3F3F1"), primary)
                else intArrayOf(Color.parseColor("#F4F2ED"), Color.parseColor("#22242A"), primary)
            }
            else -> palette("#151619", "#F3F3F1", "#B9C8DF")
        }
        private fun palette(bg: String, fg: String, accent: String) = intArrayOf(Color.parseColor(bg), Color.parseColor(fg), Color.parseColor(accent))
        internal fun contrastInk(background: Int): Int = if (ColorUtils.calculateContrast(Color.BLACK, background) >= ColorUtils.calculateContrast(Color.WHITE, background)) Color.BLACK else Color.WHITE
        internal fun surfaceColors(config: ExamCountdown, base: IntArray): IntArray =
            if (config.design == "POSTER" && config.palette in setOf("CITRUS", "IRIS", "CORAL")) intArrayOf(base[2], contrastInk(base[2]), contrastInk(base[2])) else base
        internal fun accent(config: ExamCountdown, base: Int, now: Instant, background: Int = Color.BLACK): Int {
            if (!config.urgency || !now.isBefore(config.target().toInstant())) return base
            val days = ChronoUnit.DAYS.between(now.atZone(ZoneId.of(config.zone)).toLocalDate(), java.time.LocalDate.parse(config.date))
            val light = ColorUtils.calculateLuminance(background) > .5
            return when { days <= config.urgentDays -> if (light) Color.rgb(169, 34, 48) else Color.rgb(255, 139, 139)
                days <= config.warningDays -> if (light) Color.rgb(130, 83, 10) else Color.rgb(236, 191, 109)
                else -> base }
        }
        internal fun background(config: ExamCountdown, c: IntArray, width: Int, height: Int, progress: Int = 0, ringOffset: Float = 0f, bitmapEdge: Int = 1200): Bitmap {
            val w = width.coerceIn(140,2000)*2f;val h = height.coerceIn(110,2000)*2f
            val scale=minOf(1f,bitmapEdge.toFloat()/maxOf(w,h))
            val bitmap = Bitmap.createBitmap(kotlin.math.round(w*scale).toInt().coerceAtLeast(1),kotlin.math.round(h*scale).toInt().coerceAtLeast(1),Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap);canvas.scale(scale,scale)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            val alpha = config.opacity * 255 / 100
            if (!config.transparent) {
                paint.color = c[0]; paint.alpha = alpha
                if (config.decoration == "GRADIENT") paint.shader = LinearGradient(0f, 0f, w, h,
                    ColorUtils.blendARGB(c[0], c[2], .18f), c[0], Shader.TileMode.CLAMP)
                if (config.design != "LAYERS") canvas.drawRoundRect(0f, 0f, w, h, config.radius * 2f, config.radius * 2f, paint)
                paint.shader = null
                canvas.save(); val clip = Path().apply { addRoundRect(0f, 0f, w, h, config.radius * 2f, config.radius * 2f, Path.Direction.CW) }; canvas.clipPath(clip)
                paint.color = c[2]; paint.alpha = 20 * config.opacity / 100; paint.style = Paint.Style.STROKE; paint.strokeWidth = 2f
                if (config.decoration == "ORBIT") repeat(3) { canvas.drawCircle(w * .95f, h * .15f, h * (.45f + it * .25f), paint) }
                if (config.decoration == "STRIPES") repeat(12) { val x = it * w / 8; canvas.drawLine(x, h, x + h, 0f, paint) }
                // Procedural shapes keep the designs sharp at any launcher size.
                paint.shader = null; paint.style = Paint.Style.FILL; paint.color = c[2]; paint.alpha = alpha
                if (config.design == "POSTER") {
                    val fold = if(config.displayMode=="LIST") minOf(w*.08f,h*.12f) else minOf(w * .23f, h * .42f)
                    canvas.drawPath(Path().apply { moveTo(w - fold, 0f); lineTo(w, 0f); lineTo(w, fold); close() }, paint)
                    paint.color = c[0]
                    canvas.drawCircle(w - fold * .32f, fold * .32f, 4f, paint)
                }
                if (config.design == "COLORBLOCK") {
                    val split = if (config.displayMode == "LIST") 10f else w * .45f
                    canvas.drawRect(0f, 0f, split, h, paint)
                }

                ExamWidgetSurfaces.draw(canvas, w, h, config, c, alpha)
                canvas.restore()
            }
            if (config.design == "ORBITAL" && config.displayMode != "LIST") {
                paint.color = c[2]
                val x = w * .255f; val y = h / 2f + ringOffset * 2f
                val radius = minOf(w * .195f, h * .34f)
                paint.style = Paint.Style.STROKE; paint.strokeWidth = 6f; paint.strokeCap = Paint.Cap.ROUND
                paint.alpha = alpha * 20 / 100
                canvas.drawCircle(x, y, radius, paint)
                if (config.showProgress && progress > 0) {
                    paint.alpha = alpha
                    canvas.drawArc(x - radius, y - radius, x + radius, y + radius, -90f, progress.coerceIn(0, 100) * 3.6f, false, paint)
                }
            }
            if (config.border) {
                paint.shader = null; paint.color = c[2]; paint.alpha = 105; paint.style = Paint.Style.STROKE; paint.strokeWidth = 2f
                canvas.drawRoundRect(1f, 1f, w - 1, h - 1, config.radius * 2f, config.radius * 2f, paint)
            }
            return bitmap
        }
        private fun text(value: String, font: String, bold: Boolean = false, displayFamily: String? = null): CharSequence = SpannableString(value).apply {
            if (isEmpty()) return@apply
            val family = displayFamily ?: when(font) { "SERIF" -> "serif"; "MONO" -> "monospace"; else -> if (bold) "sans-serif-medium" else "sans-serif" }
            setSpan(TypefaceSpan(Typeface.create(family, if (bold && (font != "SANS" || displayFamily != null)) Typeface.BOLD else Typeface.NORMAL)), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        private fun counterText(value: String, config: ExamCountdown, now: Instant): CharSequence {
            val result=SpannableString(text(value,config.font,config.design!="MINIMAL",if(config.design=="POSTER" && config.font=="SANS") "sans-serif-condensed" else null))
            if(config.format in setOf("SMART","HOURS","WEEKS","MONTHS") && (now.isBefore(config.target().toInstant()) || config.countUp)) {
                Regex("(?<=\\d)(?:mo|[dwh])\\b").findAll(value).forEach { result.setSpan(RelativeSizeSpan(.55f),it.range.first,it.range.last+1,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
            }
            return result
        }
        internal fun render(context: Context, id: Int, value: ExamCountdown?, width: Int, height: Int,
                            activeId: String = "", now: Instant = Instant.now(), bitmapEdge: Int = 1200): RemoteViews {
            val config = value ?: ExamCountdown.newWidget()
            val fontScale = context.resources.configuration.fontScale.coerceAtLeast(1f)
            val page = ExamWidgetPresentation.page(config, activeId, height, now, fontScale, width)
            val listing = config.displayMode == "LIST" && value != null && page.all.size > 1
            val surfaceConfig = if(config.displayMode == "LIST" && !listing) config.copy(displayMode = "SINGLE") else config
            val adaptiveDesign = if (config.design in setOf("ORBITAL", "COLORBLOCK", "BENTO", "LAYERS") && (width < 260 || height < 150 || fontScale >= 1.5f))
                if (config.design == "LAYERS") "FROST" else "CLASSIC" else config.design
            val study = config.design in ExamCountdown.STUDY_DESIGNS && width >= 260 && fontScale < 1.5f
            val layout = if (study) R.layout.widget_exam_study else when (adaptiveDesign) {
                "HERO" -> R.layout.widget_exam_hero; "TICKET" -> R.layout.widget_exam_ticket
                "MINIMAL" -> R.layout.widget_exam_minimal; "TIMELINE" -> R.layout.widget_exam_timeline
                "DASHBOARD" -> R.layout.widget_exam_dashboard
                "POSTER" -> R.layout.widget_exam_poster; "ORBITAL" -> R.layout.widget_exam_orbital; "COLORBLOCK" -> R.layout.widget_exam_colorblock
                "AURORA" -> R.layout.widget_exam_aurora; "BENTO" -> R.layout.widget_exam_bento; "SIGNAL" -> R.layout.widget_exam_signal
                "FROST" -> R.layout.widget_exam_frost; "PRISM" -> R.layout.widget_exam_prism; "LAYERS" -> R.layout.widget_exam_layers
                else -> R.layout.widget_exam_countdown
            }
            val views = RemoteViews(context.packageName, layout)
            val shown = config.withEvent(page.entries.first())
            val c = surfaceColors(config, colors(context, config)); val highlight = accent(shown, c[2], now, c[0])
            val progress = ExamWidgetPresentation.progress(shown, now)
            val padding = minOf(config.padding, if (height < 150) 10 else if (listing) 14 else 28)
            val density = context.resources.displayMetrics.density
            views.setViewPadding(R.id.exam_content, (padding * density).toInt(), (padding * density).toInt(), (padding * density).toInt(), (padding * density).toInt())
            fun visible(view: Int, show: Boolean) = views.setViewVisibility(view, if (show) View.VISIBLE else View.GONE)
            val toolbar = height >= 150 && (config.showEdit || if (listing) config.widgetName.isNotBlank() else config.showBadge && shown.badge.isNotBlank())
            val headerSpace = if (!toolbar) 0 else if (config.showEdit) 36 else (18 * fontScale).toInt()
            val canPage = config.displayMode in setOf("LIST", "PAGED") && page.canPage
            val innerHeight = height - padding * 2 - headerSpace - if (canPage) 36 else 0
            val stackedStudy = !study && config.design in ExamCountdown.STUDY_DESIGNS
            val dateVisible = value != null && (when {
                study -> innerHeight >= 64 * fontScale
                stackedStudy -> innerHeight >= 98 * fontScale
                else -> height >= 150 * fontScale
            }) &&
                (config.showDate || config.showTime)
            val messageVisible = value != null && config.showMessage && shown.subtitle.isNotBlank() &&
                (if (study) innerHeight >= (if (config.showProgress) 205 else 158) * fontScale
                else height >= (170 + headerSpace) * fontScale)
            val venueVisible = value != null && config.showVenue && shown.venue.isNotBlank() &&
                (if (study) innerHeight >= (if (config.showProgress) 150 else 102) * fontScale else height >= (190 + headerSpace) * fontScale)
            val progressVisible = value != null && config.showProgress && (if (study) innerHeight >= 100 * fontScale else height >= (140 + headerSpace) * fontScale)
            val barVisible = progressVisible && adaptiveDesign != "ORBITAL"
            val percentVisible = progressVisible && config.showPercent && (if (study) innerHeight >= 124 * fontScale else height >= 240 * fontScale)
            visible(R.id.exam_primary, !listing); visible(R.id.exam_list, listing)
            visible(R.id.exam_toolbar, toolbar)
            views.setTextViewText(R.id.exam_badge, text(if (listing) config.widgetName else shown.badge, config.font, true))
            views.setTextColor(R.id.exam_badge, highlight); visible(R.id.exam_badge, if (listing) config.widgetName.isNotBlank() else config.showBadge)
            visible(R.id.exam_edit, config.showEdit); views.setTextColor(R.id.exam_edit, c[1])
            views.setTextViewText(R.id.exam_name, text(if (value == null) "Set up exam countdown" else shown.name, config.font, true))
            views.setTextViewText(R.id.exam_number, text(if (value == null) "Tap to configure" else shown.headline(now), config.font, true))
            val titleSize = minOf(config.titleSize, (innerHeight / (4 * fontScale)).toInt().coerceAtLeast(10))
            val family = when(config.font) { "SERIF" -> "serif"; "MONO" -> "monospace"; else -> "sans-serif" }
            fun textHeight(value: String, size: Int, lines: Int, widthDp: Float, bold: Boolean = false, countdown: Boolean = false): Float {
                val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size * context.resources.displayMetrics.scaledDensity; typeface = Typeface.create(family, if (bold) Typeface.BOLD else Typeface.NORMAL) }
                val content=if(countdown) counterText(value,shown,now) else value
                return StaticLayout.Builder.obtain(content, 0, content.length, paint, (widthDp * density).toInt().coerceAtLeast(1))
                    .setMaxLines(lines).setIncludePad(true).build().height / density
            }
            val contentWidth = (width - padding * 2).toFloat()
            val dateText = ExamWidgetPresentation.date(shown, android.text.format.DateFormat.is24HourFormat(context))
            val detailSize = (config.titleSize - 2).coerceIn(11, 16)
            val outside = (if (messageVisible) textHeight(shown.subtitle, 12, 2, contentWidth) + 4 else 0f) +
                (if (barVisible) 14 else 0) + (if (percentVisible) textHeight("100% of preparation window elapsed", 11, 2, contentWidth) else 0f)
            views.setImageViewBitmap(R.id.exam_background, background(surfaceConfig.copy(design = adaptiveDesign), c, width, height, progress, (headerSpace - outside) / 2f, bitmapEdge))
            val counter = if (value == null) "Tap to configure" to "" else ExamWidgetPresentation.counter(shown, now)
            val unitVisible = counter.second.isNotBlank() && (if (study) innerHeight >= 72 * fontScale else height >= 150 * fontScale)
            views.setTextViewText(R.id.exam_unit, text(counter.second, config.font))
            visible(R.id.exam_unit, unitVisible)
            val unitHeight = if (unitVisible) textHeight(counter.second, 11, 1, contentWidth) + 8 else 0f
            val labels = (if (config.showTitle || value == null) textHeight(shown.name, titleSize, 1, contentWidth, true) + 6 else 0f) +
                (if (dateVisible) textHeight(dateText, detailSize, 2, contentWidth) + 4 else 0f) +
                (if (venueVisible) textHeight(shown.venue, 12, 2, contentWidth) else 0f)
            val columns = study || adaptiveDesign in setOf("TICKET", "ORBITAL", "COLORBLOCK", "BENTO", "LAYERS")
            val counterSpace = minOf((innerHeight - outside - unitHeight - if (columns) 0f else labels),
                if (adaptiveDesign == "ORBITAL") minOf(width * .39f, height * .68f) - unitHeight - 16 else Float.MAX_VALUE).coerceAtLeast(24f)
            val fullHeadline = if (value == null) "Tap to configure" else shown.headline(now)
            val headline = if (unitVisible) counter.first else if (width < 240) fullHeadline.replace(Regex("(\\d+) days?"), "$1d") else fullHeadline
            views.setTextViewText(R.id.exam_number, counterText(headline,shown,now))
            views.setContentDescription(R.id.exam_number, fullHeadline + if (adaptiveDesign == "ORBITAL" && config.showProgress && !listing) ", $progress% of preparation window ${if (config.remainingProgress) "remaining" else "elapsed"}" else "")
            val counterWidth = if (adaptiveDesign == "ORBITAL") minOf(contentWidth * .45f, width * .39f - 16) else contentWidth * if (study) .4f else if (columns) .45f else 1f
            val numberLines = if (textHeight(headline, 12, 2, counterWidth, true, true) > counterSpace) 1 else 2
            var size = minOf(config.textSize, if (width < 200 || height < 150) 28 else if (adaptiveDesign == "TICKET") 34 else 96)
            if (!listing) {
                while (size > 12 && textHeight(headline, size, numberLines, counterWidth, true, true) > counterSpace) size--
                // StaticLayout with maxLines can report a fitting height for clipped text.
                if (study && headline.length > 3) {
                    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create(family, Typeface.BOLD) }
                    while (size > 12) {
                        paint.textSize = size * context.resources.displayMetrics.scaledDensity
                        if (paint.measureText(headline) <= counterWidth * density) break
                        size--
                    }
                }
            }
            views.setInt(R.id.exam_number, "setMaxLines", numberLines)
            views.setInt(R.id.exam_name, "setMaxLines", if (study && innerHeight >= 170 * fontScale) 2 else 1)
            if (study) views.setInt(R.id.exam_venue, "setMaxLines", 1)
            if (study && innerHeight < 90 * fontScale) views.setInt(R.id.exam_date, "setMaxLines", 1)
            views.setTextViewTextSize(R.id.exam_number, android.util.TypedValue.COMPLEX_UNIT_SP, size.toFloat())
            views.setTextViewTextSize(R.id.exam_name, android.util.TypedValue.COMPLEX_UNIT_SP, titleSize.toFloat())
            views.setTextViewTextSize(R.id.exam_date, android.util.TypedValue.COMPLEX_UNIT_SP, detailSize.toFloat())
            views.setTextViewText(R.id.exam_date, text(dateText, config.font))
            views.setTextViewText(R.id.exam_subtitle, text(shown.subtitle, config.font))
            views.setTextViewText(R.id.exam_venue, text(shown.venue, config.font))
            views.setTextViewText(R.id.exam_percent, text("$progress% ${if (config.remainingProgress) "remaining" else "of preparation window elapsed"}", config.font))
            val secondary = if (config.design in ExamCountdown.GLASS_DESIGNS || config.design == "AURORA") c[1] else ColorUtils.blendARGB(c[1], c[0], .32f)
            views.setTextColor(R.id.exam_name, c[1])
            listOf(R.id.exam_unit, R.id.exam_date, R.id.exam_subtitle, R.id.exam_venue, R.id.exam_percent).forEach { views.setTextColor(it, secondary) }
            views.setTextColor(R.id.exam_number, if (config.urgency) highlight else c[1])
            if (adaptiveDesign in setOf("COLORBLOCK", "BENTO") && !listing && !config.transparent) {
                val ink = contrastInk(c[2])
                val deadlineInk = accent(shown, ink, now, c[2])
                views.setTextColor(R.id.exam_number, if (ColorUtils.calculateContrast(deadlineInk, c[2]) >= 4.5) deadlineInk else ink); views.setTextColor(R.id.exam_unit, ink)
                views.setTextColor(R.id.exam_badge, ink)
            }
            val gravity = when (config.align) { "CENTER" -> Gravity.CENTER; "END" -> Gravity.END; else -> Gravity.START }
            listOf(R.id.exam_name, R.id.exam_number, R.id.exam_unit, R.id.exam_date, R.id.exam_subtitle, R.id.exam_venue, R.id.exam_percent).forEach { views.setInt(it, "setGravity", gravity) }
            if ((study || adaptiveDesign == "ORBITAL") && !listing) listOf(R.id.exam_number, R.id.exam_unit).forEach { views.setInt(it, "setGravity", Gravity.CENTER) }
            visible(R.id.exam_name, config.showTitle || value == null)
            visible(R.id.exam_date, dateVisible)
            visible(R.id.exam_subtitle, messageVisible)
            visible(R.id.exam_venue, venueVisible)
            visible(R.id.exam_progress, barVisible)
            visible(R.id.exam_percent, percentVisible)
            setProgress(views, progress, highlight)
            views.removeAllViews(R.id.exam_list)
            if (listing) {
                val rowBudget = (innerHeight / page.entries.size).coerceAtLeast(24)
                val metrics = ExamListTypography.forWidget(config,height,width,fontScale,page.all).fit(rowBudget,fontScale)
                page.entries.forEach { event ->
                    val rowLayout = if(metrics.compact) R.layout.widget_exam_list_compact else when(config.design) {
                        "AGENDA" -> R.layout.widget_exam_timetable
                        "HERO" -> R.layout.widget_exam_list_hero; "TICKET" -> R.layout.widget_exam_list_ticket
                        "MINIMAL" -> R.layout.widget_exam_list_minimal; "TIMELINE" -> R.layout.widget_exam_list_timeline
                        "DASHBOARD", "BENTO", "LAYERS" -> R.layout.widget_exam_list_dashboard; else -> R.layout.widget_exam_list_row
                    }
                    val row = RemoteViews(context.packageName, rowLayout)
                    val rowConfig = config.withEvent(event)
                    val color = accent(rowConfig,c[2],now,c[0])
                    val count = ExamWidgetPresentation.counter(rowConfig,now)
                    fun rowVisible(id: Int, show: Boolean) = row.setViewVisibility(id,if(show) View.VISIBLE else View.GONE)
                    fun rowText(id: Int, value: String, size: Int, ink: Int, bold: Boolean = false) {
                        row.setTextViewText(id,text(value,config.font,bold));row.setTextViewTextSize(id,android.util.TypedValue.COMPLEX_UNIT_SP,size.toFloat());row.setTextColor(id,ink)
                    }
                    row.setViewLayoutHeight(R.id.exam_row,rowBudget.toFloat(),android.util.TypedValue.COMPLEX_UNIT_DIP)
                    row.setViewPadding(R.id.exam_row,0,(metrics.padding*density).toInt(),0,(metrics.padding*density).toInt())
                    rowText(R.id.exam_badge,event.badge,metrics.unit,color,true);rowVisible(R.id.exam_badge,metrics.badge && event.badge.isNotBlank())
                    rowText(R.id.exam_name,event.name,metrics.name,c[1],true);rowVisible(R.id.exam_name,metrics.title)
                    row.setInt(R.id.exam_name,"setMaxLines",metrics.titleLines)
                    rowText(R.id.exam_number,if(metrics.caption) count.first else rowConfig.headline(now),metrics.count,if(config.design == "MINIMAL" && !config.urgency) c[1] else color,true)
                    row.setTextViewText(R.id.exam_number,counterText(if(metrics.caption) count.first else rowConfig.headline(now),rowConfig,now))
                    rowText(R.id.exam_unit,count.second,metrics.unit,secondary);rowVisible(R.id.exam_unit,metrics.caption && count.second.isNotBlank())
                    val countWidth = when {
                        metrics.compact -> contentWidth
                        rowLayout == R.layout.widget_exam_timetable -> {
                            row.setInt(R.id.exam_rail, "setBackgroundColor", color)
                            (contentWidth - 13) / 3f
                        }
                        else -> contentWidth * .45f
                    }
                    row.setInt(R.id.exam_number,"setMaxWidth",(countWidth*density).toInt());row.setInt(R.id.exam_unit,"setMaxWidth",(countWidth*density).toInt())
                    rowText(R.id.exam_date,ExamWidgetPresentation.date(rowConfig,android.text.format.DateFormat.is24HourFormat(context)),metrics.detail,secondary)
                    row.setInt(R.id.exam_date,"setMaxLines",metrics.dateLines);rowVisible(R.id.exam_date,metrics.date)
                    rowText(R.id.exam_venue,event.venue,metrics.detail,secondary);rowVisible(R.id.exam_venue,metrics.venue && event.venue.isNotBlank())
                    rowText(R.id.exam_subtitle,event.message,metrics.detail,secondary);rowVisible(R.id.exam_subtitle,metrics.message && event.message.isNotBlank())
                    val rowProgress=ExamWidgetPresentation.progress(rowConfig,now)
                    rowText(R.id.exam_percent,"$rowProgress% ${if(config.remainingProgress) "remaining" else "elapsed"}",metrics.unit,secondary)
                    rowVisible(R.id.exam_percent,metrics.percent);rowVisible(R.id.exam_progress,metrics.progress)
                    setProgress(row,rowProgress,color)
                    val detail = ExamWidgetPresentation.date(rowConfig, android.text.format.DateFormat.is24HourFormat(context))
                    row.setContentDescription(R.id.exam_row, listOfNotNull(event.name.takeIf { config.showTitle },
                        rowConfig.headline(now), detail, event.venue.takeIf { config.showVenue },
                        event.message.takeIf { config.showMessage }).filter(String::isNotBlank).joinToString(", "))
                    views.addView(R.id.exam_list,row)
                }
            }
            visible(R.id.exam_navigation, canPage)
            views.setTextViewText(R.id.exam_page, page.label)
            views.setInt(R.id.exam_page,"setMaxLines",1)
            views.setTextViewTextSize(R.id.exam_page,android.util.TypedValue.COMPLEX_UNIT_SP,minOf(11f,16f/fontScale))
            listOf(R.id.exam_previous,R.id.exam_next).forEach { views.setTextViewTextSize(it,android.util.TypedValue.COMPLEX_UNIT_DIP,24f) }
            listOf(R.id.exam_previous, R.id.exam_next, R.id.exam_page).forEach { views.setTextColor(it, c[1]) }
            fun navigation(action: String) = PendingIntent.getBroadcast(context, id, Intent(context, ExamCountdownProvider::class.java)
                .setAction(action).setData(android.net.Uri.parse("ayva://exam-widget/$id/$action/${width}x$height"))
                .putExtra("renderWidth", width).putExtra("renderHeight", height)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            views.setOnClickPendingIntent(R.id.exam_previous, navigation(PREVIOUS)); views.setOnClickPendingIntent(R.id.exam_next, navigation(NEXT))
            val edit = PendingIntent.getActivity(context, id, Intent(context, ExamCountdownConfigureActivity::class.java)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id).setData(android.net.Uri.parse("ayva://exam-widget/$id")), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            views.setOnClickPendingIntent(R.id.exam_edit, edit)
            val action = when (config.tapAction) {
                "NEXT_PAGE" -> if (canPage) navigation(NEXT) else edit
                "NONE" -> null
                "WIDGETS" -> PendingIntent.getActivity(context, id,
                    Intent(context, com.focusbyrj.app.MainActivity::class.java).setAction("open-exam-$id").putExtra("navigate_to", "settings_widgets"),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                else -> edit
            }
            // Hosts reapply to existing views. Always clear an earlier action when switching to None.
            views.setOnClickPendingIntent(R.id.exam_root, action)
            return views
        }
        private fun setProgress(views: RemoteViews, progress: Int, color: Int) {
            views.setProgressBar(R.id.exam_progress, 100, progress, false)
            views.setColorStateList(R.id.exam_progress, "setProgressTintList", ColorStateList.valueOf(color))
            views.setColorStateList(R.id.exam_progress, "setProgressBackgroundTintList", ColorStateList.valueOf(ColorUtils.setAlphaComponent(color, 35)))
        }
        fun configurationChanged(context: Context, id: Int) { update(context, id); schedule(context) }
        fun update(context: Context, id: Int) {
            val manager = AppWidgetManager.getInstance(context); val options = manager.getAppWidgetOptions(id)
            val store=ExamCountdownStore(context)
            val value=store.get(id);val active=store.activeExam(id);val now=Instant.now()
            val sizes=ExamWidgetSizes.provided(options)
            // All size variants share one launcher bitmap budget.
            val edge = (1200 / kotlin.math.sqrt(sizes.size.coerceAtLeast(1).toDouble())).toInt()
            val rendered=if(sizes.isNotEmpty()) RemoteViews(sizes.associateWith { size ->
                render(context,id,value,size.width.toInt().coerceIn(140,2000),size.height.toInt().coerceIn(110,2000),active,now,edge)
            }) else ExamWidgetSizes.current(context,options).let { size -> render(context,id,value,size.width.toInt(),size.height.toInt(),active,now) }
            try {
                manager.updateAppWidget(id, rendered)
            } catch (failure: IllegalArgumentException) {
                // Some launchers impose a lower per-widget bitmap limit.
                val size = ExamWidgetSizes.current(context, options)
                manager.updateAppWidget(id, render(context, id, value, size.width.toInt(), size.height.toInt(), active, now, 360))
            }
        }
    }
}
