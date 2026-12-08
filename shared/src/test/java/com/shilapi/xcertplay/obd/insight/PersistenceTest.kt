package com.shilapi.xcertplay.obd.insight

import com.shilapi.xcertplay.obd.insight.Feed.Companion.COOLANT
import com.shilapi.xcertplay.obd.insight.Feed.Companion.FUEL_LEVEL
import com.shilapi.xcertplay.obd.insight.Feed.Companion.MINUTE
import com.shilapi.xcertplay.obd.insight.Feed.Companion.RPM
import org.junit.Assert.*
import org.junit.Test

class PersistenceTest {
    /** A bit of everything: refined settings, trips, refuels, maintenance, battery, codes, alerts. */
    private fun richFeed(): Feed {
        val feed = Feed(CarInsights(InsightSettings(thresholds = AlertThresholds(coolantWarnC = 104.0))))
        feed.insights.setOdometer(52_000.0, feed.now)
        feed.insights.addRefuel(Refuel(feed.now, null, 40.0, 236.0, FuelType.GASOLINA, fullTank = true, otherFuelPricePerLiter = 4.19))
        // A weak start, then two trips.
        feed.read(RPM, 0.0)
        repeat(30) {
            feed.volts(12.3)
            feed.advance(100)
        }
        feed.volts(9.1)
        feed.advance(500)
        feed.drive(1_800, kmh = 100.0, stepMillis = 5_000, extra = mapOf(COOLANT to 91.0, FUEL_LEVEL to 55.0))
        feed.park(61)
        feed.insights.addRefuel(Refuel(feed.now, null, 12.0, 52.0, FuelType.ETANOL, fullTank = false))
        feed.advance(5 * MINUTE)
        feed.drive(1_800, kmh = 100.0, stepMillis = 5_000, extra = mapOf(-1 to 14.1))
        feed.park(61)
        feed.insights.addRefuel(Refuel(feed.now, null, 9.0, 54.0, FuelType.GASOLINA, fullTank = true))
        feed.insights.markMaintenanceDone("oil", 47_000.0, feed.now)
        feed.insights.onDtcs(listOf("P0480"), milOn = true, feed.now)
        feed.insights.dismiss("CHECK_ENGINE", feed.now)
        // A trip in progress when the app is killed.
        feed.advance(10 * MINUTE)
        feed.drive(600, kmh = 40.0, extra = mapOf(COOLANT to 95.0))
        // The app ticks every minute; that keeps the overdue distance in the maintenance alert current.
        feed.insights.onTick(feed.now)
        return feed
    }

    private fun withoutLive(snapshot: InsightSnapshot) = snapshot.copy(economy = LiveEconomy(null, null, null))

    private fun stable(text: String) = text.replace(Regex("seen=\\d+"), "")

    @Test fun saveAndRestoreRoundTrip() {
        val feed = richFeed()
        val snapshot = feed.snapshot()
        // The state is what it should be before it is saved.
        assertEquals(2, snapshot.trips.size)
        assertNotNull(snapshot.currentTrip)
        assertNotNull(snapshot.odometerKm)
        assertEquals(3, snapshot.refuels.size)
        assertEquals(9.1, snapshot.lastCrank!!.minVolts, 0.0)
        assertEquals(listOf("CRANK_WEAK", "MAINTENANCE_DUE:oil"), snapshot.alerts.map { it.key })
        assertEquals(55.0, snapshot.fuelLevelPercent!!, 0.0)

        val text = feed.insights.save()
        assertTrue(text, text.startsWith("CarInsights\t1\n"))
        val copy = CarInsights()
        copy.restore(text, feed.now)
        assertEquals(withoutLive(snapshot), copy.snapshot(feed.now))
        assertEquals(feed.insights.settings, copy.settings)
        assertEquals(stable(text), stable(copy.save()))

        // Restored state goes on working: the dismissed lamp comes back, the trip continues.
        assertEquals(listOf("CHECK_ENGINE"), copy.snapshot(feed.now + 31 * MINUTE).alerts.map { it.key }.filter { it == "CHECK_ENGINE" })
        val more = Feed(copy, feed.now)
        more.drive(60, kmh = 40.0)
        assertEquals(snapshot.currentTrip!!.startMillis, more.snapshot().currentTrip!!.startMillis)
        assertTrue(more.snapshot().currentTrip!!.distanceKm > snapshot.currentTrip!!.distanceKm)
    }

    @Test fun restoreSkipsWhatItCannotRead() {
        val feed = richFeed()
        val text = feed.insights.save()
        val clean = CarInsights().apply { restore(text, feed.now) }.snapshot(feed.now)
        val lines = text.lines().drop(1).toMutableList() // no header either
        lines.add(3, "garbage")
        lines.add(5, "trip\tstart=abc\tend=1\tkm=2")
        lines.add(7, "unknown\tx=1")
        lines.add(8, "refuel\tat=5")
        lines.add(9, "\t\t=\t")
        lines.add(10, "alert\tkind=NOPE\tlevel=INFO\ttitle=x\tmessage=y\tsince=1")
        lines.add(11, "maint\tid=oil\tkm=zzz")
        lines.add(12, "ledger\tat=1\traw=NaN\tkm=0")
        lines.add("settings\ttank=lots")
        lines.add("dismiss\tkey=X")
        val restored = CarInsights().apply { restore(lines.joinToString("\r\n"), feed.now) }
        assertEquals(clean, restored.snapshot(feed.now))

        for (junk in listOf("", "\n\n", "not a save at all", "CarInsights\t99\nfuture\tthing=1")) {
            val empty = CarInsights()
            empty.restore(junk, feed.now)
            assertEquals(CarInsights().snapshot(feed.now), empty.snapshot(feed.now))
        }
    }

    @Test fun olderTextWithMissingKeysTakesDefaults() {
        val insights = CarInsights()
        insights.restore("CarInsights\t1\nsettings\ttank=50.0\tcoolantWarn=100.0\nmeter\tkm=123.5\tanchor=1000.0\tanchorKm=23.5\n", Feed.T0)
        assertEquals(InsightSettings(spec = VehicleSpec(tankLiters = 50.0), thresholds = AlertThresholds(coolantWarnC = 100.0)), insights.settings)
        assertEquals(1_100.0, insights.snapshot(Feed.T0).odometerKm!!, 1e-9)
    }

    @Test fun textValuesAreEscaped() {
        val feed = Feed()
        val name = "Pneus\tdianteiros \\ novos\nok = sim\r"
        feed.insights.updateMaintenanceItem(MaintenanceItem("tires", name, 40_000.0, null, null, null))
        val text = feed.insights.save()
        assertEquals(1, text.lines().count { it.startsWith("maint\tid=tires") })
        val copy = CarInsights().apply { restore(text, feed.now) }
        assertEquals(name, copy.snapshot(feed.now).maintenance.last().item.name)
    }

    @Test fun restoreKeepsTheSettingsWhenTheTextHasNone() {
        val settings = InsightSettings(spec = VehicleSpec(tankLiters = 55.0))
        val insights = CarInsights(settings)
        insights.restore("CarInsights\t1\n", Feed.T0)
        assertEquals(settings, insights.settings)
    }
}
