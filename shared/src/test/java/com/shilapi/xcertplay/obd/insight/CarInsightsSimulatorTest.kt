package com.shilapi.xcertplay.obd.insight

import com.shilapi.xcertplay.obd.ElmSimulator.Profile
import com.shilapi.xcertplay.obd.ObdMonitor
import com.shilapi.xcertplay.obd.VirtualCar
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The simulated C3 through the real client and monitor into [CarInsights], minutes of driving on a virtual clock. */
class CarInsightsSimulatorTest {
    private class Drive(val insights: CarInsights, val events: List<InsightEvent>, val endMillis: Long)

    private fun drive(profile: Profile, minutes: Int): Drive = VirtualCar(profile).use { car ->
        assertTrue(car.client.initialize().ok)
        val supported = car.client.supportedPids()
        val insights = CarInsights()
        val events = CopyOnWriteArrayList<InsightEvent>()
        insights.listener = { events.add(it) }
        val end = car.now() + minutes * 60_000L
        val done = CountDownLatch(1)
        var nextTick = car.now() + 60_000L
        val monitor = ObdMonitor(car.client, supported, { reading ->
            val now = car.now()
            insights.onReading(reading, now)
            if (now >= nextTick) {
                insights.onTick(now)
                nextTick += 60_000L
            }
            if (now >= end) done.countDown()
        })
        car.attach(monitor)
        monitor.start()
        assertTrue("the virtual drive took too long", done.await(60, TimeUnit.SECONDS))
        monitor.stop()
        val stopped = car.now()
        // The key comes out: the link drops and nothing arrives for three minutes.
        insights.onLinkDown(stopped)
        insights.onTick(stopped + 3 * 60_000L)
        Drive(insights, events, stopped)
    }

    @Test fun c3CityDriveMakesASensibleTrip() {
        val drive = drive(Profile.C3_KWP, minutes = 10)
        val trip = drive.events.filterIsInstance<InsightEvent.TripEnded>().single().trip
        // About 0.73 km per 90 s loop around the block after the 23 s start and warm-up idle.
        assertTrue("distance ${trip.distanceKm}", trip.distanceKm in 3.5..6.0)
        assertTrue("max speed ${trip.maxSpeedKmh}", trip.maxSpeedKmh in 55.0..66.0)
        assertTrue("moving ${trip.movingMillis}", trip.movingMillis in 300_000L..450_000L)
        assertTrue("idle ${trip.idleMillis}", trip.idleMillis in 100_000L..250_000L)
        val kmPerLiter = trip.kmPerLiter!!
        assertTrue("km/L $kmPerLiter", kmPerLiter in 7.0..14.0)
        assertTrue("coolant ${trip.maxCoolantC}", trip.maxCoolantC!! in 80.0..95.0)
        assertTrue("volts ${trip.minVolts}..${trip.maxVolts}", trip.minVolts!! > 13.5 && trip.maxVolts!! < 14.5)
        // A calm loop around the block: 4-5 km/h per second at most, never above ~2 400 rpm.
        assertEquals(0, trip.hardBrakes)
        assertEquals(0, trip.hardAccels)
        assertEquals(0, trip.coldEngineRevs)
        assertTrue("max rpm ${trip.maxRpm}", trip.maxRpm!! in 2_000.0..2_500.0)
        assertTrue("eco ${trip.ecoScore}", trip.ecoScore!! in 70..100)
        assertTrue("idle fuel ${trip.idleFuelLiters}", trip.idleFuelLiters!! > 0 && trip.idleFuelLiters!! < trip.fuelLiters!!)
        assertTrue("engine brake ${trip.engineBrakeKm}", trip.engineBrakeKm!! in 0.0..1.0)

        val snapshot = drive.insights.snapshot(drive.endMillis)
        assertEquals(trip, snapshot.lastTrip)
        // The starter dip was caught in the engine-off battery mode.
        val crank = snapshot.lastCrank!!
        assertEquals(10.2, crank.minVolts, 0.05)
        assertEquals(12.4, crank.restingVolts!!, 0.05)
        assertEquals(12.4, snapshot.restingVolts!!, 0.05)
        assertEquals((trip.movingMillis + trip.idleMillis) / 3_600_000.0, snapshot.engineHours, 0.01)
        // The C3's stored P0480 (lamp off) is reported once; nothing about the engine itself.
        assertEquals(listOf("CHECK_ENGINE"), snapshot.alerts.map { it.key })
        assertTrue(drive.events.none { it is InsightEvent.AlertRaised && it.alert.kind != AlertKind.CHECK_ENGINE })
    }

    @Test fun c3WithAFailedFanWarnsInTraffic() {
        val drive = drive(Profile.C3_FAN_FAIL, minutes = 15)
        val raised = drive.events.filterIsInstance<InsightEvent.AlertRaised>().map { it.alert.kind }.toSet()
        assertTrue("raised $raised", AlertKind.FAN_SUSPECT in raised)
        assertTrue("raised $raised", AlertKind.COOLANT_HIGH in raised)
        val trip = drive.events.filterIsInstance<InsightEvent.TripEnded>().single().trip
        assertTrue("coolant ${trip.maxCoolantC}", trip.maxCoolantC!! in 108.0..114.0)
    }
}
