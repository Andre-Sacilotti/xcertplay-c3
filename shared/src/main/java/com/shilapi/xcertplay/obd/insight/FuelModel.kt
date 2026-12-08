package com.shilapi.xcertplay.obd.insight

/** One PID's latest value and when it arrived. */
internal class Sample(val value: Double, val atMillis: Long)

/** Latest value per PID. Readings older than [FuelModel.FRESH_MILLIS] describe a past moment, not now. */
internal class LatestReadings {
    private val samples = HashMap<Int, Sample>()

    fun put(pid: Int, value: Double, atMillis: Long) {
        samples[pid] = Sample(value, atMillis)
    }

    operator fun get(pid: Int): Sample? = samples[pid]

    fun fresh(pid: Int, nowMillis: Long): Double? = recent(pid, nowMillis, FuelModel.FRESH_MILLIS)

    fun recent(pid: Int, nowMillis: Long, maxAgeMillis: Long): Double? =
        samples[pid]?.takeIf { nowMillis - it.atMillis <= maxAgeMillis }?.value
}

/**
 * Instantaneous fuel flow from the engine's air flow. The C3's ME7 has neither a MAF nor a
 * fuel-rate PID, so the usual path is speed-density: the air a 1.36 L engine breathes at the
 * measured manifold pressure and intake temperature, times a volumetric efficiency whose error
 * the refuel calibration absorbs. Fuel follows from the stoichiometric air-fuel ratio of the blend
 * in the tank, corrected by the closed-loop fuel trims.
 */
internal object FuelModel {
    /** Inputs older than this are ignored: a 5 s old MAP says nothing about the engine now. */
    const val FRESH_MILLIS = 5_000L

    const val GASOLINE_AFR = 14.7
    const val GASOLINE_DENSITY = 0.745

    /** Etanol hidratado: ~7 % water lowers the anhydrous 9.0 a little. */
    const val ETHANOL_AFR = 8.7
    const val ETHANOL_DENSITY = 0.809

    /** J/(kg·K), dry air. */
    private const val AIR_GAS_CONSTANT = 287.05
    private const val DEFAULT_INTAKE_C = 30.0

    /** PID 03 status 4: open loop because of deceleration, the injectors are cut. */
    private const val STATUS_FUEL_CUT = 4.0
    private const val CUT_MAX_LOAD = 2.0
    private const val CUT_MIN_RPM = 1300.0

    /** What the model reads; null means not fresh (or never seen). */
    class Inputs(
        val massAirFlow: Double? = null,
        val rpm: Double? = null,
        val manifoldKpa: Double? = null,
        val intakeC: Double? = null,
        val shortTrim: Double? = null,
        val longTrim: Double? = null,
        val fuelSystem: Double? = null,
        val load: Double? = null,
    )

    fun inputs(readings: LatestReadings, nowMillis: Long) = Inputs(
        massAirFlow = readings.fresh(0x10, nowMillis),
        rpm = readings.fresh(0x0C, nowMillis),
        manifoldKpa = readings.fresh(0x0B, nowMillis),
        intakeC = readings.fresh(0x0F, nowMillis),
        shortTrim = readings.fresh(0x06, nowMillis),
        longTrim = readings.fresh(0x07, nowMillis),
        fuelSystem = readings.fresh(0x03, nowMillis),
        load = readings.fresh(0x04, nowMillis),
    )

    /** kg/L of a blend with [ethanolFraction] etanol hidratado by volume. */
    fun density(ethanolFraction: Double): Double {
        val e = ethanolFraction.coerceIn(0.0, 1.0)
        return (1 - e) * GASOLINE_DENSITY + e * ETHANOL_DENSITY
    }

    /** Stoichiometric air mass per fuel mass; air demand adds up by mass fraction. */
    fun stoichiometricAfr(ethanolFraction: Double): Double {
        val e = ethanolFraction.coerceIn(0.0, 1.0)
        val ethanolMass = e * ETHANOL_DENSITY / density(e)
        return (1 - ethanolMass) * GASOLINE_AFR + ethanolMass * ETHANOL_AFR
    }

    /** MAF when the car has one; otherwise speed-density from rpm and MAP. Null when neither is available. */
    fun airGramsPerSecond(inputs: Inputs, spec: VehicleSpec): Double? {
        inputs.massAirFlow?.let { return it }
        val rpm = inputs.rpm ?: return null
        val manifoldKpa = inputs.manifoldKpa ?: return null
        val kelvin = (inputs.intakeC ?: DEFAULT_INTAKE_C) + 273.15
        // A four-stroke fills each cylinder once every two turns: displacement × VE × rpm / 120 m³/s.
        val volumeFlow = spec.displacementLiters / 1000 * spec.volumetricEfficiency * rpm / 120
        return manifoldKpa * 1000 * volumeFlow / (AIR_GAS_CONSTANT * kelvin) * 1000
    }

    /** Decelerating with the throttle shut: the ECU injects nothing. */
    fun fuelCut(inputs: Inputs): Boolean {
        if (inputs.fuelSystem == STATUS_FUEL_CUT) return true
        val load = inputs.load ?: return false
        val rpm = inputs.rpm ?: return false
        return load <= CUT_MAX_LOAD && rpm > CUT_MIN_RPM
    }

    /** L/h, already multiplied by [calibration]; null when the air flow cannot be estimated. */
    fun litersPerHour(inputs: Inputs, spec: VehicleSpec, ethanolFraction: Double, calibration: Double): Double? {
        val air = airGramsPerSecond(inputs, spec) ?: return null
        // A stopped engine burns nothing, whatever the last MAF value said.
        if (fuelCut(inputs) || inputs.rpm == 0.0) return 0.0
        val trim = 1 + ((inputs.shortTrim ?: 0.0) + (inputs.longTrim ?: 0.0)) / 100
        val fuelGramsPerSecond = air / stoichiometricAfr(ethanolFraction) * trim
        val litersPerHour = fuelGramsPerSecond * 3600 / (density(ethanolFraction) * 1000) * calibration
        return litersPerHour.coerceAtLeast(0.0)
    }
}
