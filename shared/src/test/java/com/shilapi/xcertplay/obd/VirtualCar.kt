package com.shilapi.xcertplay.obd

import java.io.Closeable
import java.io.FilterInputStream
import java.io.InputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.atomic.AtomicLong

/**
 * The simulator over in-memory pipes, on a clock the test owns. Each command moves the clock by
 * what it costs on the real link (an ECU request on K-line [obdMillis], an adapter-local AT
 * command [atMillis]), so a monitor [attach]ed to the same clock drives the car through minutes
 * of virtual time in about a second, the same way every run.
 */
internal class VirtualCar(profile: ElmSimulator.Profile, startMillis: Long = 1_700_000_000_000L) : Closeable {
    val clock = AtomicLong(startMillis)
    @Volatile var obdMillis = 140L
    @Volatile var atMillis = 20L
    val simulator = ElmSimulator(profile, clock = { clock.get() }, delayScale = 0.0)
    private val clientOut = PipedOutputStream()
    private val adapterIn = PipedInputStream(clientOut, 4096)
    private val adapterOut = PipedOutputStream()
    private val clientIn = PipedInputStream(adapterOut, 4096)
    private val thread = Thread({ simulator.serve(Ticking(adapterIn), adapterOut) }, "virtual-car").apply {
        isDaemon = true
        start()
    }
    val session = ElmSession(clientIn, clientOut)
    val client = ObdClient(session)

    fun now(): Long = clock.get()

    /** Runs [monitor] on this clock: its pauses advance time instead of sleeping. */
    fun attach(monitor: ObdMonitor) {
        monitor.clock = { clock.get() }
        monitor.waiter = { millis ->
            clock.addAndGet(millis)
            false
        }
    }

    override fun close() {
        session.close()
        runCatching { adapterOut.close() }
        runCatching { clientOut.close() }
        thread.interrupt()
    }

    /** Advances the clock as each command line reaches the simulated adapter. */
    private inner class Ticking(input: InputStream) : FilterInputStream(input) {
        private val line = StringBuilder()

        override fun read(): Int {
            val byte = super.read()
            if (byte == '\r'.code) {
                val command = line.toString().trim().uppercase()
                line.setLength(0)
                if (command.isNotEmpty()) clock.addAndGet(if (command.startsWith("AT")) atMillis else obdMillis)
            } else if (byte >= 0) {
                line.append(byte.toChar())
            }
            return byte
        }
    }
}
