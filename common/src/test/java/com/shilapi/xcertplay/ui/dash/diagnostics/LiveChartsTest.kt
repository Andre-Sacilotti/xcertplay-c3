package com.shilapi.xcertplay.ui.dash.diagnostics

import com.shilapi.xcertplay.car.CarInsightsHost.MetricSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveChartsTest {
    private val now = 1_000_000L

    /** One sample a second for [seconds] seconds before [now], [pid] = f(seconds ago). */
    private fun history(pid: Int, seconds: Int, skip: IntRange? = null, f: (Int) -> Float): List<MetricSample> =
        (seconds - 1 downTo 0).filter { skip == null || it !in skip }.map { ago -> MetricSample(now - ago * 1_000L, mapOf(pid to f(ago))) }

    @Test
    fun averagesIntoTwoSecondBuckets() {
        val trace = liveTrace(history(5, 60) { 90f }, 5, now, 60_000L)
        assertEquals(30, trace.size)
        assertTrue(trace.all { it == 90f })
    }

    @Test
    fun breaksTheLineWhereTheAdapterWasOffline() {
        // 20 s without readings, 30–50 s ago.
        val trace = liveTrace(history(5, 60, skip = 30..50) { 90f }, 5, now, 60_000L)
        assertTrue(trace.count { it == null } >= 9)
        assertEquals(90f, trace.last())
        assertEquals(90f, trace.first())
    }

    @Test
    fun fillsASingleMissedBucket() {
        val trace = liveTrace(history(5, 60, skip = 20..21) { 90f }, 5, now, 60_000L)
        assertTrue(trace.all { it != null })
    }

    @Test
    fun leavesOutReadingsOutsideTheWindowAndOtherValues() {
        val samples = history(5, 300) { ago -> if (ago > 60) 50f else 90f } + MetricSample(now - 10_000L, mapOf(12 to 800f))
        val trace = liveTrace(samples, 5, now, 60_000L)
        assertTrue(trace.filterNotNull().all { it == 90f })
        assertTrue(liveTrace(samples, 12, now, 60_000L).count { it != null } == 1)
    }

    @Test
    fun capsTheBucketCount() {
        assertEquals(200, liveTrace(emptyList(), 5, now, 1_200_000L).size)
        assertEquals(75, liveTrace(emptyList(), 5, now, 300_000L, maxBuckets = 75).size)
    }

    @Test
    fun scaleKeepsTheAlertLimitsAndThePinnedEnds() {
        val coolant = liveScale(listOf(listOf(88f, 92f, null)), LiveSeries(listOf(5), references = listOf(110f, 115f)))!!
        assertTrue(coolant.start < 88f && coolant.endInclusive > 115f)
        val load = liveScale(listOf(listOf(20f, 40f)), LiveSeries(listOf(4), floor = 0f, ceiling = 100f))!!
        assertEquals(0f, load.start)
        assertEquals(100f, load.endInclusive)
        assertNull(liveScale(listOf(listOf(null, null)), LiveSeries(listOf(5))))
    }

    @Test
    fun aFlatLineStillGetsAScale() {
        val volts = liveScale(listOf(listOf(14.1f, 14.1f)), LiveSeries(listOf(0xFF01), decimals = 1))!!
        assertTrue(volts.endInclusive - volts.start >= 2f)
        assertTrue(14.1f in volts)
    }

    @Test
    fun statsOfWhatTheChartShows() {
        val stats = liveStats(listOf(80f, null, 90f, 100f))!!
        assertEquals(80f, stats.min)
        assertEquals(100f, stats.max)
        assertEquals(90f, stats.average)
        assertNull(liveStats(listOf(null)))
    }
}

class SpreadLabelsTest {
    @Test
    fun separatesCloseLabelsAndKeepsThemInside() {
        // 115 and 110 a few pixels apart near the top.
        val placed = spreadLabels(listOf(0f, 7f, 10f, 182f), height = 18f, bottom = 182f)
        assertEquals(listOf(0f, 18f, 36f, 182f), placed)
        val atBottom = spreadLabels(listOf(180f, 182f), height = 18f, bottom = 182f)
        assertEquals(listOf(164f, 182f), atBottom)
    }
}
