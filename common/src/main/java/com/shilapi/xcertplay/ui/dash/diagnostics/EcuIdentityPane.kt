package com.shilapi.xcertplay.ui.dash.diagnostics

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import com.shilapi.xcertplay.car.CarObdController
import com.shilapi.xcertplay.obd.EcuIdentity
import com.shilapi.xcertplay.ui.dash.DashColors
import com.shilapi.xcertplay.ui.dash.DashText
import com.shilapi.xcertplay.ui.dash.Gap
import com.shilapi.xcertplay.ui.dash.LocalDashMetrics
import com.shilapi.xcertplay.ui.dash.PillStyle
import com.shilapi.xcertplay.ui.dash.Rule
import com.shilapi.xcertplay.ui.dash.settings.Body
import com.shilapi.xcertplay.ui.dash.settings.Caps
import com.shilapi.xcertplay.ui.dash.settings.Pill
import com.shilapi.xcertplay.ui.dash.settings.Serif
import com.shilapi.xcertplay.ui.dash.settings.SettingsIcons
import com.shilapi.xcertplay.ui.dash.settings.whenText
import com.shilapi.xcertplay.ui.i18n.tr
import java.text.SimpleDateFormat
import java.util.Locale

/** One positive identification answer: the request ("1A 80") and its readable text. */
internal data class EcuLine(val request: String, val addressing: String, val text: String)

/**
 * "Central do motor": the engine computer's part and software numbers. [readAtMillis] null with
 * [read] false: never read; [read] true and [lines] empty: it did not answer.
 */
internal data class EcuUi(
    val read: Boolean,
    val readAtMillis: Long?,
    val lines: List<EcuLine>,
    val note: String?,
    /** Live and parked, nothing else reading. */
    val canRead: Boolean,
    val reading: Boolean,
)

/** From this run's [EcuIdentity], else the saved report (after a restart), else "not read". */
internal fun ecuUi(identity: EcuIdentity?, report: String?, canRead: Boolean, reading: Boolean): EcuUi {
    if (identity != null) {
        val lines = identity.positive.mapNotNull { answer -> answer.text?.let { EcuLine(answer.request, answer.addressing, it) } }
        return EcuUi(true, identity.readAtMillis, distinct(lines), identity.note, canRead, reading)
    }
    val parsed = report?.let(::parseEcuReport) ?: return EcuUi(false, null, emptyList(), null, canRead, reading)
    return parsed.copy(canRead = canRead, reading = reading)
}

/** The same numbers often come back from both addressings: keep the first. */
private fun distinct(lines: List<EcuLine>): List<EcuLine> = lines.distinctBy { it.text }

private val ANSWER = Regex("""^(funcional|física [0-9A-Fa-f]{2}) ([0-9A-F]{2} [0-9A-F]{2}): (.*?) \| bruto=""")

/**
 * Reads `central-do-motor.txt` ([EcuIdentity.report]): `lido=yyyy-MM-dd HH:mm:ss`, `obs=…` and one
 * line per request, `<addressing> <request>: "<text>" | bruto="…"`, or the refusal instead of the
 * quoted text.
 */
internal fun parseEcuReport(report: String): EcuUi? {
    if (report.isBlank()) return null
    var readAt: Long? = null
    var note: String? = null
    val lines = ArrayList<EcuLine>()
    for (line in report.lineSequence()) {
        val stamp = Regex("""lido=(\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2})""").find(line)?.groupValues?.get(1)
        if (stamp != null) readAt = runCatching { SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).parse(stamp)?.time }.getOrNull()
        if (line.startsWith("obs=")) note = line.removePrefix("obs=").trim()
        val match = ANSWER.find(line) ?: continue
        val result = match.groupValues[3].trim()
        if (result.length >= 2 && result.startsWith('"') && result.endsWith('"')) {
            lines += EcuLine(match.groupValues[2], match.groupValues[1], result.substring(1, result.length - 1))
        }
    }
    return EcuUi(true, readAt, distinct(lines), note, canRead = false, reading = false)
}

internal fun ecuUi(obd: CarObdController?, parked: Boolean): EcuUi = ecuUi(
    obd?.ecuIdentity,
    obd?.ecuIdentityReport,
    canRead = obd?.phase == CarObdController.Phase.LIVE && parked && obd.diagnosticsBusy != true,
    reading = obd?.diagnosticsBusy == true,
)

/** The headline: the first numbers, or why there are none. */
private fun ecuTitle(ui: EcuUi): String = when {
    !ui.read -> tr("dash.diagnostics.ecu.unread")
    ui.lines.isEmpty() -> tr("dash.diagnostics.ecu.silent")
    else -> ui.lines.first().text
}

/** Right pane of Diagnóstico 1 when "Central do motor" is picked: every number it answered. */
@Composable
internal fun EcuPane(ui: EcuUi, onRead: () -> Unit) {
    val m = LocalDashMetrics.current
    Caps(tr("dash.diagnostics.ecu"), size = 14f)
    Gap(8)
    Serif(ecuTitle(ui), if (ui.lines.isEmpty()) 30f else 28f, maxLines = 2)
    Gap(8)
    Body(
        when {
            !ui.read -> tr("dash.diagnostics.ecu.unread.body")
            ui.lines.isEmpty() -> tr("dash.diagnostics.ecu.silent.body")
            else -> tr("dash.diagnostics.ecu.body")
        },
        size = 16f,
    )
    if (ui.lines.size > 1) {
        Gap(10)
        Column(Modifier.width(m.d(488))) {
            for (line in ui.lines.drop(1).take(4)) {
                Rule()
                Row(Modifier.fillMaxWidth().height(m.d(36)), verticalAlignment = Alignment.CenterVertically) {
                    BasicText(line.request, style = DashText.body(15f, DashColors.Muted, line = 1.2f), maxLines = 1, modifier = Modifier.width(m.d(64)))
                    Spacer(Modifier.width(m.d(12)))
                    BasicText(line.text, style = DashText.body(17f, DashColors.Ink, line = 1.2f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Rule()
        }
    }
    ReadLine(ui)
    Gap(14)
    ReadButton(ui, onRead)
}

/** The short form under "O app continua de olho" when there is no code to explain. */
@Composable
internal fun EcuBlock(ui: EcuUi, onRead: () -> Unit) {
    Caps(tr("dash.diagnostics.ecu"), size = 14f)
    Gap(6)
    BasicText(
        ecuTitle(ui),
        style = DashText.serif(22f, if (ui.lines.isEmpty()) DashColors.Muted else DashColors.Ink, line = 1.2f),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
    ReadLine(ui)
    Gap(6)
    ReadButton(ui, onRead)
}

@Composable
private fun ReadLine(ui: EcuUi) {
    val at = ui.readAtMillis ?: return
    Gap(4)
    Body(
        tr("dash.diagnostics.ecu.read_at", "when" to whenText(at)) + (ui.note?.let { " · $it" } ?: ""),
        size = 14f,
        color = DashColors.Faint,
        maxLines = 1,
    )
}

@Composable
private fun ReadButton(ui: EcuUi, onRead: () -> Unit) {
    Pill(
        if (ui.reading) tr("dash.diagnostics.reading") else tr("dash.diagnostics.ecu.read"),
        onRead, style = PillStyle.GHOST, icon = SettingsIcons.refresh, enabled = ui.canRead && !ui.reading, padding = 0, fontSize = 17f,
    )
}
