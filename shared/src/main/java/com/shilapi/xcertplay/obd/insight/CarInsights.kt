package com.shilapi.xcertplay.obd.insight

import com.shilapi.xcertplay.obd.ObdReading

/*
 * What the app makes of the OBD readings: trips, fuel use, a virtual fuel tank, etanol vs
 * gasolina, maintenance by distance, and alerts. Pure Kotlin, no Android: the app feeds readings
 * with wall-clock times and persists [CarInsights.save] text. User-facing text is pt-BR, like the
 * rest of the obd package.
 *
 * Car-specific numbers (thresholds, volumetric efficiency, tank size) are first guesses for the
 * Citroën C3 1.4 flex 2009 and are meant to be refined from real recordings; they all live in
 * [InsightSettings] so refining them is a settings change, not a code change.
 */

enum class FuelType { ETANOL, GASOLINA }

data class VehicleSpec(
    /** C3 1.4 8v TU3: 1360 cm³. */
    val displacementLiters: Double = 1.36,
    val tankLiters: Double = 47.0,
    /** Speed-density air estimate when the car has no MAF sensor; refined by [CarInsights] calibration. */
    val volumetricEfficiency: Double = 0.80,
    /** Ethanol share of Brazilian pump gasoline (E30 since August 2025). */
    val gasolineEthanolFraction: Double = 0.30,
)

data class AlertThresholds(
    val coolantWarnC: Double = 110.0,
    val coolantCriticalC: Double = 115.0,
    /** Stopped with the engine running at or above this: the radiator fan may not be switching on. */
    val fanSuspectC: Double = 107.0,
    /** Engine running, battery below this: the alternator is not charging. */
    val chargingLowVolts: Double = 12.8,
    val chargingHighVolts: Double = 15.0,
    /** Ignition on, engine off, below this: weak or discharged battery. */
    val restingLowVolts: Double = 12.2,
    /** Lowest voltage while cranking below this: the battery is struggling to start the car. */
    val crankLowVolts: Double = 9.6,
    val lowFuelLiters: Double = 7.0,
)

data class InsightSettings(
    val spec: VehicleSpec = VehicleSpec(),
    val thresholds: AlertThresholds = AlertThresholds(),
    /** Multiplies OBD speed before distance is integrated; refined against the dashboard odometer. */
    val speedCorrection: Double = 1.0,
    /** Multiplies the estimated fuel use; refined from full-tank to full-tank refuels. */
    val fuelCalibration: Double = 1.0,
)

enum class AlertKind {
    COOLANT_HIGH, COOLANT_CRITICAL, FAN_SUSPECT, CHARGING_LOW, CHARGING_HIGH, BATTERY_WEAK,
    CRANK_WEAK, CHECK_ENGINE, LOW_FUEL, MAINTENANCE_DUE,
}

enum class AlertLevel { INFO, WARNING, CRITICAL }

/** [key] identifies one alert instance (a maintenance alert per item: "MAINTENANCE_DUE:oil"). */
data class CarAlert(
    val kind: AlertKind,
    val level: AlertLevel,
    val title: String,
    val message: String,
    val sinceMillis: Long,
    val key: String = kind.name,
)

/** A finished or in-progress trip. Fuel and cost are null when the car lacks the inputs or no price is known. */
data class TripSummary(
    val startMillis: Long,
    val endMillis: Long,
    val distanceKm: Double,
    /** Time with speed above zero. */
    val movingMillis: Long,
    /** Engine running, car stopped. */
    val idleMillis: Long,
    val maxSpeedKmh: Double,
    val fuelLiters: Double?,
    val maxCoolantC: Double?,
    val minVolts: Double?,
    val maxVolts: Double?,
    val fuel: FuelType?,
    val costReais: Double?,
) {
    val durationMillis: Long get() = endMillis - startMillis
    /** Distance over moving time. */
    val averageSpeedKmh: Double? get() = if (movingMillis > 0) distanceKm / (movingMillis / 3_600_000.0) else null
    val kmPerLiter: Double? get() = fuelLiters?.takeIf { it > 0.05 }?.let { distanceKm / it }
}

data class Refuel(
    val atMillis: Long,
    /** Odometer when refuelling, from the insight odometer; null when it is not known yet. */
    val odometerKm: Double?,
    val liters: Double,
    val totalReais: Double,
    val fuel: FuelType,
    val fullTank: Boolean,
    /** Price per litre of the other fuel at the same station, for the etanol vs gasolina comparison. */
    val otherFuelPricePerLiter: Double? = null,
) {
    val pricePerLiter: Double get() = if (liters > 0) totalReais / liters else 0.0
}

data class MaintenanceItem(
    val id: String,
    val name: String,
    val intervalKm: Double?,
    val intervalMonths: Int?,
    val lastDoneKm: Double?,
    val lastDoneMillis: Long?,
)

data class MaintenanceStatus(
    val item: MaintenanceItem,
    /** Negative when overdue; null when the item has no km interval or the odometer is unknown. */
    val remainingKm: Double?,
    val remainingDays: Int?,
    val due: Boolean,
    /** Within 500 km or 15 days of being due. */
    val soon: Boolean,
)

/** [known] is false until the first full-tank refuel: before that the level is a guess. */
data class TankEstimate(
    val liters: Double,
    val fraction: Double,
    /** 0.0 pure gasoline, 1.0 etanol hidratado; mixes by volume at each refuel. */
    val ethanolFraction: Double,
    val rangeKm: Double?,
    val known: Boolean,
)

data class LiveEconomy(
    val litersPerHour: Double?,
    val kmPerLiter: Double?,
    val speedKmh: Double?,
)

data class FuelComparison(
    val etanolPricePerLiter: Double?,
    val gasolinaPricePerLiter: Double?,
    val etanolKmPerLiter: Double?,
    val gasolinaKmPerLiter: Double?,
    /** Etanol km/L over gasolina km/L: measured on this car when both are known, otherwise 0.70. */
    val efficiencyRatio: Double,
    val ratioMeasured: Boolean,
    /** Null until both prices are known. */
    val cheaper: FuelType?,
    val etanolCostPerKm: Double?,
    val gasolinaCostPerKm: Double?,
)

data class CrankEvent(val atMillis: Long, val restingVolts: Double?, val minVolts: Double)

data class InsightSnapshot(
    val odometerKm: Double?,
    val currentTrip: TripSummary?,
    val lastTrip: TripSummary?,
    /** Newest first. */
    val trips: List<TripSummary>,
    val economy: LiveEconomy,
    val tank: TankEstimate?,
    /** Newest first. */
    val refuels: List<Refuel>,
    val fuel: FuelComparison,
    val fuelCalibration: Double,
    /** Full-tank to full-tank intervals behind [fuelCalibration]. */
    val calibrationSamples: Int,
    val speedCorrection: Double,
    val maintenance: List<MaintenanceStatus>,
    /** Active and not dismissed, most severe first. */
    val alerts: List<CarAlert>,
    val lastCrank: CrankEvent?,
    val restingVolts: Double?,
    /** The car reports PID 2F, so refuels can be detected; otherwise the user registers them. */
    val fuelLevelPercent: Double?,
)

sealed interface InsightEvent {
    data class TripEnded(val trip: TripSummary) : InsightEvent
    data class AlertRaised(val alert: CarAlert) : InsightEvent
    /** The fuel level rose between two trips (needs PID 2F); the app offers the refuel form. */
    data class RefuelSuspected(val atMillis: Long, val levelBeforePercent: Double, val levelAfterPercent: Double) : InsightEvent
}

/**
 * The facade. Thread-safe: every public method is synchronized. Events go to [listener] on the
 * calling thread, after the state is updated.
 */
class CarInsights(settings: InsightSettings = InsightSettings()) {
    var listener: ((InsightEvent) -> Unit)? = null

    private val lock = Any()
    private var engine = InsightEngine(settings)

    /** Current settings, including the refined [InsightSettings.speedCorrection] and [InsightSettings.fuelCalibration]. */
    val settings: InsightSettings get() = synchronized(lock) { engine.settings }

    /** One OBD reading. [pid] uses ObdPids numbering; -1 is the adapter's battery voltage. */
    fun onReading(pid: Int, value: Double, atMillis: Long): Unit = update { it.onReading(pid, value, atMillis) }

    /**
     * Same as the (pid, value) form, plus the check-engine lamp from PID 01's raw bytes: its
     * decoded value is the code count and cannot carry the lamp bit. Readings without a value are ignored.
     */
    fun onReading(reading: ObdReading, atMillis: Long) {
        val value = reading.value ?: return
        val lamp = if (reading.pid == 0x01 && reading.raw.isNotEmpty()) reading.raw[0] and 0x80 != 0 else null
        update { it.onReading(reading.pid, value, atMillis, lamp) }
    }

    /** The adapter link dropped or the engine computer went silent. */
    fun onLinkDown(atMillis: Long): Unit = update { it.onLinkDown(atMillis) }

    /** Call about once a minute: ends a trip after inactivity and refreshes time-based alerts. */
    fun onTick(atMillis: Long): Unit = update { it.onTick(atMillis) }

    /** Stored codes from a survey or a periodic read, and the check-engine lamp. */
    fun onDtcs(codes: List<String>, milOn: Boolean, atMillis: Long): Unit = update { it.onDtcs(codes, milOn, atMillis) }

    fun addRefuel(refuel: Refuel): Unit = update { it.addRefuel(refuel) }
    fun deleteRefuel(atMillis: Long): Unit = update { it.deleteRefuel(atMillis) }

    /** The dashboard odometer, typed in by the user. */
    fun setOdometer(km: Double, atMillis: Long): Unit = update { it.setOdometer(km, atMillis) }

    fun markMaintenanceDone(id: String, atKm: Double?, atMillis: Long): Unit = update { it.markMaintenanceDone(id, atKm, atMillis) }
    fun updateMaintenanceItem(item: MaintenanceItem): Unit = update { it.updateMaintenanceItem(item) }
    fun updateSettings(settings: InsightSettings): Unit = update { it.updateSettings(settings) }

    /**
     * Coolant thresholds from before this car was driven. The C3's fan starts at 104-105 °C and
     * the coolant reached 108 °C for 9 s in normal traffic, so the first build's 105/110/103 and
     * the second's 108/112/106 both risked a false alarm. Moves exactly those two sets to the
     * calibrated 110/115/107; any other setting, including one the user changed, is left alone.
     * Returns true when it changed something.
     */
    fun migrateLegacyCoolantThresholds(): Boolean {
        val current = settings
        val thresholds = current.thresholds
        val legacy = (thresholds.coolantWarnC == 105.0 && thresholds.coolantCriticalC == 110.0 && thresholds.fanSuspectC == 103.0) ||
            (thresholds.coolantWarnC == 108.0 && thresholds.coolantCriticalC == 112.0 && thresholds.fanSuspectC == 106.0)
        if (!legacy) return false
        updateSettings(
            current.copy(
                thresholds = thresholds.copy(coolantWarnC = 110.0, coolantCriticalC = 115.0, fanSuspectC = 107.0),
            ),
        )
        return true
    }

    /** Hides an alert until it clears and is raised again, or for 30 minutes. */
    fun dismiss(alertKey: String, atMillis: Long): Unit = update { it.dismiss(alertKey, atMillis) }

    fun snapshot(atMillis: Long): InsightSnapshot = synchronized(lock) { engine.snapshot(atMillis) }

    /** Whole state as text; [restore] reads any earlier version of it and ignores what it can't parse. */
    fun save(): String = synchronized(lock) { InsightStore.save(engine) }

    /**
     * Replaces the whole state with [text]. A trip the app died in is closed at its last reading
     * when that is 3 minutes or more before [atMillis] (emitting [InsightEvent.TripEnded]);
     * otherwise it goes on with the next readings.
     */
    /** Loads [text] from [save]; returns the number of garbled lines it had to skip. */
    fun restore(text: String, atMillis: Long): Int {
        var skipped = 0
        val events = synchronized(lock) {
            val restored = InsightStore.restore(text, engine.settings) { skipped++ }
            restored.afterRestore(atMillis)
            engine = restored
            drain()
        }
        dispatch(events)
        return skipped
    }

    private inline fun <T> update(block: (InsightEngine) -> T): T {
        val (result, events) = synchronized(lock) { block(engine) to drain() }
        dispatch(events)
        return result
    }

    private fun drain(): List<InsightEvent> {
        if (engine.events.isEmpty()) return emptyList()
        return engine.events.toList().also { engine.events.clear() }
    }

    // Outside the lock, so a listener may call back (snapshot, dismiss) from any thread.
    private fun dispatch(events: List<InsightEvent>) {
        val target = listener ?: return
        events.forEach(target)
    }
}
