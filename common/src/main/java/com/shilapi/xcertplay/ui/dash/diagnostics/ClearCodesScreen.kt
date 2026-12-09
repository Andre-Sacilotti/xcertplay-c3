package com.shilapi.xcertplay.ui.dash.diagnostics

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.shilapi.xcertplay.car.CarObdController
import com.shilapi.xcertplay.ui.dash.DashColors
import com.shilapi.xcertplay.ui.dash.DashEnv
import com.shilapi.xcertplay.ui.dash.DashIcon
import com.shilapi.xcertplay.ui.dash.DashText
import com.shilapi.xcertplay.ui.dash.Gap
import com.shilapi.xcertplay.ui.dash.LocalDashMetrics
import com.shilapi.xcertplay.ui.dash.PillStyle
import com.shilapi.xcertplay.ui.dash.Rule
import com.shilapi.xcertplay.ui.dash.isParked
import com.shilapi.xcertplay.ui.dash.settings.Body
import com.shilapi.xcertplay.ui.dash.settings.Caps
import com.shilapi.xcertplay.ui.dash.settings.Pill
import com.shilapi.xcertplay.ui.dash.settings.Serif
import com.shilapi.xcertplay.ui.dash.settings.SettingsIcons
import com.shilapi.xcertplay.ui.i18n.tr

/** One line of "Antes de apagar": met or not, and what to do when not. */
internal data class ClearCheck(val text: String, val ok: Boolean, val hint: String?)

/** Diagnóstico 2. */
internal data class ClearUi(
    val count: Int,
    val monitorsReady: Int,
    val monitorsTotal: Int,
    val parked: ClearCheck,
    val engineOff: ClearCheck,
    val report: ClearCheck,
    val busy: Boolean,
    val error: String?,
) {
    val ready: Boolean get() = count > 0 && parked.ok && engineOff.ok && report.ok && !busy
}

internal class ClearCallbacks(
    val cancel: () -> Unit = {},
    val confirm: () -> Unit = {},
    val saveReport: () -> Unit = {},
)

/** How fresh a 0 rpm reading must be; the controller refuses older ones (6 s). */
private const val RPM_FRESH_MILLIS = 5_000L

@Composable
internal fun ClearCodesScreen(env: DashEnv) {
    val obd = env.obd
    val report = env.insights?.snapshot?.diagnostics
    // latestRpm is not Compose state: look at it twice a second.
    var rpm by remember { mutableStateOf<Pair<Double, Long>?>(null) }
    var now by remember { mutableStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(obd) {
        while (true) {
            rpm = obd?.latestRpm
            now = SystemClock.elapsedRealtime()
            kotlinx.coroutines.delay(500L)
        }
    }
    var error by remember { mutableStateOf<String?>(null) }
    var clearing by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val live = obd?.phase == CarObdController.Phase.LIVE
    val freshRpm = rpm?.takeIf { now - it.second <= RPM_FRESH_MILLIS }
    val engineOff = live && freshRpm?.first == 0.0
    val parked = env.isParked()
    val saved = MechanicReportState.matches(report?.readAtMillis)
    val ui = ClearUi(
        count = report?.codes?.size ?: 0,
        monitorsReady = report?.monitorsComplete ?: 0,
        monitorsTotal = report?.monitors?.size ?: 0,
        parked = ClearCheck(tr("dash.diagnostics.clear.check.parked"), parked, if (parked) null else tr("dash.diagnostics.clear.hint.parked")),
        engineOff = ClearCheck(
            tr("dash.diagnostics.clear.check.engine"),
            engineOff,
            when {
                engineOff -> null
                !live -> tr("dash.diagnostics.clear.hint.adapter")
                else -> tr("dash.diagnostics.clear.hint.engine")
            },
        ),
        report = ClearCheck(
            if (saved?.where == ReportSaved.DEVICE) tr("dash.diagnostics.clear.check.report_device") else tr("dash.diagnostics.clear.check.report"),
            saved != null,
            null,
        ),
        busy = clearing || obd?.diagnosticsBusy == true || saving,
        error = error,
    )
    ClearCodesContent(
        ui,
        ClearCallbacks(
            cancel = env.nav::back,
            confirm = confirm@{
                val controller = obd ?: return@confirm
                clearing = true
                error = null
                controller.clearCodes { result ->
                    clearing = false
                    when (result) {
                        CarObdController.ClearResult.CLEARED -> env.nav.back()
                        CarObdController.ClearResult.NOT_LIVE -> error = tr("dash.diagnostics.clear.error.not_live")
                        CarObdController.ClearResult.ENGINE_RUNNING -> error = tr("dash.diagnostics.clear.error.engine")
                        CarObdController.ClearResult.FAILED -> error = tr("dash.diagnostics.clear.error.failed")
                    }
                }
            },
            saveReport = {
                if (!saving) {
                    saving = true
                    env.diagnostics.saveMechanicReport(MechanicReport.build(env, System.currentTimeMillis())) { where ->
                        saving = false
                        MechanicReportState.saved = MechanicReportState.Saved(report?.readAtMillis, where, System.currentTimeMillis())
                        if (where == ReportSaved.FAILED) error = tr("dash.diagnostics.report.failed")
                    }
                }
            },
        ),
    )
}

@Composable
internal fun ClearCodesContent(ui: ClearUi, callbacks: ClearCallbacks) {
    val m = LocalDashMetrics.current
    Box(Modifier.fillMaxSize()) {
        Row(Modifier.offset(m.d(72), m.d(56)).width(m.d(520)), verticalAlignment = Alignment.CenterVertically) {
            DashIcon(SettingsIcons.trash, DashColors.Critical, px = 22)
            Spacer(Modifier.width(m.d(10)))
            Caps(tr("dash.diagnostics.clear.kicker"), color = DashColors.Critical)
        }
        Serif(
            when (ui.count) {
                0 -> tr("dash.diagnostics.clear.title.none")
                1 -> tr("dash.diagnostics.clear.title.one")
                else -> tr("dash.diagnostics.clear.title", "count" to ui.count)
            },
            48f,
            Modifier.offset(m.d(72), m.d(90)).width(m.d(520)),
            line = 1.08f,
            maxLines = 2,
        )
        Body(
            tr("dash.diagnostics.clear.body") +
                (if (ui.monitorsTotal > 0) " " + tr("dash.diagnostics.clear.body.monitors", "ready" to ui.monitorsReady, "total" to ui.monitorsTotal) else ".") +
                " " + tr("dash.diagnostics.clear.body.returns"),
            Modifier.offset(m.d(72), m.d(208)).width(m.d(520)),
            size = 19f,
            color = DashColors.Ink,
            line = 1.4f,
        )
        Body(tr("dash.diagnostics.clear.flex"), Modifier.offset(m.d(72), m.d(320)).width(m.d(520)), size = 17f)
        Column(Modifier.offset(m.d(648), m.d(96)).width(m.d(304))) {
            Caps(tr("dash.diagnostics.clear.before"))
            Gap(12)
            CheckItem(ui.parked)
            CheckItem(ui.engineOff)
            CheckItem(ui.report) {
                Pill(tr("dash.diagnostics.clear.save_report"), callbacks.saveReport, style = PillStyle.GHOST, padding = 0, fontSize = 16f, enabled = !ui.busy)
            }
        }
        Column(Modifier.offset(m.d(72), m.d(440))) {
            Row(horizontalArrangement = Arrangement.spacedBy(m.d(16))) {
                Pill(tr("dash.diagnostics.clear.cancel"), callbacks.cancel, style = PillStyle.PRIMARY, height = 72, fontSize = 22f, padding = 30, width = 200)
                if (ui.count > 0) {
                    Pill(
                        tr("dash.diagnostics.clear.confirm"), callbacks.confirm, style = PillStyle.DANGER, icon = SettingsIcons.trashBold,
                        enabled = ui.ready, height = 72, fontSize = 22f, padding = 30,
                    )
                }
            }
            ui.error?.let {
                Gap(10)
                Body(it, size = 16f, color = DashColors.Critical, maxLines = 2)
            }
        }
    }
}

/** A row of the checklist: a 60 px line under a rule, a check or an empty circle, and the hint when not met. */
@Composable
private fun CheckItem(check: ClearCheck, action: (@Composable () -> Unit)? = null) {
    val m = LocalDashMetrics.current
    Rule()
    Row(Modifier.fillMaxWidth().heightIn(min = m.d(60)).padding(vertical = m.d(6)), verticalAlignment = Alignment.CenterVertically) {
        DashIcon(if (check.ok) SettingsIcons.check else SettingsIcons.circle, if (check.ok) DashColors.Ok else DashColors.Muted, px = 22)
        Spacer(Modifier.width(m.d(14)))
        Column(Modifier.weight(1f)) {
            BasicText(check.text, style = DashText.body(18f, if (check.ok) DashColors.Ink else DashColors.Muted, line = 1.3f))
            check.hint?.let { BasicText(it, style = DashText.body(15f, DashColors.Warn, line = 1.3f)) }
            if (!check.ok && action != null) action()
        }
    }
}
