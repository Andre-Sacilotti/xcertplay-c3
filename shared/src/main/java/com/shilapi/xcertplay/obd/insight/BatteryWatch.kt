package com.shilapi.xcertplay.obd.insight

import kotlin.math.min

/**
 * Battery at rest and during the start. With the ignition on and the engine off the voltage is
 * the battery's own; the starter then pulls it down for about a second, and how far it falls is
 * the best early sign of a battery near the end. ObdMonitor samples ATRV every ~100 ms in that
 * state so the dip is caught.
 */
internal class BatteryWatch {
    private class Pending(val startMillis: Long, val restingVolts: Double?, var minVolts: Double)

    /** Engine-off voltages of the last [REST_WINDOW_MILLIS]. */
    private val samples = ArrayDeque<Sample>()
    private var pending: Pending? = null

    var lastCrank: CrankEvent? = null
    var restingVolts: Double? = null

    /** One battery reading; returns the start it completes, if any. */
    fun onVoltage(volts: Double, atMillis: Long, engineRunning: Boolean): CrankEvent? {
        val crank = pending
        if (crank != null) {
            if (atMillis - crank.startMillis <= CRANK_WINDOW_MILLIS) {
                crank.minVolts = min(crank.minVolts, volts)
                // The alternator took over: the engine is running.
                return if (volts > CHARGING_VOLTS) finish(crank) else null
            }
            // A dip that never became a start (a heavy load, a failed attempt): not a crank.
            pending = null
        }
        if (engineRunning) {
            samples.clear()
            return null
        }
        while (samples.isNotEmpty() && atMillis - samples.first().atMillis > REST_WINDOW_MILLIS) samples.removeFirst()
        val reference = FuelBook.median(samples.map { it.value })
        val dropped = if (reference != null) volts <= reference - CRANK_DROP_VOLTS else volts < NO_REFERENCE_CRANK_VOLTS
        if (dropped) {
            pending = Pending(atMillis, reference, volts)
            return null
        }
        samples.addLast(Sample(volts, atMillis))
        if (atMillis - samples.first().atMillis >= SETTLED_MILLIS) restingVolts = FuelBook.median(samples.map { it.value })
        return null
    }

    /** An rpm reading: a running engine right after a dip completes the start. */
    fun onRpm(rpm: Double, atMillis: Long): CrankEvent? {
        if (rpm <= RUNNING_RPM) return null
        samples.clear()
        val crank = pending ?: return null
        if (atMillis - crank.startMillis <= CRANK_WINDOW_MILLIS) return finish(crank)
        pending = null
        return null
    }

    private fun finish(crank: Pending): CrankEvent {
        pending = null
        samples.clear()
        crank.restingVolts?.let { restingVolts = it }
        return CrankEvent(crank.startMillis, crank.restingVolts, crank.minVolts).also { lastCrank = it }
    }

    companion object {
        const val RUNNING_RPM = 400.0
        const val CHARGING_VOLTS = 13.2
        const val REST_WINDOW_MILLIS = 30_000L
        const val CRANK_WINDOW_MILLIS = 8_000L
        const val CRANK_DROP_VOLTS = 0.8
        const val NO_REFERENCE_CRANK_VOLTS = 11.0

        /** A live resting figure needs this much engine-off history; a start uses whatever it has. */
        const val SETTLED_MILLIS = 10_000L
    }
}
