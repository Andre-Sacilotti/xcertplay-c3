package com.shilapi.xcertplay.obd

import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Live polling with priorities. The slow K-line link must favour what the driver sees. Runs on
 * its own thread; [listener] and [onError] are called on that thread.
 *
 * Every cycle reads the fast tier (rpm, speed, load, MAP, throttle), then at most one due item
 * from the medium (~2 s) or slow (~15 s) tiers, the most overdue first. On K-line (~7 reads/s)
 * that keeps the fast tier near 1 Hz and lets the slower tiers stretch instead; on CAN the cycle
 * is short enough for every tier to meet its period. Battery voltage (ATRV) is reported as
 * [ObdPids.BATTERY_VOLTAGE]. [onError] means the link broke; the thread has ended by then.
 */
class ObdMonitor(
    private val client: ObdClient,
    supported: Set<Int>,
    private val listener: (ObdReading) -> Unit,
    private val onError: (String) -> Unit = {},
) {
    private class Slot(val pid: Int, val periodMillis: Long) {
        var lastPolled: Long? = null
        var noDataStreak = 0
        var dropped = false
    }

    private val fast = FAST.filter { it in supported }.map { Slot(it, 0) }
    private val others = MEDIUM.filter { it in supported }.map { Slot(it, MEDIUM_PERIOD_MILLIS) } +
        SLOW.filter { it == ObdPids.BATTERY_VOLTAGE || it in supported }.map { Slot(it, SLOW_PERIOD_MILLIS) }
    private val latest = ConcurrentHashMap<Int, ObdReading>()
    private val lifecycle = Any()
    @Volatile private var running = false
    private var thread: Thread? = null
    private var wake = CountDownLatch(1)

    /** Shortest cycle; keeps a fast CAN link from being hammered for nothing. */
    internal var minCycleMillis = 250L

    /** Pause after a cycle in which the ECU answered nothing (ignition off, engine stalled). */
    internal var silentBackoffMillis = 1_000L

    fun start() {
        synchronized(lifecycle) {
            if (running) return
            running = true
            val latch = CountDownLatch(1)
            wake = latch
            thread = Thread({ loop(latch) }, "obd-monitor").apply {
                isDaemon = true
                start()
            }
        }
    }

    /** Joins the thread, safe to call twice, and from [listener] (then it only asks it to end). */
    fun stop() {
        val current = synchronized(lifecycle) {
            running = false
            wake.countDown()
            thread.also { thread = null }
        } ?: return
        if (current === Thread.currentThread()) return
        try {
            // A command in flight ends within its own timeout; ATZ-length waits are not used here.
            current.join(JOIN_MILLIS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    /** Latest reading per PID. */
    fun snapshot(): Map<Int, ObdReading> = HashMap(latest)

    private fun loop(wake: CountDownLatch) {
        try {
            while (running) {
                val started = System.currentTimeMillis()
                val strikes = ArrayList<Slot>()
                var ecuAnswered = false
                for (slot in fast) {
                    if (!running) return
                    if (!slot.dropped && poll(slot, strikes)) ecuAnswered = true
                }
                val now = System.currentTimeMillis()
                val due = others.filter { !it.dropped && it.lastPolled.let { last -> last == null || now - last >= it.periodMillis } }
                    .maxByOrNull { slot -> slot.lastPolled?.let { (now - it).toDouble() / slot.periodMillis } ?: Double.MAX_VALUE }
                if (due != null && running && poll(due, strikes) && due.pid != ObdPids.BATTERY_VOLTAGE) ecuAnswered = true
                // NO DATA only counts against a PID while the ECU answers others; otherwise the
                // whole ECU is silent and dropping PIDs would leave nothing after it comes back.
                if (ecuAnswered) strikes.forEach { strike(it) }
                val spent = System.currentTimeMillis() - started
                val pause = if (!ecuAnswered) silentBackoffMillis else minCycleMillis - spent
                if (pause > 0 && wake.await(pause, TimeUnit.MILLISECONDS)) return
            }
        } catch (e: IOException) {
            running = false
            client.log("obd: monitor: link lost: ${e.message}")
            onError("A conexão com o adaptador caiu (${e.message}).")
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    /** Reads [slot]; true when the reading succeeded. */
    private fun poll(slot: Slot, strikes: MutableList<Slot>): Boolean {
        val started = System.currentTimeMillis()
        val reading = if (slot.pid == ObdPids.BATTERY_VOLTAGE) {
            client.voltage()?.let { volts ->
                val raw = ObdPids.voltageBytes(volts)
                val pid = ObdPids.get(ObdPids.BATTERY_VOLTAGE)!!
                ObdReading(ObdPids.BATTERY_VOLTAGE, volts, pid.format(volts), raw, System.currentTimeMillis() - started)
            }
        } else {
            client.read(slot.pid)
        }
        slot.lastPolled = System.currentTimeMillis()
        if (reading == null) {
            // NO DATA, or an answer that is not this PID (a K-line "7F 01 12" refusal) is a
            // strike; timeouts and bus errors say nothing about the PID itself.
            val error = client.lastReply?.error
            if (slot.pid != ObdPids.BATTERY_VOLTAGE && (error == ElmError.NO_DATA || error == null)) strikes.add(slot)
            return false
        }
        slot.noDataStreak = 0
        latest[slot.pid] = reading
        try {
            listener(reading)
        } catch (e: RuntimeException) {
            // A UI bug must not stop the polling for the rest of the drive.
            client.log("obd: monitor: listener failed for PID ${slot.pid}: $e")
        }
        return true
    }

    private fun strike(slot: Slot) {
        slot.noDataStreak++
        if (slot.noDataStreak >= NO_DATA_LIMIT) {
            slot.dropped = true
            client.log("obd: monitor: PID %02X dropped after %d NO DATA or refused replies".format(slot.pid, NO_DATA_LIMIT))
        }
    }

    private companion object {
        val FAST = listOf(0x0C, 0x0D, 0x04, 0x0B, 0x11)
        val MEDIUM = listOf(0x05, 0x0F, 0x06, 0x07, 0x0E)
        val SLOW = listOf(ObdPids.BATTERY_VOLTAGE, 0x2F, 0x33, 0x46, 0x01)
        const val MEDIUM_PERIOD_MILLIS = 2_000L
        const val SLOW_PERIOD_MILLIS = 15_000L
        const val NO_DATA_LIMIT = 3
        const val JOIN_MILLIS = 10_000L
    }
}
