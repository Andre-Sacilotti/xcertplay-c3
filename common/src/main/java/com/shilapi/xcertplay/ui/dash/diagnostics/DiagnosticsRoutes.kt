package com.shilapi.xcertplay.ui.dash.diagnostics

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.shilapi.xcertplay.ui.dash.DashColors
import com.shilapi.xcertplay.ui.dash.DashEnv
import com.shilapi.xcertplay.ui.dash.DashHeader
import com.shilapi.xcertplay.ui.dash.DashPreviewGroup
import com.shilapi.xcertplay.ui.dash.DashRoute
import com.shilapi.xcertplay.ui.dash.DiagnosticsTab
import com.shilapi.xcertplay.ui.dash.LocalDashMetrics
import com.shilapi.xcertplay.ui.dash.TabPills
import com.shilapi.xcertplay.ui.dash.isParked
import com.shilapi.xcertplay.ui.i18n.tr

/** Where "Para o mecânico" put the report. */
enum class ReportSaved {
    /** Saved on the device and copied to the stick. */
    STICK,

    /** Saved on the device only (no stick, or the copy failed); it goes to the stick at the next copy. */
    DEVICE,
    FAILED,
}

/** Host callbacks the Diagnóstico screens need; add members with default bodies. */
interface DiagnosticsActions {
    /**
     * "Para o mecânico": keep [text] (a pt-BR report built by [MechanicReport], ready to print or
     * read on a PC) where a mechanic gets it, e.g. `files/mecanico.txt` copied to the stick with a
     * forced [com.shilapi.xcertplay.car.UsbStickSync.check], then call [done] on the main thread
     * with where it went. "Apagar códigos" waits for this, so the codes are never lost.
     */
    fun saveMechanicReport(text: String, done: (ReportSaved) -> Unit) {
        done(ReportSaved.FAILED)
    }
}

/**
 * The report saved in this process, tied to the code read it describes: "Relatório salvo" on
 * Diagnóstico 2 is checked only for the read on screen.
 */
internal object MechanicReportState {
    data class Saved(val readAtMillis: Long?, val where: ReportSaved, val atMillis: Long)

    var saved by mutableStateOf<Saved?>(null)

    fun matches(readAtMillis: Long?): Saved? = saved?.takeIf { it.where != ReportSaved.FAILED && it.readAtMillis == readAtMillis }
}

/** Diagnóstico 1–3. Owned by the settings/diagnostics group. */
object DiagnosticsRoutes {
    @Composable
    fun Diagnostics(env: DashEnv, tab: DiagnosticsTab) {
        DiagnosticsFrame(tab, env.isParked(), onBack = env.nav::back, onTab = { env.nav.replace(DashRoute.Diagnostics(it)) }) {
            when (tab) {
                DiagnosticsTab.CODES -> CodesTab(env)
                DiagnosticsTab.LIVE -> LiveTab(env)
            }
        }
    }

    @Composable
    fun ClearCodes(env: DashEnv) {
        ClearCodesScreen(env)
    }
}

/** Header "DADOS DO CARRO / Diagnóstico" with the Códigos · Motor ao vivo tabs at x 320. */
@Composable
internal fun DiagnosticsFrame(
    tab: DiagnosticsTab,
    parked: Boolean,
    onBack: () -> Unit,
    onTab: (DiagnosticsTab) -> Unit,
    content: @Composable () -> Unit,
) {
    val m = LocalDashMetrics.current
    Box(Modifier.fillMaxSize()) {
        DashHeader(
            kicker = tr("dash.diagnostics.kicker"),
            title = tr("dash.diagnostics.title"),
            onBack = onBack,
            backDescription = tr("dash.diagnostics.back"),
            badge = if (parked) tr("dash.diagnostics.parked") else tr("dash.diagnostics.moving"),
            badgeDot = if (parked) DashColors.Ok else DashColors.Warn,
        ) {
            // The kit puts the tabs at x 300; the Diagnóstico mockups have them at 320.
            Box(Modifier.padding(start = m.d(20))) {
                TabPills(
                    listOf(DiagnosticsTab.CODES to tr("dash.diagnostics.tab.codes"), DiagnosticsTab.LIVE to tr("dash.diagnostics.tab.live")),
                    tab,
                    { if (it != tab) onTab(it) },
                )
            }
        }
        content()
    }
}

/** Every Diagnóstico screen and state with sample data, as `--es dash_preview <name>`. */
object DiagnosticsPreviews : DashPreviewGroup {
    override val names: List<String> = listOf(
        "diag.codes", "diag.codes.pending", "diag.codes.ecuid", "diag.codes.ecuid.silent", "diag.codes.empty", "diag.codes.unread", "diag.clear", "diag.clear.blocked", "diag.live", "diag.live.chart", "diag.live.trims", "diag.live.off",
    )

    @Composable
    override fun Content(name: String, env: DashEnv) {
        when (name) {
            "diag.clear" -> ClearCodesContent(DiagnosticsSamples.clearReady, ClearCallbacks())
            "diag.clear.blocked" -> ClearCodesContent(DiagnosticsSamples.clearBlocked, ClearCallbacks())
            else -> {
                val tab = if (name.startsWith("diag.live")) DiagnosticsTab.LIVE else DiagnosticsTab.CODES
                DiagnosticsFrame(tab, parked = true, onBack = {}, onTab = {}) {
                    when (name) {
                        "diag.codes" -> CodesContent(DiagnosticsSamples.codes, CodesCallbacks(), DiagnosticsSamples.ecu)
                        "diag.codes.pending" -> CodesContent(DiagnosticsSamples.codes, CodesCallbacks(), DiagnosticsSamples.ecu, initialSelection = 1)
                        "diag.codes.ecuid" -> CodesContent(DiagnosticsSamples.codes, CodesCallbacks(), DiagnosticsSamples.ecu, initialSelection = ECU_SELECTED)
                        "diag.codes.ecuid.silent" -> CodesContent(DiagnosticsSamples.codes, CodesCallbacks(), DiagnosticsSamples.ecuSilent, initialSelection = ECU_SELECTED)
                        "diag.codes.empty" -> CodesContent(DiagnosticsSamples.empty, CodesCallbacks(), DiagnosticsSamples.ecu)
                        "diag.codes.unread" -> CodesContent(DiagnosticsSamples.unread, CodesCallbacks(), DiagnosticsSamples.ecuUnread)
                        "diag.live" -> LiveContent(DiagnosticsSamples.live, onAdapter = {})
                        "diag.live.chart" -> LiveContent(DiagnosticsSamples.live, onAdapter = {}, initialSelection = tr("dash.diagnostics.live.coolant"))
                        "diag.live.trims" -> LiveContent(DiagnosticsSamples.live, onAdapter = {}, initialSelection = tr("dash.diagnostics.live.trims"))
                        else -> LiveContent(DiagnosticsSamples.liveOff, onAdapter = {})
                    }
                }
            }
        }
    }
}
