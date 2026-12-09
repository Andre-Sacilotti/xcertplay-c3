package com.shilapi.xcertplay.obd.insight

import java.util.Calendar
import java.util.TimeZone

/** Trips that started between [startMillis] and [endMillis]. Cost and fuel cover only the trips that had them. */
data class PeriodTotals(
    val startMillis: Long,
    val endMillis: Long,
    val trips: Int,
    val distanceKm: Double,
    /** Sum of trip durations, engine on. */
    val drivingMillis: Long,
    /** Estimated fuel cost of the trips that have one; null when none has. */
    val costReais: Double?,
    val fuelLiters: Double?,
    /** Distance over fuel of the trips with fuel data; null without any. */
    val kmPerLiter: Double?,
)

/** Fuel bought in one calendar month, from the refuels registered in it. */
data class MonthSpend(
    val year: Int,
    /** 1 to 12. */
    val month: Int,
    val startMillis: Long,
    val gasolinaReais: Double,
    val etanolReais: Double,
    val refuels: Int,
    val liters: Double,
    /** The current month, still under way. */
    val partial: Boolean,
    /** Counted in [SpendSummary.averageReais]. */
    val inAverage: Boolean,
) {
    val totalReais: Double get() = gasolinaReais + etanolReais
}

data class SpendSummary(
    /** Oldest first; the last one is the current, [MonthSpend.partial] month. */
    val months: List<MonthSpend>,
    /**
     * Average of the complete months from the first one with a refuel (months before the app
     * knew the car do not count as zero); null when there is none yet.
     */
    val averageReais: Double?,
    val averagedMonths: Int,
    /** Day of the month today, for "até dia 6". */
    val throughDay: Int,
    /** Distance of this month's trips. */
    val currentMonthKm: Double,
    /** Estimated fuel cost over distance of this month's trips that have a cost. */
    val currentMonthCostPerKm: Double?,
)

/**
 * One full-tank to full-tank interval: the litres are what the refuels after the first full
 * tank put in, up to and including the one that filled it again.
 */
data class TankInterval(
    /** The full refuel that opened the interval. */
    val startMillis: Long,
    /** The full refuel that closed it. */
    val endMillis: Long,
    /** Between the two refuels' odometer readings when both are known, else what the app integrated. */
    val distanceKm: Double,
    val liters: Double,
    val costReais: Double,
    /** The fuel with most litres in the interval. */
    val fuel: FuelType,
    /** Share of the litres that were [fuel], 0.5–1.0. */
    val fuelShare: Double,
    /** Measured: [distanceKm] over [liters]. */
    val kmPerLiter: Double?,
    /** What the app estimated for the same stretch, with the calibration it had before this refuel. */
    val estimatedKmPerLiter: Double?,
    /** At least 100 km and 80 % one fuel: counted in [FuelEfficiency]. */
    val counted: Boolean,
) {
    /** Estimate over measurement minus one: +0.04 is "the app said 4 % more km/L". */
    val estimateError: Double? get() = estimatedKmPerLiter?.let { e -> kmPerLiter?.takeIf { it > 0 }?.let { e / it - 1 } }
}

/** Etanol vs gasolina measured on this car, tank by tank. */
data class FuelEfficiency(
    /** Average over the counted gasolina tanks; null before the first. */
    val gasolinaKmPerLiter: Double? = null,
    val gasolinaTanks: Int = 0,
    val etanolKmPerLiter: Double? = null,
    val etanolTanks: Int = 0,
    /** Etanol km/L over gasolina km/L, measured once each fuel has [MIN_TANKS] counted tanks; otherwise 0.70. */
    val ratio: Double = FuelBook.DEFAULT_RATIO,
    val ratioMeasured: Boolean = false,
    /** Newest price known for each fuel, paid or noted at the pump. */
    val gasolinaPricePerLiter: Double? = null,
    val etanolPricePerLiter: Double? = null,
) {
    /** Etanol pays off up to this price: the gasolina price × [ratio]. Null without a gasolina price. */
    val breakEvenEtanolPrice: Double? get() = gasolinaPricePerLiter?.let { it * ratio }

    /** The break-even etanol price for a gasolina price typed at the pump. */
    fun breakEvenFor(gasolinaPrice: Double): Double = gasolinaPrice * ratio

    /** km/L for costs: measured for [fuel], else the other fuel through [ratio], else 9.0 km/L gasolina. */
    fun kmPerLiter(fuel: FuelType): Double {
        val gasolina = gasolinaKmPerLiter ?: etanolKmPerLiter?.div(ratio) ?: FuelBook.DEFAULT_GASOLINA_KM_PER_LITER
        return when (fuel) {
            FuelType.GASOLINA -> gasolina
            FuelType.ETANOL -> etanolKmPerLiter ?: gasolina * ratio
        }
    }

    /** R$ per 100 km with [fuel] at [pricePerLiter]. */
    fun costPer100Km(fuel: FuelType, pricePerLiter: Double): Double = pricePerLiter / kmPerLiter(fuel) * 100

    companion object {
        const val MIN_TANKS = 2
    }
}

/** Pure history arithmetic over trips and refuels, in the device time zone unless told otherwise. */
object History {
    /** Monday 00:00 of the week holding [nowMillis]. */
    fun weekStart(nowMillis: Long, zone: TimeZone = TimeZone.getDefault()): Long {
        val calendar = midnight(nowMillis, zone)
        // DAY_OF_WEEK: Sunday 1, Monday 2, ..., Saturday 7.
        val daysSinceMonday = (calendar.get(Calendar.DAY_OF_WEEK) + 5) % 7
        calendar.add(Calendar.DAY_OF_MONTH, -daysSinceMonday)
        return calendar.timeInMillis
    }

    /** The first day of the month holding [nowMillis], [monthsBack] months earlier, at 00:00. */
    fun monthStart(nowMillis: Long, monthsBack: Int = 0, zone: TimeZone = TimeZone.getDefault()): Long {
        val calendar = midnight(nowMillis, zone)
        calendar.set(Calendar.DAY_OF_MONTH, 1)
        calendar.add(Calendar.MONTH, -monthsBack)
        return calendar.timeInMillis
    }

    /** Trips that started in [startMillis, endMillis). */
    fun totals(trips: List<TripSummary>, startMillis: Long, endMillis: Long): PeriodTotals {
        val inside = trips.filter { it.startMillis in startMillis until endMillis }
        val withCost = inside.mapNotNull { it.costReais }
        val withFuel = inside.filter { (it.fuelLiters ?: 0.0) > 0 }
        val liters = withFuel.sumOf { it.fuelLiters!! }
        return PeriodTotals(
            startMillis = startMillis,
            endMillis = endMillis,
            trips = inside.size,
            distanceKm = inside.sumOf { it.distanceKm },
            drivingMillis = inside.sumOf { it.durationMillis },
            costReais = if (withCost.isEmpty()) null else withCost.sum(),
            fuelLiters = if (withFuel.isEmpty()) null else liters,
            kmPerLiter = if (liters > 0.05) withFuel.sumOf { it.distanceKm } / liters else null,
        )
    }

    /** This calendar week, Monday 00:00 to [nowMillis]. Pass the trip in progress along with the finished ones to count it. */
    fun weekTotals(trips: List<TripSummary>, nowMillis: Long, zone: TimeZone = TimeZone.getDefault()): PeriodTotals =
        totals(trips, weekStart(nowMillis, zone), nowMillis + 1)

    /**
     * Refuel spending per calendar month for the last [months] months, the current one last
     * and partial. The cost per km of the current month comes from its trips' estimated costs.
     */
    fun monthlySpend(
        refuels: List<Refuel>,
        trips: List<TripSummary>,
        nowMillis: Long,
        zone: TimeZone = TimeZone.getDefault(),
        months: Int = 6,
    ): SpendSummary {
        val firstRefuel = refuels.minOfOrNull { it.atMillis }
        val list = ArrayList<MonthSpend>()
        for (back in months - 1 downTo 0) {
            val start = monthStart(nowMillis, back, zone)
            val end = if (back == 0) nowMillis + 1 else monthStart(nowMillis, back - 1, zone)
            val inside = refuels.filter { it.atMillis in start until end }
            val calendar = Calendar.getInstance(zone).apply { timeInMillis = start }
            list.add(
                MonthSpend(
                    year = calendar.get(Calendar.YEAR),
                    month = calendar.get(Calendar.MONTH) + 1,
                    startMillis = start,
                    gasolinaReais = inside.filter { it.fuel == FuelType.GASOLINA }.sumOf { it.totalReais },
                    etanolReais = inside.filter { it.fuel == FuelType.ETANOL }.sumOf { it.totalReais },
                    refuels = inside.size,
                    liters = inside.sumOf { it.liters },
                    partial = back == 0,
                    // Complete months from the one with the first refuel on; earlier ones were not recorded, not empty.
                    inAverage = back > 0 && firstRefuel != null && end > firstRefuel,
                ),
            )
        }
        val averaged = list.filter { it.inAverage }
        val monthTrips = trips.filter { it.startMillis >= list.last().startMillis && it.startMillis <= nowMillis }
        val costed = monthTrips.filter { it.costReais != null }
        val costedKm = costed.sumOf { it.distanceKm }
        return SpendSummary(
            months = list,
            averageReais = if (averaged.isEmpty()) null else averaged.sumOf { it.totalReais } / averaged.size,
            averagedMonths = averaged.size,
            throughDay = Calendar.getInstance(zone).apply { timeInMillis = nowMillis }.get(Calendar.DAY_OF_MONTH),
            currentMonthKm = monthTrips.sumOf { it.distanceKm },
            currentMonthCostPerKm = if (costedKm >= 1.0) costed.sumOf { it.costReais!! } / costedKm else null,
        )
    }

    /**
     * Per-fuel average km/L over the [counted][TankInterval.counted] tanks and the measured
     * etanol/gasolina ratio once each fuel has [FuelEfficiency.MIN_TANKS] of them.
     */
    fun efficiency(tanks: List<TankInterval>, gasolinaPrice: Double?, etanolPrice: Double?): FuelEfficiency {
        fun average(fuel: FuelType): Pair<Double?, Int> {
            val list = tanks.filter { it.counted && it.fuel == fuel }
            val liters = list.sumOf { it.liters }
            return (if (liters > 0) list.sumOf { it.distanceKm } / liters else null) to list.size
        }
        val (gasolina, gasolinaTanks) = average(FuelType.GASOLINA)
        val (etanol, etanolTanks) = average(FuelType.ETANOL)
        val measured = gasolina != null && etanol != null &&
            gasolinaTanks >= FuelEfficiency.MIN_TANKS && etanolTanks >= FuelEfficiency.MIN_TANKS
        return FuelEfficiency(
            gasolinaKmPerLiter = gasolina,
            gasolinaTanks = gasolinaTanks,
            etanolKmPerLiter = etanol,
            etanolTanks = etanolTanks,
            ratio = if (measured) etanol!! / gasolina!! else FuelBook.DEFAULT_RATIO,
            ratioMeasured = measured,
            gasolinaPricePerLiter = gasolinaPrice,
            etanolPricePerLiter = etanolPrice,
        )
    }

    private fun midnight(nowMillis: Long, zone: TimeZone): Calendar = Calendar.getInstance(zone).apply {
        timeInMillis = nowMillis
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
}
