package com.shilapi.xcertplay.car

import com.shilapi.xcertplay.ui.dash.refuel.KEY_BACK
import com.shilapi.xcertplay.ui.dash.refuel.RefuelDraft
import com.shilapi.xcertplay.ui.dash.refuel.RefuelField
import com.shilapi.xcertplay.ui.dash.refuel.RefuelFormState
import com.shilapi.xcertplay.ui.dash.refuel.typeKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.GZIPInputStream

class RefuelLogicTest {
    private fun type(start: String, keys: String, decimals: Int = 2, maxDigits: Int = 5) =
        keys.fold(start) { text, c -> typeKey(text, if (c == '<') KEY_BACK else c.toString(), decimals, maxDigits) }

    @Test
    fun keypadTyping() {
        assertEquals("170,11", type("", "170,11"))
        assertEquals("170,11", type("", "170,119"))
        assertEquals("0,5", type("", ",5"))
        assertEquals("7", type("", "07"))
        assertEquals("17", type("", "170<"))
        assertEquals("12,3", type("", "12,,3"))
        assertEquals("999", type("", "9999", maxDigits = 3))
    }

    private fun RefuelFormState.typeInto(field: RefuelField, keys: String) {
        focus = field
        keys.forEach { press(it.toString()) }
    }

    @Test
    fun anyTwoValuesGiveTheThird() {
        val form = RefuelFormState(RefuelDraft())
        form.typeInto(RefuelField.LITERS, "40,6")
        assertNull(form.computed)
        form.typeInto(RefuelField.TOTAL, "170,11")
        assertEquals(RefuelField.PER_LITER, form.computed)
        assertEquals(4.19, form.value(RefuelField.PER_LITER)!!, 0.005)
        assertTrue(form.canSave)

        // Typing the calculated one makes the oldest typed value the calculated one.
        form.typeInto(RefuelField.PER_LITER, "4,2")
        assertEquals(RefuelField.LITERS, form.computed)
        assertEquals("", form.text(RefuelField.LITERS))
        assertEquals(170.11 / 4.2, form.value(RefuelField.LITERS)!!, 1e-9)

        // Clearing a source leaves one typed value: nothing calculated, nothing to save.
        form.focus = RefuelField.TOTAL
        repeat(6) { form.press(KEY_BACK) }
        assertNull(form.computed)
        assertFalse(form.canSave)
    }

    @Test
    fun implausibleNumbersCannotBeSaved() {
        val form = RefuelFormState(RefuelDraft())
        form.typeInto(RefuelField.LITERS, "400")
        form.typeInto(RefuelField.TOTAL, "170")
        assertFalse(form.canSave)
    }

    @Test
    fun draftSurvivesTheRoundTrip() {
        val form = RefuelFormState(RefuelDraft(station = "Posto"))
        form.typeInto(RefuelField.LITERS, "40,6")
        form.typeInto(RefuelField.TOTAL, "170,11")
        val again = RefuelFormState(form.toDraft())
        assertEquals(RefuelField.PER_LITER, again.computed)
        assertEquals("Posto", again.station)
        assertEquals(form.value(RefuelField.PER_LITER)!!, again.value(RefuelField.PER_LITER)!!, 1e-12)
    }

    @Test
    fun nearestStation() {
        val table = FuelStations.parse(
            sequenceOf(
                "# comment",
                "-2355000\t-4663000\tPosto A",
                "-2355040\t-4663000\tPosto B",
                "-2360000\t-4670000\t",
                "garbage",
            ),
        )
        assertEquals(3, table.size)
        // 0.0001° of latitude is ~11 m: B is 44 m south of A.
        val near = table.nearest(-23.55035, -46.63, maxMeters = 60.0)
        assertEquals("Posto B", near?.name)
        assertEquals(5.6, near!!.distanceMeters, 0.5)
        assertNull(table.nearest(-23.56, -46.63, maxMeters = 60.0))
        // Unnamed stations still count, with an empty name.
        assertEquals("", table.nearest(-23.6, -46.7, maxMeters = 10.0)?.name)
    }

    @Test
    fun bundledTableReads() {
        val asset = File("src/main/assets/${FuelStations.ASSET}")
        if (!asset.exists()) return
        val table = GZIPInputStream(asset.inputStream()).bufferedReader().useLines(FuelStations::parse)
        assertTrue("stations: ${table.size}", table.size > 20_000)
        assertNotNull(table.nearest(-23.5505, -46.6333, maxMeters = 3_000.0))
    }
}
