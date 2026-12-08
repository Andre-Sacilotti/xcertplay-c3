package com.shilapi.xcertplay.vehicle

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.math.abs

class SunTimesTest {
    private fun local(text: String, offsetHours: Int): Long =
        LocalDateTime.parse(text).toInstant(ZoneOffset.ofHours(offsetHours)).toEpochMilli()

    private fun assertNear(expected: Long, actual: Long, toleranceMinutes: Int = 5) {
        assertTrue("expected ${Instant.ofEpochMilli(expected)}, got ${Instant.ofEpochMilli(actual)}", abs(expected - actual) <= toleranceMinutes * 60_000L)
    }

    private val saoPaulo = -23.55 to -46.63

    @Test fun saoPauloAtTheSummerSolstice() {
        val (sunrise, sunset) = SunTimes.sunriseSunset(saoPaulo.first, saoPaulo.second, local("2026-12-21T12:00", -3))!!
        assertNear(local("2026-12-21T05:15", -3), sunrise)
        assertNear(local("2026-12-21T18:50", -3), sunset)
    }

    @Test fun recifeNearTheEquator() {
        // Recife sits far east in UTC-3: the sun rises around 5 and sets around half past 5 all year.
        val (sunrise, sunset) = SunTimes.sunriseSunset(-8.05, -34.88, local("2026-12-21T12:00", -3))!!
        assertNear(local("2026-12-21T05:00", -3), sunrise)
        assertNear(local("2026-12-21T17:35", -3), sunset)
        val (juneRise, juneSet) = SunTimes.sunriseSunset(-8.05, -34.88, local("2026-06-21T12:00", -3))!!
        assertNear(local("2026-06-21T05:32", -3), juneRise)
        assertNear(local("2026-06-21T17:11", -3), juneSet)
    }

    @Test fun londonAtMidsummer() {
        val (sunrise, sunset) = SunTimes.sunriseSunset(51.5074, -0.1278, local("2026-06-21T12:00", 1))!!
        assertNear(local("2026-06-21T04:43", 1), sunrise)
        assertNear(local("2026-06-21T21:21", 1), sunset)
    }

    @Test fun dayBoundariesFollowTheLocalDay() {
        val (lat, lon) = saoPaulo
        val dayTimes = SunTimes.sunriseSunset(lat, lon, local("2026-12-21T12:00", -3))!!
        // 23:30 local is already the 22nd in UTC, but still the 21st where the car is.
        assertEquals(dayTimes, SunTimes.sunriseSunset(lat, lon, local("2026-12-21T23:30", -3)))
        assertTrue(SunTimes.isNight(lat, lon, local("2026-12-21T23:30", -3)))
        // 00:30 belongs to the next day, before its sunrise.
        val next = SunTimes.sunriseSunset(lat, lon, local("2026-12-22T00:30", -3))!!
        assertNear(dayTimes.first + 86_400_000L, next.first, 1)
        assertTrue(next.first > local("2026-12-22T00:30", -3))
        assertTrue(SunTimes.isNight(lat, lon, local("2026-12-22T00:30", -3)))
        assertFalse(SunTimes.isNight(lat, lon, local("2026-12-21T12:00", -3)))
        assertFalse(SunTimes.isNight(lat, lon, local("2026-12-21T06:00", -3)))
        assertTrue(SunTimes.isNight(lat, lon, local("2026-12-21T19:30", -3)))
    }

    @Test fun offsetMovesTheNightLater() {
        val (lat, lon) = saoPaulo
        val (sunrise, sunset) = SunTimes.sunriseSunset(lat, lon, local("2026-12-21T12:00", -3))!!
        val afterSunset = sunset + 10 * 60_000L
        assertTrue(SunTimes.isNight(lat, lon, afterSunset))
        assertFalse(SunTimes.isNight(lat, lon, afterSunset, offsetMinutes = 15))
        assertTrue(SunTimes.isNight(lat, lon, afterSunset, offsetMinutes = 5))
        val beforeSunrise = sunrise - 10 * 60_000L
        assertTrue(SunTimes.isNight(lat, lon, beforeSunrise))
        assertFalse(SunTimes.isNight(lat, lon, beforeSunrise, offsetMinutes = 15))
        // A negative offset starts the night before sunset.
        assertTrue(SunTimes.isNight(lat, lon, sunset - 10 * 60_000L, offsetMinutes = -15))
    }

    @Test fun polarDayAndNight() {
        val tromso = 69.65 to 18.96
        assertNull(SunTimes.sunriseSunset(tromso.first, tromso.second, local("2026-12-21T12:00", 1)))
        assertTrue(SunTimes.isNight(tromso.first, tromso.second, local("2026-12-21T12:00", 1)))
        assertNull(SunTimes.sunriseSunset(tromso.first, tromso.second, local("2026-06-21T00:00", 2)))
        assertFalse(SunTimes.isNight(tromso.first, tromso.second, local("2026-06-21T00:00", 2)))
        // The same place in March has a normal day.
        assertNotNull(SunTimes.sunriseSunset(tromso.first, tromso.second, local("2026-03-21T12:00", 1)))
    }
}
