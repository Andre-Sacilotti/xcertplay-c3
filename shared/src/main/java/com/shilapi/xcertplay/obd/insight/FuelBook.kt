package com.shilapi.xcertplay.obd.insight

import kotlin.math.max

/** A refuel with where it sits on the drive history: lifetime uncalibrated litres and integrated km at that moment. */
internal class RefuelRecord(val refuel: Refuel, val rawLitersAt: Double, val kmAt: Double)

/** The tank right after the newest refuel, before the fuel burnt since then. */
internal class TankFill(
    /** Null until the first full-tank refuel. */
    val liters: Double?,
    val ethanolFraction: Double,
    /** Volume-weighted price of what is in the tank; null when no refuel had a price. */
    val pricePerLiter: Double?,
    val rawLitersAt: Double,
) {
    val fuel: FuelType get() = if (ethanolFraction >= 0.5) FuelType.ETANOL else FuelType.GASOLINA
}

/** What the full-to-full refuel intervals say about the fuel model and the car. */
internal class RefuelAnalysis(
    /** Measured over estimated litres, oldest interval first. */
    val ratios: List<Double>,
    val kmPerLiter: Map<FuelType, Double>,
    /** Every full-to-full interval, oldest first. */
    val tanks: List<TankInterval> = emptyList(),
)

/** Refuel arithmetic: the virtual tank, the fuel-model calibration and etanol vs gasolina. Pure functions. */
internal object FuelBook {
    const val MIN_INTERVAL_KM = 100.0
    const val MIN_CALIBRATION = 0.6
    const val MAX_CALIBRATION = 1.6
    private const val CALIBRATION_WINDOW = 3
    private const val SINGLE_FUEL_SHARE = 0.8

    /** Worst plausible economy: an estimate below half of distance / this means the app missed driving. */
    private const val FLOOR_KM_PER_LITER = 5.0
    private const val MIN_SEEN_SHARE = 0.5

    /** Outside this the interval is not a model error but a missing or mistyped refuel. */
    private val PLAUSIBLE_RATIO = 0.5..2.0

    const val DEFAULT_RATIO = 0.70
    const val DEFAULT_GASOLINA_KM_PER_LITER = 9.0
    const val DEFAULT_ETANOL_KM_PER_LITER = 6.5

    fun ethanolFraction(fuel: FuelType, spec: VehicleSpec): Double =
        if (fuel == FuelType.ETANOL) 1.0 else spec.gasolineEthanolFraction

    /**
     * Replays [records] (oldest first). A full tank sets the level to the tank size; a partial one
     * adds its litres. Each refuel mixes ethanol share and price by volume with what was left, which
     * for a full tank is the capacity the pump did not fill. Before the first full tank the level
     * is unknown and the leftover is taken as half the room the refuel left.
     */
    fun fill(records: List<RefuelRecord>, spec: VehicleSpec, calibration: Double): TankFill? {
        if (records.isEmpty()) return null
        val tank = spec.tankLiters
        var level: Double? = null
        var fraction: Double? = null
        var price: Double? = null
        var lastRaw = records.first().rawLitersAt
        for (record in records) {
            val refuel = record.refuel
            level = level?.minus((record.rawLitersAt - lastRaw) * calibration)
            val added = refuel.liters.coerceAtLeast(0.0)
            val leftover = when {
                refuel.fullTank -> (tank - added).coerceAtLeast(0.0)
                level != null -> level.coerceIn(0.0, tank)
                else -> ((tank - added) / 2).coerceAtLeast(0.0)
            }
            fraction = mix(fraction, leftover, ethanolFraction(refuel.fuel, spec), added)
            if (refuel.pricePerLiter > 0) price = mix(price, leftover, refuel.pricePerLiter, added)
            level = if (refuel.fullTank) tank else level?.let { (it.coerceAtLeast(0.0) + added).coerceAtMost(tank) }
            lastRaw = record.rawLitersAt
        }
        return TankFill(level, fraction ?: spec.gasolineEthanolFraction, price, lastRaw)
    }

    private fun mix(old: Double?, oldVolume: Double, new: Double, newVolume: Double): Double {
        if (old == null || oldVolume + newVolume <= 0) return new
        return (old * oldVolume + new * newVolume) / (oldVolume + newVolume)
    }

    /**
     * Full-to-full intervals of at least [MIN_INTERVAL_KM]. The litres measured are what the
     * refuels after the first full tank put in, up to and including the second. Calibration
     * compares them with the app's uncalibrated estimate and skips intervals the app did not see:
     * the estimate is held against the litres the odometer distance implies at the app's own
     * km/L over the interval (floored at [FLOOR_KM_PER_LITER]), and must reach half of that; the
     * ratio must also be plausible. Per-fuel km/L uses intervals where one fuel was at least
     * 80 % of the litres, over the last three such intervals.
     *
     * Every interval with litres and distance also becomes a [TankInterval], with the app's own
     * estimate at the calibration it had then ([defaultCalibration] before any ratio).
     */
    fun analyse(records: List<RefuelRecord>, defaultCalibration: Double = 1.0): RefuelAnalysis {
        val ratios = ArrayList<Double>()
        val economy = HashMap<FuelType, MutableList<Pair<Double, Double>>>()
        val tanks = ArrayList<TankInterval>()
        val fulls = records.indices.filter { records[it].refuel.fullTank }
        for (k in 1 until fulls.size) {
            val first = records[fulls[k - 1]]
            val second = records[fulls[k]]
            val between = records.subList(fulls[k - 1] + 1, fulls[k] + 1)
            val seenKm = second.kmAt - first.kmAt
            val odometerKm = first.refuel.odometerKm?.let { a -> second.refuel.odometerKm?.let { b -> b - a } } ?: seenKm
            val measured = between.sumOf { it.refuel.liters.coerceAtLeast(0.0) }
            if (measured <= 0 || odometerKm <= 0) continue
            val byFuel = between.groupBy { it.refuel.fuel }.mapValues { (_, list) -> list.sumOf { it.refuel.liters.coerceAtLeast(0.0) } }
            val main = byFuel.maxByOrNull { it.value }!!
            val estimated = second.rawLitersAt - first.rawLitersAt
            val calibrationThen = if (ratios.isEmpty()) defaultCalibration else calibration(ratios)
            val long = odometerKm >= MIN_INTERVAL_KM
            tanks.add(
                TankInterval(
                    startMillis = first.refuel.atMillis,
                    endMillis = second.refuel.atMillis,
                    distanceKm = odometerKm,
                    liters = measured,
                    costReais = between.sumOf { it.refuel.totalReais.coerceAtLeast(0.0) },
                    fuel = main.key,
                    fuelShare = main.value / measured,
                    kmPerLiter = odometerKm / measured,
                    estimatedKmPerLiter = if (estimated > 0 && seenKm > 0) seenKm / (estimated * calibrationThen) else null,
                    counted = long && main.value >= SINGLE_FUEL_SHARE * measured,
                ),
            )
            if (!long) continue
            if (main.value >= SINGLE_FUEL_SHARE * measured) economy.getOrPut(main.key) { ArrayList() }.add(odometerKm to measured)

            if (estimated <= 0) continue
            val implied = odometerKm / max(seenKm / estimated, FLOOR_KM_PER_LITER)
            if (estimated < MIN_SEEN_SHARE * implied) continue
            val ratio = measured / estimated
            if (ratio in PLAUSIBLE_RATIO) ratios.add(ratio)
        }
        val kmPerLiter = economy.mapValues { (_, samples) ->
            val recent = samples.takeLast(CALIBRATION_WINDOW)
            recent.sumOf { it.first } / recent.sumOf { it.second }
        }
        return RefuelAnalysis(ratios, kmPerLiter, tanks)
    }

    /** Median of the last three ratios, clamped: one odd refuel moves nothing on its own. */
    fun calibration(ratios: List<Double>): Double =
        median(ratios.takeLast(CALIBRATION_WINDOW))!!.coerceIn(MIN_CALIBRATION, MAX_CALIBRATION)

    /**
     * Etanol vs gasolina. Each price is the newest one known for that fuel, whether paid or noted
     * as the other fuel's price at the pump. Missing km/L come from the other fuel and the ratio.
     */
    fun comparison(records: List<RefuelRecord>, kmPerLiter: Map<FuelType, Double>): FuelComparison {
        val etanolPrice = newestPrice(records, FuelType.ETANOL)
        val gasolinaPrice = newestPrice(records, FuelType.GASOLINA)
        val etanol = kmPerLiter[FuelType.ETANOL]
        val gasolina = kmPerLiter[FuelType.GASOLINA]
        val measured = etanol != null && gasolina != null
        val ratio = if (measured) etanol!! / gasolina!! else DEFAULT_RATIO
        val gasolinaUsed = gasolina ?: etanol?.div(ratio) ?: DEFAULT_GASOLINA_KM_PER_LITER
        val etanolUsed = etanol ?: gasolina?.times(ratio) ?: (DEFAULT_GASOLINA_KM_PER_LITER * ratio)
        val etanolCost = etanolPrice?.div(etanolUsed)
        val gasolinaCost = gasolinaPrice?.div(gasolinaUsed)
        val cheaper = if (etanolCost != null && gasolinaCost != null) {
            if (etanolCost < gasolinaCost) FuelType.ETANOL else FuelType.GASOLINA
        } else {
            null
        }
        return FuelComparison(etanolPrice, gasolinaPrice, etanol, gasolina, ratio, measured, cheaper, etanolCost, gasolinaCost)
    }

    fun newestPrice(records: List<RefuelRecord>, fuel: FuelType): Double? {
        var best: Pair<Long, Double>? = null
        for (record in records) {
            val refuel = record.refuel
            val price = if (refuel.fuel == fuel) refuel.pricePerLiter else refuel.otherFuelPricePerLiter ?: continue
            if (price <= 0) continue
            // At the same moment the price actually paid beats the one noted for the other fuel.
            val current = best
            if (current == null || refuel.atMillis > current.first || (refuel.atMillis == current.first && refuel.fuel == fuel)) {
                best = refuel.atMillis to price
            }
        }
        return best?.second
    }

    fun median(values: Collection<Double>): Double? {
        if (values.isEmpty()) return null
        val sorted = values.sorted()
        val middle = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[middle] else (sorted[middle - 1] + sorted[middle]) / 2
    }
}
