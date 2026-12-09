package com.shilapi.xcertplay.ui.dash.strip

import androidx.compose.ui.graphics.Color
import com.shilapi.xcertplay.car.CarInsightsHost
import com.shilapi.xcertplay.obd.ObdPids
import com.shilapi.xcertplay.obd.insight.AlertKind
import com.shilapi.xcertplay.obd.insight.AlertLevel
import com.shilapi.xcertplay.obd.insight.AlertThresholds
import com.shilapi.xcertplay.obd.insight.CarAlert
import com.shilapi.xcertplay.obd.insight.DtcCatalog
import com.shilapi.xcertplay.obd.insight.FuelType
import com.shilapi.xcertplay.obd.insight.InsightSnapshot
import com.shilapi.xcertplay.ui.car.CarFormat
import com.shilapi.xcertplay.ui.dash.DashColors
import com.shilapi.xcertplay.ui.dash.DashLevel
import com.shilapi.xcertplay.ui.dash.DashRoute
import com.shilapi.xcertplay.ui.dash.DiagnosticsTab
import com.shilapi.xcertplay.ui.dash.HistoryTab
import com.shilapi.xcertplay.ui.i18n.tr
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * What the strip shows, as plain data: the screens draw a [StripView] and the previews build one
 * from sample [StripInputs], so the mapping below is what both run.
 */

enum class StripIcon { ENGINE, BATTERY, FUEL, LEAF, ROUTE, CAR, CLOCK, GAUGE, DROPLET, WIND }

/** The arrow of the next maneuver (Viagem with a route). */
enum class StripManeuver { STRAIGHT, LEFT, RIGHT, SLIGHT_LEFT, SLIGHT_RIGHT, U_TURN, ARRIVE }

/** One of the three 120 px blocks: kicker with icon, a big value, a muted caption. */
data class StripBlock(
    val icon: StripIcon,
    val kicker: String,
    val value: String,
    val unit: String? = null,
    val caption: String,
    /** The quiet "Normal": Fraunces italic 36 px instead of the 40 px number. */
    val italic: Boolean = false,
    val valueColor: Color = DashColors.Ink,
    val iconColor: Color = DashColors.Muted,
    /** Drawn instead of [value] (Viagem: the next turn). */
    val maneuver: StripManeuver? = null,
    /** Opened when the block is tapped while parked. */
    val target: DashRoute? = null,
)

/** The seal under the blocks: [level] null is the muted "no data" one. */
data class StripSeal(val level: DashLevel?, val title: String, val detail: String)

/** Faixa 4: a warning or critical alert takes the strip over. */
data class StripAlertView(
    val key: String,
    val level: DashLevel,
    val icon: StripIcon,
    val title: String,
    val value: String,
    val unit: String?,
    /** First sentence, in the text colour ("Normal até 103 °C."). */
    val line: String,
    /** Second, muted ("Subindo há 3 min."). */
    val note: String?,
    /** Ten minutes of the metric, oldest first; empty draws no chart. */
    val chart: List<Float?>,
    val reference: Float?,
    val rows: List<Pair<String, String>>,
    val target: DashRoute?,
    val description: String,
)

data class StripView(
    val mode: StripMode,
    val blocks: List<StripBlock>,
    val seal: StripSeal?,
    val alert: StripAlertView?,
    /** Abastecer 5: a refuel form left half-filled; the chip takes the seal's place. */
    val refuelChip: Boolean,
    val speedKmh: Double?,
)

/** The next maneuver and arrival from the iPhone's navigation (iAP2 route guidance). */
data class StripGuidance(
    val maneuver: StripManeuver,
    val distanceMeters: Int,
    val street: String?,
    val etaMillis: Long,
    val remainingKm: Double,
    val remainingMinutes: Int,
)

/** Everything the strip reads, gathered once per frame by [StripData.inputs]. */
data class StripInputs(
    /** Latest OBD values by PID ([ObdPids.BATTERY_VOLTAGE] is the adapter's battery reading). */
    val live: Map<Int, Double>,
    val obdLive: Boolean,
    val snapshot: InsightSnapshot?,
    /** Active, not dismissed, most severe first. */
    val alerts: List<CarAlert>,
    val history: List<CarInsightsHost.MetricSample>,
    val thresholds: AlertThresholds,
    val gear: Int?,
    val guidance: StripGuidance?,
    val refuelPending: Boolean,
    val nowMillis: Long,
)

/** Pure arithmetic of the strip, unit-tested. */
object StripMath {
    /**
     * The autonomy's margin ("±15 km"): wider until refuels have calibrated the fuel model.
     * Rounded to 5 km, at least 5.
     */
    fun rangeMarginKm(rangeKm: Double, calibrationSamples: Int, tankKnown: Boolean): Int {
        val share = when {
            !tankKnown -> 0.25
            calibrationSamples <= 0 -> 0.20
            calibrationSamples == 1 -> 0.12
            calibrationSamples == 2 -> 0.09
            else -> 0.065
        }
        return maxOf(5, (rangeKm * share / 5.0).roundToInt() * 5)
    }

    /**
     * [samples] of one metric over [windowMillis] up to [nowMillis] as [buckets] averages, oldest
     * first; a bucket without readings is null (the chart breaks there).
     */
    fun buckets(samples: List<Pair<Long, Float>>, nowMillis: Long, windowMillis: Long = WINDOW_MILLIS, buckets: Int = BUCKETS): List<Float?> {
        val start = nowMillis - windowMillis
        val sums = DoubleArray(buckets)
        val counts = IntArray(buckets)
        for ((at, value) in samples) {
            if (at < start || at > nowMillis || !value.isFinite()) continue
            val index = (((at - start).toDouble() / windowMillis) * buckets).toInt().coerceIn(0, buckets - 1)
            sums[index] += value
            counts[index]++
        }
        return List(buckets) { if (counts[it] == 0) null else (sums[it] / counts[it]).toFloat() }
    }

    /** Which way a metric went lately, from the end of [values] (evenly spaced, [stepMillis] apart). */
    data class Trend(val direction: Int, val minutes: Int)

    /**
     * Rising: the series climbed from its lowest point without dipping more than [tolerance]
     * back, and the minutes count from when it last sat within 2 × [tolerance] of that floor
     * (so a slow creep before the climb does not count). Falling: the same from the highest
     * point. Steady (direction 0) when the change is under 2 × [tolerance].
     */
    fun trend(values: List<Float?>, stepMillis: Long, tolerance: Float): Trend {
        val points = values.withIndex().filter { it.value != null }.map { it.index to it.value!! }
        if (points.size < 2) return Trend(0, 0)
        val last = points.last().second
        var minAt = points.size - 1
        var maxAt = points.size - 1
        var rising = true
        var falling = true
        for (i in points.size - 2 downTo 0) {
            val value = points[i].second
            if (rising) {
                if (value > points[minAt].second + tolerance) rising = false else if (value < points[minAt].second) minAt = i
            }
            if (falling) {
                if (value < points[maxAt].second - tolerance) falling = false else if (value > points[maxAt].second) maxAt = i
            }
            if (!rising && !falling) break
        }
        val floor = points[minAt].second
        val ceiling = points[maxAt].second
        val rise = last - floor
        val fall = ceiling - last
        val band = 2 * tolerance
        return when {
            rise >= band && rise >= fall -> {
                val left = (minAt until points.size).last { points[it].second <= floor + band }
                Trend(1, minutesBetween(points[left].first, points.last().first, stepMillis))
            }
            fall >= band -> {
                val left = (maxAt until points.size).last { points[it].second >= ceiling - band }
                Trend(-1, minutesBetween(points[left].first, points.last().first, stepMillis))
            }
            else -> Trend(0, 0)
        }
    }

    private fun minutesBetween(from: Int, to: Int, stepMillis: Long): Int =
        ((to - from) * stepMillis / 60_000.0).roundToInt().coerceAtLeast(1)

    /**
     * "~38 cv em uso" (catalogue D19, Diagnóstico mode, for fun): calculated load as the share of
     * the C3 1.4 8V's peak torque (~12.5 kgf·m), times rpm. cv = kgf·m × rpm / 716.2.
     */
    fun horsepower(loadPercent: Double, rpm: Double): Int =
        (loadPercent.coerceIn(0.0, 100.0) / 100.0 * PEAK_TORQUE_KGFM * rpm / 716.2).roundToInt().coerceIn(0, MAX_CV)

    const val WINDOW_MILLIS = 10 * 60_000L
    const val BUCKETS = 60
    private const val PEAK_TORQUE_KGFM = 12.5
    private const val MAX_CV = 85
}

/** Builds the [StripView] for a mode from [StripInputs]. */
object StripModel {
    private const val COOLANT = 0x05
    private const val RPM = 0x0C
    private const val SPEED = 0x0D
    private const val LOAD = 0x04
    private const val SHORT_TRIM = 0x06
    private const val LONG_TRIM = 0x07
    private const val ADVANCE = 0x0E
    private const val INTAKE = 0x0F
    private const val BATTERY = ObdPids.BATTERY_VOLTAGE

    private val live = DashRoute.Diagnostics(DiagnosticsTab.LIVE)
    private val codes = DashRoute.Diagnostics(DiagnosticsTab.CODES)
    private val consumption = DashRoute.History(HistoryTab.CONSUMPTION)
    private val trips = DashRoute.History(HistoryTab.TRIPS)

    fun build(mode: StripMode, input: StripInputs): StripView = StripView(
        mode = mode,
        blocks = when (mode) {
            StripMode.ESSENTIAL -> listOfNotNull(engine(input), battery(input), range(input))
            StripMode.ECONOMY -> listOfNotNull(now(input), tripEconomy(input), gear(input))
            StripMode.TRIP -> trip(input)
            StripMode.DIAGNOSTIC -> listOfNotNull(effort(input), mixture(input), intake(input))
        },
        seal = seal(input),
        alert = alert(input),
        refuelChip = input.refuelPending,
        speedKmh = input.live[SPEED],
    )

    // --- Essencial -------------------------------------------------------------------------

    private fun engine(input: StripInputs): StripBlock? {
        val c = input.live[COOLANT] ?: return null
        val hot = c >= input.thresholds.coolantWarnC
        val word = when {
            c < 60 -> "cold"
            c < 80 -> "warming"
            hot -> "hot"
            else -> "normal"
        }
        return StripBlock(
            StripIcon.ENGINE, tr("dash.strip.engine"), tr("dash.strip.engine.$word"),
            caption = celsius(c), italic = true,
            valueColor = if (hot) DashColors.Warn else DashColors.Ink,
            // Catalogue F2: the thermometer stays blue until the engine is warm.
            iconColor = if (c < 80) DashColors.Accent else DashColors.Muted,
            target = live,
        )
    }

    private fun battery(input: StripInputs): StripBlock? {
        val volts = input.live[BATTERY] ?: return null
        val running = (input.live[RPM] ?: 0.0) > 400
        val low = running && volts < input.thresholds.chargingLowVolts
        val caption = when {
            !running -> "engine_off"
            low -> "not_charging"
            else -> "charging"
        }
        return StripBlock(
            StripIcon.BATTERY, tr("dash.strip.battery"), CarFormat.number(volts, 1), "V",
            tr("dash.strip.battery.$caption"),
            valueColor = if (low) DashColors.Warn else DashColors.Ink,
            target = live,
        )
    }

    private fun range(input: StripInputs): StripBlock? {
        val snapshot = input.snapshot ?: return null
        val tank = snapshot.tank ?: return null
        val km = tank.rangeKm?.takeIf { it >= 0 } ?: return null
        val margin = StripMath.rangeMarginKm(km, snapshot.calibrationSamples, tank.known)
        return StripBlock(
            StripIcon.FUEL, tr("dash.strip.range"), "~" + CarFormat.number(km, 0), "km",
            tr("dash.strip.range.estimated", "margin" to margin), target = consumption,
        )
    }

    // --- Economia --------------------------------------------------------------------------

    private fun now(input: StripInputs): StripBlock? {
        val economy = input.snapshot?.economy ?: return null
        val speed = economy.speedKmh ?: input.live[SPEED]
        val perHour = economy.litersPerHour
        val kicker = tr("dash.strip.now")
        return when {
            perHour != null && speed != null && speed < 3 ->
                StripBlock(StripIcon.LEAF, kicker, "~" + CarFormat.number(perHour, 1), "L/h", tr("dash.strip.now.idle"), target = consumption)
            perHour != null && perHour < 0.1 ->
                StripBlock(StripIcon.LEAF, kicker, "~0", "L/h", tr("dash.strip.now.engine_brake"), target = consumption)
            economy.kmPerLiter != null -> {
                val value = economy.kmPerLiter!!.coerceAtMost(99.0)
                val reference = averageKmPerLiter(input) ?: input.snapshot?.currentTrip?.kmPerLiter
                val caption = when {
                    reference == null -> "now"
                    value > reference * 1.05 -> "above"
                    value < reference * 0.95 -> "below"
                    else -> "average"
                }
                StripBlock(StripIcon.LEAF, kicker, "~" + CarFormat.number(value, 1), "km/l", tr("dash.strip.now.$caption"), target = consumption)
            }
            else -> null
        }
    }

    /** This car's measured km/L for the fuel in the tank; null before a tank was measured. */
    private fun averageKmPerLiter(input: StripInputs): Double? {
        val snapshot = input.snapshot ?: return null
        val efficiency = snapshot.efficiency
        if (efficiency.gasolinaTanks + efficiency.etanolTanks == 0) return null
        val fuel = if ((snapshot.tank?.ethanolFraction ?: 0.0) >= 0.5) FuelType.ETANOL else FuelType.GASOLINA
        return efficiency.kmPerLiter(fuel)
    }

    private fun tripEconomy(input: StripInputs): StripBlock? {
        val kmpl = input.snapshot?.currentTrip?.kmPerLiter ?: return null
        val tank = averageKmPerLiter(input)
        return StripBlock(
            StripIcon.ROUTE, tr("dash.strip.trip"), "~" + CarFormat.number(kmpl.coerceAtMost(99.0), 1), "km/l",
            if (tank != null) tr("dash.strip.trip.tank", "value" to CarFormat.number(tank, 1)) else tr("dash.strip.trip.this"),
            target = consumption,
        )
    }

    private fun gear(input: StripInputs): StripBlock? {
        val rpm = input.live[RPM]?.takeIf { it >= 100 } ?: return null
        val rounded = (rpm / 100).roundToInt() * 100
        return StripBlock(
            StripIcon.CAR, tr("dash.strip.gear"),
            input.gear?.let { tr("dash.strip.gear.value", "gear" to it) } ?: tr("dash.strip.gear.neutral"),
            caption = tr("dash.strip.gear.rpm", "rpm" to CarFormat.number(rounded.toDouble(), 0)),
            target = live,
        )
    }

    // --- Viagem ----------------------------------------------------------------------------

    private fun trip(input: StripInputs): List<StripBlock> {
        val guidance = input.guidance
        if (guidance != null) return listOfNotNull(maneuver(guidance), arrival(guidance), atArrival(input, guidance))
        val trip = input.snapshot?.currentTrip
        val distance = trip?.let {
            StripBlock(
                StripIcon.ROUTE, tr("dash.strip.trip"), CarFormat.number(it.distanceKm, 1), "km",
                tr("dash.strip.trip.duration", "duration" to CarFormat.duration(it.durationMillis)), target = trips,
            )
        }
        val consumption = trip?.kmPerLiter?.let {
            StripBlock(
                StripIcon.LEAF, tr("dash.strip.consumption"), "~" + CarFormat.number(it.coerceAtMost(99.0), 1), "km/l",
                tr("dash.strip.trip.this"), target = this.consumption,
            )
        }
        return listOfNotNull(distance, consumption, range(input))
    }

    private fun maneuver(guidance: StripGuidance): StripBlock = StripBlock(
        StripIcon.ROUTE, tr("dash.strip.trip.in", "distance" to meters(guidance.distanceMeters)), "",
        caption = guidance.street.orEmpty(), maneuver = guidance.maneuver,
    )

    private fun arrival(guidance: StripGuidance): StripBlock = StripBlock(
        StripIcon.CLOCK, tr("dash.strip.trip.arrival"), SimpleDateFormat("HH:mm", Locale.ROOT).format(Date(guidance.etaMillis)),
        caption = tr(
            "dash.strip.trip.arrival.detail",
            "km" to CarFormat.number(guidance.remainingKm, if (guidance.remainingKm < 10) 1 else 0),
            "minutes" to guidance.remainingMinutes,
        ),
    )

    /** Catalogue CP6: "chega com ~140 km de sobra" or "vai precisar abastecer". */
    private fun atArrival(input: StripInputs, guidance: StripGuidance): StripBlock? {
        val range = input.snapshot?.tank?.rangeKm ?: return null
        val left = range - guidance.remainingKm
        return if (left < 0) {
            StripBlock(
                StripIcon.FUEL, tr("dash.strip.trip.at_arrival"), tr("dash.strip.trip.refuel"),
                caption = tr("dash.strip.trip.refuel.detail"), italic = true, valueColor = DashColors.Warn, target = consumption,
            )
        } else {
            StripBlock(
                StripIcon.FUEL, tr("dash.strip.trip.at_arrival"), "~" + CarFormat.number(left, 0), "km",
                tr("dash.strip.trip.at_arrival.detail"),
                valueColor = if (left >= LOW_ARRIVAL_KM) DashColors.Ok else DashColors.Warn, target = consumption,
            )
        }
    }

    private const val LOW_ARRIVAL_KM = 50.0

    private fun meters(value: Int): String =
        if (value < 1000) "${(value / 50.0).roundToInt() * 50} m" else CarFormat.number(value / 1000.0, 1) + " km"

    // --- Diagnóstico -----------------------------------------------------------------------

    private fun effort(input: StripInputs): StripBlock? {
        val load = input.live[LOAD] ?: return null
        val rpm = input.live[RPM]
        return StripBlock(
            StripIcon.GAUGE, tr("dash.strip.effort"), CarFormat.number(load, 0), "%",
            if (rpm != null) tr("dash.strip.effort.power", "cv" to StripMath.horsepower(load, rpm)) else tr("dash.strip.effort.load"),
            valueColor = if (load >= 80) DashColors.Warn else DashColors.Ink,
            target = live,
        )
    }

    private fun mixture(input: StripInputs): StripBlock? {
        val short = input.live[SHORT_TRIM]
        val long = input.live[LONG_TRIM]
        val value = when {
            short != null && long != null -> "${signed(short)} / ${signed(long)}"
            short != null -> signed(short)
            long != null -> signed(long)
            else -> return null
        }
        val caption = when {
            short != null && long != null -> "both"
            short != null -> "short"
            else -> "long"
        }
        return StripBlock(StripIcon.DROPLET, tr("dash.strip.mixture"), value, "%", tr("dash.strip.mixture.$caption"), target = live)
    }

    private fun intake(input: StripInputs): StripBlock? {
        val air = input.live[INTAKE] ?: return null
        val advance = input.live[ADVANCE]
        return StripBlock(
            StripIcon.WIND, tr("dash.strip.intake"), CarFormat.number(air, 0), "°C",
            if (advance != null) tr("dash.strip.intake.advance", "degrees" to CarFormat.number(advance, 0)) else tr("dash.strip.intake.air"),
            target = live,
        )
    }

    private fun signed(value: Double): String {
        val rounded = value.roundToInt()
        return when {
            rounded > 0 -> "+$rounded"
            rounded < 0 -> "−${abs(rounded)}"
            else -> "0"
        }
    }

    // --- Selo ------------------------------------------------------------------------------

    /**
     * One seal (catalogue L12): all clear, one notice, the check-engine lamp, or no car data.
     * Nothing definitive before the first code read.
     */
    private fun seal(input: StripInputs): StripSeal? {
        if (!input.obdLive) return StripSeal(null, tr("dash.strip.seal.nodata"), tr("dash.strip.seal.nodata.detail"))
        val report = input.snapshot?.diagnostics
        if (report?.milOn == true) {
            return StripSeal(DashLevel.WARNING, tr("dash.strip.seal.mil"), report.confirmedCodes.firstOrNull() ?: tr("dash.strip.seal.mil.detail"))
        }
        input.alerts.firstOrNull { it.level == AlertLevel.INFO }?.let { alert ->
            val (title, detail) = when (alert.kind) {
                AlertKind.MAINTENANCE_DUE -> tr("dash.strip.seal.maintenance") to tr("dash.strip.seal.maintenance.detail")
                AlertKind.DRIVING_BREAK -> tr("dash.strip.seal.break") to tr("dash.strip.seal.break.detail")
                else -> alert.title to tr("dash.strip.seal.when_parked")
            }
            return StripSeal(DashLevel.INFO, title, detail)
        }
        report ?: return null
        val confirmed = report.confirmedCodes.size
        val pending = report.pendingCodes.size
        return when {
            confirmed > 0 -> StripSeal(
                DashLevel.INFO,
                tr(if (confirmed == 1) "dash.strip.seal.code" else "dash.strip.seal.codes", "count" to confirmed),
                tr("dash.strip.seal.when_parked"),
            )
            pending > 0 -> StripSeal(
                DashLevel.INFO,
                tr(if (pending == 1) "dash.strip.seal.notice" else "dash.strip.seal.notices", "count" to pending),
                tr("dash.strip.seal.when_parked"),
            )
            else -> StripSeal(DashLevel.OK, tr("dash.strip.seal.ok"), tr("dash.strip.seal.ok.detail"))
        }
    }

    // --- Faixa 4 ---------------------------------------------------------------------------

    private fun alert(input: StripInputs): StripAlertView? {
        val alert = input.alerts.firstOrNull { it.level == AlertLevel.WARNING || it.level == AlertLevel.CRITICAL } ?: return null
        val level = if (alert.level == AlertLevel.CRITICAL) DashLevel.CRITICAL else DashLevel.WARNING
        val t = input.thresholds
        val coolant = input.live[COOLANT]
        val volts = input.live[BATTERY]
        val rangeKm = input.snapshot?.tank?.rangeKm?.takeIf { it >= 0 }
        val rowBattery = volts?.let { tr("dash.strip.battery.row") to CarFormat.number(it, 1) + " V" }
        val rowRange = rangeKm?.let { tr("dash.strip.range.row") to "~" + CarFormat.number(it, 0) + " km" }
        val rowEngine = coolant?.let { tr("dash.strip.engine.row") to celsius(it) }
        val kicker = tr(if (level == DashLevel.CRITICAL) "dash.strip.alert.critical" else "dash.strip.alert.warning")

        fun view(
            icon: StripIcon, title: String, value: String, unit: String?, line: String, note: String?,
            pid: Int?, reference: Double?, tolerance: Float, rows: List<Pair<String, String>?>, target: DashRoute?,
        ): StripAlertView {
            val series = pid?.let { metric(input, it) }.orEmpty()
            val trend = if (series.isEmpty()) null else StripMath.trend(series, StripMath.WINDOW_MILLIS / StripMath.BUCKETS, tolerance)
            val trendText = when (trend?.direction) {
                1 -> tr("dash.strip.alert.rising", "minutes" to trend.minutes)
                -1 -> tr("dash.strip.alert.falling", "minutes" to trend.minutes)
                0 -> tr("dash.strip.alert.steady")
                else -> null
            }
            val spoken = listOf(title, listOf(value, unit).filterNotNull().joinToString(" ").trim()).filter { it.isNotEmpty() }
            return StripAlertView(
                key = alert.key, level = level, icon = icon, title = title, value = value, unit = unit,
                line = line, note = note ?: trendText,
                chart = if (series.count { it != null } >= 2) series else emptyList(),
                reference = reference?.toFloat(), rows = rows.filterNotNull().take(2), target = target,
                description = "$kicker: " + spoken.joinToString(", "),
            )
        }

        return when (alert.kind) {
            AlertKind.COOLANT_HIGH, AlertKind.COOLANT_CRITICAL, AlertKind.FAN_SUSPECT -> {
                // "Normal até": the range this car learned, else the warning threshold.
                val normal = input.snapshot?.coolantLearned?.highC ?: t.coolantWarnC
                val title = when (alert.kind) {
                    AlertKind.COOLANT_CRITICAL -> tr("dash.strip.alert.coolant_critical")
                    AlertKind.FAN_SUSPECT -> tr("dash.strip.alert.fan")
                    else -> tr("dash.strip.alert.coolant")
                }
                view(
                    StripIcon.ENGINE, title, coolant?.let { CarFormat.number(it, 0) } ?: "", if (coolant != null) "°C" else null,
                    tr("dash.strip.alert.normal_until", "value" to CarFormat.number(normal, 0)),
                    if (alert.kind == AlertKind.FAN_SUSPECT) tr("dash.strip.alert.fan.note") else null,
                    COOLANT, normal, 0.5f, listOf(rowBattery, rowRange), live,
                )
            }
            AlertKind.CHARGING_LOW, AlertKind.CHARGING_HIGH -> {
                val high = alert.kind == AlertKind.CHARGING_HIGH
                val limit = if (high) t.chargingHighVolts else t.chargingLowVolts
                view(
                    StripIcon.BATTERY, tr(if (high) "dash.strip.alert.volts_high" else "dash.strip.alert.charging"),
                    volts?.let { CarFormat.number(it, 1) } ?: "", if (volts != null) "V" else null,
                    tr(if (high) "dash.strip.alert.volts_high.line" else "dash.strip.alert.charging.line", "value" to CarFormat.number(limit, 1)),
                    null, BATTERY, limit, 0.08f, listOf(rowEngine, rowRange), live,
                )
            }
            AlertKind.CRANK_WEAK -> {
                val min = input.snapshot?.lastCrank?.minVolts
                view(
                    StripIcon.BATTERY, tr("dash.strip.alert.crank"), min?.let { CarFormat.number(it, 1) } ?: "", if (min != null) "V" else null,
                    tr("dash.strip.alert.crank.line"), tr("dash.strip.alert.crank.note"),
                    null, null, 0f, listOf(rowBattery, rowRange), live,
                )
            }
            AlertKind.LOW_FUEL -> {
                val liters = input.snapshot?.tank?.liters
                view(
                    StripIcon.FUEL, tr("dash.strip.alert.fuel"), rangeKm?.let { "~" + CarFormat.number(it, 0) } ?: "", if (rangeKm != null) "km" else null,
                    liters?.let { tr("dash.strip.alert.fuel.line", "liters" to CarFormat.number(it, 0)) } ?: alert.message,
                    tr("dash.strip.alert.fuel.note"), null, null, 0f, listOf(rowEngine, rowBattery), consumption,
                )
            }
            AlertKind.CHECK_ENGINE -> {
                val report = input.snapshot?.diagnostics
                val code = report?.confirmedCodes?.firstOrNull() ?: report?.pendingCodes?.firstOrNull()
                view(
                    StripIcon.ENGINE, tr(if (report?.milOn != false) "dash.strip.alert.mil" else "dash.strip.alert.code"),
                    code.orEmpty(), null,
                    code?.let { DtcCatalog.describe(it).title } ?: tr("dash.strip.alert.mil.line"),
                    tr("dash.strip.alert.mil.note"), null, null, 0f, listOf(rowEngine, rowBattery), codes,
                )
            }
            else -> view(StripIcon.ENGINE, alert.title, "", null, alert.message, null, null, null, 0f, listOf(rowEngine, rowBattery), codes)
        }
    }

    /** Ten minutes of [pid] from the chart history, in [StripMath.BUCKETS] points. */
    private fun metric(input: StripInputs, pid: Int): List<Float?> {
        val samples = input.history.mapNotNull { s -> s.values[pid]?.let { s.atMillis to it } }
        if (samples.isEmpty()) return emptyList()
        return StripMath.buckets(samples, input.history.lastOrNull()?.atMillis ?: input.nowMillis)
    }

    private fun celsius(value: Double) = CarFormat.number(value, 0) + " °C"
}
