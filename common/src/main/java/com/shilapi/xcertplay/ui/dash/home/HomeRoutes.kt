package com.shilapi.xcertplay.ui.dash.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.shilapi.xcertplay.ui.dash.DashColors
import com.shilapi.xcertplay.ui.dash.DashEnv
import com.shilapi.xcertplay.ui.dash.DashNav
import com.shilapi.xcertplay.ui.dash.DashPreviewGroup
import com.shilapi.xcertplay.ui.dash.DashRoute
import com.shilapi.xcertplay.ui.dash.DashSurface
import com.shilapi.xcertplay.ui.dash.isParked
import com.shilapi.xcertplay.ui.i18n.tr

/**
 * Host callbacks the Início and trip-summary screens (and Histórico) need. Every member has a
 * default, so previews run without a host. Members returning values are read during
 * composition: back them with Compose state so the screen follows changes.
 */
interface HomeActions {
    /**
     * The iPhone line at the bottom of Início: "Conecte o iPhone no cabo USB" while waiting, the
     * handshake stage as a sentence while connecting ("Autenticando com o iPhone…"), the error
     * while it failed.
     */
    fun connectionLine(): String = tr("ambient.waiting.title")

    /** The connection failed: the line's dot turns coral and stops pulsing. */
    fun connectionFailed(): Boolean = false

    /** Tap on the connection line: the ambient home's technical details (stages and log). */
    fun openConnectionDetails() {}

    /** The gear of Início: Ajustes. */
    fun openSettings(nav: DashNav) {
        nav.open(DashRoute.Settings())
    }

    /** Início 2's GPS line ("9 satélites · posição em 42 s"); null hides it. */
    fun gpsStatus(): HomeGpsStatus? = null

    /**
     * When and where of the refuel form left half-filled ("sábado · Posto Norte-Sul"), under
     * "Completar abastecimento"; shown while [com.shilapi.xcertplay.ui.dash.refuel.RefuelActions.pendingDraft].
     */
    fun refuelDraftLine(): String? = null

    /**
     * Início is open over a running CarPlay (swiped out of the strip): it shows a "CarPlay" pill
     * back to the phone's screen, which works while moving too.
     */
    fun overCarPlay(): Boolean = false
}

/** What Início 2 says about the GPS; the host fills it from its location listener. */
data class HomeGpsStatus(
    /** A position is known. */
    val fix: Boolean,
    /** Satellites used in the fix, or seen while searching; null when unknown. */
    val satellites: Int? = null,
    /** How long the first position took, for "posição em 42 s"; null when unknown. */
    val firstFixSeconds: Int? = null,
)

/** Início 1–2 and Histórico 1 (trip summary). Owned by the home/history screen group. */
object HomeRoutes {
    /** Início, inside the host's [DashSurface]. */
    @Composable
    fun Home(env: DashEnv) {
        HomeScreen(HomeData.home(env), env)
    }

    /** Histórico 1: the trip that started at [startMillis]; null is the last one. */
    @Composable
    fun TripSummary(env: DashEnv, startMillis: Long?) {
        val trip = HomeData.trip(env, startMillis)
        val model = TripSummaryModel(
            trip = trip,
            calibratedTanks = env.insights?.snapshot?.calibrationSamples ?: 0,
            parked = env.isParked(),
            canName = trip?.endPoint != null && env.tracks != null,
        )
        TripSummaryScreen(model, env) { name ->
            val end = trip?.endPoint ?: return@TripSummaryScreen
            env.tracks?.setName(end.lat, end.lon, name)
        }
    }

    /**
     * Início as the host's ambient home: paints the ground edge to edge and keeps clear of the
     * system bars, like `AmbientHomeScreen`. Use it in place of that screen while waiting for
     * the iPhone when [hasCarData]; the connection stages and errors come through
     * [HomeActions.connectionLine] and [HomeActions.connectionFailed].
     */
    @Composable
    fun AmbientHome(env: DashEnv, modifier: Modifier = Modifier) {
        Box(modifier.fillMaxSize().background(DashColors.Ground)) {
            DashSurface(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) {
                Home(env)
            }
        }
    }

    /** True when Início has something of the car to show: an OBD adapter, a trip or a refuel. */
    fun hasCarData(env: DashEnv): Boolean {
        if (env.obd?.adapter != null) return true
        val snapshot = env.insights?.snapshot ?: return false
        return snapshot.trips.isNotEmpty() || snapshot.refuels.isNotEmpty()
    }
}

object HomePreviews : DashPreviewGroup {
    override val names: List<String> = listOf(
        "home.obd", "home.carplay", "home.gps", "home.empty", "home.gps.empty",
        "summary", "summary.old", "summary.naming", "summary.empty",
    )

    @Composable
    override fun Content(name: String, env: DashEnv) {
        when (name) {
            "home.obd" -> HomeScreen(HomeSamples.obd(env.home.connectionLine()), env)
            // Opened from the strip over a running CarPlay: the "CarPlay" pill back to the phone.
            "home.carplay" -> {
                val over = DashEnv(
                    env.nav, env.insights, env.obd, env.stick, env.tracks,
                    home = object : HomeActions by env.home {
                        override fun overCarPlay(): Boolean = true
                    },
                    env.alerts, env.refuel, env.settings, env.diagnostics, env.strip,
                )
                HomeScreen(HomeSamples.obd(env.home.connectionLine()), over)
            }
            "home.gps" -> HomeScreen(HomeSamples.gps(env.home.connectionLine()), env)
            "home.empty" -> HomeScreen(HomeSamples.obdEmpty(env.home.connectionLine()), env)
            "home.gps.empty" -> HomeScreen(HomeSamples.gpsEmpty(env.home.connectionLine()), env)
            "summary", "summary.naming" -> {
                var named by remember { mutableStateOf<String?>(null) }
                val trip = HomeSamples.lastTrip.let { if (named != null) it.copy(to = named) else it }
                TripSummaryScreen(TripSummaryModel(trip, calibratedTanks = 3, canName = true), env, startNaming = name == "summary.naming") { named = it }
            }
            "summary.old" -> TripSummaryScreen(TripSummaryModel(HomeSamples.oldTrip, calibratedTanks = 1, canName = false), env) {}
            "summary.empty" -> TripSummaryScreen(TripSummaryModel(null, calibratedTanks = 0), env) {}
        }
    }
}
