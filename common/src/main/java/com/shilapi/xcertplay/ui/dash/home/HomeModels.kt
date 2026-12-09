package com.shilapi.xcertplay.ui.dash.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import com.shilapi.xcertplay.car.CarObdController
import com.shilapi.xcertplay.obd.ObdPids
import com.shilapi.xcertplay.obd.insight.AlertLevel
import com.shilapi.xcertplay.obd.insight.FuelType
import com.shilapi.xcertplay.obd.insight.InsightSnapshot
import com.shilapi.xcertplay.ui.dash.DashColors
import com.shilapi.xcertplay.ui.dash.DashEnv
import com.shilapi.xcertplay.ui.dash.DashLevel
import com.shilapi.xcertplay.ui.dash.isParked
import com.shilapi.xcertplay.ui.i18n.tr
import kotlin.math.roundToInt

/** What Início shows. Built from the car by [HomeData.home]; the previews build it by hand. */
data class HomeModel(
    /** An OBD adapter is paired: Início 1. Without one, Início 2 (GPS and manual entries). */
    val obd: Boolean,
    val parked: Boolean = true,
    /** Null before the first full tank or when a refuel went unregistered: the Abasteci block shows instead. */
    val autonomy: AutonomyView? = null,
    /** What the Abasteci block says when there is no autonomy. */
    val fuelHint: FuelHint = FuelHint.FIRST_TANK,
    /** Início 1's "1 aviso para quando parar"; null hides it (no readings at all). */
    val notice: NoticeView? = null,
    val lastTrip: TripView? = null,
    /** One pending item at a time (plan rule "1 pendência por vez"). */
    val pending: PendingView? = null,
    /** The last full-to-full tank, shown in the bottom slot when nothing is pending. */
    val lastTank: LastTankView? = null,
    /** Início 2's GPS line; null hides it. */
    val gps: StatusLineView? = null,
    /** Início 2's adapter line. */
    val adapter: StatusLineView? = null,
    val connection: String,
    val connectionFailed: Boolean = false,
)

data class AutonomyView(
    val rangeKm: Double,
    /** The "±15 km". */
    val marginKm: Double,
    /** Share of etanol in the tank, 0–1. */
    val ethanolFraction: Double,
    /** Pump gasolina's own share (E30), to tell "gasolina" from a mix. */
    val gasolineEthanolFraction: Double = 0.30,
    /** Full-to-full intervals behind the fuel calibration. */
    val calibratedTanks: Int,
    /** Tank level, 0–1, for the bar. */
    val tankFraction: Double,
)

enum class FuelHint {
    /** No full tank registered yet. */
    FIRST_TANK,

    /** The estimate ran below empty: a refuel is missing. */
    MISSED_REFUEL,
}

data class NoticeView(
    /** Active alerts plus pending codes; 0 says "Tudo normal". */
    val count: Int,
    /** The most severe level among them; null when [count] is 0. */
    val level: DashLevel?,
    /** "motor 90 °C · bateria 14,1 V · óleo em ~1.200 km"; null when nothing is known. */
    val detail: String?,
)

enum class PendingKind { REFUEL_DRAFT, REFUEL_SUSPECTED }

data class PendingView(val kind: PendingKind, val title: String, val detail: String?)

data class LastTankView(val kmPerLiter: Double, val fuel: FuelType)

enum class StatusTarget { GPS, ADAPTER }

data class StatusLineView(val label: String, val detail: String, val dot: Color, val target: StatusTarget)

/** Builds [HomeModel] and [TripView]s from what [DashEnv] reaches. Call from composition: it reads Compose state. */
internal object HomeData {
    @Composable
    fun home(env: DashEnv): HomeModel {
        val snapshot = env.insights?.snapshot
        val obd = env.obd
        val obdMode = obd?.adapter != null
        val now = System.currentTimeMillis()
        val tank = snapshot?.tank
        val autonomy = tank?.takeIf { it.known }?.rangeKm?.let { range ->
            AutonomyView(
                rangeKm = range,
                marginKm = marginKm(range, snapshot.calibrationSamples),
                ethanolFraction = tank.ethanolFraction,
                gasolineEthanolFraction = env.insights?.settings?.spec?.gasolineEthanolFraction ?: 0.30,
                calibratedTanks = snapshot.calibrationSamples,
                tankFraction = tank.fraction,
            )
        }
        return HomeModel(
            obd = obdMode,
            parked = env.isParked(),
            autonomy = autonomy,
            fuelHint = if (tank != null && !tank.known) FuelHint.MISSED_REFUEL else FuelHint.FIRST_TANK,
            notice = if (obdMode) notice(snapshot, obd) else null,
            lastTrip = lastTrip(env, snapshot),
            pending = pending(env, now),
            lastTank = snapshot?.tanks?.firstOrNull { it.kmPerLiter != null }?.let { LastTankView(it.kmPerLiter!!, it.fuel) },
            gps = env.home.gpsStatus()?.let(::gpsLine),
            adapter = adapterLine(obd),
            connection = env.home.connectionLine(),
            connectionFailed = env.home.connectionFailed(),
        )
    }

    /** The last finished trip with its places and track; null before the first. */
    @Composable
    fun lastTrip(env: DashEnv, snapshot: InsightSnapshot?): TripView? {
        val trips = snapshot?.trips.orEmpty()
        val trip = trips.firstOrNull() ?: return null
        return withPlaces(env, TripView.of(trip, trips.getOrNull(1), snapshot?.refuels.orEmpty(), coolantWarn(env)))
    }

    /** The trip that started at [startMillis] (null: the last one). */
    @Composable
    fun trip(env: DashEnv, startMillis: Long?): TripView? {
        val snapshot = env.insights?.snapshot ?: return null
        val trips = snapshot.trips
        val index = if (startMillis == null) 0 else trips.indexOfFirst { it.startMillis == startMillis }
        val trip = trips.getOrNull(index) ?: return null
        return withPlaces(env, TripView.of(trip, trips.getOrNull(index + 1), snapshot.refuels, coolantWarn(env)))
    }

    fun coolantWarn(env: DashEnv): Double = env.insights?.settings?.thresholds?.coolantWarnC ?: 110.0

    /** Adds the place names and the GPS track; re-read when the recorder's revision changes. */
    @Composable
    fun withPlaces(env: DashEnv, trip: TripView, withTrack: Boolean = true): TripView {
        val tracks = env.tracks ?: return trip
        val revision = tracks.revision
        return remember(trip, revision, withTrack) {
            val places = runCatching { tracks.places(trip.startMillis) }.getOrNull()
            val track = if (withTrack) runCatching { tracks.track(trip.startMillis) }.getOrNull().orEmpty() else emptyList()
            trip.copy(
                from = places?.startName ?: trip.from,
                to = places?.endName ?: trip.to,
                endPoint = places?.endLatLon ?: trip.endPoint,
                track = if (track.size >= 2) track.map { it.lat to it.lon } else trip.track,
            )
        }
    }

    /** ±6.5 % once three tanks calibrated the fuel model, wider before; rounded to 5 km. */
    fun marginKm(rangeKm: Double, calibratedTanks: Int): Double {
        val share = when {
            calibratedTanks >= 3 -> 0.065
            calibratedTanks == 2 -> 0.08
            calibratedTanks == 1 -> 0.10
            else -> 0.15
        }
        return ((rangeKm * share / 5).roundToInt() * 5).coerceAtLeast(5).toDouble()
    }

    private fun notice(snapshot: InsightSnapshot?, obd: CarObdController?): NoticeView? {
        val alerts = snapshot?.alerts.orEmpty()
        val report = snapshot?.diagnostics
        val pendingCodes = report?.let { r -> r.pendingCodes.filterNot { it in r.confirmedCodes } }.orEmpty()
        val count = alerts.size + pendingCodes.size
        val level = when {
            alerts.any { it.level == AlertLevel.CRITICAL } -> DashLevel.CRITICAL
            alerts.any { it.level == AlertLevel.WARNING } -> DashLevel.WARNING
            count > 0 -> DashLevel.INFO
            else -> null
        }
        val live = if (obd?.phase == CarObdController.Phase.LIVE) obd.live else emptyList()
        fun reading(pid: Int) = live.firstOrNull { it.pid == pid }?.value
        val parts = listOfNotNull(
            reading(COOLANT_PID)?.let { tr("dash.home.notice.engine", "value" to DashNumbers.whole(it)) },
            (reading(ObdPids.BATTERY_VOLTAGE) ?: snapshot?.restingVolts)?.let { tr("dash.home.notice.battery", "value" to DashNumbers.one(it)) },
            snapshot?.maintenance?.firstOrNull { it.item.id == "oil" }?.let { oil ->
                when {
                    oil.due -> tr("dash.home.notice.oil_due")
                    oil.remainingKm != null -> tr("dash.home.notice.oil", "km" to DashNumbers.whole((oil.remainingKm!! / 100).roundToInt() * 100.0))
                    else -> null
                }
            },
        )
        if (count == 0 && parts.isEmpty()) return null
        return NoticeView(count, level, parts.takeIf { it.isNotEmpty() }?.joinToString(" · "))
    }

    private fun pending(env: DashEnv, now: Long): PendingView? {
        if (env.refuel.pendingDraft()) {
            return PendingView(PendingKind.REFUEL_DRAFT, tr("dash.home.pending.draft"), env.home.refuelDraftLine())
        }
        val suspected = env.insights?.refuelSuspected ?: return null
        return PendingView(
            PendingKind.REFUEL_SUSPECTED,
            tr("dash.home.pending.suspected"),
            tr(
                "dash.home.pending.suspected_detail",
                "when" to DashWhen.dayTime(suspected.atMillis, now),
                "from" to DashNumbers.whole(suspected.levelBeforePercent),
                "to" to DashNumbers.whole(suspected.levelAfterPercent),
            ),
        )
    }

    private fun gpsLine(status: HomeGpsStatus): StatusLineView {
        val detail = when {
            status.fix && status.satellites != null && status.firstFixSeconds != null ->
                tr("dash.home.gps.fix", "satellites" to status.satellites, "seconds" to status.firstFixSeconds)
            status.fix && status.satellites != null -> tr("dash.home.gps.fix_satellites", "satellites" to status.satellites)
            status.fix -> tr("dash.home.gps.fix_plain")
            status.satellites != null -> tr("dash.home.gps.searching_seen", "satellites" to status.satellites)
            else -> tr("dash.home.gps.searching")
        }
        return StatusLineView(tr("dash.home.gps"), detail, if (status.fix) DashColors.Ok else DashColors.Warn, StatusTarget.GPS)
    }

    private fun adapterLine(obd: CarObdController?): StatusLineView {
        val (detail, dot) = when {
            obd?.adapter == null -> tr("dash.home.obd.none") to DashColors.ButtonRing
            obd.phase == CarObdController.Phase.LIVE -> tr("dash.home.obd.live") to DashColors.Ok
            obd.phase == CarObdController.Phase.RETRYING -> tr("dash.home.obd.waiting") to DashColors.Warn
            obd.phase == CarObdController.Phase.OFF -> tr("dash.home.obd.off") to DashColors.ButtonRing
            else -> tr("dash.home.obd.connecting") to DashColors.Accent
        }
        return StatusLineView(tr("dash.home.obd"), detail, dot, StatusTarget.ADAPTER)
    }

    private const val COOLANT_PID = 0x05
}
