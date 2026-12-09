package com.shilapi.xcertplay.obd.insight

import com.shilapi.xcertplay.obd.insight.Feed.Companion.DAY
import com.shilapi.xcertplay.obd.insight.Feed.Companion.HOUR
import com.shilapi.xcertplay.obd.insight.Feed.Companion.MINUTE
import com.shilapi.xcertplay.obd.insight.Feed.Companion.T0
import com.shilapi.xcertplay.obd.insight.FuelType.ETANOL
import com.shilapi.xcertplay.obd.insight.FuelType.GASOLINA
import org.junit.Assert.*
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/** Week and month totals, tank intervals and etanol vs gasolina, in São Paulo time. */
class HistoryTest {
    private val zone: TimeZone = TimeZone.getTimeZone("America/Sao_Paulo")

    private fun at(text: String): Long =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).apply { timeZone = zone }.parse(text)!!.time

    private fun trip(start: Long, km: Double, liters: Double? = km / 10, cost: Double? = liters?.times(6.0), minutes: Int = 20) =
        TripSummary(start, start + minutes * MINUTE, km, minutes * MINUTE, 0, 60.0, liters, null, null, null, GASOLINA, cost)

    @Test fun weekStartsOnMondayAtLocalMidnight() {
        // T0 is Tuesday 2026-12-08 09:00 in São Paulo.
        assertEquals(at("2026-12-07 00:00"), History.weekStart(T0, zone))
        assertEquals(at("2026-12-07 00:00"), History.weekStart(at("2026-12-13 23:59"), zone))
        assertEquals(at("2026-12-14 00:00"), History.weekStart(at("2026-12-14 00:30"), zone))
        // 01:00 UTC on Monday is still Sunday evening in São Paulo.
        assertEquals(at("2026-12-07 00:00"), History.weekStart(at("2026-12-13 22:00"), zone))
        assertEquals(at("2026-12-01 00:00"), History.monthStart(T0, 0, zone))
        assertEquals(at("2026-07-01 00:00"), History.monthStart(T0, 5, zone))
        assertEquals(at("2025-12-01 00:00"), History.monthStart(T0, 12, zone))
    }

    @Test fun weekTotalsCountTheTripsOfThisWeek() {
        val trips = listOf(
            trip(at("2026-12-08 08:00"), 12.4, liters = 1.44, cost = 6.05, minutes = 31),
            trip(at("2026-12-07 00:10"), 14.8, liters = 1.63, cost = 6.80),
            // No fuel data on this one: in the distance, not in the km/L or the cost.
            trip(at("2026-12-07 18:00"), 5.0, liters = null, cost = null),
            trip(at("2026-12-06 23:50"), 100.0),
        )
        val week = History.weekTotals(trips, T0, zone)
        assertEquals(at("2026-12-07 00:00"), week.startMillis)
        assertEquals(3, week.trips)
        assertEquals(32.2, week.distanceKm, 1e-9)
        assertEquals(12.85, week.costReais!!, 1e-9)
        assertEquals(3.07, week.fuelLiters!!, 1e-9)
        assertEquals(27.2 / 3.07, week.kmPerLiter!!, 1e-9)
        assertEquals((31 + 20 + 20) * MINUTE, week.drivingMillis)

        val empty = History.weekTotals(emptyList(), T0, zone)
        assertEquals(0, empty.trips)
        assertNull(empty.costReais)
        assertNull(empty.kmPerLiter)
    }

    @Test fun monthlySpendSplitsFuelsAndAveragesTheCompleteMonths() {
        val refuels = listOf(
            // Before the six months shown: ignored.
            Refuel(at("2026-05-20 10:00"), null, 40.0, 250.0, GASOLINA, true),
            Refuel(at("2026-08-02 10:00"), null, 40.0, 240.0, GASOLINA, true),
            Refuel(at("2026-08-20 10:00"), null, 40.0, 168.0, ETANOL, true),
            Refuel(at("2026-10-31 23:59"), null, 30.0, 180.0, GASOLINA, false),
            Refuel(at("2026-11-01 00:00"), null, 35.0, 147.0, ETANOL, true),
            Refuel(at("2026-12-05 18:20"), null, 40.6, 170.11, ETANOL, true, station = "Auto Posto Norte-Sul"),
        )
        val trips = listOf(
            trip(at("2026-12-08 08:00"), 12.4, cost = 6.0),
            trip(at("2026-12-01 08:00"), 20.0, cost = 10.0),
            trip(at("2026-12-02 08:00"), 3.0, liters = null, cost = null),
            trip(at("2026-11-30 08:00"), 50.0, cost = 25.0),
        )
        val spend = History.monthlySpend(refuels, trips, T0, zone)
        assertEquals(listOf(7, 8, 9, 10, 11, 12), spend.months.map { it.month })
        assertEquals(List(6) { 2026 }, spend.months.map { it.year })
        assertEquals(listOf(false, false, false, false, false, true), spend.months.map { it.partial })
        assertEquals(listOf(0.0, 240.0, 0.0, 180.0, 0.0, 0.0), spend.months.map { it.gasolinaReais })
        assertEquals(listOf(0.0, 168.0, 0.0, 0.0, 147.0, 170.11), spend.months.map { it.etanolReais })
        assertEquals(listOf(0, 2, 0, 1, 1, 1), spend.months.map { it.refuels })
        assertEquals(408.0, spend.months[1].totalReais, 1e-9)
        // The app had refuels since May, so July to November all count, empty September too.
        assertEquals(List(5) { true } + false, spend.months.map { it.inAverage })
        assertEquals(5, spend.averagedMonths)
        assertEquals((408.0 + 180.0 + 147.0) / 5, spend.averageReais!!, 1e-9)
        assertEquals(8, spend.throughDay)
        assertEquals(35.4, spend.currentMonthKm, 1e-9)
        assertEquals(16.0 / 32.4, spend.currentMonthCostPerKm!!, 1e-9)
    }

    @Test fun monthsBeforeTheFirstRefuelAreNotAveraged() {
        val refuels = listOf(Refuel(at("2026-10-10 10:00"), null, 40.0, 240.0, GASOLINA, true))
        val spend = History.monthlySpend(refuels, emptyList(), T0, zone)
        assertEquals(listOf(false, false, false, true, true, false), spend.months.map { it.inAverage })
        assertEquals(120.0, spend.averageReais!!, 1e-9)
        assertNull(spend.currentMonthCostPerKm)
        assertNull(History.monthlySpend(emptyList(), emptyList(), T0, zone).averageReais)
    }

    @Test fun efficiencyNeedsTwoTanksOfEachFuel() {
        fun tank(fuel: FuelType, km: Double, liters: Double, counted: Boolean = true) =
            TankInterval(0, 1, km, liters, liters * 5, fuel, 1.0, km / liters, null, counted)
        val tanks = mutableListOf(
            tank(GASOLINA, 498.0, 41.8),
            tank(GASOLINA, 400.0, 33.6),
            tank(ETANOL, 336.0, 40.0),
            // A short or mixed interval does not count.
            tank(ETANOL, 80.0, 20.0, counted = false),
        )
        var efficiency = History.efficiency(tanks, 6.29, 4.19)
        assertEquals(898.0 / 75.4, efficiency.gasolinaKmPerLiter!!, 1e-9)
        assertEquals(2, efficiency.gasolinaTanks)
        assertEquals(8.4, efficiency.etanolKmPerLiter!!, 1e-9)
        assertEquals(1, efficiency.etanolTanks)
        assertFalse(efficiency.ratioMeasured)
        assertEquals(0.70, efficiency.ratio, 0.0)
        assertEquals(6.29 * 0.70, efficiency.breakEvenEtanolPrice!!, 1e-9)

        tanks += tank(ETANOL, 340.0, 40.0)
        efficiency = History.efficiency(tanks, 6.29, 4.19)
        assertTrue(efficiency.ratioMeasured)
        assertEquals(2, efficiency.etanolTanks)
        val ratio = (676.0 / 80.0) / (898.0 / 75.4)
        assertEquals(ratio, efficiency.ratio, 1e-12)
        assertEquals(6.29 * ratio, efficiency.breakEvenEtanolPrice!!, 1e-9)
        assertEquals(5.0 * ratio, efficiency.breakEvenFor(5.0), 1e-12)
        assertEquals(4.19 / (676.0 / 80.0) * 100, efficiency.costPer100Km(ETANOL, 4.19), 1e-9)
        assertEquals(6.29 / (898.0 / 75.4) * 100, efficiency.costPer100Km(GASOLINA, 6.29), 1e-9)

        // Nothing measured: the default ratio and 9 km/L of gasolina.
        val none = History.efficiency(emptyList(), null, null)
        assertNull(none.breakEvenEtanolPrice)
        assertEquals(9.0, none.kmPerLiter(GASOLINA), 0.0)
        assertEquals(6.3, none.kmPerLiter(ETANOL), 1e-12)
        assertEquals(FuelEfficiency(), none)
    }

    @Test fun tankIntervalsUseTheCalibrationOfTheirTime() {
        fun record(liters: Double, fuel: FuelType, full: Boolean, raw: Double, km: Double, odometer: Double?, price: Double) =
            RefuelRecord(Refuel(km.toLong(), odometer, liters, liters * price, fuel, full), raw, km)
        val records = listOf(
            record(40.0, GASOLINA, true, raw = 0.0, km = 0.0, odometer = 20_000.0, price = 6.30),
            record(5.0, ETANOL, false, raw = 4.0, km = 70.0, odometer = null, price = 4.19),
            // 14 L for 9 L estimated: ratio 1.56.
            record(9.0, GASOLINA, true, raw = 9.0, km = 150.0, odometer = 20_150.0, price = 6.29),
            // 7 L for 6 L estimated: ratio 1.17.
            record(7.0, GASOLINA, true, raw = 15.0, km = 250.0, odometer = 20_250.0, price = 6.29),
            // 20 km, too short to count; no odometer, so the app's distance.
            record(30.0, GASOLINA, true, raw = 20.0, km = 270.0, odometer = null, price = 6.29),
        )
        val analysis = FuelBook.analyse(records, defaultCalibration = 1.2)
        assertEquals(listOf(14.0 / 9.0, 7.0 / 6.0), analysis.ratios)
        val (mixed, pure, short) = analysis.tanks
        assertEquals(3, analysis.tanks.size)

        assertEquals(0L, mixed.startMillis)
        assertEquals(150L, mixed.endMillis)
        assertEquals(150.0, mixed.distanceKm, 0.0)
        assertEquals(14.0, mixed.liters, 0.0)
        assertEquals(5 * 4.19 + 9 * 6.29, mixed.costReais, 1e-9)
        assertEquals(GASOLINA, mixed.fuel)
        assertEquals(9.0 / 14.0, mixed.fuelShare, 1e-12)
        assertEquals(150.0 / 14.0, mixed.kmPerLiter!!, 1e-12)
        // Before any ratio the app used the default calibration.
        assertEquals(150.0 / (9.0 * 1.2), mixed.estimatedKmPerLiter!!, 1e-12)
        assertFalse(mixed.counted)

        assertTrue(pure.counted)
        assertEquals(100.0 / 7.0, pure.kmPerLiter!!, 1e-12)
        // During the second interval the app already had the first ratio.
        assertEquals(100.0 / (6.0 * (14.0 / 9.0)), pure.estimatedKmPerLiter!!, 1e-12)
        assertEquals(pure.estimatedKmPerLiter!! * 7.0 / 100.0 - 1, pure.estimateError!!, 1e-12)

        assertFalse(short.counted)
        assertEquals(20.0, short.distanceKm, 0.0)
        assertEquals(20.0 / (5.0 * FuelBook.calibration(analysis.ratios)), short.estimatedKmPerLiter!!, 1e-12)
        // Only the long, single-fuel interval says anything about gasolina.
        assertEquals(mapOf(GASOLINA to 100.0 / 7.0), analysis.kmPerLiter)
    }

    @Test fun snapshotListsTheTanksNewestFirst() {
        val feed = Feed()
        feed.insights.setOdometer(20_000.0, feed.now)
        feed.insights.addRefuel(Refuel(feed.now, null, 40.0, 252.0, GASOLINA, fullTank = true))
        feed.drive(1_800, kmh = 100.0, stepMillis = 5_000, maf = 16.8)
        feed.park(61)
        feed.insights.addRefuel(Refuel(feed.now, null, 5.0, 20.95, ETANOL, fullTank = false, station = "Posto A"))
        feed.drive(3_600, kmh = 100.0, stepMillis = 5_000, maf = 16.8)
        feed.park(61)
        feed.insights.addRefuel(Refuel(feed.now, null, 9.0, 56.61, GASOLINA, fullTank = true))
        var snapshot = feed.snapshot()
        val first = snapshot.tanks.single()
        assertEquals(snapshot.refuels.last().atMillis, first.startMillis)
        assertEquals(snapshot.refuels.first().atMillis, first.endMillis)
        // The first reading of each trip adds no distance: a few hundred metres short of 150.
        assertEquals(150.0, first.distanceKm, 0.5)
        assertEquals(14.0, first.liters, 0.0)
        assertEquals(77.56, first.costReais, 1e-9)
        assertFalse(first.counted)
        assertNotNull(first.estimatedKmPerLiter)
        assertEquals(6.29, snapshot.efficiency.gasolinaPricePerLiter!!, 1e-9)
        assertEquals(4.19, snapshot.efficiency.etanolPricePerLiter!!, 1e-9)
        assertEquals(0, snapshot.efficiency.gasolinaTanks)
        assertEquals("Posto A", snapshot.refuels[1].station)

        feed.advance(HOUR)
        feed.drive(3_660, kmh = 100.0, stepMillis = 5_000, maf = 16.8)
        feed.park(61)
        feed.insights.addRefuel(Refuel(feed.now, null, 8.0, 50.32, GASOLINA, fullTank = true))
        snapshot = feed.snapshot()
        assertEquals(2, snapshot.tanks.size)
        assertEquals(first, snapshot.tanks[1])
        val second = snapshot.tanks[0]
        assertTrue(second.distanceKm >= 100.0)
        assertTrue(second.counted)
        assertEquals(second.distanceKm / 8.0, second.kmPerLiter!!, 1e-12)
        assertEquals(1, snapshot.efficiency.gasolinaTanks)
        assertEquals(second.kmPerLiter!!, snapshot.efficiency.gasolinaKmPerLiter!!, 1e-12)
        assertFalse(snapshot.efficiency.ratioMeasured)
    }

    @Test fun snapshotCarriesWeekAndSpending() {
        val feed = Feed(now = T0 - 2 * DAY)
        feed.insights.addRefuel(Refuel(feed.now, null, 40.0, 240.0, GASOLINA, fullTank = true))
        feed.drive(600, kmh = 60.0)
        feed.park(61)
        feed.advance(2 * DAY)
        feed.drive(300, kmh = 60.0)
        val snapshot = feed.snapshot()
        val zone = TimeZone.getDefault()
        // The finished trip and the one in progress, if both are in this week.
        assertEquals(History.weekTotals(listOfNotNull(snapshot.currentTrip) + snapshot.trips, feed.now, zone), snapshot.week)
        assertEquals(History.monthlySpend(snapshot.refuels, listOfNotNull(snapshot.currentTrip) + snapshot.trips, feed.now, zone), snapshot.spending)
        assertTrue(snapshot.week!!.trips >= 1)
    }
}
