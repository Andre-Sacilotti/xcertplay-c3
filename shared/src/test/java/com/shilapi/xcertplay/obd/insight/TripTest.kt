package com.shilapi.xcertplay.obd.insight

import com.shilapi.xcertplay.obd.insight.Feed.Companion.COOLANT
import com.shilapi.xcertplay.obd.insight.Feed.Companion.MAF
import com.shilapi.xcertplay.obd.insight.Feed.Companion.MINUTE
import com.shilapi.xcertplay.obd.insight.Feed.Companion.RPM
import com.shilapi.xcertplay.obd.insight.Feed.Companion.SPEED
import org.junit.Assert.*
import org.junit.Test

class TripTest {
    @Test fun trapezoidAndGapCap() {
        assertEquals(0.010, Integrator.area(0.0, 36.0, 2_000), 1e-12) // 18 km/h for 2 s
        assertEquals(0.050, Integrator.area(36.0, 36.0, 5_000), 1e-12)
        // A 20 s gap holds the last speed for 5 s only.
        assertEquals(0.050, Integrator.area(36.0, 72.0, 20_000), 1e-12)
        assertEquals(0.020, Integrator.area(36.0, null, 2_000), 1e-12)
        assertEquals(0.0, Integrator.area(36.0, 36.0, 0), 0.0)
        assertEquals(0.0, Integrator.area(36.0, 36.0, -1_000), 0.0)

        val trip = TripState(0)
        assertEquals(0.0, trip.addSpeed(0.0, 0, engineRunning = true), 0.0)
        assertEquals(0.010, trip.addSpeed(36.0, 2_000, engineRunning = true), 1e-12)
        assertEquals(0.010, trip.addSpeed(36.0, 3_000, engineRunning = true), 1e-12)
        assertEquals(0.050, trip.addSpeed(36.0, 23_000, engineRunning = true), 1e-12)
        assertEquals(0.005, trip.addSpeed(0.0, 24_000, engineRunning = true), 1e-12)
        trip.addSpeed(0.0, 30_000, engineRunning = true)
        trip.addSpeed(0.0, 31_000, engineRunning = false)
        assertEquals(0.075, trip.distanceKm, 1e-12)
        // Moving: 0-2 s, 2-3 s, 5 s of the gap, 23-24 s. Idle: 24-30 s with the engine on, a 6 s gap
        // capped at 5 s; 30-31 s with the engine off counts as neither.
        assertEquals(9_000, trip.movingMillis)
        assertEquals(5_000, trip.idleMillis)
        assertEquals(36.0, trip.maxSpeedKmh, 0.0)
    }

    @Test fun fuelIntegratesLikeSpeedAndStaysNullWithoutInputs() {
        val trip = TripState(0)
        assertEquals(0.0, trip.addFuel(null, 0), 0.0)
        assertFalse(trip.fuelSeen)
        assertEquals(0.0, trip.addFuel(3.6, 1_000), 0.0) // nothing known before
        assertEquals(0.001, trip.addFuel(3.6, 2_000), 1e-12)
        assertEquals(0.0005, trip.addFuel(0.0, 3_000), 1e-12)
        assertEquals(0.0, trip.addFuel(null, 4_000), 0.0)
        assertTrue(trip.fuelSeen)
        assertNull(TripState(0).summary(1_000, 1.0, null, null).fuelLiters)
    }

    @Test fun tripStartsWithTheEngineAndEndsAMinuteAfterItStops() {
        val feed = Feed()
        feed.read(RPM, 0.0)
        feed.read(RPM, 300.0) // cranking: not a trip yet
        assertNull(feed.snapshot().currentTrip)
        val start = feed.now
        feed.drive(600, kmh = 36.0, extra = mapOf(COOLANT to 90.0))
        val current = feed.snapshot().currentTrip!!
        assertEquals(start, current.startMillis)
        assertEquals(5.99, current.distanceKm, 0.011)
        val stopped = feed.now
        feed.park(59)
        assertNotNull(feed.snapshot().currentTrip)
        feed.park(2)
        assertNull(feed.snapshot().currentTrip)
        val trip = feed.tripsEnded().single()
        assertEquals(trip, feed.snapshot().lastTrip)
        assertEquals(listOf(trip), feed.snapshot().trips)
        assertEquals(start, trip.startMillis)
        assertEquals(stopped, trip.endMillis)
        assertEquals(6.0, trip.distanceKm, 0.011)
        assertEquals(36.0, trip.maxSpeedKmh, 0.0)
        assertEquals(90.0, trip.maxCoolantC!!, 0.0)
        assertEquals(36.0, trip.averageSpeedKmh!!, 0.1)
        assertTrue(trip.fuelLiters!! > 0)
        assertEquals(trip.distanceKm / trip.fuelLiters!!, trip.kmPerLiter!!, 1e-9)
        // No refuel yet: the fuel and the price are unknown.
        assertNull(trip.fuel)
        assertNull(trip.costReais)
        // The odometer is unknown, but the distance is in the lifetime total.
        assertNull(feed.snapshot().odometerKm)
    }

    @Test fun idleMovingAndVolts() {
        val feed = Feed()
        feed.volts(12.5) // engine off: not part of the trip
        feed.drive(60, kmh = 0.0, rpm = 850.0, extra = mapOf(-1 to 14.2))
        feed.drive(60, kmh = 30.0, extra = mapOf(-1 to 13.9))
        val trip = feed.snapshot().currentTrip!!
        assertEquals(60_000.0, trip.idleMillis.toDouble(), 1_000.0)
        assertEquals(60_000.0, trip.movingMillis.toDouble(), 1_000.0)
        assertEquals(13.9, trip.minVolts!!, 0.0)
        assertEquals(14.2, trip.maxVolts!!, 0.0)
    }

    @Test fun shortTripsAreDropped() {
        val feed = Feed()
        feed.drive(30, kmh = 5.0)
        feed.park(70)
        assertNull(feed.snapshot().currentTrip)
        assertEquals(emptyList<InsightEvent>(), feed.events)
        assertEquals(emptyList<TripSummary>(), feed.snapshot().trips)
        // An idle-only trip of three minutes is kept: the warm-up in the garage still burnt fuel.
        feed.drive(181, kmh = 0.0, rpm = 900.0)
        feed.park(61)
        assertEquals(0.0, feed.tripsEnded().single().distanceKm, 0.0)
    }

    @Test fun silenceEndsTheTripAtTheLastReading() {
        val feed = Feed()
        feed.drive(120, kmh = 50.0)
        val last = feed.now - 1_000
        // Battery readings come from the adapter and do not keep the trip alive.
        feed.advance(MINUTE)
        feed.volts(12.4)
        feed.advance(MINUTE)
        feed.insights.onTick(feed.now)
        assertNotNull(feed.snapshot().currentTrip)
        feed.advance(MINUTE)
        feed.insights.onTick(feed.now)
        assertEquals(last, feed.tripsEnded().single().endMillis)
        assertNull(feed.snapshot().currentTrip)
    }

    @Test fun readingAfterLongSilenceClosesTheOldTripFirst() {
        val feed = Feed()
        feed.drive(120, kmh = 50.0)
        val last = feed.now - 1_000
        feed.advance(10 * MINUTE)
        feed.drive(120, kmh = 50.0)
        assertEquals(last, feed.tripsEnded().single().endMillis)
        assertEquals(last + 10 * MINUTE + 1_000, feed.snapshot().currentTrip!!.startMillis)
        // The integration did not bridge the gap.
        assertEquals(1.65, feed.snapshot().currentTrip!!.distanceKm, 0.02)
    }

    @Test fun linkDownThenThreeMinutesEndsTheTrip() {
        val feed = Feed()
        feed.drive(120, kmh = 50.0)
        val last = feed.now - 1_000
        feed.insights.onLinkDown(feed.now)
        feed.advance(2 * MINUTE)
        feed.insights.onTick(feed.now)
        assertNotNull(feed.snapshot().currentTrip)
        feed.advance(MINUTE)
        feed.insights.onTick(feed.now)
        assertEquals(last, feed.tripsEnded().single().endMillis)
    }

    @Test fun engineOffForAMinuteEndsTheTripEvenWithoutReadings() {
        val feed = Feed()
        feed.drive(120, kmh = 50.0)
        val stopped = feed.now
        feed.read(RPM, 0.0)
        feed.advance(61_000)
        feed.insights.onTick(feed.now)
        assertEquals(stopped, feed.tripsEnded().single().endMillis)
    }

    @Test fun staleTripIsClosedOnRestore() {
        val feed = Feed()
        feed.drive(300, kmh = 40.0, extra = mapOf(COOLANT to 92.0))
        val last = feed.now - 1_000
        val saved = feed.insights.save()

        // The head unit lost power with the key; the app starts again 20 minutes later.
        val later = Feed(now = feed.now + 20 * MINUTE)
        later.insights.restore(saved, later.now)
        val trip = later.tripsEnded().single()
        assertEquals(last, trip.endMillis)
        assertEquals(feed.snapshot().currentTrip!!.copy(endMillis = last), trip)
        assertNull(later.snapshot().currentTrip)
        assertEquals(listOf(trip), later.snapshot().trips)
    }

    @Test fun recentTripSurvivesRestoreAndGoesOn() {
        val feed = Feed()
        feed.drive(300, kmh = 40.0)
        val saved = feed.insights.save()
        val before = feed.snapshot().currentTrip!!

        val later = Feed(now = feed.now + MINUTE)
        later.insights.restore(saved, later.now)
        assertEquals(before, later.snapshot().currentTrip)
        later.drive(300, kmh = 40.0)
        val after = later.snapshot().currentTrip!!
        assertEquals(before.startMillis, after.startMillis)
        assertEquals(before.distanceKm + 40.0 * 299 / 3_600 + 40.0 * 5 / 3_600, after.distanceKm, 0.01)
        assertEquals(emptyList<InsightEvent>(), later.events)
    }

    @Test fun keepsTheNewest200Trips() {
        val feed = Feed()
        repeat(205) {
            feed.drive(20, kmh = 36.0, maf = null, stepMillis = 2_000)
            feed.park(61)
        }
        val trips = feed.snapshot().trips
        assertEquals(200, trips.size)
        assertEquals(feed.tripsEnded().last(), trips.first())
        assertTrue(trips.zipWithNext().all { (newer, older) -> newer.startMillis > older.startMillis })
        assertNull(trips.first().fuelLiters)
        assertNull(trips.first().kmPerLiter)
    }

    @Test fun costAndFuelComeFromTheTank() {
        val feed = Feed()
        feed.insights.addRefuel(Refuel(feed.now, 10_000.0, 40.0, 240.0, FuelType.GASOLINA, fullTank = true))
        feed.drive(600, kmh = 60.0, maf = 10.0)
        feed.park(61)
        val trip = feed.tripsEnded().single()
        assertEquals(FuelType.GASOLINA, trip.fuel)
        assertEquals(trip.fuelLiters!! * 6.0, trip.costReais!!, 1e-9)
        // 599 s at the MAF's rate, then half a second of trapezoid down to the stopped engine's 0 L/h.
        val litersPerHour = 10.0 / FuelModel.stoichiometricAfr(0.3) * 3.6 / FuelModel.density(0.3)
        assertEquals(litersPerHour * 599.5 / 3_600, trip.fuelLiters!!, 1e-6)
    }

    @Test fun stoppedEngineBurnsNothingDespiteAFreshMaf() {
        val feed = Feed()
        feed.read(RPM, 0.0)
        feed.read(MAF, 10.0)
        assertEquals(0.0, feed.snapshot().economy.litersPerHour!!, 0.0)
    }
}
