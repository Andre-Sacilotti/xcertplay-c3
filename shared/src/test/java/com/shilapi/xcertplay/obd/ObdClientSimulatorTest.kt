package com.shilapi.xcertplay.obd

import com.shilapi.xcertplay.obd.ElmSimulator.Profile
import org.junit.Assert.*
import org.junit.Test

class ObdClientSimulatorTest {
    @Test fun c3InitFindsKwpFastInit() = SimulatorRig(Profile.C3_KWP).use { rig ->
        val init = rig.client.initialize()
        assertTrue(init.error, init.ok)
        assertNull(init.error)
        assertEquals("ELM327 v1.5", init.adapter)
        assertEquals(ObdProtocol("5", "ISO 14230-4 (KWP FAST)"), init.protocol)
        assertFalse(init.protocol!!.isCan)
        assertEquals(init.protocol, rig.client.protocol)
        assertEquals("OBDII to RS232 Interpreter", rig.client.adapterDescription())
    }

    @Test fun canInitFindsCanAndCloneDescriptionIsNull() = SimulatorRig(Profile.GENERIC_CAN).use { rig ->
        val init = rig.client.initialize()
        assertTrue(init.error, init.ok)
        assertEquals("6", init.protocol!!.number)
        assertTrue(init.protocol!!.isCan)
        assertNull(rig.client.adapterDescription())
    }

    @Test fun ignitionOffGivesAClearInitErrorButTheAdapterStillAnswers() = SimulatorRig(Profile.IGNITION_OFF).use { rig ->
        val init = rig.client.initialize()
        assertFalse(init.ok)
        assertEquals("ELM327 v1.5", init.adapter)
        assertNull(init.protocol)
        assertTrue(init.error, init.error!!.contains("ignição"))
        assertTrue(init.error, init.error!!.contains("UNABLE_TO_CONNECT"))
        assertEquals(12.2, rig.client.voltage()!!, 0.001)
        assertNull(rig.client.read(0x0C))
    }

    @Test fun silentAdapterTimesOutAndDoesNotHang() = SimulatorRig(Profile.SILENT).use { rig ->
        rig.client.timeoutScale = 0.05
        val started = System.nanoTime()
        val init = rig.client.initialize()
        val elapsed = (System.nanoTime() - started) / 1_000_000
        assertFalse(init.ok)
        assertNull(init.adapter)
        assertTrue(init.error, init.error!!.contains("não respondeu"))
        assertTrue("took $elapsed ms", elapsed < 3_000)
        assertEquals(ElmError.TIMEOUT, rig.session.command("0100", 100).error)
        assertNull(rig.client.voltage())
    }

    @Test fun supportedSetsMatchTheProfiles() {
        SimulatorRig(Profile.C3_KWP).use { rig ->
            assertTrue(rig.client.initialize().ok)
            assertEquals(SimulatorRig.C3_PIDS, rig.client.supportedPids())
        }
        SimulatorRig(Profile.GENERIC_CAN).use { rig ->
            assertTrue(rig.client.initialize().ok)
            // The TCM answers 0100 too; its PIDs are a subset of the ECM's.
            assertEquals(SimulatorRig.CAN_PIDS, rig.client.supportedPids())
        }
    }

    @Test fun c3ReadsDecodeAndUnsupportedPidsAreNull() = SimulatorRig(Profile.C3_KWP).use { rig ->
        assertTrue(rig.client.initialize().ok)
        val rpm = rig.client.read(0x0C)!!
        assertEquals(0x0C, rpm.pid)
        assertTrue(rpm.text, rpm.text.endsWith(" rpm"))
        assertEquals(2, rpm.raw.size)
        val coolant = rig.client.read(0x05)!!
        assertTrue(coolant.value!! in 20.0..95.0)
        assertTrue(coolant.text.endsWith(" °C"))
        assertTrue(rig.client.read(0x0D)!!.text.endsWith(" km/h"))
        assertNotNull(rig.client.read(0x14))
        assertNull(rig.client.read(0x10)) // MAP car: no MAF
        assertNull(rig.client.read(0x2F))
        assertEquals(ElmError.NO_DATA, rig.client.lastReply!!.error)
        assertNull(rig.client.read(0x52))
        val volts = rig.client.voltage()!!
        assertTrue(volts == 12.4 || volts in 14.0..14.2)
        assertTrue(rig.client.readMany(listOf(0x0C, 0x0D)).isEmpty())
    }

    @Test fun c3DtcsMonitorAndNoVehicleInfo() = SimulatorRig(Profile.C3_KWP).use { rig ->
        assertTrue(rig.client.initialize().ok)
        assertEquals(listOf(Dtc("P0480")), rig.client.readDtcs())
        assertEquals(emptyList<Dtc>(), rig.client.readDtcs(pending = true))
        val monitor = rig.client.monitorStatus()!!
        assertFalse(monitor.milOn)
        assertEquals(1, monitor.dtcCount)
        assertTrue(monitor.completeMonitors.contains("Falhas de combustão"))
        assertTrue(monitor.incompleteMonitors.contains("Catalisador"))
        assertEquals(emptyMap<String, String>(), rig.client.vehicleInfo())
        assertTrue(rig.client.clearDtcs())
        assertEquals(emptyList<Dtc>(), rig.client.readDtcs())
        assertEquals(0, rig.client.monitorStatus()!!.dtcCount)
    }

    @Test fun canDtcsVinAndMultiPid() = SimulatorRig(Profile.GENERIC_CAN).use { rig ->
        assertTrue(rig.client.initialize().ok)
        assertEquals(listOf(Dtc("P0171"), Dtc("P0420")), rig.client.readDtcs())
        assertEquals(emptyList<Dtc>(), rig.client.readDtcs(pending = true))
        val monitor = rig.client.monitorStatus()!!
        assertTrue(monitor.milOn)
        assertEquals(2, monitor.dtcCount)
        assertEquals(
            mapOf("vin" to "TESTVEH0123456789", "calibration_id" to "SIMCAL-CAN-00001", "ecu_name" to "ECM-EngineControl"),
            rig.client.vehicleInfo(),
        )
        val both = rig.client.readMany(listOf(0x0C, 0x0D))
        assertEquals(setOf(0x0C, 0x0D), both.keys)
        // ECM and TCM both answer 010D; the first line wins.
        assertNotNull(rig.client.read(0x0D))
        assertTrue(rig.client.clearDtcs())
        assertEquals(emptyList<Dtc>(), rig.client.readDtcs())
        assertFalse(rig.client.monitorStatus()!!.milOn)
    }

    @Test fun simulatorSpeaksElm327() = SimulatorRig(Profile.C3_KWP).use { rig ->
        val session = rig.session
        val reset = session.command("ATZ")
        assertTrue(reset.raw.startsWith("ATZ\r"))
        assertEquals(listOf("ELM327 v1.5"), reset.lines)
        assertEquals(ElmError.UNKNOWN_COMMAND, session.command("ATXYZ").error)
        assertEquals(listOf("AUTO"), session.command("ATDP").lines)
        val search = session.command("0100", 5_000)
        assertTrue(search.raw.contains("SEARCHING..."))
        assertEquals("41 00 BE 3E B8 13", search.lines.single().trim().take(17))
        assertEquals(listOf("A5"), session.command("ATDPN").lines)
        assertEquals(listOf("AUTO, ISO 14230-4 (KWP FAST)"), session.command("ATDP").lines)
        // Search happens once; later requests answer directly.
        assertFalse(session.command("010D").raw.contains("SEARCHING"))
        assertTrue(session.command("ATE0").ok)
        assertTrue(session.command("ATH1").ok)
        assertTrue(session.command("010D").lines.single().startsWith("83 F1 11 41 0D "))
        assertTrue(session.command("ATS0").ok)
        val compact = session.command("010C").lines.single()
        assertTrue(compact, compact.matches(Regex("84F111410C[0-9A-F]{6}")))
        // 12.4 V before the simulated engine starts, ~14.1 V after.
        assertTrue(session.command("ATRV").lines.single().matches(Regex("1[24]\\.[0-9]V")))
        assertEquals(ElmError.NO_DATA, session.command("010C0D").error)
        assertEquals(ElmError.NO_DATA, session.command("0902").error)
        assertTrue(session.command("ATSP5").ok)
        assertTrue(session.command("ATH0").ok)
        assertEquals(listOf("410D00"), session.command("010D").lines)
    }

    @Test fun simulatorIgnitionOffWithExplicitProtocolFailsBusInit() = SimulatorRig(Profile.IGNITION_OFF).use { rig ->
        assertTrue(rig.session.command("ATSP5").ok)
        assertEquals(ElmError.BUS_INIT_ERROR, rig.session.command("010C").error)
        assertEquals(listOf("5"), rig.session.command("ATDPN").lines)
        assertEquals(listOf("12.2V"), rig.session.command("ATRV").lines)
    }
}
