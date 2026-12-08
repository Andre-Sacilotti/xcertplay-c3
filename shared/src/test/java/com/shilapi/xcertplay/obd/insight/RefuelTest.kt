package com.shilapi.xcertplay.obd.insight

import com.shilapi.xcertplay.obd.insight.Feed.Companion.FUEL_LEVEL
import com.shilapi.xcertplay.obd.insight.Feed.Companion.MINUTE
import com.shilapi.xcertplay.obd.insight.FuelType.ETANOL
import com.shilapi.xcertplay.obd.insight.FuelType.GASOLINA
import org.junit.Assert.*
import org.junit.Test

class RefuelTest {
    private val spec = VehicleSpec()

    private fun record(at: Long, liters: Double, fuel: FuelType, full: Boolean, raw: Double, km: Double, odometer: Double? = null, price: Double = 6.0, other: Double? = null) =
        RefuelRecord(Refuel(at, odometer, liters, liters * price, fuel, full, other), raw, km)

    // ---- Pure arithmetic ----

    @Test fun tankMixesEthanolAndPriceByVolume() {
        val records = mutableListOf(record(1, 47.0, GASOLINA, true, raw = 0.0, km = 0.0, price = 6.0))
        var fill = FuelBook.fill(records, spec, 1.0)!!
        assertEquals(47.0, fill.liters!!, 0.0)
        assertEquals(0.3, fill.ethanolFraction, 0.0)
        assertEquals(GASOLINA, fill.fuel)
        // 27 L burnt, then a full tank of etanol: 27 L in, 20 L of E30 left.
        records += record(2, 27.0, ETANOL, true, raw = 27.0, km = 300.0, price = 4.0)
        fill = FuelBook.fill(records, spec, 1.0)!!
        assertEquals(47.0, fill.liters!!, 0.0)
        assertEquals((20 * 0.3 + 27 * 1.0) / 47, fill.ethanolFraction, 1e-12)
        assertEquals((20 * 6.0 + 27 * 4.0) / 47, fill.pricePerLiter!!, 1e-12)
        assertEquals(ETANOL, fill.fuel)
        // 10 L burnt, then 10 L of gasolina: mixes with the 37 L left.
        val before = fill.ethanolFraction
        records += record(3, 10.0, GASOLINA, false, raw = 37.0, km = 400.0)
        fill = FuelBook.fill(records, spec, 1.0)!!
        assertEquals(47.0, fill.liters!!, 1e-12)
        assertEquals((37 * before + 10 * 0.3) / 47, fill.ethanolFraction, 1e-12)
        // A partial refuel never overfills.
        records += record(4, 20.0, GASOLINA, false, raw = 42.0, km = 450.0)
        assertEquals(47.0, FuelBook.fill(records, spec, 1.0)!!.liters!!, 0.0)
        // Calibration scales what was burnt between refuels.
        records.removeAt(3)
        assertEquals(47.0 - 10 * 1.2 + 10, FuelBook.fill(records, spec, 1.2)!!.liters!!, 1e-12)
    }

    @Test fun levelIsUnknownBeforeTheFirstFullTank() {
        val fill = FuelBook.fill(listOf(record(1, 20.0, ETANOL, false, 0.0, 0.0)), spec, 1.0)!!
        assertNull(fill.liters)
        assertEquals(1.0, fill.ethanolFraction, 0.0)
        assertNull(FuelBook.fill(emptyList(), spec, 1.0))
    }

    @Test fun calibrationAndEconomyFromFullToFullIntervals() {
        val records = listOf(
            record(1, 40.0, GASOLINA, true, raw = 0.0, km = 0.0),
            record(2, 10.0, GASOLINA, false, raw = 5.0, km = 60.0),
            // Interval 1: 150 km, 10 + 12 = 22 L measured, 15 L estimated.
            record(3, 12.0, GASOLINA, true, raw = 15.0, km = 150.0),
            // Too short to judge (80 km): skipped for both.
            record(4, 9.0, GASOLINA, true, raw = 22.0, km = 230.0),
            // Interval 3: 200 km, half etanol: calibrates but says nothing about either fuel's km/L.
            record(5, 10.0, ETANOL, false, raw = 30.0, km = 330.0),
            record(6, 10.0, GASOLINA, true, raw = 42.0, km = 430.0),
        )
        val analysis = FuelBook.analyse(records)
        assertEquals(listOf(22.0 / 15.0, 20.0 / 20.0), analysis.ratios)
        assertEquals(mapOf(GASOLINA to 150.0 / 22.0), analysis.kmPerLiter)
    }

    @Test fun odometerDistanceWinsAndMissedDrivingIsSkipped() {
        // The refuel odometers say 300 km, the app saw 100 km of it: the estimate (5 L) is far
        // below what 300 km take at the app's own km/L (15 L), so the interval is not used.
        val missed = listOf(
            record(1, 40.0, GASOLINA, true, raw = 0.0, km = 0.0, odometer = 20_000.0),
            record(2, 7.5, GASOLINA, true, raw = 5.0, km = 100.0, odometer = 20_300.0),
        )
        val analysis = FuelBook.analyse(missed)
        assertEquals(emptyList<Double>(), analysis.ratios)
        // The measured km/L only needs the odometer and the pump.
        assertEquals(300.0 / 7.5, analysis.kmPerLiter[GASOLINA]!!, 1e-12)
        // Seen in full, the same numbers calibrate.
        val seen = listOf(missed[0], record(2, 7.5, GASOLINA, true, raw = 5.0, km = 300.0, odometer = 20_300.0))
        assertEquals(listOf(1.5), FuelBook.analyse(seen).ratios)
        // A ratio no model error explains is a forgotten refuel: skipped.
        val forgotten = listOf(missed[0], record(2, 35.0, GASOLINA, true, raw = 5.0, km = 300.0))
        assertEquals(emptyList<Double>(), FuelBook.analyse(forgotten).ratios)
    }

    @Test fun calibrationIsTheClampedMedianOfTheLastThree() {
        assertEquals(1.1, FuelBook.calibration(listOf(0.9, 1.1, 1.3, 0.7)), 1e-12)
        assertEquals(1.2, FuelBook.calibration(listOf(1.2)), 1e-12)
        assertEquals(1.15, FuelBook.calibration(listOf(1.2, 1.1)), 1e-12)
        assertEquals(1.6, FuelBook.calibration(listOf(1.7, 1.9, 1.8)), 0.0)
        assertEquals(0.6, FuelBook.calibration(listOf(0.55, 0.5, 0.52)), 0.0)
    }

    @Test fun comparisonWithMeasuredRatio() {
        val records = listOf(
            record(1, 30.0, ETANOL, true, 0.0, 0.0, price = 4.5),
            // The newest gasolina refuel also noted etanol at 4.00: newer than the 4.50 paid.
            record(2, 30.0, GASOLINA, true, 30.0, 200.0, price = 6.0, other = 4.0),
        )
        val comparison = FuelBook.comparison(records, mapOf(GASOLINA to 10.0, ETANOL to 7.0))
        assertEquals(4.0, comparison.etanolPricePerLiter!!, 1e-12)
        assertEquals(6.0, comparison.gasolinaPricePerLiter!!, 1e-12)
        assertEquals(0.7, comparison.efficiencyRatio, 1e-12)
        assertTrue(comparison.ratioMeasured)
        assertEquals(4.0 / 7.0, comparison.etanolCostPerKm!!, 1e-12)
        assertEquals(0.6, comparison.gasolinaCostPerKm!!, 1e-12)
        assertEquals(ETANOL, comparison.cheaper)
    }

    @Test fun comparisonWithDefaultsAndOneMeasuredFuel() {
        val records = listOf(record(1, 30.0, GASOLINA, true, 0.0, 0.0, price = 6.0, other = 4.5))
        val defaults = FuelBook.comparison(records, emptyMap())
        assertEquals(0.70, defaults.efficiencyRatio, 0.0)
        assertFalse(defaults.ratioMeasured)
        assertNull(defaults.etanolKmPerLiter)
        assertNull(defaults.gasolinaKmPerLiter)
        assertEquals(6.0 / 9.0, defaults.gasolinaCostPerKm!!, 1e-12)
        assertEquals(4.5 / 6.3, defaults.etanolCostPerKm!!, 1e-12)
        assertEquals(GASOLINA, defaults.cheaper)

        val oneMeasured = FuelBook.comparison(records, mapOf(GASOLINA to 12.0))
        assertEquals(12.0, oneMeasured.gasolinaKmPerLiter!!, 0.0)
        assertNull(oneMeasured.etanolKmPerLiter)
        assertEquals(4.5 / (12.0 * 0.7), oneMeasured.etanolCostPerKm!!, 1e-12)
        assertEquals(0.5, oneMeasured.gasolinaCostPerKm!!, 1e-12)
        assertEquals(GASOLINA, oneMeasured.cheaper)

        val noPrices = FuelBook.comparison(emptyList(), emptyMap())
        assertNull(noPrices.cheaper)
        assertNull(noPrices.etanolCostPerKm)
        assertNull(noPrices.gasolinaPricePerLiter)
    }

    // ---- Through the facade ----

    @Test fun refuelsTakeTheOdometerAndCanBeDeleted() {
        val feed = Feed()
        feed.insights.addRefuel(Refuel(feed.now, null, 20.0, 120.0, GASOLINA, fullTank = false))
        assertNull(feed.snapshot().refuels.single().odometerKm)
        feed.insights.setOdometer(10_000.0, feed.now)
        feed.drive(360, kmh = 100.0)
        val odometer = feed.snapshot().odometerKm!!
        feed.insights.addRefuel(Refuel(feed.now, null, 30.0, 180.0, GASOLINA, fullTank = true))
        feed.advance(MINUTE)
        feed.insights.addRefuel(Refuel(feed.now, 12_345.0, 1.0, 6.0, GASOLINA, fullTank = false))
        val refuels = feed.snapshot().refuels
        assertEquals(listOf(12_345.0, odometer, null), refuels.map { it.odometerKm })
        // Same time again: an edit, not a new refuel.
        feed.insights.addRefuel(Refuel(feed.now, 12_345.0, 2.0, 12.0, GASOLINA, fullTank = false))
        assertEquals(listOf(2.0, 30.0, 20.0), feed.snapshot().refuels.map { it.liters })
        feed.insights.deleteRefuel(feed.now)
        assertEquals(listOf(30.0, 20.0), feed.snapshot().refuels.map { it.liters })
    }

    @Test fun virtualTankAndCalibrationOverTwoFullToFullIntervals() {
        val feed = Feed()
        assertNull(feed.snapshot().tank)
        // A partial refuel first: the level is still unknown.
        feed.insights.addRefuel(Refuel(feed.now, null, 10.0, 60.0, GASOLINA, fullTank = false))
        assertNull(feed.snapshot().tank)
        feed.advance(MINUTE)
        feed.insights.addRefuel(Refuel(feed.now, null, 30.0, 180.0, GASOLINA, fullTank = true))
        val full = feed.snapshot().tank!!
        assertEquals(47.0, full.liters, 0.0)
        assertEquals(1.0, full.fraction, 0.0)
        assertEquals(0.3, full.ethanolFraction, 1e-12)
        assertEquals(47.0 * 9.0, full.rangeKm!!, 1e-9) // no trips yet: 9 km/L for gasolina
        assertTrue(full.known)

        // Interval 1: 150 km. The pump then takes 20 % more than the model estimated.
        feed.advance(MINUTE)
        feed.drive(5_400, kmh = 100.0, stepMillis = 5_000)
        feed.park(61)
        val first = feed.tripsEnded().last()
        assertEquals(150.0, first.distanceKm, 0.2)
        val estimated1 = first.fuelLiters!!
        assertEquals(47.0 - estimated1, feed.snapshot().tank!!.liters, 1e-9)
        feed.insights.addRefuel(Refuel(feed.now, null, estimated1 * 1.2, estimated1 * 1.2 * 6, GASOLINA, fullTank = true))
        assertEquals(1.2, feed.snapshot().fuelCalibration, 1e-9)
        assertEquals(1.2, feed.insights.settings.fuelCalibration, 1e-9)
        assertEquals(1, feed.snapshot().calibrationSamples)
        assertEquals(47.0, feed.snapshot().tank!!.liters, 1e-9)

        // Interval 2: 150 km, a 5 L top-up on the way, then 10 % more than estimated in all.
        feed.advance(MINUTE)
        feed.drive(5_400, kmh = 100.0, stepMillis = 5_000)
        feed.park(61)
        val second = feed.tripsEnded().last()
        val estimated2 = second.fuelLiters!! / 1.2 // trips carry the calibration of their time
        assertEquals(47.0 - estimated2 * 1.2, feed.snapshot().tank!!.liters, 1e-9)
        feed.insights.addRefuel(Refuel(feed.now, null, 5.0, 30.0, GASOLINA, fullTank = false))
        assertEquals(47.0 - estimated2 * 1.2 + 5, feed.snapshot().tank!!.liters, 1e-9)
        feed.advance(MINUTE)
        feed.insights.addRefuel(Refuel(feed.now, null, estimated2 * 1.1 - 5, (estimated2 * 1.1 - 5) * 6, GASOLINA, fullTank = true))
        assertEquals(1.15, feed.snapshot().fuelCalibration, 1e-9)
        assertEquals(2, feed.snapshot().calibrationSamples)
        // Measured economy: 300 km over every litre the pump put in since the first full tank.
        val pumped = estimated1 * 1.2 + estimated2 * 1.1
        assertEquals((first.distanceKm + second.distanceKm) / pumped, feed.snapshot().fuel.gasolinaKmPerLiter!!, 1e-9)

        // The tank drains with the calibrated model, and the range uses the recent trips' km/L.
        feed.advance(MINUTE)
        feed.drive(1_800, kmh = 100.0, stepMillis = 5_000)
        val used = feed.snapshot().currentTrip!!.fuelLiters!!
        val tank = feed.snapshot().tank!!
        assertEquals(47.0 - used, tank.liters, 1e-9)
        assertEquals(tank.liters / 47.0, tank.fraction, 1e-12)
        assertEquals(tank.liters * second.distanceKm / second.fuelLiters!!, tank.rangeKm!!, 1e-6)

        // Deleting the refuels the calibration came from puts it back to 1.0.
        feed.insights.deleteRefuel(feed.now - 1_800_000 - MINUTE)
        assertEquals(1.2, feed.snapshot().fuelCalibration, 1e-9)
        for (refuel in feed.snapshot().refuels) feed.insights.deleteRefuel(refuel.atMillis)
        assertEquals(1.0, feed.snapshot().fuelCalibration, 0.0)
        assertEquals(0, feed.snapshot().calibrationSamples)
        assertNull(feed.snapshot().tank)
    }

    @Test fun lowFuelAlertAndAnEstimateBelowEmpty() {
        val feed = Feed(CarInsights(InsightSettings(spec = VehicleSpec(tankLiters = 10.0))))
        feed.insights.addRefuel(Refuel(feed.now, null, 10.0, 60.0, GASOLINA, fullTank = true))
        // ~14.7 L/h: three litres in about twelve minutes.
        feed.drive(780, kmh = 50.0, maf = 40.0)
        val tank = feed.snapshot().tank!!
        assertTrue(tank.known)
        assertTrue("${tank.liters}", tank.liters < 7.0)
        val alert = feed.raised().single()
        assertEquals(AlertKind.LOW_FUEL, alert.kind)
        assertEquals(AlertLevel.WARNING, alert.level)
        assertTrue(alert.message, alert.message.startsWith("Restam cerca de 7 L no tanque, uns "))
        // Far below empty: a refuel went unregistered, so nothing is claimed any more.
        feed.drive(2_700, kmh = 50.0, maf = 40.0)
        val lost = feed.snapshot().tank!!
        assertFalse(lost.known)
        assertEquals(0.0, lost.liters, 0.0)
        assertNull(lost.rangeKm)
        assertEquals(emptyList<String>(), feed.alertKeys())
        // A full tank fixes everything.
        feed.insights.addRefuel(Refuel(feed.now, null, 10.0, 60.0, GASOLINA, fullTank = true))
        assertTrue(feed.snapshot().tank!!.known)
    }

    @Test fun fuelLevelRiseBetweenTripsSuggestsARefuel() {
        val feed = Feed()
        assertNull(feed.snapshot().fuelLevelPercent)
        feed.drive(240, kmh = 30.0, extra = mapOf(FUEL_LEVEL to 21.0))
        feed.park(61)
        assertEquals(21.0, feed.snapshot().fuelLevelPercent!!, 0.0)
        feed.advance(10 * MINUTE)
        feed.drive(240, kmh = 30.0, extra = mapOf(FUEL_LEVEL to 64.0))
        val event = feed.events.filterIsInstance<InsightEvent.RefuelSuspected>().single()
        assertEquals(21.0, event.levelBeforePercent, 0.0)
        assertEquals(64.0, event.levelAfterPercent, 0.0)
        feed.park(61)
        // A small rise (the gauge settling on a slope) is no refuel.
        feed.drive(240, kmh = 30.0, extra = mapOf(FUEL_LEVEL to 70.0))
        assertEquals(1, feed.events.filterIsInstance<InsightEvent.RefuelSuspected>().size)
    }
}
