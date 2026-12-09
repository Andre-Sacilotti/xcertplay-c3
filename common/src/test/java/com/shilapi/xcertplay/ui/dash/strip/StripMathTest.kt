package com.shilapi.xcertplay.ui.dash.strip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StripMathTest {
    @Test fun rangeMarginNarrowsWithCalibration() {
        // The mockup: ~230 km, ±15 km once three refuels calibrated the model.
        assertEquals(15, StripMath.rangeMarginKm(230.0, 3, tankKnown = true))
        assertEquals(20, StripMath.rangeMarginKm(230.0, 2, tankKnown = true))
        assertEquals(30, StripMath.rangeMarginKm(230.0, 1, tankKnown = true))
        assertEquals(45, StripMath.rangeMarginKm(230.0, 0, tankKnown = true))
        assertEquals(60, StripMath.rangeMarginKm(230.0, 5, tankKnown = false))
        // Never under 5 km.
        assertEquals(5, StripMath.rangeMarginKm(20.0, 3, tankKnown = true))
    }

    @Test fun bucketsAverageAndLeaveGaps() {
        val now = 600_000L
        val samples = listOf(
            0L to 10f, 5_000L to 20f, // first bucket (0–10 s)
            595_000L to 30f, // last bucket
            -1_000L to 99f, // before the window
        )
        val buckets = StripMath.buckets(samples, now)
        assertEquals(StripMath.BUCKETS, buckets.size)
        assertEquals(15f, buckets.first()!!, 0.001f)
        assertEquals(30f, buckets.last()!!, 0.001f)
        assertNull(buckets[30])
    }

    @Test fun trendCountsFromWhenTheValueLeftItsFloor() {
        val step = 10_000L // 60 buckets over 10 min
        // Flat at 92 for 7 min, then up to 108 over the last 3 min (the mockup's "Subindo há 3 min").
        val values = List(60) { i -> if (i < 42) 92f else 92f + (i - 41) * (16f / 18f) }
        val trend = StripMath.trend(values, step, 0.5f)
        assertEquals(1, trend.direction)
        assertEquals(3, trend.minutes)
    }

    @Test fun trendFallingAndSteady() {
        val step = 10_000L
        val falling = List(60) { i -> if (i < 24) 14.1f else 14.1f - (i - 23) * (2f / 36f) }
        val down = StripMath.trend(falling, step, 0.08f)
        assertEquals(-1, down.direction)
        assertEquals(6, down.minutes)
        val noisy = List(60) { i -> 90f + if (i % 2 == 0) 0.3f else -0.3f }
        assertEquals(0, StripMath.trend(noisy, step, 0.5f).direction)
        assertEquals(0, StripMath.trend(listOf(null, 90f), step, 0.5f).direction)
    }

    @Test fun trendSkipsGaps() {
        val step = 10_000L
        val values = MutableList<Float?>(60) { i -> if (i < 48) 92f else 92f + (i - 47) * 1.2f }
        for (i in 50..53) values[i] = null
        val trend = StripMath.trend(values, step, 0.5f)
        assertEquals(1, trend.direction)
        assertEquals(2, trend.minutes)
    }

    @Test fun horsepowerFromLoadAndRpm() {
        // 42 % load at 2400 rpm: 0.42 × 12.5 kgf·m × 2400 / 716.2 ≈ 17.6 cv.
        assertEquals(18, StripMath.horsepower(42.0, 2400.0))
        assertEquals(0, StripMath.horsepower(0.0, 3000.0))
        assertEquals(85, StripMath.horsepower(100.0, 7000.0))
    }
}
