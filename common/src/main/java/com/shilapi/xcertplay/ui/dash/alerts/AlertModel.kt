package com.shilapi.xcertplay.ui.dash.alerts

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.shilapi.xcertplay.car.CarInsightsHost
import com.shilapi.xcertplay.obd.ObdPids
import com.shilapi.xcertplay.obd.insight.AlertKind
import com.shilapi.xcertplay.obd.insight.AlertLevel
import com.shilapi.xcertplay.obd.insight.AlertThresholds
import com.shilapi.xcertplay.obd.insight.CarAlert
import com.shilapi.xcertplay.obd.insight.DtcCatalog
import com.shilapi.xcertplay.obd.insight.InsightSnapshot
import com.shilapi.xcertplay.ui.car.CarFormat
import com.shilapi.xcertplay.ui.dash.DashColors
import com.shilapi.xcertplay.ui.i18n.tr
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** A chart under an alert: the recent minutes of one reading. */
internal data class AlertChart(
    val values: List<Float?>,
    val color: Color,
    val band: ClosedFloatingPointRange<Float>?,
    val references: List<Pair<Float, Color>>,
    /** Left caption ("há 20 min · faixa verde = normal"); the right one is always "agora". */
    val caption: String,
)

/** Where an alert card's second button goes. */
internal enum class AlertLink { BATTERY_HISTORY, ENGINE_LIVE, DIAGNOSTICS, CALCULATOR }

/**
 * Everything the banner, the parked card and the full-screen critical show for one alert, in
 * the plan's words: one sentence, one number, one action.
 */
internal data class AlertView(
    val key: String,
    /** The key and when it was raised: a dismissal or "already shown" belongs to one raise. */
    val instance: String,
    val kind: AlertKind?,
    val level: AlertLevel,
    /** "ATENÇÃO · LUZ DE INJEÇÃO · 1 TOQUE": level, topic, sound. */
    val bannerKicker: String,
    val sentence: String,
    val subline: String?,
    /** The banner's big number ("113 °C", "P0302", "2 h"). */
    val number: String?,
    /** "ATENÇÃO · BATERIA": level and topic, for the card and the full screen. */
    val cardKicker: String,
    val cardIcon: ImageVector,
    val title: String,
    val value: String?,
    val unit: String?,
    val valueNote: String?,
    val chart: AlertChart?,
    val advice: String?,
    /** Critical: when the alert goes away by itself. */
    val holdRule: String?,
    /** Critical: "O que fazer", up to three. */
    val steps: List<String>,
    val link: AlertLink?,
    /** False for what waits for a stop (a code with the lamp off). */
    val wantsBanner: Boolean,
    /** Warnings explain themselves in a card when parked. */
    val wantsCard: Boolean,
)

/** What the alert views are made from; the host's state or sample data. */
internal class AlertInputs(
    val snapshot: InsightSnapshot?,
    val thresholds: AlertThresholds,
    val history: List<CarInsightsHost.MetricSample>,
    val nowMillis: Long,
) {
    companion object {
        fun of(insights: CarInsightsHost?, nowMillis: Long = System.currentTimeMillis()) = AlertInputs(
            insights?.snapshot,
            insights?.settings?.thresholds ?: AlertThresholds(),
            insights?.chartHistory.orEmpty(),
            nowMillis,
        )
    }
}

internal object AlertViews {
    const val CARD_WINDOW_MILLIS = 20 * 60_000L
    const val CRITICAL_WINDOW_MILLIS = 15 * 60_000L

    /** Battery with the engine running and the alternator charging. */
    private val CHARGING_NORMAL = 13.8f..14.6f
    private val COOLANT_DEFAULT_NORMAL = 85f..105f

    /** InsightEngine's hysteresis: an alert clears this far back past its threshold. */
    private const val COOLANT_HYSTERESIS = 3.0
    private const val VOLTS_HYSTERESIS = 0.3
    private const val RESTING_NORMAL_VOLTS = 12.4

    private val COOLANT = 0x05
    private val BATTERY = ObdPids.BATTERY_VOLTAGE
    private val CODE = Regex("""\b[PCBU][0-9A-F]{4}\b""")
    private val DEGREES = Regex("""(\d+(?:,\d+)?)\s*°C""")
    private val VOLTS = Regex("""(\d+(?:,\d+)?)\s*V\b""")

    fun of(alert: CarAlert, inputs: AlertInputs): AlertView {
        val level = alert.level
        val t = inputs.thresholds
        val coolant = latest(inputs.history, COOLANT) ?: parse(DEGREES, alert.message)
        val volts = latest(inputs.history, BATTERY) ?: parse(VOLTS, alert.message)
        val base = Base(alert, level)
        return when (alert.kind) {
            AlertKind.COOLANT_HIGH -> base.copy(
                topic = tr("dash.alerts.topic.engine"),
                icon = AlertIcons.thermometer,
                sentence = tr("dash.alerts.coolant_high.sentence"),
                subline = tr("dash.alerts.coolant_high.subline", "critical" to deg(t.coolantCriticalC)),
                number = coolant?.let { "${deg(it)} °C" },
                title = tr("dash.alerts.coolant_high.title"),
                value = coolant?.let(::deg), unit = "°C",
                valueNote = coolantNormal(inputs),
                chart = coolantChart(inputs, CARD_WINDOW_MILLIS, withBand = true),
                advice = tr("dash.alerts.coolant_high.advice", "critical" to deg(t.coolantCriticalC)),
                link = AlertLink.ENGINE_LIVE,
            )
            AlertKind.COOLANT_CRITICAL -> base.copy(
                topic = tr("dash.alerts.topic.engine"),
                fullTopic = tr("dash.alerts.topic.engine_hot"),
                icon = AlertIcons.thermometer,
                sentence = tr("dash.alerts.coolant_critical.sentence"),
                subline = tr("dash.alerts.critical.repeat"),
                number = coolant?.let { "${deg(it)} °C" },
                title = tr("dash.alerts.coolant_critical.title"),
                value = coolant?.let(::deg), unit = "°C",
                holdRule = tr("dash.alerts.coolant_critical.hold", "value" to deg(t.coolantWarnC - COOLANT_HYSTERESIS)),
                chart = coolantChart(inputs, CRITICAL_WINDOW_MILLIS, withBand = false),
                steps = (1..3).map { tr("dash.alerts.coolant_critical.step$it") },
                link = AlertLink.ENGINE_LIVE,
            )
            AlertKind.FAN_SUSPECT -> base.copy(
                topic = tr("dash.alerts.topic.fan"),
                icon = AlertIcons.thermometer,
                sentence = tr("dash.alerts.fan.sentence"),
                subline = tr("dash.alerts.fan.subline"),
                number = coolant?.let { "${deg(it)} °C" },
                title = tr("dash.alerts.fan.title"),
                value = coolant?.let(::deg), unit = "°C",
                valueNote = tr("dash.alerts.fan.note", "value" to deg(t.fanSuspectC)),
                chart = coolantChart(inputs, CARD_WINDOW_MILLIS, withBand = true),
                advice = tr("dash.alerts.fan.advice"),
                link = AlertLink.ENGINE_LIVE,
            )
            AlertKind.CHARGING_LOW -> if (level == AlertLevel.CRITICAL) {
                base.copy(
                    topic = tr("dash.alerts.topic.battery"),
                    icon = AlertIcons.battery,
                    sentence = tr("dash.alerts.charging_critical.sentence"),
                    subline = tr("dash.alerts.critical.repeat"),
                    number = volts?.let { "${volt(it)} V" },
                    title = tr("dash.alerts.charging_critical.title"),
                    value = volts?.let(::volt), unit = "V",
                    holdRule = tr("dash.alerts.charging_critical.hold", "value" to volt(t.chargingLowVolts + VOLTS_HYSTERESIS)),
                    chart = batteryChart(
                        inputs, CRITICAL_WINDOW_MILLIS, withBand = true,
                        references = listOf(t.chargingLowVolts.toFloat() to DashColors.Warn, t.chargingCriticalVolts.toFloat() to DashColors.Critical),
                        caption = { minutes -> linesCaption(minutes, volt(t.chargingLowVolts), volt(t.chargingCriticalVolts)) },
                    ),
                    steps = (1..3).map { tr("dash.alerts.charging_critical.step$it") },
                    link = AlertLink.BATTERY_HISTORY,
                )
            } else {
                base.copy(
                    topic = tr("dash.alerts.topic.battery"),
                    icon = AlertIcons.battery,
                    sentence = tr("dash.alerts.charging_low.sentence"),
                    subline = tr("dash.alerts.charging_low.subline"),
                    number = volts?.let { "${volt(it)} V" },
                    title = tr("dash.alerts.charging_low.title"),
                    value = volts?.let(::volt), unit = "V",
                    valueNote = tr("dash.alerts.charging.normal"),
                    chart = batteryChart(inputs, CARD_WINDOW_MILLIS, withBand = true),
                    advice = tr("dash.alerts.charging_low.advice"),
                    link = AlertLink.BATTERY_HISTORY,
                )
            }
            AlertKind.CHARGING_HIGH -> base.copy(
                topic = tr("dash.alerts.topic.battery"),
                icon = AlertIcons.battery,
                sentence = tr("dash.alerts.charging_high.sentence"),
                subline = tr("dash.alerts.charging_high.subline"),
                number = volts?.let { "${volt(it)} V" },
                title = tr("dash.alerts.charging_high.title"),
                value = volts?.let(::volt), unit = "V",
                valueNote = tr("dash.alerts.charging.normal"),
                chart = batteryChart(inputs, CARD_WINDOW_MILLIS, withBand = true),
                advice = tr("dash.alerts.charging_high.advice"),
                link = AlertLink.BATTERY_HISTORY,
            )
            AlertKind.BATTERY_WEAK -> {
                val resting = inputs.snapshot?.restingVolts ?: volts
                base.copy(
                    topic = tr("dash.alerts.topic.battery"),
                    icon = AlertIcons.battery,
                    sentence = tr("dash.alerts.battery_weak.sentence"),
                    number = resting?.let { "${volt(it)} V" },
                    title = tr("dash.alerts.battery_weak.title"),
                    value = resting?.let(::volt), unit = "V",
                    valueNote = tr("dash.alerts.battery_weak.note", "value" to volt(RESTING_NORMAL_VOLTS)),
                    advice = tr("dash.alerts.battery_weak.advice"),
                    link = AlertLink.BATTERY_HISTORY,
                )
            }
            AlertKind.CRANK_WEAK -> {
                val minimum = inputs.snapshot?.lastCrank?.minVolts ?: volts
                base.copy(
                    topic = tr("dash.alerts.topic.battery"),
                    icon = AlertIcons.battery,
                    sentence = tr("dash.alerts.crank.sentence"),
                    subline = tr("dash.alerts.crank.subline"),
                    number = minimum?.let { "${volt(it)} V" },
                    title = tr("dash.alerts.crank.title"),
                    value = minimum?.let(::volt), unit = "V",
                    valueNote = tr("dash.alerts.crank.note", "value" to volt(t.crankLowVolts)),
                    advice = tr("dash.alerts.crank.advice"),
                    link = AlertLink.BATTERY_HISTORY,
                )
            }
            AlertKind.CHECK_ENGINE -> checkEngine(base, alert, inputs)
            AlertKind.LOW_FUEL -> {
                val tank = inputs.snapshot?.tank
                val range = tank?.rangeKm?.takeIf { it > 0 }
                base.copy(
                    topic = tr("dash.alerts.topic.fuel"),
                    icon = AlertIcons.fuel,
                    sentence = tr("dash.alerts.fuel.sentence"),
                    subline = range?.let { tr("dash.alerts.fuel.subline", "km" to CarFormat.number(it, 0)) } ?: tr("dash.alerts.fuel.subline_no_range"),
                    number = range?.let { "~${CarFormat.number(it, 0)} km" } ?: tank?.let { "~${CarFormat.number(it.liters, 0)} L" },
                    title = tr("dash.alerts.fuel.title"),
                    value = tank?.let { "~" + CarFormat.number(it.liters, 0) }, unit = "L",
                    valueNote = range?.let { tr("dash.alerts.fuel.note", "km" to CarFormat.number(it, 0)) } ?: tr("dash.alerts.fuel.note_no_range"),
                    advice = tr("dash.alerts.fuel.advice"),
                    link = AlertLink.CALCULATOR,
                )
            }
            AlertKind.MAINTENANCE_DUE -> base.copy(
                topic = tr("dash.alerts.topic.maintenance"),
                sentence = alert.message,
                title = alert.title,
                advice = alert.message,
            )
            AlertKind.DRIVING_BREAK -> {
                val since = inputs.snapshot?.drivingSinceMillis
                val hours = since?.let { ((inputs.nowMillis - it) / 3_600_000L).toInt() }?.coerceAtLeast(1) ?: 2
                base.copy(
                    topic = null,
                    sentence = tr("dash.alerts.break.sentence", "hours" to hoursWords(hours)),
                    number = "$hours h",
                    title = tr("dash.alerts.break.sentence", "hours" to hoursWords(hours)),
                    advice = tr("dash.alerts.break.advice"),
                )
            }
        }.build()
    }

    /** The newest reading of [pid] from the last 30 s of samples. */
    private fun latest(history: List<CarInsightsHost.MetricSample>, pid: Int): Double? {
        val last = history.lastOrNull() ?: return null
        for (i in history.indices.reversed()) {
            val sample = history[i]
            if (last.atMillis - sample.atMillis > 30_000L) break
            sample.values[pid]?.let { return it.toDouble() }
        }
        return null
    }

    private fun parse(regex: Regex, text: String): Double? =
        regex.find(text)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull()

    /**
     * The last [windowMillis] of [pid], averaged into [points] slots from its first reading to
     * the newest sample, and how many whole minutes that covers.
     */
    fun series(history: List<CarInsightsHost.MetricSample>, pid: Int, windowMillis: Long, points: Int = 120): Pair<List<Float?>, Int>? {
        val end = history.lastOrNull()?.atMillis ?: return null
        val samples = history.filter { it.atMillis >= end - windowMillis && it.values[pid] != null }
        if (samples.size < 2) return null
        val start = samples.first().atMillis
        val span = (end - start).coerceAtLeast(1L)
        val sums = FloatArray(points)
        val counts = IntArray(points)
        for (sample in samples) {
            val slot = (((sample.atMillis - start).toDouble() / span) * (points - 1)).roundToInt().coerceIn(0, points - 1)
            sums[slot] += sample.values[pid]!!
            counts[slot]++
        }
        val values = (0 until points).map { if (counts[it] > 0) sums[it] / counts[it] else null }
        val filled = values.toMutableList()
        // A slot between two readings (slow K-line PIDs) takes the previous value, so the line does not break.
        for (i in 1 until filled.size) if (filled[i] == null && values.subList(i, values.size).any { it != null }) filled[i] = filled[i - 1]
        return filled to ((span + 30_000L) / 60_000L).toInt().coerceAtLeast(1)
    }

    private fun coolantNormal(inputs: AlertInputs): String {
        val learned = inputs.snapshot?.coolantLearned
        return if (learned != null) {
            tr("dash.alerts.coolant.normal_learned", "low" to deg(learned.lowC), "high" to deg(learned.highC))
        } else {
            tr("dash.alerts.coolant.normal", "low" to deg(COOLANT_DEFAULT_NORMAL.start.toDouble()), "high" to deg(COOLANT_DEFAULT_NORMAL.endInclusive.toDouble()))
        }
    }

    private fun coolantChart(inputs: AlertInputs, window: Long, withBand: Boolean): AlertChart? {
        val (values, minutes) = series(inputs.history, COOLANT, window) ?: return null
        val t = inputs.thresholds
        val learned = inputs.snapshot?.coolantLearned
        val band = learned?.let { it.lowC.toFloat()..it.highC.toFloat() } ?: COOLANT_DEFAULT_NORMAL
        return AlertChart(
            values,
            DashColors.Critical.takeIf { !withBand } ?: DashColors.Warn,
            band.takeIf { withBand },
            listOf(t.coolantWarnC.toFloat() to DashColors.Warn, t.coolantCriticalC.toFloat() to DashColors.Critical),
            if (withBand) tr("dash.alerts.chart.band", "minutes" to minutes) else linesCaption(minutes, deg(t.coolantWarnC), deg(t.coolantCriticalC)),
        )
    }

    private fun batteryChart(
        inputs: AlertInputs,
        window: Long,
        withBand: Boolean,
        references: List<Pair<Float, Color>> = emptyList(),
        caption: ((Int) -> String)? = null,
    ): AlertChart? {
        val (values, minutes) = series(inputs.history, BATTERY, window) ?: return null
        return AlertChart(
            values,
            if (references.isEmpty()) DashColors.Warn else DashColors.Critical,
            CHARGING_NORMAL.takeIf { withBand },
            references,
            caption?.invoke(minutes) ?: tr("dash.alerts.chart.band", "minutes" to minutes),
        )
    }

    private fun linesCaption(minutes: Int, warning: String, critical: String) =
        tr("dash.alerts.chart.lines", "minutes" to minutes, "warning" to warning, "critical" to critical)

    private fun checkEngine(base: Base, alert: CarAlert, inputs: AlertInputs): Base {
        val report = inputs.snapshot?.diagnostics
        val code = report?.codes?.firstOrNull { it.confirmed }?.code ?: CODE.find(alert.message)?.value
        val info = code?.let(DtcCatalog::describe)
        val lampOn = report?.milOn ?: alert.title.contains("acesa", ignoreCase = true)
        val title = info?.title?.takeIf { info.known } ?: alert.title
        // The advice up to its first pause ("Evite exigir do motor"), when that is short enough for a banner.
        val hint = info?.advice?.split(':', ';')?.firstOrNull()?.trim()?.takeIf { it.length <= 34 }
        val note = report?.distanceWithMilKm?.takeIf { lampOn && it > 0 }?.let { tr("dash.alerts.code.note_distance", "km" to CarFormat.number(it, 0)) }
            ?: report?.readAtMillis?.let { tr("dash.alerts.code.note_read", "time" to clock(it)) }
        val extra = (report?.codes?.count { it.confirmed } ?: 0) - 1
        return base.copy(
            topic = tr(if (lampOn) "dash.alerts.topic.mil" else "dash.alerts.topic.codes"),
            sentence = "$title.",
            subline = listOfNotNull(hint?.let { "$it." }, tr("dash.alerts.code.later")).joinToString(" "),
            number = code,
            title = "$title.",
            value = code, unit = null,
            valueNote = listOfNotNull(
                note,
                extra.takeIf { it > 0 }?.let { tr(if (it == 1) "dash.alerts.code.more_one" else "dash.alerts.code.more", "count" to it) },
            ).joinToString("\n").ifEmpty { null },
            advice = info?.advice ?: alert.message,
            link = AlertLink.DIAGNOSTICS,
            wantsBanner = lampOn,
        )
    }

    private fun hoursWords(hours: Int): String = when (hours) {
        in 1..4 -> tr("dash.alerts.hours.$hours")
        else -> tr("dash.alerts.hours.n", "n" to hours)
    }

    fun deg(celsius: Double): String = CarFormat.number(celsius, 0)

    fun volt(volts: Double): String = CarFormat.number(volts, 1)

    private fun clock(millis: Long): String = SimpleDateFormat("HH:mm", Locale.ROOT).format(Date(millis))

    private fun levelWord(level: AlertLevel) = tr(
        when (level) {
            AlertLevel.INFO -> "dash.alerts.level.info"
            AlertLevel.WARNING -> "dash.alerts.level.warning"
            AlertLevel.CRITICAL -> "dash.alerts.level.critical"
        },
    )

    private fun soundWord(level: AlertLevel) = tr(
        when (level) {
            AlertLevel.INFO -> "dash.alerts.sound.info"
            AlertLevel.WARNING -> "dash.alerts.sound.warning"
            AlertLevel.CRITICAL -> "dash.alerts.sound.critical"
        },
    )

    /** The parts before they become an [AlertView]; [copy] fills in one kind. */
    private data class Base(
        val alert: CarAlert,
        val level: AlertLevel,
        val topic: String? = null,
        /** The full screen's topic when it differs ("motor quente"). */
        val fullTopic: String? = null,
        val icon: ImageVector? = null,
        val sentence: String = alert.title.trimEnd('.') + ".",
        val subline: String? = null,
        val number: String? = null,
        val title: String = alert.title.trimEnd('.') + ".",
        val value: String? = null,
        val unit: String? = null,
        val valueNote: String? = null,
        val chart: AlertChart? = null,
        val advice: String? = alert.message,
        val holdRule: String? = null,
        val steps: List<String> = emptyList(),
        val link: AlertLink? = null,
        val wantsBanner: Boolean = true,
    ) {
        fun build(): AlertView {
            val sep = " · "
            val bannerKicker = listOfNotNull(levelWord(level), topic, soundWord(level)).joinToString(sep)
            val cardTopic = if (level == AlertLevel.CRITICAL) fullTopic ?: topic else topic
            return AlertView(
                key = alert.key,
                instance = instanceOf(alert),
                kind = alert.kind,
                level = level,
                bannerKicker = bannerKicker,
                sentence = sentence,
                subline = subline,
                number = number,
                cardKicker = listOfNotNull(levelWord(level), cardTopic).joinToString(sep),
                cardIcon = icon?.takeIf { level != AlertLevel.CRITICAL } ?: AlertIcons.of(level),
                title = title,
                value = value,
                unit = unit,
                valueNote = valueNote,
                chart = chart,
                advice = advice,
                holdRule = holdRule,
                steps = if (level == AlertLevel.CRITICAL && steps.isEmpty()) listOf(alert.message) else steps,
                link = link,
                wantsBanner = wantsBanner,
                wantsCard = level == AlertLevel.WARNING,
            )
        }
    }

    fun instanceOf(alert: CarAlert) = "${alert.key}@${alert.sinceMillis}"
}
