package com.shilapi.xcertplay.ui.dash.alerts

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.shilapi.xcertplay.car.CarAlertSound
import com.shilapi.xcertplay.car.RefuelStopWatch
import com.shilapi.xcertplay.obd.insight.AlertKind
import com.shilapi.xcertplay.obd.insight.AlertLevel
import com.shilapi.xcertplay.obd.insight.CarAlert
import com.shilapi.xcertplay.ui.dash.DashEnv
import com.shilapi.xcertplay.ui.dash.DashNav
import com.shilapi.xcertplay.ui.dash.DashRoute
import com.shilapi.xcertplay.ui.dash.DiagnosticsTab
import com.shilapi.xcertplay.ui.dash.isParked
import com.shilapi.xcertplay.ui.dash.refuel.RefuelOverlay
import com.shilapi.xcertplay.ui.dash.refuel.RefuelStore
import kotlinx.coroutines.delay

/**
 * Host callbacks the alert surfaces need. The defaults go to the car screens' own routes; the
 * host overrides one only to send the driver somewhere else.
 */
interface AlertActions {
    /** "Ver histórico da bateria" on a battery card: the live engine screen has the battery chart. */
    fun openBatteryHistory(nav: DashNav) {
        nav.open(DashRoute.Diagnostics(DiagnosticsTab.LIVE))
    }
}

/**
 * Per-process memory of what the driver already saw: banners that hid themselves or were
 * dismissed, critical banners collapsed until the next repeat, critical screens acknowledged.
 * Keys are [AlertViews.instanceOf], so a new raise of the same alert shows again.
 */
internal object AlertMemory {
    val hidden = mutableStateMapOf<String, Boolean>()
    val collapsedUntil = mutableStateMapOf<String, Long>()
    val acknowledged = mutableStateMapOf<String, Boolean>()

    /** Collapses a critical banner until its next 2-minute repeat. */
    fun collapse(alert: CarAlert, nowMillis: Long = System.currentTimeMillis()) {
        val period = CarAlertSound.REPEAT_MILLIS
        val elapsed = (nowMillis - alert.sinceMillis).coerceAtLeast(0)
        collapsedUntil[AlertViews.instanceOf(alert)] = alert.sinceMillis + (elapsed / period + 1) * period
    }

    /** Forgets alerts that ended, so the maps stay small. */
    fun prune(active: List<CarAlert>) {
        val keep = active.mapTo(HashSet(), AlertViews::instanceOf)
        for (map in listOf(hidden, collapsedUntil, acknowledged)) map.keys.retainAll(keep)
    }
}

/** Alerta 1–5: banners and cards over CarPlay, the full-screen critical. Owned by the alerts/refuel group. */
object AlertRoutes {
    /** Info stays up this long, Atenção a little longer; Crítico until it ends or is collapsed. */
    private const val INFO_MILLIS = 8_000L
    private const val WARNING_MILLIS = 12_000L

    /**
     * Drawn by the host over CarPlay and the home on every frame. Picks from the active alerts:
     * - moving, or parked without the strip: a banner at the top edge (Info and Atenção hide by
     *   themselves; Crítico stays and can be collapsed until its next 2-min repeat);
     * - with the strip visible, no banners: the alerts live in the strip;
     * - parked: a warning explained in a card on the left; a critical alert opens
     *   [DashRoute.CriticalAlert] full screen.
     * Also starts the refuel detection and draws its cards and toast ([RefuelOverlay]), and keeps
     * [CarAlertSound]'s 2-minute repeats in step with the active alerts.
     */
    @Composable
    fun Overlay(scope: BoxScope, env: DashEnv) {
        val context = LocalContext.current
        val insights = env.insights
        LaunchedEffect(env.obd) {
            RefuelStore.attach(context)
            RefuelStopWatch.start(context, env.obd)
        }
        val alerts = insights?.alerts.orEmpty()
        LaunchedEffect(alerts) {
            CarAlertSound.current?.let { sound ->
                insights?.let(sound::follow)
                sound.update(alerts)
            }
            AlertMemory.prune(alerts)
        }
        val parked = env.isParked()
        val stripVisible = env.strip.visible()
        val routeOpen = env.nav.current != null

        // Alerta 5: a critical alert while parked takes the whole screen, once per raise.
        val critical = alerts.firstOrNull { it.level == AlertLevel.CRITICAL }
        val criticalInstance = critical?.let(AlertViews::instanceOf)
        LaunchedEffect(criticalInstance, parked) {
            if (critical == null || !parked || AlertMemory.acknowledged[criticalInstance] == true) return@LaunchedEffect
            val current = env.nav.current
            if (current !is DashRoute.CriticalAlert || current.key != critical.key) env.nav.open(DashRoute.CriticalAlert(critical.key))
        }

        // A code with the lamp off waits for a stop: no banner (plan, "Código de falha novo").
        val lampOn by remember(insights) { derivedStateOf { insights?.snapshot?.diagnostics?.milOn } }
        var wake by remember { mutableLongStateOf(0L) }
        val now = System.currentTimeMillis().coerceAtLeast(wake)

        val card = if (parked && !routeOpen) alerts.firstOrNull { it.level == AlertLevel.WARNING } else null
        val banner = if (stripVisible || routeOpen) {
            null
        } else {
            alerts.firstOrNull { alert ->
                val instance = AlertViews.instanceOf(alert)
                when (alert.level) {
                    // Parked and not yet acknowledged, the full screen shows instead.
                    AlertLevel.CRITICAL -> (AlertMemory.collapsedUntil[instance] ?: 0L) <= now &&
                        (!parked || AlertMemory.acknowledged[instance] == true)
                    // Parked, a warning explains itself in the card instead.
                    AlertLevel.WARNING -> !parked && AlertMemory.hidden[instance] != true && wantsBanner(alert, lampOn)
                    // Info waits while a card holds the screen.
                    AlertLevel.INFO -> AlertMemory.hidden[instance] != true && card == null && !(parked && RefuelStore.question != null)
                }
            }
        }
        // Wake up when the next collapsed critical banner is due again.
        val nextDue = AlertMemory.collapsedUntil.values.filter { it > now }.minOrNull()
        LaunchedEffect(nextDue) {
            if (nextDue == null) return@LaunchedEffect
            delay(nextDue - System.currentTimeMillis())
            wake = System.currentTimeMillis()
        }

        with(scope) {
            OverlayLayer(Modifier.matchParentSize()) {
                if (banner != null) {
                    val instance = AlertViews.instanceOf(banner)
                    if (banner.level != AlertLevel.CRITICAL) {
                        LaunchedEffect(instance) {
                            delay(if (banner.level == AlertLevel.INFO) INFO_MILLIS else WARNING_MILLIS)
                            AlertMemory.hidden[instance] = true
                        }
                    }
                    BannerFor(banner, env) {
                        if (banner.level == AlertLevel.CRITICAL) {
                            AlertMemory.collapse(banner)
                        } else {
                            AlertMemory.hidden[instance] = true
                            insights?.dismiss(banner.key)
                        }
                    }
                }
                if (card != null) {
                    CardFor(card, env)
                }
                RefuelOverlay(env, parked, stripVisible, slotFree = card == null, routeOpen = routeOpen)
            }
        }
    }

    /** Alerta 5, the route: closes itself when the alert ends or the car moves; Entendi goes back to CarPlay. */
    @Composable
    fun CriticalStopped(env: DashEnv, key: String) {
        val alert = env.insights?.alerts?.firstOrNull { it.key == key && it.level == AlertLevel.CRITICAL }
        val parked = env.isParked()
        val route = DashRoute.CriticalAlert(key)
        LaunchedEffect(alert == null, parked) {
            if (alert == null || !parked) {
                if (env.nav.current == route) env.nav.back()
            }
        }
        if (alert == null) return
        val inputs = AlertInputs.of(env.insights)
        CriticalScreen(AlertViews.of(alert, inputs)) {
            // "Entendi: volta ao CarPlay; o aviso fica na faixa": acknowledged, not dismissed.
            AlertMemory.acknowledged[AlertViews.instanceOf(alert)] = true
            AlertMemory.collapse(alert)
            if (env.nav.current == route) env.nav.back()
        }
    }

    @Composable
    private fun BannerFor(alert: CarAlert, env: DashEnv, onClose: () -> Unit) {
        // Reads the chart history, so only the banner follows the live number every second.
        val view = AlertViews.of(alert, AlertInputs.of(env.insights))
        AlertBanner(view, onClose)
    }

    @Composable
    private fun CardFor(alert: CarAlert, env: DashEnv) {
        val view = AlertViews.of(alert, AlertInputs.of(env.insights))
        AlertCard(
            view,
            onGotIt = { env.insights?.dismiss(alert.key) },
            onLink = { link -> openLink(link, env) },
        )
    }

    internal fun openLink(link: AlertLink, env: DashEnv) {
        when (link) {
            AlertLink.BATTERY_HISTORY -> env.alerts.openBatteryHistory(env.nav)
            AlertLink.ENGINE_LIVE -> env.nav.open(DashRoute.Diagnostics(DiagnosticsTab.LIVE))
            AlertLink.DIAGNOSTICS -> env.nav.open(DashRoute.Diagnostics(DiagnosticsTab.CODES))
            AlertLink.CALCULATOR -> env.nav.open(DashRoute.RefuelCalculator)
        }
    }

    private fun wantsBanner(alert: CarAlert, lampOn: Boolean?): Boolean =
        alert.kind != AlertKind.CHECK_ENGINE || (lampOn ?: alert.title.contains("acesa", ignoreCase = true))
}
