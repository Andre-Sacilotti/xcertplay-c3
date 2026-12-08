package com.shilapi.xcertplay.obd.insight

import com.shilapi.xcertplay.obd.insight.Feed.Companion.FUEL_SYSTEM
import com.shilapi.xcertplay.obd.insight.Feed.Companion.INTAKE
import com.shilapi.xcertplay.obd.insight.Feed.Companion.LOAD
import com.shilapi.xcertplay.obd.insight.Feed.Companion.LONG_TRIM
import com.shilapi.xcertplay.obd.insight.Feed.Companion.MAF
import com.shilapi.xcertplay.obd.insight.Feed.Companion.MAP
import com.shilapi.xcertplay.obd.insight.Feed.Companion.RPM
import com.shilapi.xcertplay.obd.insight.Feed.Companion.SHORT_TRIM
import com.shilapi.xcertplay.obd.insight.Feed.Companion.SPEED
import com.shilapi.xcertplay.obd.insight.FuelModel.Inputs
import org.junit.Assert.*
import org.junit.Test

class FuelModelTest {
    private val spec = VehicleSpec()

    @Test fun speedDensityWorkedExample() {
        // 2000 rpm, 50 kPa, 30 °C on the C3 (1.36 L, VE 0.80), gasolina E30, no trims.
        // Air: 0.00136 m³ × 0.80 × 2000 / 120 = 0.018133 m³/s; 50 000 Pa × 0.018133 / (287.05 × 303.15) = 10.419 g/s.
        // Blend: 0.7 × 0.745 + 0.3 × 0.809 = 0.7642 kg/L; ethanol mass 0.2427 / 0.7642 = 31.76 %;
        // AFR 0.6824 × 14.7 + 0.3176 × 8.7 = 12.794. Fuel 10.419 / 12.794 = 0.8143 g/s = 3.836 L/h.
        val inputs = Inputs(rpm = 2_000.0, manifoldKpa = 50.0, intakeC = 30.0)
        assertEquals(10.419, FuelModel.airGramsPerSecond(inputs, spec)!!, 0.001)
        assertEquals(0.7642, FuelModel.density(0.3), 1e-9)
        assertEquals(12.794, FuelModel.stoichiometricAfr(0.3), 0.001)
        assertEquals(3.836, FuelModel.litersPerHour(inputs, spec, 0.3, 1.0)!!, 0.001)
        // A missing intake temperature counts as 30 °C.
        assertEquals(3.836, FuelModel.litersPerHour(Inputs(rpm = 2_000.0, manifoldKpa = 50.0), spec, 0.3, 1.0)!!, 0.001)
    }

    @Test fun blendEndpointsAndMonotonicity() {
        assertEquals(14.7, FuelModel.stoichiometricAfr(0.0), 1e-9)
        assertEquals(8.7, FuelModel.stoichiometricAfr(1.0), 1e-9)
        assertEquals(0.745, FuelModel.density(0.0), 1e-9)
        assertEquals(0.809, FuelModel.density(1.0), 1e-9)
        // Same air, more ethanol: more litres (the reason etanol does fewer km/L).
        val inputs = Inputs(massAirFlow = 10.0)
        val gasolina = FuelModel.litersPerHour(inputs, spec, 0.3, 1.0)!!
        val etanol = FuelModel.litersPerHour(inputs, spec, 1.0, 1.0)!!
        assertEquals(10.0 / 8.7 * 3.6 / 0.809, etanol, 1e-9)
        assertTrue(etanol / gasolina in 1.3..1.45)
    }

    @Test fun mafWinsOverSpeedDensityAndTrimsAndCalibrationScale() {
        val maf = Inputs(massAirFlow = 12.0, rpm = 2_000.0, manifoldKpa = 50.0)
        assertEquals(12.0, FuelModel.airGramsPerSecond(maf, spec)!!, 0.0)
        val base = FuelModel.litersPerHour(maf, spec, 0.3, 1.0)!!
        assertEquals(12.0 / FuelModel.stoichiometricAfr(0.3) * 3.6 / 0.7642, base, 1e-9)
        val trimmed = FuelModel.litersPerHour(Inputs(massAirFlow = 12.0, shortTrim = 5.0, longTrim = 3.0), spec, 0.3, 1.0)!!
        assertEquals(base * 1.08, trimmed, 1e-9)
        assertEquals(base * 1.2, FuelModel.litersPerHour(maf, spec, 0.3, 1.2)!!, 1e-9)
        // A bigger VE means more air in speed density only.
        val ve = spec.copy(volumetricEfficiency = 0.9)
        val speedDensity = Inputs(rpm = 2_000.0, manifoldKpa = 50.0)
        assertEquals(FuelModel.airGramsPerSecond(speedDensity, spec)!! * 0.9 / 0.8, FuelModel.airGramsPerSecond(speedDensity, ve)!!, 1e-9)
    }

    @Test fun fuelCutAndMissingInputs() {
        val air = Inputs(rpm = 1_800.0, manifoldKpa = 25.0, fuelSystem = 4.0)
        assertEquals(0.0, FuelModel.litersPerHour(air, spec, 0.3, 1.0)!!, 0.0)
        assertEquals(0.0, FuelModel.litersPerHour(Inputs(rpm = 1_800.0, manifoldKpa = 25.0, load = 1.5), spec, 0.3, 1.0)!!, 0.0)
        // Low load at idle speed is not a cut: the engine is idling.
        assertTrue(FuelModel.litersPerHour(Inputs(rpm = 900.0, manifoldKpa = 30.0, load = 1.5), spec, 0.3, 1.0)!! > 0)
        assertTrue(FuelModel.litersPerHour(Inputs(rpm = 1_800.0, manifoldKpa = 25.0, fuelSystem = 2.0), spec, 0.3, 1.0)!! > 0)
        assertNull(FuelModel.litersPerHour(Inputs(rpm = 2_000.0), spec, 0.3, 1.0))
        assertNull(FuelModel.litersPerHour(Inputs(manifoldKpa = 50.0, fuelSystem = 4.0), spec, 0.3, 1.0))
    }

    @Test fun liveEconomyUsesFreshInputsOnly() {
        val feed = Feed()
        feed.read(RPM, 2_000.0)
        feed.read(MAP, 50.0)
        feed.read(INTAKE, 30.0)
        feed.read(SPEED, 60.0)
        val economy = feed.snapshot().economy
        assertEquals(3.836, economy.litersPerHour!!, 0.001)
        assertEquals(60.0, economy.speedKmh!!, 0.0)
        assertEquals(60.0 / 3.836, economy.kmPerLiter!!, 0.01)
        // Trims apply when fresh.
        feed.read(SHORT_TRIM, 2.0)
        feed.read(LONG_TRIM, 3.0)
        assertEquals(3.836 * 1.05, feed.snapshot().economy.litersPerHour!!, 0.001)
        // Six seconds later everything is stale.
        feed.advance(6_000)
        assertEquals(LiveEconomy(null, null, null), feed.snapshot().economy)
        // Too slow for a meaningful km/L.
        feed.read(RPM, 900.0)
        feed.read(MAP, 32.0)
        feed.read(SPEED, 3.0)
        assertNull(feed.snapshot().economy.kmPerLiter)
        assertNotNull(feed.snapshot().economy.litersPerHour)
        // Decelerating with the injectors cut: 0 L/h, so no km/L either.
        feed.read(FUEL_SYSTEM, 4.0)
        feed.read(SPEED, 40.0)
        assertEquals(0.0, feed.snapshot().economy.litersPerHour!!, 0.0)
        assertNull(feed.snapshot().economy.kmPerLiter)
        feed.read(FUEL_SYSTEM, 2.0)
        feed.read(LOAD, 1.0)
        feed.read(RPM, 2_200.0)
        assertEquals(0.0, feed.snapshot().economy.litersPerHour!!, 0.0)
        feed.read(MAF, 8.0)
        feed.read(LOAD, 30.0)
        assertTrue(feed.snapshot().economy.litersPerHour!! > 0)
    }

    @Test fun liveEconomyFollowsTheTankAndTheCorrections() {
        val feed = Feed(CarInsights(InsightSettings(speedCorrection = 1.05, fuelCalibration = 1.1)))
        feed.read(MAF, 10.0)
        feed.read(SPEED, 50.0)
        val gasolina = 10.0 / FuelModel.stoichiometricAfr(0.3) * 3.6 / FuelModel.density(0.3) * 1.1
        assertEquals(gasolina, feed.snapshot().economy.litersPerHour!!, 1e-9)
        assertEquals(52.5, feed.snapshot().economy.speedKmh!!, 1e-9)
        feed.insights.addRefuel(Refuel(feed.now, null, 47.0, 200.0, FuelType.ETANOL, fullTank = true))
        val etanol = 10.0 / 8.7 * 3.6 / 0.809 * 1.1
        assertEquals(etanol, feed.snapshot().economy.litersPerHour!!, 1e-9)
    }
}
