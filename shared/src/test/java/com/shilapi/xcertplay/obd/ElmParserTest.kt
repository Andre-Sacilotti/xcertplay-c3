package com.shilapi.xcertplay.obd

import org.junit.Assert.*
import org.junit.Test

class ElmParserTest {
    @Test fun stripsEchoSearchingBusInitNulsAndBlankLines() {
        assertEquals(listOf("41 00 BE 3E B8 11") to null, ElmParser.parse("0100", "0100\rSEARCHING...\r41 00 BE 3E B8 11 \r\r"))
        assertEquals(listOf("41 0C 1A F8") to null, ElmParser.parse("010C", "BUS INIT: ...OK\r41 0C 1A F8\r\r"))
        assertEquals(listOf("41 0C 1A F8") to null, ElmParser.parse("010C", "BUS INIT: ...OK41 0C 1A F8\r\r"))
        assertEquals(listOf("410C1AF8") to null, ElmParser.parse("010C", "\u0000410C1AF8\r\n\r\n\u0000"))
        assertEquals(listOf("ELM327 v1.5") to null, ElmParser.parse("ATZ", "ATZ\r\r\rELM327 v1.5\r\r"))
        // Echo with different spacing and case still counts as echo.
        assertEquals(listOf("OK") to null, ElmParser.parse("ATE0", "at e0\rOK\r\r"))
        // Only the first line can be echo: a reply equal to the command later is kept.
        assertEquals(listOf("41 00 BE 3E B8 11", "41 00 BE 3E B8 11") to null,
            ElmParser.parse("0100", "41 00 BE 3E B8 11\r41 00 BE 3E B8 11\r\r"))
    }

    @Test fun mapsEveryAdapterErrorText() {
        val cases = mapOf(
            "NO DATA" to ElmError.NO_DATA,
            "NODATA" to ElmError.NO_DATA,
            "?" to ElmError.UNKNOWN_COMMAND,
            "UNABLE TO CONNECT" to ElmError.UNABLE_TO_CONNECT,
            "BUS INIT: ...ERROR" to ElmError.BUS_INIT_ERROR,
            "BUS INIT: ERROR" to ElmError.BUS_INIT_ERROR,
            "BUS ERROR" to ElmError.BUS_ERROR,
            "FB ERROR" to ElmError.BUS_ERROR,
            "CAN ERROR" to ElmError.CAN_ERROR,
            "41 0C 1A <DATA ERROR" to ElmError.DATA_ERROR,
            "DATA ERROR" to ElmError.DATA_ERROR,
            "<RX ERROR" to ElmError.DATA_ERROR,
            "BUFFER FULL" to ElmError.BUFFER_FULL,
            "STOPPED" to ElmError.STOPPED,
            "ERROR" to ElmError.OTHER,
            "ERR94" to ElmError.OTHER,
            "LV RESET" to ElmError.OTHER,
        )
        for ((text, error) in cases) {
            val (lines, parsed) = ElmParser.parse("0100", "$text\r\r")
            assertEquals(text, error, parsed)
            assertTrue(text, lines.isEmpty())
        }
        assertEquals(emptyList<String>() to ElmError.UNABLE_TO_CONNECT, ElmParser.parse("0100", "0100\rSEARCHING...\rUNABLE TO CONNECT\r\r"))
        // Payload that merely contains error-ish letters is not an error.
        assertNull(ElmParser.errorOf("OBDII to RS232 Interpreter"))
        assertNull(ElmParser.errorOf("41 0D 3C"))
    }

    @Test fun keepsGoodLinesNextToAnErrorLine() {
        val (lines, error) = ElmParser.parse("010C", "41 0C 1A F8\r41 0C 1A <DATA ERROR\r\r")
        assertEquals(listOf("41 0C 1A F8"), lines)
        assertEquals(ElmError.DATA_ERROR, error)
    }

    @Test fun hexWithOrWithoutSpaces() {
        assertArrayEquals(intArrayOf(0x41, 0x0C, 0x1A, 0xF8), ElmParser.hexBytes("41 0C 1A F8"))
        assertArrayEquals(intArrayOf(0x41, 0x0C, 0x1A, 0xF8), ElmParser.hexBytes("410C1AF8"))
        assertArrayEquals(intArrayOf(0x41, 0x0C), ElmParser.hexBytes(" 41 0c "))
        assertNull(ElmParser.hexBytes("410"))
        assertNull(ElmParser.hexBytes("ELM327"))
        assertNull(ElmParser.hexBytes(""))
    }

    @Test fun messagesSplitPerEcuAndAssembleIsoTp() {
        val twoEcus = ElmParser.messages(listOf("41 0D 3C", "410D3D"))
        assertEquals(2, twoEcus.size)
        assertArrayEquals(intArrayOf(0x41, 0x0D, 0x3D), twoEcus[1])

        // 0x13 = 19 bytes; the last frame carries one byte of padding that must be cut.
        val calibration = ElmParser.messages(listOf("013", "0: 49 04 01 53 49 4D", "1: 43 41 4C 2D 43 41 4E", "2: 2D 30 30 30 30 31 AA"))
        assertEquals(1, calibration.size)
        assertEquals(19, calibration[0].size)
        assertEquals(0x31, calibration[0].last())

        val compact = ElmParser.messages(listOf("00A", "0:430401710420", "1:41238123AAAAAA"))
        assertArrayEquals(intArrayOf(0x43, 0x04, 0x01, 0x71, 0x04, 0x20, 0x41, 0x23, 0x81, 0x23), compact[0])

        // ISO-TP from one ECU followed by a single frame from another.
        val mixed = ElmParser.messages(listOf("008", "0: 43 03 01 71 04 20", "1: 03 00 AA AA AA AA AA", "43 00"))
        assertEquals(2, mixed.size)
        assertEquals(8, mixed[0].size)
        assertArrayEquals(intArrayOf(0x43, 0x00), mixed[1])
    }
}
