package com.shilapi.xcertplay.ui.dash.strip

import kotlin.math.abs
import kotlin.math.ln

/**
 * The gear engaged, guessed from the speed over the engine speed (catalogue D7: "dígito de 1 a 5
 * pela relação km/h por 1000 rpm, estável por 1,5 s"). The C3 1.4 8V has a manual 5-speed, so
 * the only inputs are the ECU's speed (PID 0D) and rpm (PID 0C).
 *
 * Ratios used (PSA MA5 gearbox behind the TU3 1.4 8V, as in the C3 and 206 1.4):
 * 1st 3.417, 2nd 1.810, 3rd 1.276, 4th 0.975, 5th 0.767; final drive 4.29; tyre 175/65 R14
 * (rolling circumference about 1.832 m). km/h per 1000 rpm = 1000 / (gear × final) × 1.832 × 0.06:
 * 7.5 · 14.2 · 20.1 · 26.3 · 33.4. These are the catalogue figures, not measured on this car;
 * the nearest gear in log space is taken within [TOLERANCE] (9 %): a final drive or tyre off by
 * a few percent still reads right, and ratios between two gears (clutch pressed or slipping,
 * coasting in neutral) read as no gear, since 3rd/4th and 4th/5th are only 27 % and 24 % apart.
 * Refine [KMH_PER_1000_RPM] from a recording if a gear reads wrong or shows N in gear.
 */
object GearEstimator {
    /** km/h per 1000 rpm in 1st to 5th. */
    val KMH_PER_1000_RPM = doubleArrayOf(7.5, 14.2, 20.1, 26.3, 33.4)

    /** Largest relative distance (in log space) from a gear's ratio still read as that gear. */
    const val TOLERANCE = 0.09

    /** Below these the clutch is likely slipping or the car is rolling to a stop. */
    const val MIN_SPEED_KMH = 6.0
    const val MIN_RPM = 900.0

    /** 1–5, or null when no gear explains the ratio (stopped, clutch pressed, neutral). */
    fun gear(speedKmh: Double, rpm: Double): Int? {
        if (!speedKmh.isFinite() || !rpm.isFinite() || speedKmh < MIN_SPEED_KMH || rpm < MIN_RPM) return null
        val ratio = speedKmh / (rpm / 1000.0)
        var best = -1
        var bestDistance = Double.MAX_VALUE
        KMH_PER_1000_RPM.forEachIndexed { index, nominal ->
            val distance = abs(ln(ratio / nominal))
            if (distance < bestDistance) {
                bestDistance = distance
                best = index
            }
        }
        return if (bestDistance <= ln(1 + TOLERANCE)) best + 1 else null
    }
}

/**
 * Holds the shown gear steady: a new reading replaces it only after it stayed the same for
 * [STABLE_MILLIS], so a gear change or a blip of the clutch doesn't make the digit flicker.
 */
class GearTracker {
    private var shown: Int? = null
    private var candidate: Int? = null
    private var candidateSince = 0L
    private var started = false

    /** Feeds one speed and rpm pair read at [atMillis]; returns the gear to show (null: neutral). */
    fun update(speedKmh: Double?, rpm: Double?, atMillis: Long): Int? {
        val now = if (speedKmh == null || rpm == null) null else GearEstimator.gear(speedKmh, rpm)
        if (!started) {
            started = true
            shown = now
            candidate = now
            candidateSince = atMillis
            return shown
        }
        if (now != candidate) {
            candidate = now
            candidateSince = atMillis
        }
        if (candidate != shown && atMillis - candidateSince >= STABLE_MILLIS) shown = candidate
        return shown
    }

    companion object {
        const val STABLE_MILLIS = 1_500L
    }
}
