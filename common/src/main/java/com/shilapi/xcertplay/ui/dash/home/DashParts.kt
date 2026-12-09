package com.shilapi.xcertplay.ui.dash.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.shilapi.xcertplay.car.LatLon
import com.shilapi.xcertplay.obd.insight.FuelType
import com.shilapi.xcertplay.obd.insight.Refuel
import com.shilapi.xcertplay.obd.insight.TripSummary
import com.shilapi.xcertplay.ui.car.CarFormat
import com.shilapi.xcertplay.ui.dash.DashColors
import com.shilapi.xcertplay.ui.dash.DashEnv
import com.shilapi.xcertplay.ui.dash.DashFonts
import com.shilapi.xcertplay.ui.dash.DashIcon
import com.shilapi.xcertplay.ui.dash.DashMetrics
import com.shilapi.xcertplay.ui.dash.DashText
import com.shilapi.xcertplay.ui.dash.LocalDashMetrics
import com.shilapi.xcertplay.ui.dash.lucide
import com.shilapi.xcertplay.ui.i18n.I18n
import com.shilapi.xcertplay.ui.i18n.tr
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/*
 * Pieces the Início, trip summary and Histórico screens share. Internal to the module; the ones
 * other groups could use (MockupCanvas, the trip title, DashWhen) are candidates for the kit.
 */

/** The 1024 × 600 mockup, centred on the screen; children place themselves with [at]. */
@Composable
internal fun MockupCanvas(content: @Composable BoxScope.() -> Unit) {
    val m = LocalDashMetrics.current
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(Modifier.size(m.d(1024), m.d(600)), content = content)
    }
}

/** The mockup's `position:absolute; left:[x]px; top:[y]px`. */
internal fun Modifier.at(m: DashMetrics, x: Number, y: Number): Modifier = offset(m.d(x.toFloat()), m.d(y.toFloat()))

/**
 * CSS `line-height` under the font's own height (the big Fraunces numbers use 0.95–1.1): Compose
 * keeps a single line at the font's natural height, which puts a 116 px clock 16 px lower than
 * the browser does. This crops the box evenly to [fontPx] × [line], as CSS's negative
 * half-leading does, and moves the baselines with it so baseline alignment still works.
 */
internal fun Modifier.cssLine(m: DashMetrics, fontPx: Float, line: Float): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val target = m.d(fontPx * line).roundToPx()
    if (placeable.height <= target) return@layout layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    val shift = (placeable.height - target) / 2
    val lines = buildMap<AlignmentLine, Int> {
        placeable[FirstBaseline].takeIf { it != AlignmentLine.Unspecified }?.let { put(FirstBaseline, it - shift) }
        placeable[LastBaseline].takeIf { it != AlignmentLine.Unspecified }?.let { put(LastBaseline, it - shift) }
    }
    layout(placeable.width, target, lines) { placeable.place(0, -shift) }
}

/** Lucide icons of the home and history mockups (pasted from their SVG). */
internal object HomeIcons {
    val history by lazy { lucide("""<path d="M3 3v18h18"/><path d="m7 15 4-4 3 3 5-6"/>""", 2.1f) }
    val wrench by lazy { lucide("""<path d="M14.7 6.3a4 4 0 0 0-5.4 5.4L3 18l3 3 6.3-6.3a4 4 0 0 0 5.4-5.4l-2.5 2.5-2.4-.6-.6-2.4z"/>""", 2.1f) }
    val info by lazy { lucide("""<circle cx="12" cy="12" r="9"/><path d="M12 11v5"/><path d="M12 8h.01"/>""") }
    val ok by lazy { lucide("""<circle cx="12" cy="12" r="9"/><path d="m9 12 2 2 4-4"/>""") }
    val pump by lazy {
        lucide("""<path d="M4 21V5a2 2 0 0 1 2-2h6a2 2 0 0 1 2 2v16"/><path d="M3 21h12"/><path d="M4 10h10"/><path d="M14 8h2a2 2 0 0 1 2 2v6a1.5 1.5 0 0 0 3 0V9l-3-3"/>""", 2.1f)
    }
    val leaf by lazy { lucide("""<path d="M11 20A7 7 0 0 1 9.8 6.1C15.5 5 17 4.5 19 2c1 2 2 4.2 2 8 0 5.5-4.8 10-10 10z"/><path d="M2 21c0-3 1.9-5.4 5.5-6"/>""") }
    val clock by lazy { lucide("""<circle cx="12" cy="12" r="9"/><path d="M12 7v5l3 2"/>""") }
    val thermometer by lazy { lucide("""<path d="M14 14.76V4a2 2 0 0 0-4 0v10.76a4 4 0 1 0 4 0z"/>""") }
    val gauge by lazy { lucide("""<path d="m12 14 4-4"/><path d="M3.34 19a10 10 0 1 1 17.32 0"/>""") }
    val pin by lazy {
        lucide("""<path d="M20 10c0 4.993-5.539 10.193-7.399 11.799a1 1 0 0 1-1.202 0C9.539 20.193 4 14.993 4 10a8 8 0 0 1 16 0"/><circle cx="12" cy="10" r="3"/>""")
    }
}

/** Day and time words of the car screens: "hoje, 19:05", "sáb 18:20", "no sábado". */
internal object DashWhen {
    private fun locale(): Locale = Locale.forLanguageTag(I18n.activeLanguage)
    private fun format(pattern: String, millis: Long) = SimpleDateFormat(pattern, locale()).format(Date(millis))

    fun time(millis: Long): String = SimpleDateFormat("HH:mm", Locale.ROOT).format(Date(millis))

    /** Whole calendar days from [millis] to [now]: 0 today, 1 yesterday. */
    fun daysAgo(millis: Long, now: Long): Int {
        fun day(t: Long) = Calendar.getInstance().apply {
            timeInMillis = t
            set(Calendar.HOUR_OF_DAY, 12); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        return Math.round((day(now) - day(millis)) / 86_400_000.0).toInt()
    }

    /** "sábado". */
    fun weekday(millis: Long): String = format("EEEE", millis)

    /** "sáb" (ICU writes "sáb."). */
    fun weekdayShort(millis: Long): String = format("EEE", millis).trimEnd('.')

    /** "jul" ("jul." in ICU). */
    fun monthShort(millis: Long): String = format("LLL", millis).trimEnd('.')

    /** "dezembro". */
    fun monthLong(millis: Long): String = format("LLLL", millis)

    fun dayMonth(millis: Long): String = format("dd/MM", millis)

    /** "hoje", "ontem", "sábado" this week, else "06/12". */
    fun day(millis: Long, now: Long): String = when (val ago = daysAgo(millis, now)) {
        0 -> tr("dash.home.when.today")
        1 -> tr("dash.home.when.yesterday")
        in 2..6 -> weekday(millis)
        else -> dayMonth(millis)
    }

    /** "hoje, 19:05". */
    fun dayTime(millis: Long, now: Long): String = tr("dash.home.when.day_time", "day" to day(millis, now), "time" to time(millis))

    /** The trip table's "hoje 19:05", "sáb 18:20", "06/12 08:02". */
    fun shortDayTime(millis: Long, now: Long): String {
        val day = when (daysAgo(millis, now)) {
            0 -> tr("dash.home.when.today")
            1 -> tr("dash.home.when.yesterday")
            in 2..6 -> weekdayShort(millis)
            else -> dayMonth(millis)
        }
        return "$day ${time(millis)}"
    }

    /** "hoje", "ontem", "no sábado", "na sexta-feira", "em 06/12". */
    fun onDay(millis: Long, now: Long): String = when (daysAgo(millis, now)) {
        0 -> tr("dash.home.when.today")
        1 -> tr("dash.home.when.yesterday")
        in 2..6 -> {
            val weekend = Calendar.getInstance().apply { timeInMillis = millis }.get(Calendar.DAY_OF_WEEK).let {
                it == Calendar.SATURDAY || it == Calendar.SUNDAY
            }
            tr(if (weekend) "dash.home.when.on_weekend_day" else "dash.home.when.on_weekday", "day" to weekday(millis))
        }
        else -> tr("dash.home.when.on_date", "date" to dayMonth(millis))
    }
}

/** pt-BR numbers for the screens: "12,4", "~R$ 6,05". */
internal object DashNumbers {
    fun one(value: Double): String = CarFormat.number(value, 1)
    fun whole(value: Double): String = CarFormat.number(value, 0)
    fun money(value: Double): String = CarFormat.number(value, 2)

    /** Distance with one decimal under 100 km: "12,4", "148". */
    fun km(value: Double): String = CarFormat.number(value, if (value < 100) 1 else 0)

    /** "31 min", "1 h 05 min". */
    fun duration(millis: Long): String = CarFormat.duration(millis)

    fun fuelName(fuel: FuelType): String = tr(if (fuel == FuelType.ETANOL) "dash.home.fuel.etanol" else "dash.home.fuel.gasolina")
}

/**
 * One trip as the home, summary and history screens show it. Built from a [TripSummary], the
 * GPS track and the place names; the fields from [engineBrakeKm] on are null on trips saved by
 * versions before they existed.
 */
data class TripView(
    val startMillis: Long,
    val endMillis: Long,
    val from: String? = null,
    val to: String? = null,
    /** Where the trip ended, from the GPS track: lets the user name the place. */
    val endPoint: LatLon? = null,
    val distanceKm: Double,
    val movingMillis: Long,
    val idleMillis: Long,
    val averageKmh: Double? = null,
    /** Estimated from the fuel model ("~"). */
    val kmPerLiter: Double? = null,
    val costReais: Double? = null,
    val fuel: FuelType? = null,
    val pricePerLiter: Double? = null,
    val maxCoolantC: Double? = null,
    val coolantWarnC: Double = 110.0,
    /** (latitude, longitude), oldest first; empty without a track. */
    val track: List<Pair<Double, Double>> = emptyList(),
    /** False for a trip seen only by the GPS (no engine data). */
    val engineData: Boolean = true,
    /** A refuel was registered between the previous trip and this one. */
    val refueled: Boolean = false,
    /** Readings are missing for a good part of the trip (link lost, power cut). */
    val partial: Boolean = false,
    val engineBrakeKm: Double? = null,
    val idleFuelLiters: Double? = null,
    val idleCostReais: Double? = null,
    val hardBrakes: Int? = null,
    val hardAccels: Int? = null,
    val coldEngineRevs: Int? = null,
    val firstColdRevMinute: Int? = null,
    val ecoScore: Int? = null,
) {
    val durationMillis: Long get() = endMillis - startMillis

    companion object {
        /**
         * [older] is the trip before this one (to place refuels between them). Places and the
         * track are filled in by the screens from `env.tracks`, which reads files.
         */
        fun of(trip: TripSummary, older: TripSummary?, refuels: List<Refuel>, coolantWarnC: Double): TripView {
            val covered = trip.movingMillis + trip.idleMillis
            val since = older?.endMillis ?: (trip.startMillis - REFUEL_LOOKBACK_MILLIS)
            return TripView(
                startMillis = trip.startMillis,
                endMillis = trip.endMillis,
                distanceKm = trip.distanceKm,
                movingMillis = trip.movingMillis,
                idleMillis = trip.idleMillis,
                averageKmh = trip.averageSpeedKmh,
                kmPerLiter = trip.kmPerLiter,
                costReais = trip.costReais,
                fuel = trip.fuel,
                pricePerLiter = trip.pricePerLiter,
                maxCoolantC = trip.maxCoolantC,
                coolantWarnC = coolantWarnC,
                engineData = trip.maxCoolantC != null || trip.fuelLiters != null || trip.maxRpm != null,
                refueled = refuels.any { it.atMillis > since && it.atMillis <= trip.endMillis },
                // The trip logger counts every second with readings as moving or idle; a trip
                // where a fifth or more of the time has none lost its link part of the way.
                partial = trip.durationMillis >= PARTIAL_MIN_MILLIS && covered < trip.durationMillis * PARTIAL_COVERAGE,
                engineBrakeKm = trip.engineBrakeKm,
                idleFuelLiters = trip.idleFuelLiters,
                idleCostReais = trip.idleCostReais,
                hardBrakes = trip.hardBrakes,
                hardAccels = trip.hardAccels,
                coldEngineRevs = trip.coldEngineRevs,
                firstColdRevMinute = trip.firstColdRevMinute,
                ecoScore = trip.ecoScore,
            )
        }

        private const val PARTIAL_MIN_MILLIS = 5 * 60_000L
        private const val PARTIAL_COVERAGE = 0.8
        private const val REFUEL_LOOKBACK_MILLIS = 6 * 3_600_000L
    }
}

/**
 * "Cambuí → Casa" with the destination in italic lavender, as in the mockups. Unknown names fall
 * back to the start time: "19:05 → Casa", "Saída de Cambuí", "Viagem das 19:05".
 */
internal fun tripTitle(trip: TripView): AnnotatedString = buildAnnotatedString {
    val accent = SpanStyle(color = DashColors.Accent, fontStyle = FontStyle.Italic, fontFamily = DashFonts.Text, fontWeight = FontWeight.Light)
    val from = trip.from
    val to = trip.to
    when {
        to != null -> {
            append(from ?: DashWhen.time(trip.startMillis))
            append(" ")
            withStyle(accent) { append("→ $to") }
        }
        from != null -> append(tr("dash.home.trip.from_only", "from" to from))
        else -> append(tr("dash.home.trip.at_time", "time" to DashWhen.time(trip.startMillis)))
    }
}

/** Plain text of [tripTitle], for the history table. */
internal fun tripTitleText(trip: TripView): String = tripTitle(trip).text

/** The mockups' 72 px nav pill of Início: muted text and a #2A303B ring, 24 px sides. */
@Composable
internal fun NavPill(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector?, onClick: () -> Unit, enabled: Boolean = true) {
    val m = LocalDashMetrics.current
    val shape = RoundedCornerShape(50)
    Row(
        Modifier
            .heightIn(min = maxOf(m.d(72), 64.dp))
            .clip(shape)
            .border(1.5.dp, DashColors.Ring, shape)
            .alpha(if (enabled) 1f else 0.4f)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = m.d(24)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            DashIcon(icon, DashColors.Muted, px = 24)
            Spacer(Modifier.width(m.d(12)))
        }
        BasicText(text, style = DashText.body(19f, DashColors.Muted, FontWeight.SemiBold, line = 1.2f), maxLines = 1)
    }
}

/** The 64 px rounded card button of Início's bottom-right slot (pending item, last tank). */
@Composable
internal fun SlotCard(onClick: () -> Unit, enabled: Boolean, background: Color, modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    val m = LocalDashMetrics.current
    val shape = RoundedCornerShape(m.d(16))
    Row(
        modifier
            .height(m.d(64))
            .clip(shape)
            .background(background, shape)
            .border(1.5.dp, DashColors.Ring, shape)
            .alpha(if (enabled) 1f else 0.4f)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = m.d(18)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(m.d(14)),
    ) { content() }
}

/** A Fraunces value with an optional Inter prefix and unit on its baseline ("R$ ~6,05", "~8,6 km/l"). */
@Composable
internal fun SerifValue(
    value: String,
    size: Float,
    unit: String? = null,
    unitSize: Float = 20f,
    prefix: String? = null,
    color: Color = DashColors.Ink,
    line: Float = 1.08f,
    modifier: Modifier = Modifier,
) {
    val m = LocalDashMetrics.current
    Row(modifier) {
        if (prefix != null) {
            BasicText(prefix, style = DashText.body(unitSize, DashColors.Muted, line = 1.2f), maxLines = 1, modifier = Modifier.alignByBaseline())
            Spacer(Modifier.width(m.d(6)))
        }
        BasicText(value, style = DashText.serif(size, color, line = line), maxLines = 1, softWrap = false, modifier = Modifier.cssLine(m, size, line).alignByBaseline())
        if (unit != null) {
            Spacer(Modifier.width(m.d(6)))
            BasicText(unit, style = DashText.body(unitSize, DashColors.Muted, line = 1.2f), maxLines = 1, modifier = Modifier.alignByBaseline())
        }
    }
}

/** An empty state: one serif sentence, what is missing, and an optional way forward. */
@Composable
internal fun EmptyBlock(title: String, detail: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    val m = LocalDashMetrics.current
    Column(modifier) {
        BasicText(title, style = DashText.serif(28f, line = 1.2f))
        Spacer(Modifier.height(m.d(10)))
        BasicText(detail, style = DashText.body(18f, DashColors.Muted, line = 1.4f))
        if (action != null) {
            Spacer(Modifier.height(m.d(24)))
            action()
        }
    }
}

/**
 * Plan: the summary "some ao andar" and Histórico "fecha ao andar". Pops this screen when the
 * car starts moving; the screen under it decides for itself once it is on top.
 */
@Composable
internal fun CloseWhenMoving(env: DashEnv, parked: Boolean) {
    LaunchedEffect(parked) {
        if (!parked) env.nav.back()
    }
}
