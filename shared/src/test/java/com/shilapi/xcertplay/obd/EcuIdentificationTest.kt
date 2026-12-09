package com.shilapi.xcertplay.obd

import com.shilapi.xcertplay.obd.ElmSimulator.Profile
import org.junit.Assert.*
import org.junit.Test

class EcuIdentificationTest {
    @Test fun c3AnswersWhenAddressedPhysicallyAndTheLinkIsRestored() = SimulatorRig(Profile.C3_KWP).use { rig ->
        assertTrue(rig.client.initialize().ok)
        val result = EcuIdentification.read(rig.client, 5_000L)
        assertFalse(result.restoreFailed)
        val identity = result.identity
        assertEquals(0x11, identity.address)
        assertEquals(5_000L, identity.readAtMillis)
        // Functional requests are refused; the physical ones answer.
        val functional = identity.answers.filter { it.addressing == "funcional" }
        assertEquals(listOf("1A 80", "21 80"), functional.map { it.request })
        assertTrue(functional.all { it.data == null && it.refusal!!.startsWith("7F") && "não suportado" in it.refusal!! })
        val physical = identity.positive.associate { it.request to it.text }
        assertEquals("SIM0261S00000 · SIM1037000000", physical["1A 80"])
        assertEquals("SIMHW00000", physical["1A 91"])
        assertEquals("96SIM00000 · SIMSUPPLIER", physical["21 80"])
        assertEquals("física 11", identity.positive.first().addressing)
        assertTrue(identity.answers.single { it.request == "1A 87" }.refusal!!.contains("7F 1A 12"))
        // OBD polling works afterwards with the usual framing.
        assertNotNull(rig.client.read(0x0C))
        assertNotNull(rig.client.read(0x05))
        val report = identity.report("test")
        assertTrue(report, report.contains("endereço=11"))
        assertTrue(report, report.contains("física 11 1A 80: \"SIM0261S00000 · SIM1037000000\""))
    }

    @Test fun onlyReadRequestsAreAccepted() = SimulatorRig(Profile.C3_KWP).use { rig ->
        for (refused in listOf("04", "1001", "10C0", "2701", "3001", "3101", "3B01", "14FF00", "0800", "ATZ", "ATSP0", "ATSH8110F1 0400")) {
            assertThrows(refused, IllegalArgumentException::class.java) { rig.client.readOnly(refused) }
        }
        assertTrue(rig.client.readOnly("ATH0").ok)
    }

    @Test fun readableKeepsTextRunsElseHex() {
        assertEquals("ABC · DEFG", EcuIdentification.readable(intArrayOf(0x41, 0x42, 0x43, 0x00, 0x44, 0x45, 0x46, 0x47)))
        assertEquals("01 02 FF", EcuIdentification.readable(intArrayOf(0x01, 0x02, 0xFF)))
    }
}
