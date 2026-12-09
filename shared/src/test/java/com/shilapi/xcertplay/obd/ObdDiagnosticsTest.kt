package com.shilapi.xcertplay.obd

import com.shilapi.xcertplay.obd.ElmSimulator.Profile
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

class ObdDiagnosticsTest {
    @Test fun readinessDecodesSupportedMonitorsWithNames() {
        // The C3 with a cold engine: catalyst, EVAP and the lambda probe not yet tested.
        val monitors = Readiness.decode(intArrayOf(0x01, 0x07, 0x65, 0x25))
        assertEquals(
            listOf(
                ReadinessMonitor("misfire", "Falha de ignição", true),
                ReadinessMonitor("fuel_system", "Sistema de combustível", true),
                ReadinessMonitor("components", "Componentes", true),
                ReadinessMonitor("catalyst", "Catalisador", false),
                ReadinessMonitor("evap", "EVAP", false),
                ReadinessMonitor("o2_sensor", "Sonda lambda", false),
                ReadinessMonitor("o2_heater", "Aquecimento da sonda", true),
            ),
            monitors,
        )
        // An incomplete continuous monitor and a diesel's set.
        val diesel = Readiness.decode(intArrayOf(0x00, 0x1D, 0x61, 0x01))
        assertEquals(listOf("misfire", "components", "nmhc_catalyst", "exhaust_sensor", "particulate_filter"), diesel.map { it.id })
        assertFalse(diesel.first().complete)
        assertFalse(diesel.single { it.id == "nmhc_catalyst" }.complete)
        assertEquals("Filtro de partículas", diesel.last().name)
        assertEquals(emptyList<ReadinessMonitor>(), Readiness.decode(intArrayOf(0x00, 0x07)))
        assertEquals("unknown_id", Readiness.name("unknown_id"))
    }

    @Test fun c3ReportAndClear() = SimulatorRig(Profile.C3_KWP).use { rig ->
        assertTrue(rig.client.initialize().ok)
        val report = ObdDiagnostics.read(rig.client, SimulatorRig.C3_PIDS, 1_000L)!!
        assertEquals(listOf(DtcEntry("P0480", confirmed = true, pending = false)), report.codes)
        assertEquals(listOf("P0480"), report.confirmedCodes)
        assertFalse(report.milOn)
        assertEquals(1, report.dtcCount)
        assertEquals(0.0, report.distanceWithMilKm!!, 0.0)
        assertEquals(listOf("misfire", "fuel_system", "components", "catalyst", "evap", "o2_sensor", "o2_heater"), report.monitors.map { it.id })
        assertEquals(1_000L, report.readAtMillis)
        val frame = report.freezeFrame!!
        assertEquals("P0480", frame.code)
        assertEquals(860.0, frame.rpm!!, 0.0)
        assertEquals(0.0, frame.speedKmh!!, 0.0)
        assertEquals(104.0, frame.coolantC!!, 0.0)
        assertEquals(22.0, frame.loadPercent!!, 0.3)

        // Mode 04 clears the codes, the frame and the readiness together.
        assertTrue(rig.client.clearDtcs())
        val after = ObdDiagnostics.read(rig.client, SimulatorRig.C3_PIDS, 2_000L)!!
        assertEquals(emptyList<DtcEntry>(), after.codes)
        assertEquals(0, after.dtcCount)
        assertNull(after.freezeFrame)
        assertEquals(7, after.monitors.size)
        assertEquals(listOf("misfire", "fuel_system", "components"), after.monitors.filter { it.complete }.map { it.id })
        assertEquals(4, after.incompleteMonitors.size)
    }

    @Test fun canReportWithTheLampOn() = SimulatorRig(Profile.GENERIC_CAN).use { rig ->
        assertTrue(rig.client.initialize().ok)
        val report = ObdDiagnostics.read(rig.client, SimulatorRig.CAN_PIDS, 5L)!!
        assertEquals(listOf("P0171", "P0420"), report.confirmedCodes)
        assertTrue(report.milOn)
        assertEquals(2, report.dtcCount)
        assertEquals(42.0, report.distanceWithMilKm!!, 0.0)
        val frame = report.freezeFrame!!
        assertEquals("P0171", frame.code)
        assertEquals(2_300.0, frame.rpm!!, 0.0)
        assertEquals(64.0, frame.speedKmh!!, 0.0)
        assertEquals(91.0, frame.coolantC!!, 0.0)
        assertEquals(72.0, frame.loadPercent!!, 0.3)
        assertTrue(rig.client.clearDtcs())
        val after = ObdDiagnostics.read(rig.client, SimulatorRig.CAN_PIDS, 6L)!!
        assertFalse(after.milOn)
        assertEquals(0.0, after.distanceWithMilKm!!, 0.0)
        assertNull(after.freezeFrame)
    }

    @Test fun pendingCodesMergeWithConfirmedOnesAndPartsMayFail() {
        FakeElm { command ->
            when (command) {
                "03" -> FakeElm.reply("43 01 33 04 80 00 00")
                "07" -> FakeElm.reply("47 04 80 01 71 00 00")
                "0101" -> FakeElm.reply("41 01 82 07 65 00")
                "0121" -> FakeElm.reply("41 21 00 26")
                // An ECU that answers Mode 02 without echoing the frame number.
                "020200" -> FakeElm.reply("42 02 01 33")
                "020000" -> FakeElm.reply("42 00 40 00 00 00")
                else -> FakeElm.reply("NO DATA")
            }
        }.use { elm ->
            val client = ObdClient(elm.session).apply { protocol = ObdProtocol("5", "KWP") }
            val report = ObdDiagnostics.read(client, emptySet(), 9L)!!
            assertEquals(
                listOf(DtcEntry("P0133", true, false), DtcEntry("P0480", true, true), DtcEntry("P0171", false, true)),
                report.codes,
            )
            assertEquals(listOf("P0480", "P0171"), report.pendingCodes)
            assertTrue(report.milOn)
            assertEquals(2, report.dtcCount)
            assertEquals(38.0, report.distanceWithMilKm!!, 0.0)
            assertEquals(7, report.monitorsComplete)
            // The frame names its code but keeps none of the four values.
            assertEquals(FreezeFrame("P0133", null, null, null, null), report.freezeFrame)
        }
    }

    @Test fun nothingWhenMode03Fails() {
        FakeElm { command -> if (command == "03") FakeElm.reply("NO DATA") else FakeElm.reply("41 01 00 07 65 00") }.use { elm ->
            val client = ObdClient(elm.session).apply { protocol = ObdProtocol("5", "KWP") }
            assertNull(ObdDiagnostics.read(client, emptySet(), 0L))
        }
        // No Mode 02 at all, or an empty frame: no freeze frame, the rest still read.
        FakeElm { command ->
            when (command) {
                "03" -> FakeElm.reply("43 00 00 00 00 00 00")
                "020200" -> FakeElm.reply("7F 02 12")
                else -> FakeElm.reply("NO DATA")
            }
        }.use { elm ->
            val client = ObdClient(elm.session).apply { protocol = ObdProtocol("5", "KWP") }
            val report = ObdDiagnostics.read(client, emptySet(), 0L)!!
            assertEquals(emptyList<DtcEntry>(), report.codes)
            assertNull(report.freezeFrame)
            assertNull(report.dtcCount)
            assertEquals(emptyList<ReadinessMonitor>(), report.monitors)
        }
    }

    /** On K-line the slow tier stretches to ~50 s; PID 01 must still come at least every 25-30 s. */
    @Test fun monitorReadsPid01AtLeastEveryHalfMinute() = VirtualCar(Profile.C3_KWP).use { car ->
        car.clock.addAndGet(60_000)
        assertTrue(car.client.initialize().ok)
        val supported = car.client.supportedPids()
        val times = CopyOnWriteArrayList<Long>()
        val coolant = CopyOnWriteArrayList<Long>()
        val end = car.now() + 5 * 60_000L
        val done = java.util.concurrent.CountDownLatch(1)
        val monitor = ObdMonitor(car.client, supported, { reading ->
            if (reading.pid == 0x01) times.add(car.now())
            if (reading.pid == 0x05) coolant.add(car.now())
            if (car.now() >= end) done.countDown()
        })
        car.attach(monitor)
        monitor.start()
        assertTrue(done.await(60, java.util.concurrent.TimeUnit.SECONDS))
        monitor.stop()
        assertTrue("PID 01 read ${times.size} times", times.size >= 10)
        val gaps = times.zipWithNext { a, b -> b - a }
        assertTrue("gaps $gaps", gaps.all { it <= 30_000L })
        // The medium tier still runs.
        assertTrue(coolant.size >= 30)
    }
}
