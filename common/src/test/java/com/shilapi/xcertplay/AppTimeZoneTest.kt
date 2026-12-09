package com.shilapi.xcertplay

import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Test

class AppTimeZoneTest {
    private val december = 1_796_824_000_000L // 2026-12-09
    private val shanghai = TimeZone.getTimeZone("Asia/Shanghai")

    @Test
    fun chinaClockInSaoCarlosBecomesBrasilia() {
        val zone = AppTimeZone.choose(AppTimeZone.MODE_AUTO, shanghai, -22.0, -47.9, december)
        assertEquals(-3 * 3_600_000, zone.getOffset(december))
    }

    @Test
    fun staleBrazilianSummerTimeIsCorrected() {
        // Old zone data puts São Paulo at UTC-2 in December; Brazil has no daylight saving since 2019.
        val stale = java.util.SimpleTimeZone(-3 * 3_600_000, "Stale", 10, 1, 1, 0, 1, 1, 1, 0)
        val zone = AppTimeZone.choose(AppTimeZone.MODE_AUTO, stale, -23.5, -46.6, december)
        assertEquals(-3 * 3_600_000, zone.getOffset(december))
    }

    @Test
    fun rightSystemZoneIsKept() {
        val system = TimeZone.getTimeZone("GMT-03:00")
        assertEquals(system, AppTimeZone.choose(AppTimeZone.MODE_AUTO, system, -22.0, -47.9, december))
    }

    @Test
    fun withoutAFixTheSystemZoneStays() {
        assertEquals(shanghai, AppTimeZone.choose(AppTimeZone.MODE_AUTO, shanghai, null, null, december))
    }

    @Test
    fun systemModeNeverOverrides() {
        assertEquals(shanghai, AppTimeZone.choose(AppTimeZone.MODE_SYSTEM, shanghai, -22.0, -47.9, december))
    }

    @Test
    fun manausIsFourHoursBehind() {
        val zone = AppTimeZone.choose(AppTimeZone.MODE_AUTO, shanghai, -3.1, -60.0 - 0.1, december)
        assertEquals(-4 * 3_600_000, zone.getOffset(december))
    }
}
