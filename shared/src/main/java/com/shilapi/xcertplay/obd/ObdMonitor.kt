package com.shilapi.xcertplay.obd

import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Live polling with priorities. The slow K-line link must favour what the driver sees. Runs on
 * its own thread; [listener] and [onError] are called on that thread.
 *
 * Every cycle reads the fast tier (rpm, speed, load, MAP, throttle, MAF), then at most one due
 * item from the medium (~2 s) or slow (~15 s) tiers, the most overdue first. On K-line (~7
 * reads/s) that keeps the fast tier near 1 Hz and lets the slower tiers stretch instead; on CAN
 * the cycle is short enough for every tier to meet its period. PID 01 (the check-engine lamp and
 * code count) is read at least every 25 s regardless. Battery voltage (ATRV) is reported
 * as [ObdPids.BATTERY_VOLTAGE]. [onError] means the link broke; the thread has ended by then.
 *
 * With the ignition on and the engine off (rpm reads 0) the monitor watches the battery instead:
 * ATRV every ~100 ms, answered by the adapter itself, and rpm only every 2 s, because an ECU
 * request can block for seconds on a K-line re-init and would miss the ~1 s dip of the starter
 * motor. It goes back to normal as soon as rpm is above 0 or the voltage shows the alternator
 * charging (above 13.2 V).
 */
class ObdMonitor(
    private val client: ObdClient,
    supported: Set<Int>,
    private val listener: (ObdReading) -> Unit,
    private val onError: (String) -> Unit = {},
) {
    /** [deadlineMillis]: polled at least this often, whatever the tiers' shares say. */
    private class Slot(val pid: Int, val periodMillis: Long, val deadlineMillis: Long? = null) {
        var lastPolled: Long? = null
        var noDataStreak = 0
        var dropped = false
    }

    private val fast = FAST.filter { it in supported }.map { Slot(it, 0) }
    private val others = MEDIUM.filter { it in supported }.map { Slot(it, MEDIUM_PERIOD_MILLIS) } +
        SLOW.filter { it == ObdPids.BATTERY_VOLTAGE || it in supported }
            .map { Slot(it, SLOW_PERIOD_MILLIS, if (it == MONITOR_STATUS) MONITOR_STATUS_DEADLINE_MILLIS else null) }
    private val rpm = fast.firstOrNull { it.pid == RPM }
    private val battery = others.first { it.pid == ObdPids.BATTERY_VOLTAGE }
    private val latest = ConcurrentHashMap<Int, ObdReading>()

    /** The last rpm read 0 and nothing has shown the engine running since. */
    @Volatile private var engineOff = false
    private val lifecycle = Any()
    @Volatile private var running = false
    private var thread: Thread? = null
    private var wake = CountDownLatch(1)

    /** Shortest cycle; keeps a fast CAN link from being hammered for nothing. */
    internal var minCycleMillis = 250L

    /** Pause after a cycle in which the ECU answered nothing (ignition off, engine stalled). */
    internal var silentBackoffMillis = 1_000L

    /** Shortest cycle with the engine off: ATRV sampling period for the starter dip. */
    internal var engineOffCycleMillis = 100L

    /** How often rpm is asked with the engine off. */
    internal var engineOffRpmPeriodMillis = 2_000L

    /** Time source for scheduling; tests run the simulator on a virtual clock. */
    internal var clock: () -> Long = System::currentTimeMillis

    /** Replaces the wait between cycles (true: stop); tests advance their virtual clock instead of sleeping. */
    internal var waiter: ((Long) -> Boolean)? = null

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
                val rpmSlot = rpm
                val pause = (if (engineOff && rpmSlot != null && !rpmSlot.dropped) engineOffCycle(rpmSlot) else normalCycle()) ?: return
                if (pause > 0 && waitFor(pause, wake)) return
            }
        } catch (e: IOException) {
            running = false
            client.log("obd: monitor: link lost: ${e.message}")
            onError("A conexão com o adaptador caiu (${e.message}).")
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    /** One cycle of the tiers; the pause before the next, or null when stopped. */
    private fun normalCycle(): Long? {
        val started = clock()
        val strikes = ArrayList<Slot>()
        var ecuAnswered = false
        for (slot in fast) {
            if (!running) return null
            if (!slot.dropped && poll(slot, strikes)) ecuAnswered = true
            // rpm 0: the rest of the cycle can wait, the battery cannot.
            if (engineOff) break
        }
        if (!engineOff) {
            val now = clock()
            val overdue = others.firstOrNull { slot ->
                val deadline = slot.deadlineMillis
                val last = slot.lastPolled
                !slot.dropped && deadline != null && last != null && now - last >= deadline
            }
            val due = overdue ?: others.filter { !it.dropped && it.lastPolled.let { last -> last == null || now - last >= it.periodMillis } }
                .maxByOrNull { slot -> slot.lastPolled?.let { (now - it).toDouble() / slot.periodMillis } ?: Double.MAX_VALUE }
            if (due != null && running && poll(due, strikes) && due.pid != ObdPids.BATTERY_VOLTAGE) ecuAnswered = true
        }
        // NO DATA only counts against a PID while the ECU answers others; otherwise the
        // whole ECU is silent and dropping PIDs would leave nothing after it comes back.
        if (ecuAnswered) strikes.forEach { strike(it) }
        val spent = clock() - started
        return if (!ecuAnswered) silentBackoffMillis else minCycleMillis - spent
    }

    /**
     * Engine off: the battery every cycle, rpm now and then. The battery reading is the
     * adapter's, so it never counts as the ECU answering; and an rpm that goes unanswered here
     * is no strike either (the ECU may be busy with the start), nor a reason to back off.
     */
    private fun engineOffCycle(rpmSlot: Slot): Long? {
        val started = clock()
        if (!running) return null
        val ignored = ArrayList<Slot>()
        poll(battery, ignored)
        if (engineOff && running && rpmSlot.lastPolled.let { it == null || clock() - it >= engineOffRpmPeriodMillis }) {
            poll(rpmSlot, ignored)
        }
        return engineOffCycleMillis - (clock() - started)
    }

    private fun waitFor(millis: Long, wake: CountDownLatch): Boolean =
        waiter?.invoke(millis) ?: wake.await(millis, TimeUnit.MILLISECONDS)

    /** Reads [slot]; true when the reading succeeded. */
    private fun poll(slot: Slot, strikes: MutableList<Slot>): Boolean {
        val started = clock()
        val reading = if (slot.pid == ObdPids.BATTERY_VOLTAGE) {
            client.voltage()?.let { volts ->
                val raw = ObdPids.voltageBytes(volts)
                val pid = ObdPids.get(ObdPids.BATTERY_VOLTAGE)!!
                ObdReading(ObdPids.BATTERY_VOLTAGE, volts, pid.format(volts), raw, clock() - started)
            }
        } else {
            client.read(slot.pid)
        }
        slot.lastPolled = clock()
        if (reading == null) {
            // NO DATA, or an answer that is not this PID (a K-line "7F 01 12" refusal) is a
            // strike; timeouts and bus errors say nothing about the PID itself.
            val error = client.lastReply?.error
            if (slot.pid != ObdPids.BATTERY_VOLTAGE && (error == ElmError.NO_DATA || error == null)) strikes.add(slot)
            return false
        }
        slot.noDataStreak = 0
        latest[slot.pid] = reading
        when (slot.pid) {
            RPM -> engineOff = reading.value == 0.0
            ObdPids.BATTERY_VOLTAGE -> if ((reading.value ?: 0.0) > CHARGING_VOLTS) engineOff = false
        }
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
        const val RPM = 0x0C
        const val MONITOR_STATUS = 0x01

        /**
         * PID 01 carries the lamp and the code count, which trigger a fresh code read. On K-line
         * the slow tier stretches to ~50 s between reads; this keeps it under half a minute.
         */
        const val MONITOR_STATUS_DEADLINE_MILLIS = 25_000L

        /** The alternator is charging: the engine runs whatever the last rpm said. */
        const val CHARGING_VOLTS = 13.2
        val FAST = listOf(RPM, 0x0D, 0x04, 0x0B, 0x11, 0x10)
        val MEDIUM = listOf(0x05, 0x0F, 0x06, 0x07, 0x0E, 0x03)
        val SLOW = listOf(ObdPids.BATTERY_VOLTAGE, 0x2F, 0x33, 0x46, 0x01)
        const val MEDIUM_PERIOD_MILLIS = 2_000L
        const val SLOW_PERIOD_MILLIS = 15_000L
        const val NO_DATA_LIMIT = 3
        const val JOIN_MILLIS = 10_000L
    }
}
