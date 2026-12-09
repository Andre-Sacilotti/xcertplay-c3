package com.shilapi.xcertplay.obd.insight

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Integrates a value sampled at irregular times. K-line reads arrive ~1 s apart, so the
 * trapezoid rule is accurate; a longer gap (a stalled link, a busy ECU) holds the earlier value
 * for at most [MAX_GAP_MILLIS] rather than guessing what happened during it.
 */
internal object Integrator {
    const val MAX_GAP_MILLIS = 5_000L
    private const val MILLIS_PER_HOUR = 3_600_000.0

    /** Value × hours between a sample [previous] and the next one, [next] (null: unknown) after [elapsedMillis]. */
    fun area(previous: Double, next: Double?, elapsedMillis: Long): Double = when {
        elapsedMillis <= 0 -> 0.0
        next != null && elapsedMillis <= MAX_GAP_MILLIS -> (previous + next) / 2 * elapsedMillis / MILLIS_PER_HOUR
        else -> previous * min(elapsedMillis, MAX_GAP_MILLIS) / MILLIS_PER_HOUR
    }
}

/** Distance and fuel at one moment, so a refuel registered later can be placed on the drive history. */
internal class Checkpoint(val atMillis: Long, val rawLiters: Double, val km: Double)

/** The trip in progress. Speeds are already corrected; fuel is uncalibrated so a later calibration applies to it. */
internal class TripState(val startMillis: Long) {
    /** Last engine-computer reading (battery readings come from the adapter and say nothing about the engine). */
    var lastReadingMillis = startMillis
    var distanceKm = 0.0
    var movingMillis = 0L
    var idleMillis = 0L
    var maxSpeedKmh = 0.0
    var rawFuelLiters = 0.0
    var fuelSeen = false
    var maxCoolantC: Double? = null
    var minVolts: Double? = null
    var maxVolts: Double? = null
    var rpmZeroSinceMillis: Long? = null
    var lastFuelLevel: Double? = null
    var speedAtMillis: Long? = null
    var speedKmh = 0.0
    var fuelAtMillis: Long? = null
    var fuelLitersPerHour: Double? = null

    // Driving style; saved with the trip in progress.
    var engineBrakeKm = 0.0
    /** Uncalibrated litres burnt standing still. */
    var rawIdleFuelLiters = 0.0
    var hardBrakes = 0
    var hardAccels = 0
    var coldEngineRevs = 0
    var firstColdRevMillis: Long? = null
    var maxRpm: Double? = null
    /** Moving time above [FAST_KMH]. */
    var fastMillis = 0L

    // Episode state; rebuilt from the next readings after a restore.
    private var cutAtLastSpeed = false
    private var rateFromMillis: Long? = null
    private var rateFromKmh = 0.0
    private var braking = false
    private var accelerating = false
    private var coldRevving = false

    /**
     * Adds the stretch since the previous speed reading; returns the km added. [fuelCut]: the
     * injectors are cut right now (engine braking), so the stretch counts towards [engineBrakeKm]
     * in proportion to the cut at its two ends.
     */
    fun addSpeed(kmh: Double, atMillis: Long, engineRunning: Boolean, fuelCut: Boolean = false): Double {
        val previousAt = speedAtMillis
        var added = 0.0
        if (previousAt != null && atMillis > previousAt) {
            val elapsed = atMillis - previousAt
            added = Integrator.area(speedKmh, kmh, elapsed)
            val counted = min(elapsed, Integrator.MAX_GAP_MILLIS)
            val withinGap = elapsed <= Integrator.MAX_GAP_MILLIS
            val moving = if (withinGap) speedKmh > 0 || kmh > 0 else speedKmh > 0
            if (moving) movingMillis += counted else if (engineRunning) idleMillis += counted
            if (moving && speedKmh > FAST_KMH) fastMillis += counted
            distanceKm += added
            val cutShare = if (withinGap) ((if (cutAtLastSpeed) 1 else 0) + (if (fuelCut) 1 else 0)) / 2.0 else if (cutAtLastSpeed) 1.0 else 0.0
            engineBrakeKm += added * cutShare
        }
        if (previousAt == null || atMillis >= previousAt) {
            speedAtMillis = atMillis
            speedKmh = kmh
            cutAtLastSpeed = fuelCut
            trackRate(kmh, atMillis)
        }
        maxSpeedKmh = max(maxSpeedKmh, kmh)
        return added
    }

    /**
     * Hard braking and acceleration: the speed change over about a second, from the previous
     * reading at least [RATE_MIN_SPAN_MILLIS] back. One episode counts once and ends when the
     * rate falls under half the threshold; a gap longer than [RATE_MAX_SPAN_MILLIS] starts over.
     */
    private fun trackRate(kmh: Double, atMillis: Long) {
        val from = rateFromMillis
        if (from == null || atMillis - from > RATE_MAX_SPAN_MILLIS) {
            rateFromMillis = atMillis
            rateFromKmh = kmh
            braking = false
            accelerating = false
            return
        }
        val span = atMillis - from
        if (span < RATE_MIN_SPAN_MILLIS) return
        val rate = (kmh - rateFromKmh) * 1000.0 / span
        if (rate <= -HARD_KMH_PER_SECOND) {
            if (!braking) hardBrakes++
            braking = true
        } else if (rate > -HARD_KMH_PER_SECOND / 2) {
            braking = false
        }
        if (rate >= HARD_KMH_PER_SECOND) {
            if (!accelerating) hardAccels++
            accelerating = true
        } else if (rate < HARD_KMH_PER_SECOND / 2) {
            accelerating = false
        }
        rateFromMillis = atMillis
        rateFromKmh = kmh
    }

    /**
     * Revving a cold engine: rpm above [COLD_REV_RPM] or load above [COLD_REV_LOAD] with the
     * coolant under [COLD_COOLANT_C]. Null inputs are unknown; without a coolant reading nothing counts.
     */
    fun checkColdRev(rpm: Double?, load: Double?, coolantC: Double?, atMillis: Long) {
        val cold = coolantC != null && coolantC < COLD_COOLANT_C
        val hard = (rpm != null && rpm > COLD_REV_RPM) || (load != null && load > COLD_REV_LOAD)
        val calm = (rpm == null || rpm < COLD_REV_RPM - 300) && (load == null || load < COLD_REV_LOAD - 10)
        if (cold && hard) {
            if (!coldRevving) {
                coldEngineRevs++
                if (firstColdRevMillis == null) firstColdRevMillis = atMillis
            }
            coldRevving = true
        } else if (calm || !cold) {
            coldRevving = false
        }
    }

    fun addRpm(rpm: Double) {
        maxRpm = maxRpm?.let { max(it, rpm) } ?: rpm
    }

    /** Adds the fuel since the previous evaluation of the model; [litersPerHour] null when it had no inputs. Returns litres added. */
    fun addFuel(litersPerHour: Double?, atMillis: Long): Double {
        val previousAt = fuelAtMillis
        if (previousAt != null && atMillis < previousAt) return 0.0
        val previous = fuelLitersPerHour
        val added = if (previousAt != null && previous != null) Integrator.area(previous, litersPerHour, atMillis - previousAt) else 0.0
        rawFuelLiters += added
        // Standing still since the last speed reading: idle fuel.
        if (speedAtMillis != null && speedKmh == 0.0) rawIdleFuelLiters += added
        if (litersPerHour != null) fuelSeen = true
        fuelAtMillis = atMillis
        fuelLitersPerHour = litersPerHour
        return added
    }

    fun addVolts(volts: Double) {
        minVolts = minVolts?.let { min(it, volts) } ?: volts
        maxVolts = maxVolts?.let { max(it, volts) } ?: volts
    }

    fun addCoolant(celsius: Double) {
        maxCoolantC = maxCoolantC?.let { max(it, celsius) } ?: celsius
    }

    fun summary(endMillis: Long, calibration: Double, fuel: FuelType?, pricePerLiter: Double?): TripSummary {
        val liters = if (fuelSeen) rawFuelLiters * calibration else null
        val score = EcoScore.score(movingMillis, idleMillis, distanceKm, hardBrakes + hardAccels, coldEngineRevs, fastMillis)
        return TripSummary(
            startMillis = startMillis,
            endMillis = max(endMillis, startMillis),
            distanceKm = distanceKm,
            movingMillis = movingMillis,
            idleMillis = idleMillis,
            maxSpeedKmh = maxSpeedKmh,
            fuelLiters = liters,
            maxCoolantC = maxCoolantC,
            minVolts = minVolts,
            maxVolts = maxVolts,
            fuel = fuel,
            costReais = if (liters != null && pricePerLiter != null) liters * pricePerLiter else null,
            engineBrakeKm = engineBrakeKm,
            idleFuelLiters = if (fuelSeen) rawIdleFuelLiters * calibration else null,
            hardBrakes = hardBrakes,
            hardAccels = hardAccels,
            coldEngineRevs = coldEngineRevs,
            firstColdRevMinute = firstColdRevMillis?.let { ((it - startMillis).coerceAtLeast(0) / 60_000).toInt() },
            maxRpm = maxRpm,
            ecoScore = score,
        )
    }

    companion object {
        /** About 0.34 g: a firm stop or a full-throttle first gear on the C3. */
        const val HARD_KMH_PER_SECOND = 12.0
        const val RATE_MIN_SPAN_MILLIS = 800L
        const val RATE_MAX_SPAN_MILLIS = 3_000L
        const val COLD_COOLANT_C = 60.0
        const val COLD_REV_RPM = 3_000.0
        const val COLD_REV_LOAD = 80.0
        const val FAST_KMH = 110.0
    }
}

/** The driving-style score of [TripSummary.ecoScore]; the formula is documented there. */
internal object EcoScore {
    fun score(movingMillis: Long, idleMillis: Long, distanceKm: Double, hardEvents: Int, coldRevs: Int, fastMillis: Long): Int {
        val engineOn = movingMillis + idleMillis
        val idleShare = if (engineOn > 0) idleMillis.toDouble() / engineOn else 0.0
        val idle = (50 * (idleShare - 0.15)).coerceIn(0.0, 25.0)
        val hard = (4.0 * hardEvents * 10 / max(distanceKm, 10.0)).coerceAtMost(30.0)
        val cold = (7.0 * coldRevs).coerceAtMost(20.0)
        val fastShare = if (movingMillis > 0) fastMillis.toDouble() / movingMillis else 0.0
        val speed = (40 * fastShare).coerceAtMost(20.0)
        return (100 - idle - hard - cold - speed).coerceIn(0.0, 100.0).roundToInt()
    }
}
