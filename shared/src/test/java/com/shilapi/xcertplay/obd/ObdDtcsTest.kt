package com.shilapi.xcertplay.obd

import org.junit.Assert.*
import org.junit.Test

class ObdDtcsTest {
    private fun codes(lines: List<String>, isCan: Boolean, mode: Int = 3) = ObdDtcs.parse(lines, isCan, mode).map { it.code }

    @Test fun codeLetterAndDigitsComeFromTheTwoBytes() {
        assertEquals("P0133", ObdDtcs.code(0x01, 0x33))
        assertEquals("C0123", ObdDtcs.code(0x41, 0x23))
        assertEquals("B0123", ObdDtcs.code(0x81, 0x23))
        assertEquals("U0100", ObdDtcs.code(0xC1, 0x00))
        assertEquals("P3456", ObdDtcs.code(0x34, 0x56))
        assertEquals("P2A0F", ObdDtcs.code(0x2A, 0x0F))
    }

    @Test fun kLineHasNoCountAndPadsWithZeros() {
        assertEquals(listOf("P0480"), codes(listOf("43 04 80 00 00 00 00"), isCan = false))
        assertEquals(listOf("P0480"), codes(listOf("43048000000000"), isCan = false))
        assertEquals(emptyList<String>(), codes(listOf("43 00 00 00 00 00 00"), isCan = false))
        // Four codes need two frames; the second is padded.
        assertEquals(listOf("P0133", "P0200", "P0420", "P0171"),
            codes(listOf("43 01 33 02 00 04 20", "43 01 71 00 00 00 00"), isCan = false))
        assertEquals(listOf("P0300"), codes(listOf("47 03 00 00 00 00 00"), isCan = false, mode = 7))
        // Mode 03 lines are ignored when parsing mode 07 and vice versa.
        assertEquals(emptyList<String>(), codes(listOf("43 04 80 00 00 00 00"), isCan = false, mode = 7))
    }

    @Test fun canHasACountAndMayComeFromSeveralEcus() {
        assertEquals(listOf("P0171", "P0420"), codes(listOf("43 02 01 71 04 20"), isCan = true))
        assertEquals(listOf("P0171", "P0420"), codes(listOf("43 02 01 71 04 20", "43 00"), isCan = true))
        assertEquals(emptyList<String>(), codes(listOf("43 00"), isCan = true))
        assertEquals(listOf("P0300"), codes(listOf("47 01 03 00"), isCan = true, mode = 7))
        // Multi-frame: the count stops parsing before the padding bytes.
        assertEquals(listOf("P0171", "P0420", "C0123", "B0123"),
            codes(listOf("00A", "0: 43 04 01 71 04 20", "1: 41 23 81 23 AA AA AA"), isCan = true))
        assertEquals(listOf("P0171", "P0420", "P0300"),
            codes(listOf("008", "0: 43 03 01 71 04 20", "1: 03 00 00 00 00 00 00"), isCan = true))
    }

    @Test fun descriptionsAreGenericAndInPortuguese() {
        assertTrue(Dtc("P0480").description!!.contains("ventoinha", ignoreCase = true))
        assertTrue(Dtc("P0171").description!!.contains("pobre"))
        assertTrue(Dtc("p0420").description!!.contains("Catalisador"))
        assertNotNull(Dtc("P0178").description)
        assertNotNull(Dtc("P0179").description)
        // Manufacturer-specific codes have no generic meaning.
        assertNull(Dtc("P1336").description)
        val required = listOf(
            "P0105", "P0106", "P0107", "P0108", "P0110", "P0112", "P0113", "P0115", "P0117", "P0118", "P0120",
            "P0121", "P0122", "P0123", "P0130", "P0131", "P0132", "P0133", "P0134", "P0135", "P0136", "P0141",
            "P0171", "P0172", "P0300", "P0301", "P0302", "P0303", "P0304", "P0325", "P0326", "P0327", "P0328",
            "P0335", "P0340", "P0400", "P0401", "P0420", "P0440", "P0442", "P0443", "P0480", "P0481", "P0482",
            "P0483", "P0500", "P0501", "P0505", "P0506", "P0507", "P0560", "P0561", "P0562", "P0563", "P0600",
            "P0601", "P0602", "P0603", "P0604", "P0605", "P0606",
        )
        for (code in required) assertNotNull(code, ObdDtcs.describe(code))
    }

    @Test fun vinFromKLineMessagesAndFromCanIsoTp() {
        val kLine = listOf(
            "49 02 01 00 00 00 31", "49 02 02 44 34 47 50", "49 02 03 30 30 52 35", "49 02 04 35 42 31 32", "49 02 05 33 34 35 36",
        )
        assertEquals("1D4GP00R55B123456", VehicleInfoParser.parse(ElmParser.messages(kLine), 0x02, isCan = false, itemLength = 17))
        // Order on the wire does not matter; the sequence byte does.
        assertEquals("1D4GP00R55B123456", VehicleInfoParser.parse(ElmParser.messages(kLine.reversed()), 0x02, isCan = false, itemLength = 17))

        val can = listOf("014", "0: 49 02 01 31 44 34", "1: 47 50 30 30 52 35 35", "2: 42 31 32 33 34 35 36")
        assertEquals("1D4GP00R55B123456", VehicleInfoParser.parse(ElmParser.messages(can), 0x02, isCan = true, itemLength = 17))
        val compact = listOf("014", "0:490201314434", "1:47503030523535", "2:42313233343536")
        assertEquals("1D4GP00R55B123456", VehicleInfoParser.parse(ElmParser.messages(compact), 0x02, isCan = true, itemLength = 17))
        // Without a protocol hint, one long message is recognised as the CAN layout.
        assertEquals("1D4GP00R55B123456", VehicleInfoParser.parse(ElmParser.messages(can), 0x02, isCan = false, itemLength = 17))

        val twoCalibrations = listOf("023", "0: 49 04 02 41 42 43", "1: 00 00 00 00 00 00 00", "2: 00 00 00 00 00 00 58",
            "3: 59 5A 00 00 00 00 00", "4: 00 00 00 00 00 00 00", "5: 00 AA AA AA AA AA AA")
        assertEquals("ABC, XYZ", VehicleInfoParser.parse(ElmParser.messages(twoCalibrations), 0x04, isCan = true, itemLength = 16))
        assertNull(VehicleInfoParser.parse(ElmParser.messages(listOf("41 0C 1A F8")), 0x02, isCan = true, itemLength = 17))
    }
}
