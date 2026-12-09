package com.shilapi.xcertplay.ui.dash.history

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.shilapi.xcertplay.obd.insight.FuelEfficiency
import com.shilapi.xcertplay.obd.insight.FuelType
import com.shilapi.xcertplay.obd.insight.InsightSnapshot
import com.shilapi.xcertplay.obd.insight.PeriodTotals
import com.shilapi.xcertplay.obd.insight.SpendSummary
import com.shilapi.xcertplay.obd.insight.TankInterval
import com.shilapi.xcertplay.ui.dash.DashEnv
import com.shilapi.xcertplay.ui.dash.home.HomeData
import com.shilapi.xcertplay.ui.dash.home.TripView

/** Histórico 2 · Viagens. */
data class TripsModel(
    /** This week's totals; null hides the figures. */
    val week: PeriodTotals?,
    /** Newest first. */
    val trips: List<TripView>,
)

/** Histórico 3 · Consumo. */
data class ConsumptionModel(
    /** Measured full-to-full tanks, oldest first, at most [MAX_TANK_BARS]. */
    val tanks: List<TankInterval>,
    val efficiency: FuelEfficiency,
)

/** Histórico 4 · Gastos. */
data class SpendingModel(
    /** Null when no refuel was ever registered. */
    val spend: SpendSummary?,
    /** "Por km": this month's trips, else the fuel in the tank at its price and measured km/L. */
    val costPerKm: Double?,
    /** "Posto mais barato que você usa"; null without station names. */
    val cheapest: CheapestStation?,
)

data class CheapestStation(val name: String, val fuel: FuelType, val pricePerLiter: Double, val atMillis: Long)

/** The chart holds ten bars at the mockup's pitch. */
internal const val MAX_TANK_BARS = 10

/** Builds the history models from the snapshot. Call from composition: it reads Compose state. */
internal object HistoryData {
    @Composable
    fun trips(env: DashEnv): TripsModel {
        val snapshot = env.insights?.snapshot ?: return TripsModel(null, emptyList())
        val warn = HomeData.coolantWarn(env)
        val trips = remember(snapshot.trips, snapshot.refuels, warn) {
            snapshot.trips.mapIndexed { i, trip -> TripView.of(trip, snapshot.trips.getOrNull(i + 1), snapshot.refuels, warn) }
        }
        return TripsModel(snapshot.week.takeIf { trips.isNotEmpty() }, trips)
    }

    fun consumption(snapshot: InsightSnapshot?): ConsumptionModel = ConsumptionModel(
        tanks = snapshot?.tanks.orEmpty().filter { it.kmPerLiter != null }.take(MAX_TANK_BARS).reversed(),
        efficiency = snapshot?.efficiency ?: FuelEfficiency(),
    )

    fun spending(snapshot: InsightSnapshot?, now: Long): SpendingModel {
        val spend = snapshot?.spending?.takeIf { s -> s.months.any { it.refuels > 0 } }
        return SpendingModel(spend, costPerKm(snapshot), cheapest(snapshot, now))
    }

    private fun costPerKm(snapshot: InsightSnapshot?): Double? {
        snapshot ?: return null
        snapshot.spending?.currentMonthCostPerKm?.let { return it }
        val efficiency = snapshot.efficiency
        val fuel = snapshot.tank?.let { if (it.ethanolFraction >= 0.5) FuelType.ETANOL else FuelType.GASOLINA }
            ?: snapshot.refuels.firstOrNull()?.fuel ?: return null
        val price = when (fuel) {
            FuelType.ETANOL -> efficiency.etanolPricePerLiter
            FuelType.GASOLINA -> efficiency.gasolinaPricePerLiter
        } ?: return null
        return efficiency.costPer100Km(fuel, price) / 100
    }

    /** Lowest price paid for the fuel of the newest refuel, over the stations of the last 90 days. */
    private fun cheapest(snapshot: InsightSnapshot?, now: Long): CheapestStation? {
        val refuels = snapshot?.refuels.orEmpty()
        val fuel = refuels.firstOrNull()?.fuel ?: return null
        return refuels
            .filter { it.fuel == fuel && !it.station.isNullOrBlank() && it.pricePerLiter > 0 && now - it.atMillis <= CHEAPEST_WINDOW_MILLIS }
            .minByOrNull { it.pricePerLiter }
            ?.let { CheapestStation(it.station!!.trim(), it.fuel, it.pricePerLiter, it.atMillis) }
    }

    private const val CHEAPEST_WINDOW_MILLIS = 90 * 86_400_000L
}
