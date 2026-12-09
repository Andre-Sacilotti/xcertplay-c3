package com.shilapi.xcertplay.obd.insight

import com.shilapi.xcertplay.obd.DtcEntry
import com.shilapi.xcertplay.obd.DtcReport
import com.shilapi.xcertplay.obd.FreezeFrame
import com.shilapi.xcertplay.obd.ReadinessMonitor
import com.shilapi.xcertplay.obd.insight.Feed.Companion.COOLANT
import com.shilapi.xcertplay.obd.insight.Feed.Companion.FUEL_SYSTEM
import com.shilapi.xcertplay.obd.insight.Feed.Companion.MINUTE
import org.junit.Assert.*
import org.junit.Test

/** Every state file an earlier version wrote must load whole; what this version adds must round-trip. */
class CompatibilityTest {
    /**
     * A synthetic state in the format of the build before trip extras, diagnostics and the
     * learned ranges: every line type that build wrote, with only the keys it knew.
     */
    private val oldFormat = listOf(
        "CarInsights\t1",
        "settings\tdisplacement=1.36\ttank=47.0\tve=0.8\tgasEthanol=0.3\tcoolantWarn=108.0\tcoolantCritical=112.0\tfanSuspect=106.0\t" +
            "chargingLow=12.8\tchargingHigh=15.0\trestingLow=12.2\tcrankLow=9.6\tlowFuel=7.0\tspeedCorrection=1.02\tfuelCalibration=1.1",
        "meter\tkm=31.5\traw=3.25\tanchor=120000.0\tanchorKm=12.0\tcalibrated=true\tseen=1796800000000",
        "trip\tstart=1796790000000\tend=1796791200000\tkm=8.25\tmoving=900000\tidle=180000\tmaxSpeed=72.0\tfuelL=0.91\tmaxCoolant=104.0\tminV=13.6\tmaxV=14.1\tfuel=GASOLINA\tcost=5.73",
        "trip\tstart=1796770000000\tend=1796770600000\tkm=3.5\tmoving=420000\tidle=120000\tmaxSpeed=45.0\tfuelL=0.4\tmaxCoolant=98.0\tminV=13.5\tmaxV=13.9",
        "trip\tstart=1796760000000\tend=1796760300000\tkm=0.4\tmoving=60000\tidle=200000\tmaxSpeed=20.0",
        "current\tstart=1796799000000\tlast=1796799990000\tkm=4.5\tmoving=600000\tidle=90000\tmaxSpeed=55.0\traw=0.41\tfuelSeen=true\tmaxCoolant=101.0\t" +
            "minV=13.7\tmaxV=14.0\tspeedAt=1796799989000\tspeed=12.0\tfuelAt=1796799990000\tlph=2.9",
        "ledger\tat=1796760000000\traw=0.0\tkm=0.0",
        "ledger\tat=1796760300000\traw=0.05\tkm=0.4",
        "ledger\tat=1796770000000\traw=0.05\tkm=0.4",
        "ledger\tat=1796770600000\traw=0.45\tkm=3.9",
        "ledger\tat=1796790000000\traw=0.45\tkm=3.9",
        "ledger\tat=1796791200000\traw=1.36\tkm=12.15",
        "ledger\tat=1796799000000\traw=1.36\tkm=12.15",
        "refuel\tat=1796765000000\todo=120000.0\tliters=38.5\ttotal=242.55\tfuel=GASOLINA\tfull=true\tother=4.29\traw=0.05\tkm=0.4",
        "refuel\tat=1796795000000\todo=120011.7\tliters=4.0\ttotal=16.76\tfuel=ETANOL\tfull=false\traw=1.36\tkm=12.15",
        "maint\tid=oil\tname=Óleo e filtro de óleo\tkm=10000.0\tmonths=6\tlastKm=115000.0\tlastAt=1790000000000",
        "maint\tid=air_filter\tname=Filtro de ar\tkm=10000.0\tmonths=12",
        "maint\tid=fuel_filter\tname=Filtro de combustível\tkm=10000.0\tmonths=12",
        "maint\tid=spark_plugs\tname=Velas\tkm=20000.0",
        "maint\tid=timing_belt\tname=Correia dentada\tkm=50000.0\tmonths=48",
        "maint\tid=brake_fluid\tname=Fluido de freio\tmonths=24",
        "maint\tid=coolant\tname=Aditivo do radiador\tkm=40000.0\tmonths=24",
        "maint\tid=wipers\tname=Palhetas\tmonths=12\tlastAt=1780000000000",
        "crank\tat=1796798990000\tresting=12.3\tmin=10.1",
        "battery\tresting=12.3",
        "dtc\tseen=P0480\tcurrent=P0480\tmil=false\tcount=1",
        "fuellevel\tawaiting=false",
        "alert\tkey=CHECK_ENGINE\tkind=CHECK_ENGINE\tlevel=WARNING\ttitle=Falha registrada no motor\t" +
            "message=A central do motor registrou o código P0480: vale levar o carro a uma oficina para diagnóstico.\tsince=1796798000000",
        "dismiss\tkey=CHECK_ENGINE\tat=1796799500000",
        "",
    ).joinToString("\n")

    private val now = 1_796_800_000_000L

    @Test fun anOldStateLoadsWholeAndTakesDefaultsForTheRest() {
        val insights = CarInsights()
        assertEquals(0, insights.restore(oldFormat, now))
        val snapshot = insights.snapshot(now)

        val settings = insights.settings
        assertEquals(108.0, settings.thresholds.coolantWarnC, 0.0)
        assertEquals(112.0, settings.thresholds.coolantCriticalC, 0.0)
        assertEquals(1.02, settings.speedCorrection, 0.0)
        assertEquals(1.1, settings.fuelCalibration, 0.0)
        assertEquals(12.3, settings.thresholds.chargingCriticalVolts, 0.0)
        assertFalse(settings.breakReminder)

        assertEquals(listOf(1_796_790_000_000L, 1_796_770_000_000L, 1_796_760_000_000L), snapshot.trips.map { it.startMillis })
        val old = snapshot.trips.first()
        assertEquals(8.25, old.distanceKm, 0.0)
        assertEquals(5.73, old.costReais!!, 0.0)
        assertEquals(FuelType.GASOLINA, old.fuel)
        // Not measured back then: null, not zero.
        assertNull(old.ecoScore)
        assertNull(old.hardBrakes)
        assertNull(old.engineBrakeKm)
        assertNull(old.idleFuelLiters)
        assertNull(old.maxRpm)

        val current = snapshot.currentTrip!!
        assertEquals(1_796_799_000_000L, current.startMillis)
        assertEquals(4.5, current.distanceKm, 0.0)
        assertEquals(0, current.hardBrakes)
        assertEquals(0.0, current.engineBrakeKm!!, 0.0)

        assertEquals(120_000.0 + 31.5 - 12.0, snapshot.odometerKm!!, 1e-9)
        assertEquals(2, snapshot.refuels.size)
        assertNull(snapshot.refuels.first().station)
        assertEquals(6.3, snapshot.fuel.gasolinaPricePerLiter!!, 1e-9)
        assertEquals(4.19, snapshot.fuel.etanolPricePerLiter!!, 1e-9)
        assertEquals(6.3, snapshot.efficiency.gasolinaPricePerLiter!!, 1e-9)
        assertEquals(emptyList<TankInterval>(), snapshot.tanks)

        // The saved items keep their history; the new defaults join them; the user's own item stays.
        val maintenance = snapshot.maintenance.associateBy { it.item.id }
        assertEquals(115_000.0, maintenance.getValue("oil").item.lastDoneKm!!, 0.0)
        assertEquals(10_000.0, maintenance.getValue("oil").item.intervalKm!!, 0.0)
        assertEquals(1_780_000_000_000L, maintenance.getValue("wipers").item.lastDoneMillis)
        assertEquals(30, maintenance.getValue("tire_pressure").item.intervalDays)
        assertEquals(30, maintenance.getValue("cold_start_tank").item.intervalDays)
        assertNull(maintenance.getValue("oil").item.intervalDays)
        assertEquals(10, snapshot.maintenance.size)

        assertEquals(10.1, snapshot.lastCrank!!.minVolts, 0.0)
        assertEquals(12.3, snapshot.restingVolts!!, 0.0)
        // The dismissed check-engine alert stays dismissed.
        assertEquals(emptyList<String>(), snapshot.alerts.map { it.key }.filter { it == "CHECK_ENGINE" })
        assertNull(snapshot.diagnostics)
        assertNull(snapshot.coolantLearned)
        assertEquals(0.0, snapshot.engineHours, 0.0)
        assertNull(snapshot.drivingSinceMillis)

        // Saved again in the new format and loaded once more, nothing changes.
        val again = CarInsights()
        assertEquals(0, again.restore(insights.save(), now))
        assertEquals(snapshot, again.snapshot(now))
        assertEquals(insights.settings, again.settings)
        assertEquals(insights.save(), again.save())
    }

    @Test fun everyNewFieldRoundTrips() {
        val feed = Feed(CarInsights(InsightSettings(thresholds = AlertThresholds(chargingCriticalVolts = 12.1), breakReminder = false)))
        feed.insights.addRefuel(Refuel(feed.now, null, 40.0, 252.0, FuelType.GASOLINA, fullTank = true, station = "Posto\tCentro"))
        feed.drive(600, kmh = 50.0, extra = mapOf(COOLANT to 50.0, FUEL_SYSTEM to 2.0))
        feed.drive(30, kmh = 50.0, rpm = 3_500.0, extra = mapOf(COOLANT to 55.0, FUEL_SYSTEM to 4.0))
        feed.drive(600, kmh = 50.0, extra = mapOf(COOLANT to 92.0))
        feed.park(61)
        feed.insights.updateMaintenanceItem(MaintenanceItem("wash", "Lavagem", null, null, null, feed.now, intervalDays = 14))
        feed.insights.markMaintenanceDone("tire_pressure", null, feed.now)
        feed.insights.onDiagnostics(
            DtcReport(
                codes = listOf(DtcEntry("P0302", confirmed = true, pending = false), DtcEntry("P0171", confirmed = false, pending = true)),
                milOn = true, dtcCount = 1, distanceWithMilKm = 38.0,
                monitors = listOf(ReadinessMonitor("misfire", "Falha de ignição", true), ReadinessMonitor("catalyst", "Catalisador", false)),
                freezeFrame = FreezeFrame("P0302", 2_300.0, 64.0, 91.0, 72.2),
                readAtMillis = feed.now,
            ),
        )
        feed.advance(5 * MINUTE)
        feed.drive(120, kmh = 30.0, extra = mapOf(COOLANT to 90.0))
        val snapshot = feed.snapshot()
        assertNotNull(snapshot.diagnostics)
        assertNotNull(snapshot.currentTrip)
        assertTrue(snapshot.lastTrip!!.coldEngineRevs!! >= 1)
        assertTrue(snapshot.engineHours > 0)
        assertNotNull(snapshot.drivingSinceMillis)

        val text = feed.insights.save()
        val copy = CarInsights()
        assertEquals(0, copy.restore(text, feed.now))
        assertEquals(snapshot.copy(economy = LiveEconomy(null, null, null)), copy.snapshot(feed.now))
        assertEquals(feed.insights.settings, copy.settings)
        assertEquals(12.1, copy.settings.thresholds.chargingCriticalVolts, 0.0)
        assertFalse(copy.settings.breakReminder)
        assertEquals("Posto\tCentro", copy.snapshot(feed.now).refuels.single().station)
        assertEquals(14, copy.snapshot(feed.now).maintenance.single { it.item.id == "wash" }.item.intervalDays)
        assertEquals(text.replace(Regex("seen=\\d+"), ""), copy.save().replace(Regex("seen=\\d+"), ""))
    }

    @Test fun garbledNewLinesCostOnlyThemselves() {
        val feed = Feed()
        feed.insights.onDiagnostics(DtcReport(listOf(DtcEntry("P0480", true, false)), false, 1, null, emptyList(), null, feed.now))
        val clean = CarInsights().apply { restore(feed.insights.save(), feed.now) }.snapshot(feed.now)
        val text = feed.insights.save() + listOf(
            "diag\tcodes=P0101:C",
            "coolanthist\tms=abc:1",
            "trip\tstart=1\tend=2\tkm=1.0\thardBrakes=x",
        ).joinToString("\n")
        val insights = CarInsights()
        assertEquals(3, insights.restore(text, feed.now))
        assertEquals(clean, insights.snapshot(feed.now))
    }
}
