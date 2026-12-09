package com.shilapi.xcertplay.obd.insight

import java.util.TreeMap
import kotlin.math.floor

/**
 * Time spent at each whole degree of coolant with the engine warm, to learn this car's normal
 * range: the thermostat and the fan keep it in a band a few degrees wide that differs from car to
 * car. Kept in milliseconds per degree, so it is small and saved as is.
 */
internal class CoolantHistogram {
    val millisByDegree = TreeMap<Int, Long>()

    val totalMillis: Long get() = millisByDegree.values.sum()

    fun add(celsius: Double, millis: Long) {
        if (millis <= 0 || !celsius.isFinite() || celsius <= WARM_C) return
        val degree = floor(celsius).toInt().coerceAtMost(MAX_C)
        millisByDegree[degree] = (millisByDegree[degree] ?: 0L) + millis
    }

    /** About the 5th and 95th percentile; null before [MIN_MILLIS] of data. */
    fun learned(): LearnedRange? {
        val total = totalMillis
        if (total < MIN_MILLIS) return null
        return LearnedRange(total / 3_600_000.0, percentile(total, LOW_SHARE), percentile(total, HIGH_SHARE))
    }

    private fun percentile(total: Long, share: Double): Double {
        val target = total * share
        var sum = 0L
        for ((degree, millis) in millisByDegree) {
            sum += millis
            if (sum >= target) return degree.toDouble()
        }
        return millisByDegree.lastKey().toDouble()
    }

    companion object {
        /** Only a warm engine says anything about the cooling system. */
        const val WARM_C = 70.0
        const val MAX_C = 150
        const val MIN_MILLIS = 2 * 3_600_000L

        /** A reading stands for the time until the next, but never for more than this (a gap in the link). */
        const val MAX_STEP_MILLIS = 15_000L
        const val LOW_SHARE = 0.05
        const val HIGH_SHARE = 0.95
    }
}
