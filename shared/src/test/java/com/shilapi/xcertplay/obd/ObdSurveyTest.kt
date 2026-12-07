package com.shilapi.xcertplay.obd

import com.shilapi.xcertplay.obd.ElmSimulator.Profile
import org.junit.Assert.*
import org.junit.Test
import java.util.Collections

class ObdSurveyTest {
    private val progress: MutableList<String> = Collections.synchronizedList(ArrayList())

    @Test fun c3SurveyDescribesTheCar() = SimulatorRig(Profile.C3_KWP).use { rig ->
        val result = ObdSurvey(rig.client, { rig.logs.add(it) }, { progress.add(it) }).run(throughputSeconds = 1)
        assertTrue(result.error, result.ok)
        assertNull(result.error)
        assertEquals("ELM327 v1.5", result.adapter)
        assertEquals("OBDII to RS232 Interpreter", result.adapterDescription)
        assertEquals("5", result.protocol!!.number)
        assertTrue(result.voltage!! in 12.0..14.5)
        assertEquals(SimulatorRig.C3_PIDS, result.supported)
        val decodable = SimulatorRig.C3_PIDS.filter { ObdPids.get(it) != null }.toSet()
        assertEquals(decodable, result.readings.map { it.pid }.toSet())
        assertEquals(emptyList<Int>(), result.failedPids)
        assertEquals(listOf(Dtc("P0480")), result.storedDtcs)
        assertEquals(emptyList<Dtc>(), result.pendingDtcs)
        assertEquals(1, result.monitor!!.dtcCount)
        assertEquals(emptyMap<String, String>(), result.vehicleInfo)
        assertTrue(result.readsPerSecond!! > 1.0)
        assertFalse(result.multiPidWorks)

        // Every one of the ten steps was announced, in Portuguese.
        for (step in 1..10) assertTrue("step $step", progress.any { it.startsWith("$step/10 ") })
        val report = rig.logs.filter { it.startsWith("obd: survey: ") }
        assertTrue(report.any { it.contains("supported (30)") })
        assertTrue(report.any { it.contains("stored DTCs: P0480") })
        assertTrue(report.any { it.contains("multi-PID 010C0D works=false") && it.contains("NO_DATA") })
        assertTrue(report.any { it.contains("throughput:") && it.contains("reads/s") })
        // The survey is read-only: the stored code is still there.
        assertEquals(listOf(Dtc("P0480")), rig.client.readDtcs())
    }

    @Test fun canSurveyFindsVinAndMultiPid() = SimulatorRig(Profile.GENERIC_CAN).use { rig ->
        val result = ObdSurvey(rig.client, { rig.logs.add(it) }).run(throughputSeconds = 1)
        assertTrue(result.error, result.ok)
        assertNull(result.adapterDescription)
        assertTrue(result.protocol!!.isCan)
        assertEquals(SimulatorRig.CAN_PIDS, result.supported)
        assertEquals(emptyList<Int>(), result.failedPids)
        assertTrue(result.readings.any { it.pid == 0x52 })
        assertTrue(result.readings.none { it.pid == 0x41 || it.pid == 0x60 })
        assertEquals(listOf(Dtc("P0171"), Dtc("P0420")), result.storedDtcs)
        assertTrue(result.monitor!!.milOn)
        assertEquals("TESTVEH0123456789", result.vehicleInfo["vin"])
        assertTrue(result.multiPidWorks)
        assertTrue(result.readsPerSecond!! > 1.0)
        assertTrue(rig.logs.any { it.startsWith("obd: survey: supported but not decoded here: 41") })
    }

    @Test fun ignitionOffSurveyStopsAfterInitButReadsTheBattery() = SimulatorRig(Profile.IGNITION_OFF).use { rig ->
        val result = ObdSurvey(rig.client, { rig.logs.add(it) }, { progress.add(it) }).run(throughputSeconds = 1)
        assertFalse(result.ok)
        assertTrue(result.error!!.contains("ignição"))
        assertEquals("ELM327 v1.5", result.adapter)
        assertEquals(12.2, result.voltage!!, 0.001)
        assertTrue(result.supported.isEmpty())
        assertNull(result.storedDtcs)
        assertTrue(rig.logs.any { it.startsWith("obd: survey: init failed") && it.contains("UNABLE TO CONNECT") })
        assertTrue(progress.last().startsWith("Levantamento interrompido"))
    }
}
