package com.shilapi.xcertplay.obd.insight

import com.shilapi.xcertplay.obd.ObdPids

/** Drives a [CarInsights] with readings on a clock the test moves; collects the events. */
internal class Feed(val insights: CarInsights = CarInsights(), var now: Long = T0) {
    val events = ArrayList<InsightEvent>()

    init {
        insights.listener = { events.add(it) }
    }

    fun read(pid: Int, value: Double) = insights.onReading(pid, value, now)

    fun volts(value: Double) = read(ObdPids.BATTERY_VOLTAGE, value)

    fun advance(millis: Long) = apply { now += millis }

    fun snapshot(): InsightSnapshot = insights.snapshot(now)

    /**
     * Once per [stepMillis] for [seconds]: rpm, speed, then [extra] readings. A MAF reading
     * (default 10 g/s) gives the fuel model something to integrate.
     */
    fun drive(seconds: Int, kmh: Double, rpm: Double = 2_000.0, stepMillis: Long = 1_000, maf: Double? = 10.0, extra: Map<Int, Double> = emptyMap()) {
        val steps = seconds * 1_000L / stepMillis
        for (step in 0 until steps) {
            read(RPM, rpm)
            read(SPEED, kmh)
            maf?.let { read(MAF, it) }
            extra.forEach { (pid, value) -> read(pid, value) }
            advance(stepMillis)
        }
    }

    /** Engine stopped, ignition on, for [seconds]: rpm 0 and speed 0 every second, and the trip ends after 60 s. */
    fun park(seconds: Int) {
        repeat(seconds) {
            read(RPM, 0.0)
            read(SPEED, 0.0)
            advance(1_000)
        }
    }

    fun alerts(): List<CarAlert> = snapshot().alerts

    fun alertKeys(): List<String> = alerts().map { it.key }

    fun raised(): List<CarAlert> = events.filterIsInstance<InsightEvent.AlertRaised>().map { it.alert }

    fun tripsEnded(): List<TripSummary> = events.filterIsInstance<InsightEvent.TripEnded>().map { it.trip }

    companion object {
        /** 2026-12-08 12:00 UTC. */
        const val T0 = 1_796_731_200_000L
        const val MONITOR_STATUS = 0x01
        const val FUEL_SYSTEM = 0x03
        const val LOAD = 0x04
        const val COOLANT = 0x05
        const val SHORT_TRIM = 0x06
        const val LONG_TRIM = 0x07
        const val MAP = 0x0B
        const val RPM = 0x0C
        const val SPEED = 0x0D
        const val INTAKE = 0x0F
        const val MAF = 0x10
        const val FUEL_LEVEL = 0x2F
        const val HOUR = 3_600_000L
        const val MINUTE = 60_000L
        const val DAY = 86_400_000L
    }
}
