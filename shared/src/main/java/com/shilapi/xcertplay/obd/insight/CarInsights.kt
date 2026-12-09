package com.shilapi.xcertplay.obd.insight

import com.shilapi.xcertplay.obd.DtcReport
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
    /**
     * Engine running above 1200 rpm, battery below this: [AlertKind.CHARGING_LOW] becomes
     * critical (the car is running on the battery alone and will stop when it is flat).
     */
    val chargingCriticalVolts: Double = 12.3,
)

data class InsightSettings(
    val spec: VehicleSpec = VehicleSpec(),
    val thresholds: AlertThresholds = AlertThresholds(),
    /** Multiplies OBD speed before distance is integrated; refined against the dashboard odometer. */
    val speedCorrection: Double = 1.0,
    /** Multiplies the estimated fuel use; refined from full-tank to full-tank refuels. */
    val fuelCalibration: Double = 1.0,
    /**
     * [AlertKind.DRIVING_BREAK] after two hours of driving without a 15-minute stop. Off unless
     * turned on in Ajustes → Alertas: the owner found it unwanted.
     */
    val breakReminder: Boolean = false,
)

enum class AlertKind {
    COOLANT_HIGH, COOLANT_CRITICAL, FAN_SUSPECT, CHARGING_LOW, CHARGING_HIGH, BATTERY_WEAK,
    CRANK_WEAK, CHECK_ENGINE, LOW_FUEL, MAINTENANCE_DUE,

    /** Info: two hours of driving without a 15-minute stop ([InsightSettings.breakReminder]). */
    DRIVING_BREAK,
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

/**
 * A finished or in-progress trip. Fuel and cost are null when the car lacks the inputs or no price is known.
 *
 * The fields from [engineBrakeKm] on were added later: they are null on trips saved by earlier
 * versions, and always set (fuel ones when fuel is known) on trips recorded since.
 */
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
    /**
     * Distance with the injectors cut while the engine braked: PID 03 reporting the deceleration
     * fuel cut, or the fuel model at ~0 L/h while moving.
     */
    val engineBrakeKm: Double? = null,
    /** Fuel burnt with the engine running and the car stopped; calibrated like [fuelLiters]. */
    val idleFuelLiters: Double? = null,
    /** Episodes of slowing down by 12 km/h or more per second. */
    val hardBrakes: Int? = null,
    /** Episodes of speeding up by 12 km/h or more per second. */
    val hardAccels: Int? = null,
    /** Episodes of rpm above 3000 or load above 80 % with the coolant below 60 °C. */
    val coldEngineRevs: Int? = null,
    /** Whole minutes from the start to the first [coldEngineRevs] episode; null when there was none. */
    val firstColdRevMinute: Int? = null,
    val maxRpm: Double? = null,
    /**
     * 0–100, higher is gentler. Starts at 100 and loses, each part capped:
     * - idle: 50 × (idle share − 0.15), idle share = idle / (idle + moving) time, at most 25;
     * - hard events: 4 per hard brake or acceleration per 10 km (trips under 10 km count as
     *   10 km), at most 30;
     * - cold engine: 7 per [coldEngineRevs] episode, at most 20;
     * - speed: 40 × the share of moving time above 110 km/h, at most 20.
     * Clamped to 0–100 and rounded.
     */
    val ecoScore: Int? = null,
) {
    val durationMillis: Long get() = endMillis - startMillis
    /** Distance over moving time. */
    val averageSpeedKmh: Double? get() = if (movingMillis > 0) distanceKm / (movingMillis / 3_600_000.0) else null
    val kmPerLiter: Double? get() = fuelLiters?.takeIf { it > 0.05 }?.let { distanceKm / it }
    /** The price per litre behind [costReais]. */
    val pricePerLiter: Double? get() = costReais?.let { cost -> fuelLiters?.takeIf { it > 0 }?.let { cost / it } }
    /** What the fuel burnt standing still cost. */
    val idleCostReais: Double? get() = idleFuelLiters?.let { idle -> pricePerLiter?.let { idle * it } }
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
    /** Fuel station name, when the UI knows or asked it. */
    val station: String? = null,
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
    /** A time interval in days, for checks shorter than a month (tyre pressure); with [intervalMonths] the sooner wins. */
    val intervalDays: Int? = null,
)

data class MaintenanceStatus(
    val item: MaintenanceItem,
    /** Negative when overdue; null when the item has no km interval or the odometer is unknown. */
    val remainingKm: Double?,
    val remainingDays: Int?,
    val due: Boolean,
    /** Within 500 km or 15 days of being due (a quarter of the interval for items checked every few days). */
    val soon: Boolean,
    /** Whole days since it was last done; null when never. */
    val daysSinceDone: Int? = null,
)

/**
 * What a value usually is on this car, learned from its own readings: about the 5th and 95th
 * percentile over [hours] of data.
 */
data class LearnedRange(val hours: Double, val lowC: Double, val highC: Double)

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
    /** Full tank to full tank, newest first. */
    val tanks: List<TankInterval> = emptyList(),
    /** Measured km/L per fuel, the etanol/gasolina ratio and the break-even etanol price. */
    val efficiency: FuelEfficiency = FuelEfficiency(),
    /** This calendar week (Monday to now, local time), the trip in progress included. */
    val week: PeriodTotals? = null,
    /** Fuel bought per month over the last six months. */
    val spending: SpendSummary? = null,
    /** Total time with the engine running since the app started counting. */
    val engineHours: Double = 0.0,
    /** Usual coolant range with the engine warm (above 70 °C); null until about 2 h of data. */
    val coolantLearned: LearnedRange? = null,
    /** The last full code read (codes, lamp, readiness, freeze frame); null before the first. */
    val diagnostics: DtcReport? = null,
    /** Start of the current stretch of driving without a 15-minute stop; null when none. */
    val drivingSinceMillis: Long? = null,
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

    /**
     * A full code read (see [com.shilapi.xcertplay.obd.ObdDiagnostics]): kept for the
     * Diagnóstico screen and saved; its confirmed codes and lamp drive [AlertKind.CHECK_ENGINE].
     */
    fun onDiagnostics(report: DtcReport): Unit = update { it.onDiagnostics(report) }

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
