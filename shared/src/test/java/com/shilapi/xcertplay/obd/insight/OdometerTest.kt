package com.shilapi.xcertplay.obd.insight

import org.junit.Assert.*
import org.junit.Test

class OdometerTest {
    private fun Feed.odometer() = snapshot().odometerKm!!

    private fun Feed.tripKm() = snapshot().currentTrip!!.distanceKm

    @Test fun unknownUntilTypedThenFollowsTheIntegratedDistance() {
        val feed = Feed()
        feed.drive(60, kmh = 60.0)
        assertNull(feed.snapshot().odometerKm)
        feed.insights.setOdometer(10_000.0, feed.now)
        assertEquals(10_000.0, feed.odometer(), 0.0)
        val before = feed.tripKm()
        feed.drive(60, kmh = 60.0)
        assertEquals(10_000.0 + feed.tripKm() - before, feed.odometer(), 1e-9)
    }

    @Test fun closeRatioRefinesTheSpeedCorrection() {
        val feed = Feed()
        feed.insights.setOdometer(10_000.0, feed.now)
        feed.drive(3_600, kmh = 100.0, stepMillis = 5_000)
        val driven = feed.tripKm()
        assertEquals(99.86, driven, 0.01)
        // The dashboard shows 4 % more: OBD speed reads low, and the app saw the whole way.
        feed.insights.setOdometer(10_000.0 + driven * 1.04, feed.now)
        assertEquals(1.04, feed.insights.settings.speedCorrection, 1e-9)
        assertEquals(1.04, feed.snapshot().speedCorrection, 1e-9)
        assertEquals(10_000.0 + driven * 1.04, feed.odometer(), 1e-9)
        // From now on the same OBD speed covers 4 % more road.
        val before = feed.tripKm()
        feed.drive(360, kmh = 100.0)
        // The first 5 s bridge the old speed (100) and the corrected one (104).
        assertEquals((100.0 + 104.0) / 2 * 5 / 3_600 + 104.0 * 359 / 3_600, feed.tripKm() - before, 1e-6)
        assertEquals(104.0, feed.snapshot().currentTrip!!.maxSpeedKmh, 1e-9)
    }

    @Test fun farRatioOnlyReanchors() {
        val feed = Feed(CarInsights(InsightSettings(speedCorrection = 1.02)))
        feed.insights.setOdometer(10_000.0, feed.now)
        feed.drive(2_160, kmh = 100.0, stepMillis = 5_000)
        val driven = feed.tripKm()
        assertTrue(driven > 50)
        // 300 km on the dashboard: the car went places without the app.
        feed.insights.setOdometer(10_300.0, feed.now)
        assertEquals(1.02, feed.insights.settings.speedCorrection, 0.0)
        assertEquals(10_300.0, feed.odometer(), 0.0)
        // Too little distance since the last anchor to judge: re-anchor only.
        feed.drive(600, kmh = 100.0, stepMillis = 5_000)
        feed.insights.setOdometer(feed.odometer() + 1.0, feed.now)
        assertEquals(1.02, feed.insights.settings.speedCorrection, 0.0)
    }

    @Test fun ratioWindowBoundaries() {
        for ((ratio, accepted) in listOf(0.92 to false, 0.94 to true, 1.06 to true, 1.08 to false)) {
            val feed = Feed()
            feed.insights.setOdometer(0.0, feed.now)
            feed.drive(1_800, kmh = 120.0, stepMillis = 5_000)
            val driven = feed.tripKm()
            feed.insights.setOdometer(driven * ratio, feed.now)
            assertEquals("ratio $ratio", if (accepted) ratio else 1.0, feed.insights.settings.speedCorrection, 1e-9)
        }
    }
}
