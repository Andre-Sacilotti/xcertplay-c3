package com.shilapi.xcertplay.obd.insight

import com.shilapi.xcertplay.obd.insight.Feed.Companion.COOLANT
import com.shilapi.xcertplay.obd.insight.Feed.Companion.FUEL_SYSTEM
import com.shilapi.xcertplay.obd.insight.Feed.Companion.LOAD
import com.shilapi.xcertplay.obd.insight.Feed.Companion.MINUTE
import com.shilapi.xcertplay.obd.insight.Feed.Companion.RPM
import com.shilapi.xcertplay.obd.insight.Feed.Companion.SPEED
import org.junit.Assert.*
import org.junit.Test

/** Engine braking, idle fuel, hard events, cold revs, max rpm and the eco score. */
class TripExtrasTest {
    /** One reading of rpm and speed per second for each speed. */
    private fun Feed.speeds(vararg kmh: Double, rpm: Double = 2_000.0) {
        for (value in kmh) {
            read(RPM, rpm)
            read(SPEED, value)
            advance(1_000)
        }
    }

    private fun Feed.finish(): TripSummary {
        park(61)
        return tripsEnded().last()
    }

    @Test fun engineBrakeDistanceFromTheFuelCutStatus() {
        val feed = Feed()
        feed.drive(60, kmh = 50.0, extra = mapOf(FUEL_SYSTEM to 2.0))
        feed.drive(30, kmh = 50.0, extra = mapOf(FUEL_SYSTEM to 4.0))
        feed.drive(60, kmh = 50.0, extra = mapOf(FUEL_SYSTEM to 2.0))
        val trip = feed.finish()
        // 30 s at 50 km/h is 0.417 km; the edges of the stretch count by halves.
        assertEquals(30 * 50 / 3_600.0, trip.engineBrakeKm!!, 0.03)
        assertTrue(trip.distanceKm > 2.0)
    }

    @Test fun engineBrakeDistanceFromTheFuelModelAtZero() {
        val feed = Feed()
        feed.drive(30, kmh = 60.0, extra = mapOf(LOAD to 40.0))
        // Throttle shut above 1300 rpm: the model's own fuel-cut rule, no PID 03 needed.
        feed.drive(20, kmh = 60.0, rpm = 2_200.0, extra = mapOf(LOAD to 0.0))
        feed.drive(30, kmh = 60.0, extra = mapOf(LOAD to 40.0))
        val trip = feed.finish()
        assertEquals(20 * 60 / 3_600.0, trip.engineBrakeKm!!, 0.03)
        // The litres of that stretch are zero, so the trip used less than 80 s of fuel at 10 g/s.
        val withoutCut = Feed().apply { drive(80, kmh = 60.0, extra = mapOf(LOAD to 40.0)) }.finish()
        assertTrue(trip.fuelLiters!! < withoutCut.fuelLiters!! * 0.85)
    }

    @Test fun idleFuelIsWhatBurnsStandingStill() {
        val feed = Feed()
        feed.drive(120, kmh = 0.0, rpm = 850.0, maf = 3.0)
        feed.drive(120, kmh = 40.0, rpm = 2_000.0, maf = 3.0)
        val trip = feed.finish()
        val share = trip.idleFuelLiters!! / trip.fuelLiters!!
        assertEquals(0.5, share, 0.02)
        assertTrue("idle ${trip.idleMillis}", trip.idleMillis in 118_000L..122_000L)
        // No refuel yet: no price, so no idle cost.
        assertNull(trip.idleCostReais)
    }

    @Test fun idleCostUsesTheTripsPrice() {
        val feed = Feed()
        feed.insights.addRefuel(Refuel(feed.now, null, 40.0, 200.0, FuelType.GASOLINA, fullTank = true))
        feed.drive(60, kmh = 0.0, rpm = 850.0, maf = 3.0)
        feed.drive(60, kmh = 40.0, maf = 3.0)
        val trip = feed.finish()
        assertEquals(5.0, trip.pricePerLiter!!, 1e-9)
        assertEquals(trip.idleFuelLiters!! * 5.0, trip.idleCostReais!!, 1e-9)
    }

    @Test fun hardBrakesAndAccelerationsCountPerEpisode() {
        val feed = Feed()
        // 15 km/h per second: one episode over three seconds.
        feed.speeds(0.0, 15.0, 30.0, 45.0)
        feed.speeds(*DoubleArray(10) { 45.0 })
        // Braking at 15 km/h/s, one episode.
        feed.speeds(30.0, 15.0, 0.0)
        // 13 km/h in a second: hard; then a gentle 7.
        feed.speeds(13.0, 20.0, 27.0)
        // 10 km/h/s braking: firm, not hard.
        feed.speeds(17.0, 7.0, 0.0)
        val trip = feed.finish()
        assertEquals(2, trip.hardAccels)
        assertEquals(1, trip.hardBrakes)
    }

    @Test fun aGapInTheReadingsIsNotAHardEvent() {
        val feed = Feed()
        feed.drive(30, kmh = 60.0)
        feed.speeds(60.0, 60.0)
        // Four seconds without speed (a busy K-line), then 0: no rate can be trusted over the gap.
        feed.advance(4_000)
        feed.speeds(0.0, 0.0)
        assertEquals(0, feed.finish().hardBrakes)
    }

    @Test fun coldRevsCountEpisodesAndTheFirstMinute() {
        val feed = Feed()
        // Two minutes of cold idle, then revving cold twice, then the same warm.
        feed.drive(120, kmh = 0.0, rpm = 1_200.0, extra = mapOf(COOLANT to 35.0))
        feed.drive(5, kmh = 20.0, rpm = 3_400.0, extra = mapOf(COOLANT to 40.0))
        feed.drive(10, kmh = 30.0, rpm = 2_000.0, extra = mapOf(COOLANT to 42.0))
        feed.drive(5, kmh = 30.0, rpm = 2_000.0, extra = mapOf(COOLANT to 45.0, LOAD to 90.0))
        feed.drive(10, kmh = 30.0, rpm = 2_000.0, extra = mapOf(COOLANT to 50.0, LOAD to 40.0))
        feed.drive(5, kmh = 40.0, rpm = 2_000.0, extra = mapOf(COOLANT to 75.0))
        feed.drive(10, kmh = 60.0, rpm = 4_500.0, extra = mapOf(COOLANT to 75.0))
        val trip = feed.finish()
        assertEquals(2, trip.coldEngineRevs)
        assertEquals(2, trip.firstColdRevMinute)
        assertEquals(4_500.0, trip.maxRpm!!, 0.0)
    }

    @Test fun withoutCoolantNothingIsCold() {
        val feed = Feed()
        feed.drive(30, kmh = 60.0, rpm = 4_000.0)
        val trip = feed.finish()
        assertEquals(0, trip.coldEngineRevs)
        assertNull(trip.firstColdRevMinute)
    }

    @Test fun ecoScoreFormula() {
        // A gentle drive: no idle beyond 15 %, nothing hard, warm, legal speeds.
        assertEquals(100, EcoScore.score(20 * MINUTE, 2 * MINUTE, 12.0, 0, 0, 0))
        // 9 of 31 min idle (−7.0), 3 hard brakes in 12.4 km (−9.7), one cold rev (−7).
        assertEquals(76, EcoScore.score(22 * MINUTE, 9 * MINUTE, 12.4, 3, 1, 0))
        // Short trips count as 10 km for hard events: 2 events in 3 km cost 8, not 26.7.
        assertEquals(92, EcoScore.score(10 * MINUTE, 0, 3.0, 2, 0, 0))
        // Each part is capped: the worst trip still scores 5.
        assertEquals(5, EcoScore.score(MINUTE, 60 * MINUTE, 1.0, 50, 9, MINUTE))
        // Half the moving time above 110 km/h costs 20.
        assertEquals(80, EcoScore.score(60 * MINUTE, 0, 100.0, 0, 0, 30 * MINUTE))
    }

    @Test fun tripCarriesTheScoreAndTheExtrasSurviveARestart() {
        val feed = Feed()
        feed.drive(60, kmh = 0.0, rpm = 1_100.0, extra = mapOf(COOLANT to 40.0))
        feed.speeds(0.0, 14.0, 28.0)
        feed.drive(20, kmh = 28.0, rpm = 3_200.0, extra = mapOf(COOLANT to 45.0, FUEL_SYSTEM to 2.0))
        feed.drive(10, kmh = 28.0, extra = mapOf(FUEL_SYSTEM to 4.0))
        // The app dies mid-trip and comes back right away.
        val copy = CarInsights().apply { restore(feed.insights.save(), feed.now) }
        val current = copy.snapshot(feed.now).currentTrip!!
        assertEquals(feed.snapshot().currentTrip, current)
        assertEquals(1, current.hardAccels)
        assertEquals(1, current.coldEngineRevs)
        val more = Feed(copy, feed.now)
        more.speeds(14.0, 0.0)
        val trip = more.finish()
        assertEquals(1, trip.hardAccels)
        assertEquals(1, trip.hardBrakes)
        assertEquals(1, trip.coldEngineRevs)
        assertEquals(1, trip.firstColdRevMinute)
        assertEquals(3_200.0, trip.maxRpm!!, 0.0)
        assertTrue(trip.engineBrakeKm!! > 0.05)
        assertTrue(trip.idleFuelLiters!! > 0)
        assertEquals(
            EcoScore.score(trip.movingMillis, trip.idleMillis, trip.distanceKm, 2, 1, 0),
            trip.ecoScore,
        )
        // Finished trips keep them through save and restore.
        val again = CarInsights().apply { restore(copy.save(), more.now) }
        assertEquals(trip, again.snapshot(more.now).lastTrip)
    }
}
