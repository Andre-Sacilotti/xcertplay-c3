package com.shilapi.xcertplay.ui.dash.strip

import com.shilapi.xcertplay.airplay.SafeAreaRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StripGeometryTest {
    @Test fun headUnitStripIs200Pixels() {
        assertEquals(200, StripGeometry.widthPx(1024, 600, 1f))
        // Same layout on a denser panel: the mockup px scale with the frame.
        assertEquals(400, StripGeometry.widthPx(2048, 1200, 2f))
        // A wider frame does not widen the strip: the height limits the scale.
        assertEquals(200, StripGeometry.widthPx(1280, 600, 1f))
        assertEquals(0, StripGeometry.widthPx(0, 600, 1f))
    }

    @Test fun onlyLandscapeFramesThatKeepCarPlayAtLeastSquare() {
        assertTrue(StripGeometry.eligible(1024, 600, 200))
        assertTrue(StripGeometry.eligible(800, 600, 200))
        assertFalse(StripGeometry.eligible(780, 600, 200))
        assertFalse(StripGeometry.eligible(600, 1024, 200))
        assertFalse(StripGeometry.eligible(1024, 600, 0))
    }

    @Test fun safeRectLeavesTheStripColumnOut() {
        assertEquals(SafeAreaRect(200, 0, 1024, 600), StripGeometry.safeRect(1024, 600, StripSide.LEFT, 200, null))
        assertEquals(SafeAreaRect(0, 0, 824, 600), StripGeometry.safeRect(1024, 600, StripSide.RIGHT, 200, null))
        assertNull(StripGeometry.safeRect(700, 600, StripSide.LEFT, 200, null))
    }

    @Test fun safeRectKeepsTheUserSafeArea() {
        val user = SafeAreaRect(40, 10, 1000, 590)
        // The strip column already covers the user's left margin; the other edges stay.
        assertEquals(SafeAreaRect(200, 10, 1000, 590), StripGeometry.safeRect(1024, 600, StripSide.LEFT, 200, user))
        assertEquals(SafeAreaRect(40, 10, 824, 590), StripGeometry.safeRect(1024, 600, StripSide.RIGHT, 200, user))
        // A user margin wider than the strip wins.
        assertEquals(SafeAreaRect(260, 0, 1024, 600), StripGeometry.safeRect(1024, 600, StripSide.LEFT, 200, SafeAreaRect(260, 0, 1024, 600)))
        // Too little left for CarPlay: no strip area.
        assertNull(StripGeometry.safeRect(1024, 600, StripSide.LEFT, 200, SafeAreaRect(0, 0, 420, 600)))
    }

    @Test fun stripColumnPosition() {
        assertEquals(0, StripGeometry.stripLeft(1024, StripSide.LEFT, 200))
        assertEquals(824, StripGeometry.stripLeft(1024, StripSide.RIGHT, 200))
    }
}
