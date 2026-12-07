package com.shilapi.xcertplay.obd

import com.shilapi.xcertplay.obd.ElmSimulator.Profile
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class ObdMonitorTest {
    @Test fun pollsEveryTierAndStopsCleanly() = SimulatorRig(Profile.C3_KWP).use { rig ->
        assertTrue(rig.client.initialize().ok)
        val supported = rig.client.supportedPids()
        val readings = CopyOnWriteArrayList<ObdReading>()
        val threads = CopyOnWriteArrayList<String>()
        val errors = CopyOnWriteArrayList<String>()
        val monitor = ObdMonitor(rig.client, supported, { reading ->
            readings.add(reading)
            threads.add(Thread.currentThread().name)
        }, { errors.add(it) })
        monitor.minCycleMillis = 0
        monitor.start()
        monitor.start() // a second start is a no-op
        Thread.sleep(1_000)
        // Calls from another thread queue behind the monitor's commands.
        assertEquals(listOf(Dtc("P0480")), rig.client.readDtcs())
        monitor.stop()
        monitor.stop()

        val pids = readings.map { it.pid }.toSet()
        assertTrue("fast: $pids", pids.containsAll(listOf(0x0C, 0x0D, 0x04, 0x0B, 0x11)))
        assertTrue("medium: $pids", pids.containsAll(listOf(0x05, 0x0F, 0x06, 0x07, 0x0E)))
        assertTrue("slow: $pids", pids.containsAll(listOf(ObdPids.BATTERY_VOLTAGE, 0x33, 0x01)))
        // Unsupported slow PIDs are never asked for.
        assertTrue(pids.none { it == 0x2F || it == 0x46 })
        assertTrue(readings.count { it.pid == 0x0C } > readings.count { it.pid == 0x05 })
        assertEquals(setOf("obd-monitor"), threads.toSet())
        assertEquals(emptyList<String>(), errors)
        val battery = monitor.snapshot()[ObdPids.BATTERY_VOLTAGE]!!
        assertTrue(battery.text.endsWith(" V"))
        assertEquals(pids, monitor.snapshot().keys)

        // Nothing polls after stop().
        val count = readings.size
        Thread.sleep(100)
        assertEquals(count, readings.size)
    }

    @Test fun linkLossCallsOnErrorAndEndsTheThread() = SimulatorRig(Profile.C3_KWP).use { rig ->
        assertTrue(rig.client.initialize().ok)
        val failed = CountDownLatch(1)
        val monitor = ObdMonitor(rig.client, SimulatorRig.C3_PIDS, {}, { failed.countDown() })
        monitor.start()
        Thread.sleep(100)
        rig.server.close()
        assertTrue(failed.await(3, TimeUnit.SECONDS))
        monitor.stop()
    }

    @Test fun pidThatKeepsAnsweringNoDataIsDropped() {
        FakeElm { command ->
            when (command) {
                "010C" -> FakeElm.reply("410C1AF8")
                "010D" -> FakeElm.reply("NO DATA")
                "ATRV" -> FakeElm.reply("12.6V")
                else -> FakeElm.reply("?")
            }
        }.use { elm ->
            val client = ObdClient(elm.session)
            val monitor = ObdMonitor(client, setOf(0x0C, 0x0D), {})
            monitor.minCycleMillis = 0
            monitor.start()
            Thread.sleep(300)
            monitor.stop()
            assertEquals(3, elm.requests.count { it == "010D" })
            assertTrue(elm.requests.count { it == "010C" } > 3)
            assertEquals(1726.0, monitor.snapshot()[0x0C]!!.value!!, 0.0)
            assertEquals(12.6, monitor.snapshot()[ObdPids.BATTERY_VOLTAGE]!!.value!!, 0.0)
        }
    }

    @Test fun silentEcuDoesNotGetItsPidsDropped() {
        val alive = AtomicBoolean(false)
        FakeElm { command ->
            when {
                !alive.get() && command.startsWith("01") -> FakeElm.reply("NO DATA")
                command == "010C" -> FakeElm.reply("410C0D48")
                command == "ATRV" -> FakeElm.reply("12.2V")
                else -> FakeElm.reply("NO DATA")
            }
        }.use { elm ->
            val monitor = ObdMonitor(ObdClient(elm.session), setOf(0x0C), {})
            monitor.minCycleMillis = 0
            monitor.silentBackoffMillis = 10
            monitor.start()
            Thread.sleep(300)
            assertTrue(elm.requests.count { it == "010C" } > 3)
            alive.set(true)
            Thread.sleep(200)
            monitor.stop()
            assertEquals(850.0, monitor.snapshot()[0x0C]!!.value!!, 0.0)
        }
    }
}
