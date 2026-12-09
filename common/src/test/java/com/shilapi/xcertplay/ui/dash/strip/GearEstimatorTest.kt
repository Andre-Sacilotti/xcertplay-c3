package com.shilapi.xcertplay.ui.dash.strip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GearEstimatorTest {
    @Test fun eachGearAtItsOwnRatio() {
        GearEstimator.KMH_PER_1000_RPM.forEachIndexed { index, perThousand ->
            assertEquals(index + 1, GearEstimator.gear(perThousand * 2.5, 2500.0))
        }
    }

    @Test fun mockupNumbers() {
        // 63 km/h at 2400 rpm: 26.25 km/h per 1000 rpm, 4th gear.
        assertEquals(4, GearEstimator.gear(63.0, 2400.0))
        assertEquals(5, GearEstimator.gear(110.0, 3300.0))
        assertEquals(1, GearEstimator.gear(15.0, 2000.0))
    }

    @Test fun clutchSlipsAndCoastingAreNoGear() {
        // Between 3rd (20.1) and 4th (26.3): a slipping clutch.
        assertNull(GearEstimator.gear(46.0, 2000.0))
        // Coasting in neutral: idle rpm at speed.
        assertNull(GearEstimator.gear(60.0, 850.0))
        // Stopped.
        assertNull(GearEstimator.gear(2.0, 900.0))
    }

    @Test fun trackerWaitsForAStableRatio() {
        val tracker = GearTracker()
        // The first reading shows at once.
        assertEquals(4, tracker.update(63.0, 2400.0, 0L))
        // A shift: 4th stays through the clutch and until 3rd holds for the stable time.
        assertEquals(4, tracker.update(55.0, 1000.0, 500L))
        assertEquals(4, tracker.update(50.0, 2500.0, 1_000L))
        assertEquals(4, tracker.update(50.0, 2500.0, 2_000L))
        assertEquals(3, tracker.update(50.0, 2500.0, 2_500L))
        // A missing reading is no gear once it lasts.
        assertEquals(3, tracker.update(null, 2500.0, 3_000L))
        assertNull(tracker.update(null, 2500.0, 4_500L))
    }
}
