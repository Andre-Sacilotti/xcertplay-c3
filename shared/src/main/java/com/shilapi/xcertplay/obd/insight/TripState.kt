package com.shilapi.xcertplay.obd.insight

import kotlin.math.max
import kotlin.math.min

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

    /** Adds the stretch since the previous speed reading; returns the km added. */
    fun addSpeed(kmh: Double, atMillis: Long, engineRunning: Boolean): Double {
        val previousAt = speedAtMillis
        var added = 0.0
        if (previousAt != null && atMillis > previousAt) {
            val elapsed = atMillis - previousAt
            added = Integrator.area(speedKmh, kmh, elapsed)
            val counted = min(elapsed, Integrator.MAX_GAP_MILLIS)
            val moving = if (elapsed <= Integrator.MAX_GAP_MILLIS) speedKmh > 0 || kmh > 0 else speedKmh > 0
            if (moving) movingMillis += counted else if (engineRunning) idleMillis += counted
            distanceKm += added
        }
        if (previousAt == null || atMillis >= previousAt) {
            speedAtMillis = atMillis
            speedKmh = kmh
        }
        maxSpeedKmh = max(maxSpeedKmh, kmh)
        return added
    }

    /** Adds the fuel since the previous evaluation of the model; [litersPerHour] null when it had no inputs. Returns litres added. */
    fun addFuel(litersPerHour: Double?, atMillis: Long): Double {
        val previousAt = fuelAtMillis
        if (previousAt != null && atMillis < previousAt) return 0.0
        val previous = fuelLitersPerHour
        val added = if (previousAt != null && previous != null) Integrator.area(previous, litersPerHour, atMillis - previousAt) else 0.0
        rawFuelLiters += added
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
        )
    }
}
