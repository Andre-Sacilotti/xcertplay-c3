package com.shilapi.xcertplay.ui.dash.history

import androidx.compose.runtime.Composable
import com.shilapi.xcertplay.obd.insight.FuelEfficiency
import com.shilapi.xcertplay.obd.insight.FuelType
import com.shilapi.xcertplay.obd.insight.History
import com.shilapi.xcertplay.obd.insight.MonthSpend
import com.shilapi.xcertplay.obd.insight.PeriodTotals
import com.shilapi.xcertplay.obd.insight.SpendSummary
import com.shilapi.xcertplay.obd.insight.TankInterval
import com.shilapi.xcertplay.ui.dash.DashEnv
import com.shilapi.xcertplay.ui.dash.DashPreviewGroup
import com.shilapi.xcertplay.ui.dash.HistoryTab
import com.shilapi.xcertplay.ui.dash.home.HomeData
import com.shilapi.xcertplay.ui.dash.home.HomeSamples
import com.shilapi.xcertplay.ui.dash.home.TripView
import com.shilapi.xcertplay.ui.dash.isParked
import java.util.Calendar

/** Histórico 2–4 (Viagens, Consumo, Gastos). Owned by the home/history screen group. */
object HistoryRoutes {
    @Composable
    fun History(env: DashEnv, tab: HistoryTab) {
        val parked = env.isParked()
        val snapshot = env.insights?.snapshot
        HistoryFrame(env, tab, parked) {
            when (tab) {
                HistoryTab.TRIPS -> TripsTab(HistoryData.trips(env), env) { HomeData.withPlaces(env, it, withTrack = false) }
                HistoryTab.CONSUMPTION -> ConsumptionTab(HistoryData.consumption(snapshot), env, parked)
                HistoryTab.SPENDING -> SpendingTab(HistoryData.spending(snapshot, System.currentTimeMillis()), env, parked)
            }
        }
    }
}

object HistoryPreviews : DashPreviewGroup {
    override val names: List<String> = listOf(
        "history.trips", "history.trips.few", "history.trips.noprice", "history.trips.empty",
        "history.consumption", "history.consumption.few", "history.consumption.empty",
        "history.spending", "history.spending.empty",
    )

    @Composable
    override fun Content(name: String, env: DashEnv) {
        val tab = when {
            name.startsWith("history.trips") -> HistoryTab.TRIPS
            name.startsWith("history.consumption") -> HistoryTab.CONSUMPTION
            else -> HistoryTab.SPENDING
        }
        HistoryFrame(env, tab, parked = true) {
            when (name) {
                "history.trips" -> TripsTab(TripsModel(HistorySamples.week, HistorySamples.trips), env)
                "history.trips.few" -> TripsTab(
                    TripsModel(HistorySamples.week.copy(trips = 2, distanceKm = 27.2, costReais = 12.85, kmPerLiter = 8.9), HistorySamples.trips.take(2)),
                    env,
                )
                // No refuel with a price yet: no cost anywhere, so the CUSTO column goes away.
                "history.trips.noprice" -> TripsTab(
                    TripsModel(HistorySamples.week.copy(costReais = null), HistorySamples.trips.map { it.copy(costReais = null) }),
                    env,
                )
                "history.trips.empty" -> TripsTab(TripsModel(null, emptyList()), env)
                "history.consumption" -> ConsumptionTab(ConsumptionModel(HistorySamples.tanks, HistorySamples.efficiency), env, true)
                "history.consumption.few" -> ConsumptionTab(ConsumptionModel(HistorySamples.fewTanks, HistorySamples.fewEfficiency), env, true)
                "history.consumption.empty" -> ConsumptionTab(ConsumptionModel(emptyList(), FuelEfficiency()), env, true)
                "history.spending" -> SpendingTab(HistorySamples.spending, env, true)
                "history.spending.empty" -> SpendingTab(SpendingModel(null, null, null), env, true)
            }
        }
    }
}

/** The mockups' numbers: a week of 148 km, ten tanks from July, R$ 416 a month. */
internal object HistorySamples {
    private val now get() = System.currentTimeMillis()

    val trips: List<TripView> by lazy {
        val base = HomeSamples.lastTrip
        fun trip(daysAgo: Int, h: Int, min: Int, from: String, to: String, km: Double, minutes: Int, kml: Double, cost: Double, refueled: Boolean = false, partial: Boolean = false) =
            base.copy(
                startMillis = HomeSamples.at(h, min, daysAgo),
                endMillis = HomeSamples.at(h, min, daysAgo) + minutes * 60_000L,
                from = from, to = to, distanceKm = km, kmPerLiter = kml, costReais = cost,
                refueled = refueled, partial = partial,
            )
        listOf(
            trip(0, 19, 5, "Cambuí", "Casa", 12.4, 31, 8.6, 6.05),
            trip(0, 10, 12, "Casa", "Barão Geraldo", 14.8, 26, 9.1, 6.80),
            trip(4, 18, 20, "Posto", "Casa", 5.2, 14, 7.9, 2.75, refueled = true),
            trip(5, 8, 2, "Casa", "Trabalho", 21.6, 38, 8.8, 10.30, partial = true),
            trip(5, 18, 40, "Trabalho", "Casa", 22.1, 44, 8.5, 10.90).let { it.copy(startMillis = it.startMillis - 86_400_000L, endMillis = it.endMillis - 86_400_000L) },
            trip(7, 7, 55, "Casa", "Trabalho", 21.4, 36, 8.9, 10.10),
            trip(8, 12, 30, "Centro", "Casa", 9.8, 27, 7.6, 5.40),
            trip(9, 9, 15, "Casa", "Centro", 10.1, 24, 8.1, 5.20),
            trip(10, 17, 50, "Taquaral", "Casa", 6.3, 18, 7.4, 3.55),
        )
    }

    val week = PeriodTotals(
        startMillis = 0L, endMillis = 0L, trips = 9, distanceKm = 148.0, drivingMillis = 4 * 3_600_000L,
        costReais = 71.0, fuelLiters = 17.0, kmPerLiter = 8.7,
    )

    private fun monthsAgo(back: Int, day: Int = 15): Long = Calendar.getInstance().apply {
        timeInMillis = History.monthStart(now, back)
        set(Calendar.DAY_OF_MONTH, day)
    }.timeInMillis

    private fun tank(back: Int, day: Int, fuel: FuelType, kml: Double) = TankInterval(
        startMillis = monthsAgo(back, day) - 12 * 86_400_000L,
        endMillis = monthsAgo(back, day),
        distanceKm = kml * 38,
        liters = 38.0,
        costReais = 38 * if (fuel == FuelType.ETANOL) 4.19 else 6.29,
        fuel = fuel,
        fuelShare = 1.0,
        kmPerLiter = kml,
        estimatedKmPerLiter = kml * 1.03,
        counted = true,
    )

    /** Oldest first, as the chart wants them. */
    val tanks: List<TankInterval> by lazy {
        val g = FuelType.GASOLINA
        val e = FuelType.ETANOL
        listOf(
            tank(5, 5, g, 12.1), tank(5, 22, g, 11.6), tank(4, 6, e, 8.3), tank(4, 24, e, 8.6), tank(3, 8, g, 11.8),
            tank(3, 26, g, 12.3), tank(2, 9, e, 8.2), tank(2, 27, g, 11.7), tank(1, 12, e, 8.5), tank(0, 2, g, 11.9),
        )
    }

    val efficiency = FuelEfficiency(
        gasolinaKmPerLiter = 11.9, gasolinaTanks = 6, etanolKmPerLiter = 8.4, etanolTanks = 4,
        ratio = 8.4 / 11.9, ratioMeasured = true, gasolinaPricePerLiter = 6.29, etanolPricePerLiter = 4.19,
    )

    val fewTanks: List<TankInterval> by lazy { listOf(tank(1, 10, FuelType.GASOLINA, 11.6), tank(0, 3, FuelType.ETANOL, 8.3)) }

    val fewEfficiency = FuelEfficiency(
        gasolinaKmPerLiter = 11.6, gasolinaTanks = 1, etanolKmPerLiter = 8.3, etanolTanks = 1,
        gasolinaPricePerLiter = 6.29, etanolPricePerLiter = 4.19,
    )

    val spending: SpendingModel by lazy {
        val values = listOf(298.0 to 120.0, 168.0 to 236.0, 352.0 to 96.0, 210.0 to 170.0, 260.0 to 172.0, 0.0 to 170.0)
        val months = values.mapIndexed { i, (gasolina, etanol) ->
            val back = values.size - 1 - i
            val start = History.monthStart(now, back)
            val c = Calendar.getInstance().apply { timeInMillis = start }
            MonthSpend(
                year = c.get(Calendar.YEAR), month = c.get(Calendar.MONTH) + 1, startMillis = start,
                gasolinaReais = gasolina, etanolReais = etanol, refuels = if (back == 0) 1 else 4,
                liters = gasolina / 6.29 + etanol / 4.19, partial = back == 0, inAverage = back > 0,
            )
        }
        SpendingModel(
            spend = SpendSummary(
                months = months,
                averageReais = months.filter { it.inAverage }.map { it.totalReais }.average(),
                averagedMonths = 5,
                throughDay = Calendar.getInstance().get(Calendar.DAY_OF_MONTH),
                currentMonthKm = 333.0,
                currentMonthCostPerKm = 0.51,
            ),
            costPerKm = 0.51,
            cheapest = CheapestStation("Auto Posto Norte-Sul", FuelType.ETANOL, 4.19, HomeSamples.at(10, 30, daysAgo = 4)),
        )
    }
}
