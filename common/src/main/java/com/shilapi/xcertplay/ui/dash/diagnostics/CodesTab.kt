package com.shilapi.xcertplay.ui.dash.diagnostics

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shilapi.xcertplay.car.CarObdController
import com.shilapi.xcertplay.obd.DtcReport
import com.shilapi.xcertplay.obd.insight.AlertLevel
import com.shilapi.xcertplay.obd.insight.DtcCatalog
import com.shilapi.xcertplay.ui.car.CarFormat
import com.shilapi.xcertplay.ui.dash.DashColors
import com.shilapi.xcertplay.ui.dash.DashEnv
import com.shilapi.xcertplay.ui.dash.DashIcon
import com.shilapi.xcertplay.ui.dash.DashIcons
import com.shilapi.xcertplay.ui.dash.DashRoute
import com.shilapi.xcertplay.ui.dash.DashText
import com.shilapi.xcertplay.ui.dash.Gap
import com.shilapi.xcertplay.ui.dash.LocalDashMetrics
import com.shilapi.xcertplay.ui.dash.PillStyle
import com.shilapi.xcertplay.ui.dash.Rule
import com.shilapi.xcertplay.ui.dash.VerticalRule
import com.shilapi.xcertplay.ui.dash.isParked
import com.shilapi.xcertplay.ui.dash.settings.Body
import com.shilapi.xcertplay.ui.dash.settings.Caps
import com.shilapi.xcertplay.ui.dash.settings.CheckLine
import com.shilapi.xcertplay.ui.dash.settings.Pill
import com.shilapi.xcertplay.ui.dash.settings.Serif
import com.shilapi.xcertplay.ui.dash.settings.SettingsIcons
import com.shilapi.xcertplay.ui.i18n.tr

/** One trouble code as Diagnóstico 1 shows it, described by [DtcCatalog]. */
internal data class DiagCode(
    val code: String,
    val confirmed: Boolean,
    val title: String,
    val level: AlertLevel,
    val advice: String,
    val causes: List<String>,
)

internal data class FreezeUi(val code: String, val rpm: Double?, val speedKmh: Double?, val coolantC: Double?, val loadPercent: Double?)

/** Diagnóstico 1. [readAtMillis] null: the codes were never read. */
internal data class CodesUi(
    val readAtMillis: Long?,
    val codes: List<DiagCode>,
    val milOn: Boolean,
    val monitorsReady: Int,
    val monitorsTotal: Int,
    val missing: List<String>,
    val kmWithMil: Double?,
    val freeze: FreezeUi?,
    /** The adapter is live, so the codes can be read again. */
    val canRead: Boolean,
    val reading: Boolean,
)

internal class CodesCallbacks(
    val report: () -> Unit = {},
    val clear: () -> Unit = {},
    val read: () -> Unit = {},
    val readEcu: () -> Unit = {},
)

internal fun codesUi(report: DtcReport?, phase: CarObdController.Phase?, busy: Boolean): CodesUi {
    val codes = report?.codes.orEmpty().map { entry ->
        val info = DtcCatalog.describe(entry.code)
        DiagCode(entry.code, entry.confirmed, info.title, info.level, info.advice, info.causes)
    }.sortedWith(compareByDescending<DiagCode> { it.confirmed }.thenByDescending { it.level.ordinal })
    return CodesUi(
        readAtMillis = report?.readAtMillis,
        codes = codes,
        milOn = report?.milOn == true,
        monitorsReady = report?.monitorsComplete ?: 0,
        monitorsTotal = report?.monitors?.size ?: 0,
        missing = report?.incompleteMonitors.orEmpty().map { it.name },
        kmWithMil = report?.distanceWithMilKm,
        freeze = report?.freezeFrame?.let { FreezeUi(it.code, it.rpm, it.speedKmh, it.coolantC, it.loadPercent) },
        canRead = phase == CarObdController.Phase.LIVE,
        reading = busy,
    )
}

@Composable
internal fun CodesTab(env: DashEnv) {
    val report = env.insights?.snapshot?.diagnostics
    val ui = codesUi(report, env.obd?.phase, env.obd?.diagnosticsBusy == true)
    val ecu = ecuUi(env.obd, env.isParked())
    var saving by remember { mutableStateOf(false) }
    CodesContent(
        ui,
        CodesCallbacks(
            report = {
                if (!saving) {
                    saving = true
                    val text = MechanicReport.build(env, System.currentTimeMillis())
                    env.diagnostics.saveMechanicReport(text) { where ->
                        saving = false
                        MechanicReportState.saved = MechanicReportState.Saved(report?.readAtMillis, where, System.currentTimeMillis())
                    }
                }
            },
            clear = { env.nav.open(DashRoute.ClearCodes) },
            read = { env.obd?.requestDiagnostics() },
            readEcu = { env.obd?.requestEcuIdentity() },
        ),
        ecu = ecu,
        saved = MechanicReportState.matches(report?.readAtMillis)?.where ?: MechanicReportState.saved?.takeIf { it.where == ReportSaved.FAILED }?.where,
    )
}

/** The pill over the detail: the advice's first clause when short ("Evite exigir do motor"), else the level's phrase. */
internal fun severityText(code: DiagCode): String {
    val clause = code.advice.split(':', ';', ',').first().trim().trimEnd('.')
    if (clause.isNotEmpty() && clause.length <= 40) return clause
    return when (code.level) {
        AlertLevel.CRITICAL -> tr("dash.diagnostics.severity.critical")
        AlertLevel.WARNING -> tr("dash.diagnostics.severity.warning")
        AlertLevel.INFO -> tr("dash.diagnostics.severity.info")
    }
}

private fun levelColor(level: AlertLevel): Color = when (level) {
    AlertLevel.CRITICAL -> DashColors.Critical
    AlertLevel.WARNING -> DashColors.Warn
    AlertLevel.INFO -> DashColors.Accent
}

private fun levelSurface(level: AlertLevel): Color = when (level) {
    AlertLevel.CRITICAL -> DashColors.CriticalSurface
    AlertLevel.WARNING -> DashColors.WarnSurface
    AlertLevel.INFO -> DashColors.Raised
}

private fun levelIcon(level: AlertLevel): ImageVector = when (level) {
    AlertLevel.CRITICAL -> DashIcons.critical
    AlertLevel.WARNING -> SettingsIcons.alertsBold
    AlertLevel.INFO -> DashIcons.info
}

@Composable
internal fun CodesContent(ui: CodesUi, callbacks: CodesCallbacks, ecu: EcuUi, initialSelection: Int = 0, saved: ReportSaved? = null) {
    val m = LocalDashMetrics.current
    // A code card's index, or ECU_SELECTED for "Central do motor".
    var selected by remember(ui.codes.map { it.code }) {
        mutableIntStateOf(if (initialSelection == ECU_SELECTED) ECU_SELECTED else initialSelection.coerceIn(0, (ui.codes.size - 1).coerceAtLeast(0)))
    }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.offset(m.d(72), m.d(124)).width(m.d(344))) {
            when {
                ui.readAtMillis == null -> Unread(ui, callbacks)
                ui.codes.isEmpty() -> NoCodes(ui)
                else -> CodeList(ui, selected) { selected = it }
            }
            if (ui.readAtMillis != null && ui.monitorsTotal > 0) {
                Gap(22)
                Rule()
                Gap(16)
                Caps(tr("dash.diagnostics.monitors"), size = 14f)
                Gap(6)
                Serif(tr("dash.diagnostics.monitors.ready", "ready" to ui.monitorsReady, "total" to ui.monitorsTotal), 26f, line = 1.2f, maxLines = 1)
                val missing = buildList {
                    if (ui.missing.isNotEmpty()) add(tr("dash.diagnostics.monitors.missing", "names" to ui.missing.joinToString(", ") { it.lowercase() }))
                    if (ui.milOn && (ui.kmWithMil ?: 0.0) > 0) add(tr("dash.diagnostics.mil_km", "km" to CarFormat.number(ui.kmWithMil ?: 0.0, 0)))
                }
                if (missing.isNotEmpty()) {
                    Gap(2)
                    Body(missing.joinToString(" · "), size = 15f, maxLines = 2)
                }
            }
            if (ui.codes.isNotEmpty()) {
                Gap(8)
                Row(horizontalArrangement = Arrangement.spacedBy(m.d(24))) {
                    Pill(
                        if (ui.reading) tr("dash.diagnostics.reading") else tr("dash.diagnostics.read_again"),
                        callbacks.read, style = PillStyle.GHOST, icon = SettingsIcons.refresh, enabled = ui.canRead && !ui.reading,
                        padding = 0, fontSize = 17f,
                    )
                    Pill(
                        tr("dash.diagnostics.ecu.open"), { selected = ECU_SELECTED }, style = PillStyle.GHOST, icon = SettingsIcons.chip,
                        padding = 0, fontSize = 17f, color = if (selected == ECU_SELECTED) DashColors.Accent else null,
                    )
                }
            }
        }
        VerticalRule(Modifier.offset(m.d(440), m.d(124)).height(m.d(380)))
        Column(Modifier.offset(m.d(464), m.d(124)).width(m.d(488))) {
            val code = ui.codes.getOrNull(selected)
            when {
                selected == ECU_SELECTED && ui.codes.isNotEmpty() -> EcuPane(ecu, callbacks.readEcu)
                code != null -> CodeDetail(code, ui.freeze?.takeIf { it.code.equals(code.code, ignoreCase = true) }, callbacks, saved)
                else -> Calm(ui, callbacks, saved, ecu)
            }
        }
    }
}

@Composable
private fun CodeList(ui: CodesUi, selected: Int, onSelect: (Int) -> Unit) {
    val m = LocalDashMetrics.current
    val count = ui.codes.size
    Caps(
        (if (count == 1) tr("dash.diagnostics.count.one") else tr("dash.diagnostics.count", "count" to count)) + " · " +
            (if (ui.milOn) tr("dash.diagnostics.mil.on") else tr("dash.diagnostics.mil.off")),
        color = if (ui.milOn) DashColors.Warn else DashColors.Muted,
        size = 14f,
    )
    Gap(12)
    // Two cards fit; a third peeks out and the list scrolls.
    Column(
        Modifier.heightIn(max = m.d(if (count > 2) 232 else 196)).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(m.d(12)),
    ) {
        ui.codes.forEachIndexed { index, code -> CodeCard(code, index == selected) { onSelect(index) } }
    }
}

@Composable
private fun CodeCard(code: DiagCode, selected: Boolean, onClick: () -> Unit) {
    val m = LocalDashMetrics.current
    val shape = RoundedCornerShape(m.d(16))
    val stripe = levelColor(code.level)
    Box(
        Modifier
            .fillMaxWidth()
            .height(m.d(92))
            .clip(shape)
            .background(if (selected) levelSurface(code.level) else Color.Transparent, shape)
            .border(1.dp, DashColors.Ring, shape)
            .clickable(role = Role.Tab, onClick = onClick),
    ) {
        if (selected) Box(Modifier.width(m.d(5)).fillMaxHeight().background(stripe))
        Column(Modifier.padding(start = m.d(if (selected) 23 else 18), end = m.d(18), top = m.d(14))) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                BasicText(code.code, style = DashText.serif(28f, line = 1.1f), maxLines = 1, modifier = Modifier.weight(1f))
                CodeTag(
                    if (code.confirmed) tr("dash.diagnostics.confirmed") else tr("dash.diagnostics.pending"),
                    if (code.confirmed) DashColors.Warn else DashColors.Muted,
                )
            }
            Gap(6)
            BasicText(code.title, style = DashText.body(17f, DashColors.Ink, line = 1.2f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun CodeTag(text: String, color: Color) {
    val m = LocalDashMetrics.current
    val shape = RoundedCornerShape(m.d(12))
    Box(Modifier.border(1.dp, color, shape).padding(horizontal = m.d(10), vertical = m.d(3))) {
        BasicText(text, style = DashText.body(14f, color, FontWeight.SemiBold, line = 1.2f), maxLines = 1)
    }
}

@Composable
private fun CodeDetail(code: DiagCode, freeze: FreezeUi?, callbacks: CodesCallbacks, saved: ReportSaved?) {
    val m = LocalDashMetrics.current
    val color = levelColor(code.level)
    val shape = RoundedCornerShape(50)
    Row(
        Modifier
            .height(m.d(36))
            .clip(shape)
            .background(levelSurface(code.level), shape)
            .border(1.dp, color, shape)
            .padding(horizontal = m.d(14)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DashIcon(levelIcon(code.level), color, px = 18)
        Spacer(Modifier.width(m.d(8)))
        BasicText(severityText(code), style = DashText.body(16f, color, FontWeight.SemiBold, line = 1.2f), maxLines = 1)
    }
    Gap(10)
    Serif(code.title, 32f, maxLines = 2)
    if (code.causes.isNotEmpty()) {
        Gap(14)
        Body(tr("dash.diagnostics.causes"), size = 16f)
        Gap(8)
        code.causes.take(3).forEachIndexed { index, cause ->
            Row(Modifier.height(m.d(30)), verticalAlignment = Alignment.CenterVertically) {
                BasicText("${index + 1}", style = DashText.serif(18f, DashColors.Muted, line = 1.2f), modifier = Modifier.width(m.d(16)))
                Spacer(Modifier.width(m.d(12)))
                BasicText(cause, style = DashText.body(18f, DashColors.Ink, line = 1.2f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    } else {
        Gap(12)
        Body(code.advice, size = 17f, color = DashColors.Ink)
    }
    if (freeze != null) {
        val figures = listOfNotNull(
            freeze.rpm?.let { CarFormat.number(it, 0) to "rpm" },
            freeze.speedKmh?.let { CarFormat.number(it, 0) to "km/h" },
            freeze.coolantC?.let { CarFormat.number(it, 0) + " °C" to tr("dash.diagnostics.freeze.engine") },
            freeze.loadPercent?.let { CarFormat.number(it, 0) + "%" to tr("dash.diagnostics.freeze.load") },
        )
        if (figures.isNotEmpty()) {
            Gap(12)
            Caps(tr("dash.diagnostics.freeze"), size = 14f)
            Gap(8)
            Row(horizontalArrangement = Arrangement.spacedBy(m.d(28))) {
                for ((value, caption) in figures) {
                    Column {
                        BasicText(value, style = DashText.serif(24f, line = 1.15f), maxLines = 1)
                        BasicText(caption, style = DashText.body(14f, DashColors.Muted, line = 1.2f), maxLines = 1)
                    }
                }
            }
        }
    }
    Gap(20)
    Row(horizontalArrangement = Arrangement.spacedBy(m.d(12))) {
        Pill(tr("dash.diagnostics.report"), callbacks.report, icon = SettingsIcons.fileText, fontSize = 19f, padding = 22)
        Pill(tr("dash.diagnostics.clear"), callbacks.clear, style = PillStyle.GHOST, fontSize = 19f, padding = 16, color = DashColors.Critical)
    }
    SavedLine(saved)
}

@Composable
private fun SavedLine(saved: ReportSaved?) {
    if (saved == null) return
    Gap(8)
    Body(
        when (saved) {
            ReportSaved.STICK -> tr("dash.diagnostics.report.stick")
            ReportSaved.DEVICE -> tr("dash.diagnostics.report.device")
            ReportSaved.FAILED -> tr("dash.diagnostics.report.failed")
        },
        size = 15f,
        color = if (saved == ReportSaved.FAILED) DashColors.Warn else DashColors.Ok,
    )
}

/** "Nenhum código": calm, the lamp state and when it was read. */
@Composable
private fun NoCodes(ui: CodesUi) {
    val m = LocalDashMetrics.current
    Caps(tr("dash.diagnostics.codes"), size = 14f)
    Gap(12)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(m.d(44)).border(1.5.dp, DashColors.Ok, CircleShape), contentAlignment = Alignment.Center) {
            DashIcon(SettingsIcons.check, DashColors.Ok, px = 22)
        }
        Spacer(Modifier.width(m.d(14)))
        Serif(tr("dash.diagnostics.none.title"), 34f, maxLines = 1)
    }
    Gap(12)
    Body(if (ui.milOn) tr("dash.diagnostics.none.body_mil") else tr("dash.diagnostics.none.body"), size = 17f)
    ui.readAtMillis?.let {
        Gap(6)
        Body(tr("dash.diagnostics.read_at", "when" to com.shilapi.xcertplay.ui.dash.settings.whenText(it)), size = 15f, color = DashColors.Faint)
    }
}

/** Before the first code read. */
@Composable
private fun Unread(ui: CodesUi, callbacks: CodesCallbacks) {
    Caps(tr("dash.diagnostics.codes"), size = 14f)
    Gap(10)
    Serif(tr("dash.diagnostics.unread.title"), 32f)
    Gap(10)
    Body(if (ui.canRead) tr("dash.diagnostics.unread.body") else tr("dash.diagnostics.unread.offline"), size = 17f)
}

/** The right pane when there is no code to explain: what the app keeps watching, and a manual read. */
@Composable
private fun Calm(ui: CodesUi, callbacks: CodesCallbacks, saved: ReportSaved?, ecu: EcuUi) {
    val m = LocalDashMetrics.current
    Caps(tr("dash.diagnostics.watch"), size = 14f)
    Gap(14)
    Column(verticalArrangement = Arrangement.spacedBy(m.d(12))) {
        CheckLine(tr("dash.diagnostics.watch.lamp"), size = 18f, iconPx = 20)
        CheckLine(tr("dash.diagnostics.watch.new"), size = 18f, iconPx = 20)
        CheckLine(tr("dash.diagnostics.watch.engine"), size = 18f, iconPx = 20)
    }
    Gap(26)
    Row(horizontalArrangement = Arrangement.spacedBy(m.d(12))) {
        Pill(
            if (ui.reading) tr("dash.diagnostics.reading") else if (ui.readAtMillis == null) tr("dash.diagnostics.read") else tr("dash.diagnostics.read_again"),
            callbacks.read, icon = SettingsIcons.refresh, enabled = ui.canRead && !ui.reading, fontSize = 19f, padding = 22,
        )
        if (ui.readAtMillis != null) Pill(tr("dash.diagnostics.report"), callbacks.report, style = PillStyle.GHOST, fontSize = 19f, padding = 16)
    }
    SavedLine(saved)
    Gap(20)
    Rule()
    Gap(14)
    EcuBlock(ecu, callbacks.readEcu)
}

/** [CodesContent]'s selection when "Central do motor" is open in the right pane. */
internal const val ECU_SELECTED = -1
