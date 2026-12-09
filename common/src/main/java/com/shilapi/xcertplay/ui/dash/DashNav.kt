package com.shilapi.xcertplay.ui.dash

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.shilapi.xcertplay.car.CarInsightsHost
import com.shilapi.xcertplay.car.CarObdController
import com.shilapi.xcertplay.car.TripTrackRecorder
import com.shilapi.xcertplay.car.UsbStickSync
import com.shilapi.xcertplay.ui.dash.alerts.AlertActions
import com.shilapi.xcertplay.ui.dash.alerts.AlertRoutes
import com.shilapi.xcertplay.ui.dash.diagnostics.DiagnosticsActions
import com.shilapi.xcertplay.ui.dash.diagnostics.DiagnosticsRoutes
import com.shilapi.xcertplay.ui.dash.history.HistoryRoutes
import com.shilapi.xcertplay.ui.dash.home.HomeActions
import com.shilapi.xcertplay.ui.dash.home.HomeRoutes
import com.shilapi.xcertplay.ui.dash.refuel.RefuelActions
import com.shilapi.xcertplay.ui.dash.refuel.RefuelRoutes
import com.shilapi.xcertplay.ui.dash.settings.SettingsActions
import com.shilapi.xcertplay.ui.dash.settings.SettingsRoutes
import com.shilapi.xcertplay.ui.dash.strip.StripActions

/** The full-screen car screens ("telas parado" and the ones over CarPlay). */
sealed interface DashRoute {
    /** Início 1–2: clock, autonomy, last trip, pending item. */
    data object Home : DashRoute
    /** Histórico 1: the summary of one trip; null start = the last one. */
    data class TripSummary(val startMillis: Long? = null) : DashRoute
    /** Histórico 2–4. */
    data class History(val tab: HistoryTab = HistoryTab.TRIPS) : DashRoute
    /** Diagnóstico 1 and 3. */
    data class Diagnostics(val tab: DiagnosticsTab = DiagnosticsTab.CODES) : DashRoute
    /** Diagnóstico 2. */
    data object ClearCodes : DashRoute
    /** Ajustes 1–5 and the rest of the menu. */
    data class Settings(val section: SettingsSection = SettingsSection.ADAPTER) : DashRoute
    /** Abastecer 1: the break-even calculator at the pump. */
    data object RefuelCalculator : DashRoute
    /** Abastecer 3: the refuel form with the big keypad. */
    data object RefuelForm : DashRoute
    /** Abastecer 4: saved, measured km/L and the ethanol × gasoline verdict. */
    data class RefuelSaved(val atMillis: Long) : DashRoute
    /** Alerta 5: a critical alert while stopped, full screen. */
    data class CriticalAlert(val key: String) : DashRoute
}

enum class HistoryTab { TRIPS, CONSUMPTION, SPENDING }
enum class DiagnosticsTab { CODES, LIVE }
enum class SettingsSection { ADAPTER, GPS, ALERTS, CAR, UPDATES, DATA }

/** A back stack of [DashRoute]s; empty means CarPlay or the ambient home shows. */
class DashNav {
    var stack by mutableStateOf<List<DashRoute>>(emptyList())
        private set
    val current: DashRoute? get() = stack.lastOrNull()

    fun open(route: DashRoute) { stack = stack + route }
    /** Swaps the top screen (a tab change, a form that becomes its confirmation). */
    fun replace(route: DashRoute) { stack = stack.dropLast(1) + route }
    fun back() { stack = stack.dropLast(1) }
    fun closeAll() { stack = emptyList() }
}

/**
 * What the car screens reach of the app. The host fills it; each screen group adds the
 * callbacks it needs to its own `XxxActions` interface, with default bodies, so the host
 * implements them in one place and previews run with the defaults.
 */
class DashEnv(
    val nav: DashNav,
    val insights: CarInsightsHost? = null,
    val obd: CarObdController? = null,
    val stick: UsbStickSync? = null,
    /** GPS tracks and place names of the trips: `track(start)`, `places(start)`, `setName`, `revision`. */
    val tracks: TripTrackRecorder? = null,
    val home: HomeActions = object : HomeActions {},
    val alerts: AlertActions = object : AlertActions {},
    val refuel: RefuelActions = object : RefuelActions {},
    val settings: SettingsActions = object : SettingsActions {},
    val diagnostics: DiagnosticsActions = object : DiagnosticsActions {},
    val strip: StripActions = object : StripActions {},
)

/**
 * "Parado é um estado, não um palpite": forms, lists and settings show only when parked.
 * From [CarInsightsHost.parked] (OBD speed, else GPS speed); true without the insights (previews).
 */
fun DashEnv.isParked(): Boolean = insights?.parked ?: true

/** Draws [route]; each group owns its `XxxRoutes` object. */
@Composable
fun DashRouteContent(route: DashRoute, env: DashEnv) {
    when (route) {
        DashRoute.Home -> HomeRoutes.Home(env)
        is DashRoute.TripSummary -> HomeRoutes.TripSummary(env, route.startMillis)
        is DashRoute.History -> HistoryRoutes.History(env, route.tab)
        is DashRoute.Diagnostics -> DiagnosticsRoutes.Diagnostics(env, route.tab)
        DashRoute.ClearCodes -> DiagnosticsRoutes.ClearCodes(env)
        is DashRoute.Settings -> SettingsRoutes.Settings(env, route.section)
        DashRoute.RefuelCalculator -> RefuelRoutes.Calculator(env)
        DashRoute.RefuelForm -> RefuelRoutes.Form(env)
        is DashRoute.RefuelSaved -> RefuelRoutes.Saved(env, route.atMillis)
        is DashRoute.CriticalAlert -> AlertRoutes.CriticalStopped(env, route.key)
    }
}
