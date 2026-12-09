package com.shilapi.xcertplay.car

import com.shilapi.xcertplay.obd.ObdPids
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.math.sin

class TrackMathTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun distances() {
        // One minute of latitude is a nautical mile.
        assertEquals(1_852.0, TrackMath.distanceMeters(-23.0, -46.0, -23.0 + 1.0 / 60, -46.0), 5.0)
        // 0.0111° north and 0.022° west at 23.5° S: 1 234 m by 2 243 m.
        assertEquals(2_560.0, TrackMath.distanceMeters(-23.5503, -46.6339, -23.5614, -46.6559), 10.0)
        assertEquals(0.0, TrackMath.distanceMeters(-23.5, -46.6, -23.5, -46.6), 0.0)
    }

    @Test fun csvRoundTripSkipsDamagedLines() {
        val points = listOf(TrackPoint(1_000L, -23.550312, -46.633901, 42.5), TrackPoint(3_000L, -23.5504, -46.6340, null))
        val text = TrackMath.format(points)
        assertTrue(text.startsWith("t,lat,lon,speed\n1000,-23.550312,-46.633901,42.5\n"))
        assertEquals(points, TrackMath.parse(text))
        assertEquals(points, TrackMath.parse(text + "garbage\n5000,abc,1,2\n6000,91.0,0.0,1\n\n"))
    }

    @Test fun straightLineKeepsItsEnds() {
        val line = (0..1_000).map { TrackPoint(it * 2_000L, -23.5 + it * 0.0001, -46.6, 50.0) }
        val kept = TrackMath.simplify(line, 200)
        assertEquals(listOf(line.first(), line.last()), kept)
    }

    @Test fun wigglyTrackFitsTheBudgetAndKeepsTheCorners() {
        // A 90° turn: east for 500 points, then north for 500.
        val east = (0 until 500).map { TrackPoint(it * 2_000L, -23.5, -46.6 + it * 0.0001, 40.0) }
        val north = (1..500).map { TrackPoint((500 + it) * 2_000L, -23.5 + it * 0.0001, -46.6 + 499 * 0.0001, 40.0) }
        val corner = TrackMath.simplify(east + north, 200)
        assertEquals(3, corner.size)
        assertEquals(east.last(), corner[1])

        // A winding road of 5 000 fixes still ends with at most 200, first and last kept.
        val winding = (0 until 5_000).map { i -> TrackPoint(i * 2_000L, -23.5 + i * 0.00005, -46.6 + 0.002 * sin(i / 40.0), 60.0) }
        val kept = TrackMath.simplify(winding, 200)
        assertTrue("${kept.size}", kept.size in 20..200)
        assertEquals(winding.first(), kept.first())
        assertEquals(winding.last(), kept.last())
        assertEquals(kept.sortedBy { it.atMillis }, kept)
        assertEquals(winding.take(150), TrackMath.simplify(winding.take(150), 200))
    }

    @Test fun placeNamesMatchWithin150Metres() {
        val file = temp.root.resolve("places.txt")
        val names = PlaceNames(file)
        assertNull(names.nameNear(-23.55, -46.63))
        names.setName(-23.5500, -46.6300, "Casa")
        names.setName(-23.5600, -46.6300, "Trabalho\tnovo")
        // ~100 m away still counts; ~200 m does not.
        assertEquals("Casa", names.nameNear(-23.5509, -46.6300))
        assertNull(names.nameNear(-23.5518, -46.6300))
        assertEquals("Trabalho novo", names.nameNear(-23.5600, -46.6301))
        // Renaming nearby replaces; a blank name removes.
        names.setName(-23.5501, -46.6301, "Minha casa")
        assertEquals(listOf("Trabalho novo", "Minha casa"), names.all().map { it.name })
        val reloaded = PlaceNames(file)
        assertEquals("Minha casa", reloaded.nameNear(-23.55, -46.63))
        reloaded.setName(-23.5600, -46.6300, " ")
        assertEquals(listOf("Minha casa"), PlaceNames(file).all().map { it.name })
    }

    @Test fun markCsvHasAColumnPerValue() {
        val samples = listOf(
            CarInsightsHost.MetricSample(10_000L, mapOf(0x0C to 850f, 0x0D to 0f)),
            CarInsightsHost.MetricSample(11_000L, mapOf(0x0C to 1_200.5f, 0x0D to 8f, 0x05 to 91f, ObdPids.BATTERY_VOLTAGE to 14.1f)),
        )
        val lines = MarkCsv.format(samples).trimEnd().lines()
        val header = lines[0].split(',')
        assertEquals("epoch_ms", header[0])
        assertEquals("offset_s", header[1])
        assertEquals(listOf(0x0D, 0x0C, 0x05, ObdPids.BATTERY_VOLTAGE).map(MarkCsv::columnName), header.drop(2))
        assertTrue(header[2], header[2].startsWith("0d_"))
        assertEquals("10000,-1.0,0.00,850.00,,", lines[1])
        assertEquals("11000,0.0,8.00,1200.50,91.00,14.10", lines[2])
        assertEquals(3, lines.size)
    }
}
