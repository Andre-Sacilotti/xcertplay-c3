package com.shilapi.xcertplay.obd

import org.junit.Assert.*
import org.junit.Test

class ObdPidsTest {
    private fun decode(pid: Int, vararg bytes: Int): Pair<Double, String> {
        val definition = ObdPids.get(pid)!!
        val data = bytes.copyOf()
        val value = definition.decode(data)!!
        return value to ObdPids.text(definition, data, value)
    }

    @Test fun everyRequiredPidIsDecodable() {
        val required = listOf(
            0x01, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08, 0x09, 0x0A, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F, 0x10, 0x11, 0x13,
            0x14, 0x15, 0x16, 0x17, 0x18, 0x19, 0x1A, 0x1B, 0x1C, 0x1F, 0x21, 0x2C, 0x2D, 0x2E, 0x2F, 0x30, 0x31,
            0x33, 0x3C, 0x42, 0x43, 0x44, 0x45, 0x46, 0x47, 0x49, 0x4A, 0x4C, 0x4D, 0x4E, 0x51, 0x52, 0x5A, 0x5C, 0x5E,
        )
        for (pid in required) {
            val definition = ObdPids.get(pid)
            assertNotNull("PID %02X".format(pid), definition)
            assertTrue(definition!!.namePt.isNotBlank() && definition.nameEn.isNotBlank())
            assertNotNull(definition.decode(IntArray(definition.bytes) { 0x80 }))
        }
        assertEquals(ObdPids.all.map { it.pid }.sorted(), ObdPids.all.map { it.pid })
        assertTrue(ObdPids.all.none { it.pid == ObdPids.BATTERY_VOLTAGE })
        assertEquals("Bateria", ObdPids.get(ObdPids.BATTERY_VOLTAGE)!!.namePt)
        assertNull(ObdPids.get(0x20))
    }

    @Test fun standardFormulasAndPtBrText() {
        assertEquals(1726.0 to "1 726 rpm", decode(0x0C, 0x1A, 0xF8))
        assertEquals(89.0 to "89 °C", decode(0x05, 0x81))
        assertEquals(-40.0 to "-40 °C", decode(0x0F, 0x00))
        assertEquals(62.0 to "62 km/h", decode(0x0D, 0x3E))
        assertEquals(100.0 to "100 %", decode(0x04, 0xFF))
        assertEquals(3.125 to "+3,1 %", decode(0x06, 0x84))
        assertEquals("-3,9 %", decode(0x07, 0x7B).second)
        assertEquals("0,0 %", decode(0x07, 0x80).second)
        assertEquals(13.0 to "13,0°", decode(0x0E, 0x9A))
        assertEquals(300.0 to "300 kPa", decode(0x0A, 0x64))
        assertEquals(4.25 to "4,25 g/s", decode(0x10, 0x01, 0xA9))
        assertEquals(0.45 to "0,45 V", decode(0x14, 0x5A, 0x84))
        assertEquals(300.0 to "5 min 00 s", decode(0x1F, 0x01, 0x2C))
        assertEquals("1 h 01 min", decode(0x1F, 0x0E, 0x4C).second)
        assertEquals(410.0 to "410 °C", decode(0x3C, 0x11, 0x94))
        assertEquals(14.1 to "14,1 V", decode(0x42, 0x37, 0x14))
        assertEquals(1.0 to "λ 1,00", decode(0x44, 0x80, 0x00))
        assertEquals(4.5 to "4,5 L/h", decode(0x5E, 0x00, 0x5A))
        assertEquals("1 h 15 min", decode(0x4E, 0x00, 0x4B).second)
        assertEquals("Malha fechada (sonda lambda)", decode(0x03, 0x02, 0x00).second)
        assertEquals("B1S1, B1S2", decode(0x13, 0x03).second)
        assertEquals("EOBD (Europa)", decode(0x1C, 0x06).second)
        assertEquals("Gasolina", decode(0x51, 0x01).second)
        assertEquals(2.0 to "Luz de injeção acesa, 2 códigos", decode(0x01, 0x82, 0x07, 0x65, 0x00))
        assertEquals("Luz de injeção apagada, 1 código", decode(0x01, 0x01, 0x07, 0x65, 0x05).second)
        assertEquals("14,1 V", ObdPids.get(ObdPids.BATTERY_VOLTAGE)!!.format(14.1))
        assertArrayEquals(intArrayOf(0x30, 0x70), ObdPids.voltageBytes(12.4))
    }

    @Test fun numbersUseDecimalCommaAndSpacedThousands() {
        assertEquals("2 150", ObdPids.number(2150.0, 0))
        assertEquals("1 234 567,5", ObdPids.number(1234567.5, 1))
        assertEquals("999", ObdPids.number(999.4, 0))
        assertEquals("0,0", ObdPids.number(-0.04, 1))
        assertEquals("-12,3", ObdPids.number(-12.34, 1))
        assertEquals("+3,1", ObdPids.signed(3.125, 1))
        assertEquals("0,0", ObdPids.signed(0.01, 1))
    }

    @Test fun supportedBitmapCoversBasePlusOneToBasePlus32() {
        // The classic example reply "41 00 BE 1F A8 13".
        val expected = setOf(0x01, 0x03, 0x04, 0x05, 0x06, 0x07, 0x0C, 0x0D, 0x0E, 0x0F, 0x10, 0x11, 0x13, 0x15, 0x1C, 0x1F, 0x20)
        assertEquals(expected, ObdPids.parseSupported(0x00, intArrayOf(0xBE, 0x1F, 0xA8, 0x13)))
        assertEquals(setOf(0x41, 0x60), ObdPids.parseSupported(0x40, intArrayOf(0x80, 0x00, 0x00, 0x01)))
        assertEquals(emptySet<Int>(), ObdPids.parseSupported(0x20, intArrayOf(0, 0, 0, 0)))
    }
}
