package com.shilapi.xcertplay.ui.dash.refuel

import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.shilapi.xcertplay.car.FuelStations
import com.shilapi.xcertplay.car.RefuelStopWatch
import com.shilapi.xcertplay.obd.insight.FuelEfficiency
import com.shilapi.xcertplay.ui.dash.DashEnv
import com.shilapi.xcertplay.ui.dash.DashNav
import com.shilapi.xcertplay.ui.dash.DashRoute
import com.shilapi.xcertplay.ui.dash.alerts.OverlayToast
import com.shilapi.xcertplay.ui.dash.isParked
import com.shilapi.xcertplay.ui.i18n.tr
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * Host callbacks the refuel screens need. The defaults already work through the refuel store,
 * so the host only overrides them to add something.
 */
interface RefuelActions {
    /**
     * A refuel waits for a stop (Abastecer 5): the form the car interrupted, or an unanswered
     * "Abasteceu?". The strip shows its chip while this is true. Compose state: read it in
     * composition and the chip follows.
     */
    fun pendingDraft(): Boolean = RefuelStore.hasPending()

    /**
     * The chip was tapped: opens the form with what was typed when parked, or shows "Disponível
     * quando o carro parar." over CarPlay while moving.
     */
    fun openDraft() {
        RefuelStore.requestOpen()
    }

    /** The fuel station the car stands at (offline OSM table, within 40 m); null away from one. */
    fun currentStation(): String? = RefuelStopWatch.here?.name?.takeIf { it.isNotBlank() }
}

/** Abastecer 1–5. Owned by the alerts/refuel group. */
object RefuelRoutes {
    /** Abastecer 1 from a button (the manual path): the calculator card, with its keypad. */
    @Composable
    fun Calculator(env: DashEnv) {
        val parked = env.isParked()
        LaunchedEffect(parked) { if (!parked) closeSelf(env.nav, DashRoute.RefuelCalculator) }
        val station = remember { RefuelStopWatch.here?.name ?: RefuelStopWatch.stationNear()?.name }
        CalculatorHost(env, station, onClose = { closeSelf(env.nav, DashRoute.RefuelCalculator) })
    }

    /** Abastecer 3: the form. Closes itself when the car moves, keeping what was typed. */
    @Composable
    fun Form(env: DashEnv) {
        val parked = env.isParked()
        val state = remember {
            val here = RefuelStopWatch.here?.name ?: RefuelStopWatch.stationNear()?.name
            RefuelFormState(RefuelStore.draftFor(here))
        }
        LaunchedEffect(Unit) { RefuelStore.begin(state.toDraft()) }
        LaunchedEffect(parked) {
            if (!parked) {
                RefuelStore.closedByMotion(state.toDraft())
                closeSelf(env.nav, DashRoute.RefuelForm)
            }
        }
        RefuelFormScreen(
            state,
            onChange = { RefuelStore.update(state.toDraft()) },
            onCancel = {
                RefuelStore.discard()
                closeSelf(env.nav, DashRoute.RefuelForm)
            },
            onSave = {
                val refuel = state.toRefuel(env.insights?.snapshot) ?: return@RefuelFormScreen
                env.insights?.addRefuel(refuel)
                RefuelStore.saved(refuel)
                RefuelStopWatch.here?.let { RefuelStore.calculatorClosed = stationKey(it) to System.currentTimeMillis() }
                env.nav.replace(DashRoute.RefuelSaved(refuel.atMillis))
            },
        )
    }

    /** Abastecer 4 for the refuel saved at [atMillis]. */
    @Composable
    fun Saved(env: DashEnv, atMillis: Long) {
        val snapshot = env.insights?.snapshot
        val refuel = snapshot?.refuels?.firstOrNull { it.atMillis == atMillis } ?: RefuelStore.lastSaved?.takeIf { it.atMillis == atMillis }
        val route = DashRoute.RefuelSaved(atMillis)
        val parked = env.isParked()
        LaunchedEffect(refuel == null, parked) { if (refuel == null || !parked) closeSelf(env.nav, route) }
        if (refuel == null) return
        SavedScreen(savedModel(refuel, snapshot), onDone = { closeSelf(env.nav, route) })
    }
}

/** Pops [route] when it is the screen on top (it may have been replaced meanwhile). */
internal fun closeSelf(nav: DashNav, route: DashRoute) {
    if (nav.current == route) nav.back()
}

internal fun stationKey(station: FuelStations.Station) = "${station.lat},${station.lon}"

/** The calculator with its prices remembered and the tyre check wired to the maintenance list. */
@Composable
internal fun CalculatorHost(env: DashEnv, station: String?, onClose: () -> Unit) {
    val snapshot = env.insights?.snapshot
    val efficiency = snapshot?.efficiency ?: FuelEfficiency()
    val state = remember {
        val typed = RefuelStore.prices?.takeIf { System.currentTimeMillis() - it.atMillis <= 24 * 3_600_000L }
        CalculatorState(typed?.gasolina ?: efficiency.gasolinaPricePerLiter, typed?.etanol ?: efficiency.etanolPricePerLiter)
    }
    DisposableEffect(state) {
        onDispose { RefuelStore.savePrices(state.price(PriceField.GASOLINA), state.price(PriceField.ETANOL)) }
    }
    var tyresDone by remember { mutableStateOf(false) }
    CalculatorCard(
        state,
        efficiency,
        station,
        tyres = tyreReminder(snapshot?.maintenance).takeIf { !tyresDone },
        onTyresDone = {
            env.insights?.markMaintenanceDone(TIRE_PRESSURE, snapshot?.odometerKm)
            tyresDone = true
        },
        onClose = onClose,
    )
}

/**
 * The refuel surfaces over CarPlay, drawn by [com.shilapi.xcertplay.ui.dash.alerts.AlertRoutes.Overlay]:
 * the calculator after 5 s parked at a station, "Abasteceu?" after an engine stop next to one
 * (or when the fuel level rose), the form coming back at a 10 s stop, and the toast for a chip
 * tapped while moving. [slotFree]: no alert card holds the left of the screen.
 */
@Composable
internal fun RefuelOverlay(env: DashEnv, parked: Boolean, stripVisible: Boolean, slotFree: Boolean, routeOpen: Boolean) {
    val insights = env.insights

    // An engine stop next to a station becomes the question.
    val stop = RefuelStopWatch.stop
    LaunchedEffect(stop) {
        if (stop == null) return@LaunchedEffect
        RefuelStore.ask(RefuelQuestion(stop.station, stop.minutes, stop.stoppedAtMillis, atMillis = stop.restartedAtMillis))
        RefuelStopWatch.consumeStop()
    }
    // Without the station table or a GPS fix, the fuel level that rose asks the same question.
    val suspected = insights?.refuelSuspected
    LaunchedEffect(suspected) {
        if (suspected == null) return@LaunchedEffect
        if (RefuelStore.question == null && RefuelStore.draft == null) {
            RefuelStore.ask(
                RefuelQuestion(
                    station = RefuelStopWatch.stationNear()?.name,
                    levelBefore = suspected.levelBeforePercent.roundToInt(),
                    levelAfter = suspected.levelAfterPercent.roundToInt(),
                    atMillis = suspected.atMillis,
                ),
            )
        }
        insights.refuelSuspected = null
    }
    val started = RefuelStopWatch.lastStartMillis
    LaunchedEffect(started) { if (started > 0) RefuelStore.onEngineStart(started) }

    var parkedSince by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(parked) { parkedSince = if (parked) SystemClock.elapsedRealtime() else null }

    // Abastecer 5: the interrupted form comes back at the next stop of 10 s.
    val waiting = RefuelStore.formWaiting && RefuelStore.draft != null
    LaunchedEffect(parkedSince, waiting) {
        if (parkedSince == null || !waiting) return@LaunchedEffect
        delay(REOPEN_AFTER_MILLIS)
        if (env.isParked() && (env.nav.current == null || env.nav.current == DashRoute.Home)) openForm(env.nav)
    }

    // The strip's chip: the form when parked, the toast when moving.
    val requests = RefuelStore.openRequests
    var handled by remember { mutableIntStateOf(requests) }
    LaunchedEffect(requests) {
        if (requests == handled) return@LaunchedEffect
        handled = requests
        if (env.isParked()) {
            openForm(env.nav)
        } else {
            RefuelStore.toastUntilMillis = System.currentTimeMillis() + TOAST_MILLIS
        }
    }

    val toastUntil = RefuelStore.toastUntilMillis
    if (toastUntil > System.currentTimeMillis()) {
        LaunchedEffect(toastUntil) {
            delay((toastUntil - System.currentTimeMillis()).coerceAtLeast(0))
            RefuelStore.toastUntilMillis = 0L
        }
        OverlayToast(tr("dash.refuel.when_parked"), leftPx = if (stripVisible) 216 else 24)
    }

    if (!parked || !slotFree || routeOpen) return
    val question = RefuelStore.question
    if (question != null) {
        AskedCard(question, onYes = { openForm(env.nav) }, onNo = { RefuelStore.answerNo() })
        return
    }

    // Abastecer 1: parked 5 s at a station. Once up, the card stays while the car is parked,
    // even if the station drops out with the GPS fix.
    var shown by remember { mutableStateOf<FuelStations.Station?>(null) }
    val here = RefuelStopWatch.here ?: shown ?: return
    val key = stationKey(here)
    var dwelled by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(parkedSince, key) {
        dwelled = null
        if (parkedSince == null) return@LaunchedEffect
        delay(STATION_DWELL_MILLIS)
        dwelled = key
    }
    val closed = RefuelStore.calculatorClosed
    if (dwelled != key) return
    if (closed != null && closed.first == key && System.currentTimeMillis() - closed.second < CALCULATOR_QUIET_MILLIS) return
    SideEffect { shown = here }
    Box(Modifier.fillMaxSize()) {
        CalculatorHost(env, here.name, onClose = { RefuelStore.calculatorClosed = key to System.currentTimeMillis() })
    }
}

private fun openForm(nav: DashNav) {
    if (nav.current != DashRoute.RefuelForm) nav.open(DashRoute.RefuelForm)
}

private const val REOPEN_AFTER_MILLIS = 10_000L
private const val STATION_DWELL_MILLIS = 5_000L
private const val TOAST_MILLIS = 4_000L
/** A calculator closed at a station stays closed there for this long. */
private const val CALCULATOR_QUIET_MILLIS = 2 * 3_600_000L
