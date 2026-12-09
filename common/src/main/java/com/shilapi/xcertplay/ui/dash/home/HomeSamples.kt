package com.shilapi.xcertplay.ui.dash.home

import com.shilapi.xcertplay.car.LatLon
import com.shilapi.xcertplay.obd.insight.FuelType
import com.shilapi.xcertplay.ui.dash.DashColors
import com.shilapi.xcertplay.ui.dash.DashLevel
import java.util.Calendar
import kotlin.math.PI
import kotlin.math.sin

/** Sample data for the previews, close to the mockups ("Cambuí → Casa", 12,4 km, ~8,6 km/l). */
internal object HomeSamples {
    /** Today (or [daysAgo] days before) at [hour]:[minute]. */
    fun at(hour: Int, minute: Int, daysAgo: Int = 0): Long = Calendar.getInstance().apply {
        add(Calendar.DAY_OF_MONTH, -daysAgo)
        set(Calendar.HOUR_OF_DAY, hour); set(Calendar.MINUTE, minute); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    /** A wavy drive across Campinas, west to east and a little north, like the mockup's line. */
    fun track(seed: Double = 0.0): List<Pair<Double, Double>> = (0..60).map { i ->
        val x = i / 60.0
        val lat = -22.905 + 0.008 * x + 0.0025 * sin(2 * PI * (x * 1.6 + seed))
        val lon = -47.100 + 0.090 * x
        lat to lon
    }

    val lastTrip = TripView(
        startMillis = at(19, 5),
        endMillis = at(19, 36),
        from = "Cambuí",
        to = "Casa",
        endPoint = LatLon(-22.895, -47.025),
        distanceKm = 12.4,
        movingMillis = 22 * 60_000L,
        idleMillis = 9 * 60_000L,
        averageKmh = 24.0,
        kmPerLiter = 8.6,
        costReais = 6.05,
        fuel = FuelType.ETANOL,
        pricePerLiter = 4.19,
        maxCoolantC = 94.0,
        track = track(),
        engineBrakeKm = 2.1,
        idleFuelLiters = 0.12,
        idleCostReais = 0.50,
        hardBrakes = 3,
        hardAccels = 1,
        coldEngineRevs = 1,
        firstColdRevMinute = 2,
        ecoScore = 82,
    )

    /** A trip saved before the trip extras existed: no eco score, no engine braking. */
    val oldTrip = lastTrip.copy(
        startMillis = at(8, 2, daysAgo = 5),
        endMillis = at(8, 40, daysAgo = 5),
        from = "Casa",
        to = null,
        distanceKm = 21.6,
        movingMillis = 33 * 60_000L,
        idleMillis = 5 * 60_000L,
        averageKmh = 39.0,
        kmPerLiter = 8.8,
        costReais = 10.30,
        maxCoolantC = 97.0,
        track = emptyList(),
        engineBrakeKm = null,
        idleFuelLiters = null,
        idleCostReais = null,
        hardBrakes = null,
        hardAccels = null,
        coldEngineRevs = null,
        firstColdRevMinute = null,
        ecoScore = null,
    )

    val gpsTrip = lastTrip.copy(
        engineData = false,
        kmPerLiter = null,
        costReais = null,
        fuel = null,
        pricePerLiter = null,
        maxCoolantC = null,
        engineBrakeKm = null,
        idleFuelLiters = null,
        idleCostReais = null,
        hardBrakes = null,
        hardAccels = null,
        coldEngineRevs = null,
        firstColdRevMinute = null,
        ecoScore = null,
    )

    private const val CONNECT = "Conecte o iPhone no cabo USB"

    fun obd(connection: String = CONNECT) = HomeModel(
        obd = true,
        autonomy = AutonomyView(rangeKm = 230.0, marginKm = 15.0, ethanolFraction = 0.92, calibratedTanks = 3, tankFraction = 0.55),
        notice = NoticeView(1, DashLevel.INFO, "motor 90 °C · bateria 14,1 V · óleo em ~1.200 km"),
        lastTrip = lastTrip,
        pending = PendingView(PendingKind.REFUEL_DRAFT, "Completar abastecimento", "sábado · Posto Norte-Sul"),
        lastTank = LastTankView(8.4, FuelType.ETANOL),
        connection = connection,
    )

    fun gps(connection: String = CONNECT) = HomeModel(
        obd = false,
        lastTrip = gpsTrip,
        lastTank = LastTankView(11.9, FuelType.GASOLINA),
        gps = StatusLineView("GPS", "9 satélites · posição em 42 s", DashColors.Ok, StatusTarget.GPS),
        adapter = StatusLineView("Adaptador OBD", "ainda não pareado", DashColors.ButtonRing, StatusTarget.ADAPTER),
        connection = connection,
    )

    /** OBD paired the day it was installed: no trip, no full tank, nothing to report. */
    fun obdEmpty(connection: String = CONNECT) = HomeModel(
        obd = true,
        notice = NoticeView(0, null, "motor 23 °C · bateria 12,6 V"),
        connection = connection,
    )

    /** First start without the adapter, GPS still looking. */
    fun gpsEmpty(connection: String = CONNECT) = HomeModel(
        obd = false,
        gps = StatusLineView("GPS", "procurando satélites · 4 visíveis", DashColors.Warn, StatusTarget.GPS),
        adapter = StatusLineView("Adaptador OBD", "ainda não pareado", DashColors.ButtonRing, StatusTarget.ADAPTER),
        connection = connection,
    )
}
