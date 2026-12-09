package com.shilapi.xcertplay.ui.dash.home

import com.shilapi.xcertplay.obd.insight.FuelType
import com.shilapi.xcertplay.obd.insight.Refuel
import com.shilapi.xcertplay.obd.insight.TripSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TripViewTest {
    private val minute = 60_000L

    private fun trip(start: Long, minutes: Int, movingMinutes: Int, idleMinutes: Int, coolant: Double? = 92.0) = TripSummary(
        startMillis = start,
        endMillis = start + minutes * minute,
        distanceKm = 10.0,
        movingMillis = movingMinutes * minute,
        idleMillis = idleMinutes * minute,
        maxSpeedKmh = 60.0,
        fuelLiters = 1.0,
        maxCoolantC = coolant,
        minVolts = null,
        maxVolts = null,
        fuel = FuelType.ETANOL,
        costReais = 4.2,
    )

    @Test
    fun aTripWithReadingsAllAlongIsNotPartial() {
        val view = TripView.of(trip(0L, 30, 24, 6), null, emptyList(), 110.0)
        assertFalse(view.partial)
        assertEquals(4.2, view.pricePerLiter!!, 1e-9)
    }

    @Test
    fun aTripMissingAFifthOfItsReadingsIsPartial() {
        assertTrue(TripView.of(trip(0L, 30, 18, 5), null, emptyList(), 110.0).partial)
        // Short trips are never tagged: a slow first reading weighs too much there.
        assertFalse(TripView.of(trip(0L, 4, 2, 0), null, emptyList(), 110.0).partial)
    }

    @Test
    fun aRefuelBetweenTwoTripsTagsTheLaterOne() {
        val older = trip(0L, 20, 18, 2)
        val newer = trip(60 * minute, 20, 18, 2)
        val refuel = Refuel(atMillis = 40 * minute, odometerKm = null, liters = 30.0, totalReais = 126.0, fuel = FuelType.ETANOL, fullTank = true)
        assertTrue(TripView.of(newer, older, listOf(refuel), 110.0).refueled)
        assertFalse(TripView.of(older, null, listOf(refuel), 110.0).refueled)
    }

    @Test
    fun aTripWithoutEngineDataCameFromTheGps() {
        val gps = trip(0L, 20, 18, 2, coolant = null).copy(fuelLiters = null, costReais = null)
        assertFalse(TripView.of(gps, null, emptyList(), 110.0).engineData)
    }

    @Test
    fun theAutonomyMarginNarrowsWithCalibrationAndRoundsToFiveKm() {
        assertEquals(15.0, HomeData.marginKm(230.0, 3), 0.0)
        assertEquals(35.0, HomeData.marginKm(230.0, 0), 0.0)
        assertEquals(5.0, HomeData.marginKm(20.0, 3), 0.0)
    }
}
