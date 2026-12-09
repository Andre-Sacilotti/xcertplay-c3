package com.shilapi.xcertplay

import com.shilapi.xcertplay.media.CarPlayTouchMapper
import com.shilapi.xcertplay.ui.dash.strip.StripSide
import org.junit.Assert.*
import org.junit.Test

class CarPlayViewAreasTest {
    @Test fun declaresAllSavedSizesInTheCurrentOrientation() {
        val saved = (1..10).map { (800 + it * 20) to 600 }
        val areas = CarPlayViewAreas.build(1280, 720, saved, 10) { _, _ -> null }
        assertEquals(11, areas.size)
        assertEquals(0, areas.indexFor(1280, 720))
        assertNull(areas.indexFor(720, 1280))
        saved.forEach { (w, h) ->
            assertNotNull(areas.indexFor(w, h))
            assertNull(areas.indexFor(h, w))
        }
        assertFalse(areas.turnsWithScreen)
        assertNull(areas.indexFor(777, 555, true, false))
        assertNotNull(areas.splitScreenRatio)
    }

    @Test fun mixedOrientationsDoNotDeclareALongestEdgeSquare() {
        val areas = CarPlayViewAreas.build(1920, 1080, listOf(1080 to 1920, 1920 to 720), 10) { _, _ -> null }
        assertEquals(1920, areas.widthPixels)
        assertEquals(1080, areas.heightPixels)
        assertEquals(1920, areas.activityWidthPixels)
        assertEquals(1080, areas.activityHeightPixels)
        // A saved portrait size is offered through its landscape swap.
        assertEquals(0, areas.indexFor(1920, 1080))
        assertNotNull(areas.indexFor(1920, 720))
        assertEquals(2, areas.size)

        val portrait = CarPlayViewAreas.build(1080, 1920, listOf(1920 to 1080), 10) { _, _ -> null }
        assertEquals(1, portrait.size)
        assertEquals(1080, portrait.widthPixels)
        assertEquals(1920, portrait.heightPixels)
    }

    @Test fun deduplicatesSizesAndScalesSafeAreaForEachIndex() {
        val areas = CarPlayViewAreas.build(1280, 720, listOf(1280 to 720, 1000 to 720), 5) { w, h ->
            com.shilapi.xcertplay.airplay.SafeAreaRect(20, 20, w - 20, h - 20)
        }
        assertEquals(2, areas.size)
        assertEquals(640, areas.areas[0].widthPixels)
        assertEquals(360, areas.areas[0].heightPixels)
        assertEquals(10, areas.areas[0].safeArea?.left)
        assertEquals(10, areas.areas[1].safeArea?.top)
    }

    @Test fun stripOffDeclaresExactlyThePlainAreas() {
        val saved = listOf(900 to 600, 1024 to 500)
        val plain = CarPlayViewAreas.build(1024, 600, saved, 10) { _, _ -> null }
        val off = CarPlayViewAreas.build(1024, 600, saved, 10, strip = null, stripWidthPixels = 200) { _, _ -> null }
        assertEquals(plain.areas, off.areas)
        assertEquals(plain.toString(), off.toString())
        assertNull(off.stripSide(0))
    }

    @Test fun stripOnDeclaresTheStripAreaFirstAtTheSameSize() {
        val areas = CarPlayViewAreas.build(1024, 600, listOf(900 to 600), 10, StripSide.LEFT, 200) { _, _ -> null }
        assertEquals(3, areas.size)
        // The strip's area is the initial one; the plain area of the same size follows it.
        assertEquals(0, areas.indexFor(1024, 600))
        assertEquals(StripSide.LEFT, areas.stripSide(0))
        assertNull(areas.stripSide(1))
        assertEquals(areas.activitySize(0), areas.activitySize(1))
        assertEquals(areas.areas[1].widthPixels, areas.areas[0].widthPixels)
        assertEquals(areas.areas[1].heightPixels, areas.areas[0].heightPixels)
        // The envelope (and so the stream size) does not change.
        assertEquals(1024, areas.widthPixels)
        assertEquals(600, areas.heightPixels)
        val strip = areas.areas[0]
        assertEquals(200, strip.safeArea?.left)
        assertEquals(0, strip.safeArea?.right)
        assertEquals(false, strip.drawOutsideSafeArea)
        assertEquals(0, areas.areas[1].safeArea?.left)
        assertNull(areas.areas[1].drawOutsideSafeArea)
        assertEquals(200, areas.stripWidthPixels)
    }

    @Test fun stripVariantsSwitchOnlyWithinASize() {
        val areas = CarPlayViewAreas.build(1024, 600, listOf(900 to 600), 10, StripSide.LEFT, 200) { _, _ -> null }
        assertEquals(1, areas.variant(0, null))
        assertEquals(0, areas.variant(1, StripSide.LEFT))
        assertEquals(0, areas.variant(0, StripSide.LEFT))
        // Not declared: the other side, or a strip at a saved size.
        assertNull(areas.variant(0, StripSide.RIGHT))
        val saved = areas.indexFor(900, 600)!!
        assertEquals(2, saved)
        assertNull(areas.variant(saved, StripSide.LEFT))
        assertEquals(saved, areas.variant(saved, null))
        assertEquals(0, areas.baseIndex(1))
        assertEquals(0, areas.baseIndex(0))
        assertEquals(saved, areas.baseIndex(saved))
    }

    @Test fun stripIsNotDeclaredWhereCarPlayWouldBeNarrowerThanTall() {
        val areas = CarPlayViewAreas.build(780, 600, emptyList(), 10, StripSide.LEFT, 200) { _, _ -> null }
        assertEquals(1, areas.size)
        assertNull(areas.stripSide(0))
    }

    @Test fun stripKeepsTheUserSafeAreaAndScale() {
        val areas = CarPlayViewAreas.build(1024, 600, emptyList(), 5, StripSide.RIGHT, 200) { w, h ->
            com.shilapi.xcertplay.airplay.SafeAreaRect(0, 20, w, h - 20)
        }
        val strip = areas.areas[0].safeArea!!
        // Half scale: 512 × 300 stream, 100 px strip column on the right, the user's 10 px margins.
        assertEquals(512, areas.areas[0].widthPixels)
        assertEquals(100, strip.right)
        assertEquals(0, strip.left)
        assertEquals(10, strip.top)
        assertEquals(10, strip.bottom)
        assertEquals(10, areas.areas[1].safeArea?.top)
        assertEquals(0, areas.areas[1].safeArea?.right)
    }

    /**
     * Touch mapping with the strip: the host maps a touch over the frame to the whole stream
     * (the strip's area has the frame's size, so mainAreaPlacement uses the full rectangle) and
     * the phone scales it to the area. The edge of CarPlay's safe area must land on the strip's
     * edge in the video, at any scale and on either side.
     */
    @Test fun touchesOnCarPlayLandOnTheSamePixelsBesideTheStrip() {
        for (tenths in listOf(10, 5)) {
            for (side in StripSide.entries) {
                val areas = CarPlayViewAreas.build(1024, 600, emptyList(), tenths, side, 200) { _, _ -> null }
                assertEquals(1024 to 600, areas.activitySize(0))
                val area = areas.areas[0]
                val safe = area.safeArea!!
                val rect = CarPlayTouchMapper.contentRect(1024, 600, 1024, 600)
                assertArrayEquals(doubleArrayOf(0.0, 0.0, 1024.0, 600.0), rect, 0.0)
                fun streamX(viewX: Double) = (viewX - rect[0]) / rect[2] * area.widthPixels
                val edge = if (side == StripSide.LEFT) 200.0 else 824.0
                val safeEdge = if (side == StripSide.LEFT) safe.left else area.widthPixels - safe.right
                assertEquals("scale $tenths $side", safeEdge.toDouble(), streamX(edge), 1.0)
                // The plain area of the same size maps the same way: switching the strip off
                // moves no touch.
                assertEquals(area.widthPixels, areas.areas[areas.variant(0, null)!!].widthPixels)
            }
        }
    }
}
