package com.shilapi.xcertplay.obd

import com.shilapi.xcertplay.obd.ElmSimulator.Profile
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class ObdMonitorTest {
    // With the engine off the monitor only watches the battery, so the tiers need it running:
    // the virtual car's clock starts past the simulated engine start.
    @Test fun pollsEveryTierAndStopsCleanly() = VirtualCar(Profile.C3_KWP).use { rig ->
        rig.clock.addAndGet(60_000)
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
        assertTrue("medium: $pids", pids.containsAll(listOf(0x05, 0x0F, 0x06, 0x07, 0x0E, 0x03)))
        assertTrue("slow: $pids", pids.containsAll(listOf(ObdPids.BATTERY_VOLTAGE, 0x33, 0x01)))
        // Unsupported PIDs are never asked for: the C3 has no MAF and no fuel level.
        assertTrue(pids.none { it == 0x2F || it == 0x46 || it == 0x10 })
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

    @Test fun mafIsFastAndFuelSystemStatusIsMedium() {
        FakeElm { command ->
            when (command) {
                "010C" -> FakeElm.reply("410C0D48")
                "0110" -> FakeElm.reply("41100190")
                "0103" -> FakeElm.reply("41030200")
                "ATRV" -> FakeElm.reply("14.0V")
                else -> FakeElm.reply("NO DATA")
            }
        }.use { elm ->
            val monitor = ObdMonitor(ObdClient(elm.session), setOf(0x0C, 0x10, 0x03), {})
            monitor.minCycleMillis = 0
            monitor.start()
            Thread.sleep(300)
            monitor.stop()
            val rpm = elm.requests.count { it == "010C" }
            val maf = elm.requests.count { it == "0110" }
            assertTrue("rpm $rpm maf $maf", maf > 5 && maf >= rpm - 1)
            assertTrue(elm.requests.contains("0103"))
            assertEquals(4.0, monitor.snapshot()[0x10]!!.value!!, 0.0)
            assertEquals(2.0, monitor.snapshot()[0x03]!!.value!!, 0.0)
        }
    }

    @Test fun engineOffWatchesTheBatteryAndAsksRpmSparingly() {
        FakeElm { command ->
            when (command) {
                "010C" -> FakeElm.reply("410C0000")
                "ATRV" -> FakeElm.reply("12.4V")
                else -> FakeElm.reply("41" + command.substring(2) + "50")
            }
        }.use { elm ->
            val readings = CopyOnWriteArrayList<ObdReading>()
            val monitor = ObdMonitor(ObdClient(elm.session), setOf(0x0C, 0x0D, 0x05), { readings.add(it) })
            monitor.minCycleMillis = 0
            monitor.engineOffCycleMillis = 10
            monitor.engineOffRpmPeriodMillis = 200
            monitor.start()
            Thread.sleep(500)
            monitor.stop()
            val atrv = elm.requests.count { it == "ATRV" }
            val rpm = elm.requests.count { it == "010C" }
            assertTrue("ATRV $atrv", atrv >= 10)
            assertTrue("rpm $rpm", rpm in 1..4)
            // Speed and coolant wait until the engine runs.
            assertEquals(0, elm.requests.count { it == "010D" || it == "0105" })
            assertEquals(atrv, readings.count { it.pid == ObdPids.BATTERY_VOLTAGE })
        }
    }

    @Test fun engineOffEndsWhenTheAlternatorCharges() {
        val started = AtomicBoolean(false)
        FakeElm { command ->
            when (command) {
                "010C" -> FakeElm.reply(if (started.get()) "410C0D48" else "410C0000")
                "ATRV" -> FakeElm.reply(if (started.get()) "14.1V" else "12.4V")
                "010D" -> FakeElm.reply("410D00")
                else -> FakeElm.reply("NO DATA")
            }
        }.use { elm ->
            val monitor = ObdMonitor(ObdClient(elm.session), setOf(0x0C, 0x0D), {})
            monitor.minCycleMillis = 0
            monitor.engineOffCycleMillis = 10
            // Only the voltage can end the mode in this test.
            monitor.engineOffRpmPeriodMillis = 60_000
            monitor.start()
            Thread.sleep(200)
            assertEquals(1, elm.requests.count { it == "010C" })
            assertEquals(0, elm.requests.count { it == "010D" })
            started.set(true)
            Thread.sleep(200)
            monitor.stop()
            assertTrue(elm.requests.count { it == "010D" } > 3)
            assertEquals(850.0, monitor.snapshot()[0x0C]!!.value!!, 0.0)
        }
    }

    @Test fun engineOffEndsWhenRpmRises() {
        val started = AtomicBoolean(false)
        FakeElm { command ->
            when (command) {
                "010C" -> FakeElm.reply(if (started.get()) "410C0D48" else "410C0000")
                "ATRV" -> FakeElm.reply("12.6V")
                "010D" -> FakeElm.reply("410D00")
                else -> FakeElm.reply("NO DATA")
            }
        }.use { elm ->
            val monitor = ObdMonitor(ObdClient(elm.session), setOf(0x0C, 0x0D), {})
            monitor.minCycleMillis = 0
            monitor.engineOffCycleMillis = 5
            monitor.engineOffRpmPeriodMillis = 20
            monitor.start()
            Thread.sleep(150)
            assertEquals(0, elm.requests.count { it == "010D" })
            started.set(true)
            Thread.sleep(200)
            monitor.stop()
            assertTrue(elm.requests.count { it == "010D" } > 3)
        }
    }

    @Test fun engineOffBatteryReadingsDoNotMakeASilentEcuLookAlive() {
        // rpm reads 0 once, then the ECU goes quiet (a K-line re-init during the start), then the engine runs.
        val phase = AtomicInteger(0)
        FakeElm { command ->
            when (command) {
                "010C" -> when (phase.get()) {
                    0 -> FakeElm.reply("410C0000").also { phase.set(1) }
                    1 -> FakeElm.reply("NO DATA")
                    else -> FakeElm.reply("410C0D48")
                }
                "ATRV" -> FakeElm.reply("12.4V")
                else -> FakeElm.reply("NO DATA")
            }
        }.use { elm ->
            val monitor = ObdMonitor(ObdClient(elm.session), setOf(0x0C), {})
            monitor.minCycleMillis = 0
            monitor.engineOffCycleMillis = 5
            monitor.engineOffRpmPeriodMillis = 10
            monitor.start()
            Thread.sleep(300)
            // Were the adapter's answers counted for the ECU, these NO DATA would have dropped rpm.
            assertTrue(elm.requests.count { it == "010C" } > 5)
            phase.set(2)
            Thread.sleep(200)
            monitor.stop()
            assertEquals(850.0, monitor.snapshot()[0x0C]!!.value!!, 0.0)
        }
    }
}
