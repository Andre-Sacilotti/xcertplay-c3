package com.shilapi.xcertplay.ui.dash.diagnostics

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import com.shilapi.xcertplay.car.CarInsightsHost
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import com.shilapi.xcertplay.car.CarObdController
import com.shilapi.xcertplay.obd.ObdPids
import com.shilapi.xcertplay.obd.insight.AlertThresholds
import com.shilapi.xcertplay.ui.car.CarFormat
import com.shilapi.xcertplay.ui.dash.DashCard
import com.shilapi.xcertplay.ui.dash.DashColors
import com.shilapi.xcertplay.ui.dash.DashEnv
import com.shilapi.xcertplay.ui.dash.DashRoute
import com.shilapi.xcertplay.ui.dash.DashText
import com.shilapi.xcertplay.ui.dash.Gap
import com.shilapi.xcertplay.ui.dash.LiveDot
import com.shilapi.xcertplay.ui.dash.LocalDashMetrics
import com.shilapi.xcertplay.ui.dash.PillStyle
import com.shilapi.xcertplay.ui.dash.SettingsSection
import com.shilapi.xcertplay.ui.dash.settings.Body
import com.shilapi.xcertplay.ui.dash.settings.Caps
import com.shilapi.xcertplay.ui.dash.settings.Pill
import com.shilapi.xcertplay.ui.dash.settings.Serif
import com.shilapi.xcertplay.ui.dash.settings.readRate
import com.shilapi.xcertplay.ui.i18n.tr
import kotlin.math.abs

/**
 * One cell of Motor ao vivo: the name, the value and unit, what it means in plain words, and
 * what its chart draws.
 */
internal data class LiveCell(
    val title: String,
    val value: String,
    val unit: String,
    val state: String,
    val tone: Color = DashColors.Muted,
    val series: LiveSeries = LiveSeries(emptyList()),
)

/**
 * Diagnóstico 3. [cells] is empty when the adapter is not live. [history] is the last 20 minutes
 * of readings ([CarInsightsHost.chartHistory]), drawn relative to [nowMillis].
 */
internal data class LiveUi(
    val live: Boolean,
    val cells: List<LiveCell>,
    val rate: Double?,
    val rateEstimated: Boolean,
    val history: List<CarInsightsHost.MetricSample> = emptyList(),
    val nowMillis: Long = 0L,
)

@Composable
internal fun LiveTab(env: DashEnv) {
    val obd = env.obd
    val live = obd?.phase == CarObdController.Phase.LIVE
    val values = obd?.live.orEmpty().filter { it.value != null }.associate { it.pid to it.value!! }
    val supported = obd?.survey?.supported
    val thresholds = env.insights?.settings?.thresholds ?: AlertThresholds()
    val rate = obd?.let { readRate(it.live, it.survey) }
    val history = env.insights?.chartHistory.orEmpty()
    LiveContent(
        LiveUi(
            live, if (live) liveCells(values, supported, thresholds) else emptyList(), rate?.first, rate?.second == true,
            history, history.lastOrNull()?.atMillis ?: System.currentTimeMillis(),
        ),
        onAdapter = { env.nav.open(DashRoute.Settings(SettingsSection.ADAPTER)) },
    )
}

/**
 * The 3 × 3 grid from the latest readings (PIDs 05, 0C, battery, 04, 0B, 0F, 06/07, 0E, 11).
 * A cell shows when the car answered its PID or the survey lists it; the rest are left out.
 */
internal fun liveCells(values: Map<Int, Double>, supported: Set<Int>?, t: AlertThresholds): List<LiveCell> {
    fun has(pid: Int) = pid in values || supported?.contains(pid) == true
    val rpm = values[0x0C]
    val speed = values[0x0D]
    val running = rpm != null && rpm > 400
    val waiting = "…"
    return buildList {
        if (has(0x05)) {
            val v = values[0x05]
            add(
                LiveCell(
                    tr("dash.diagnostics.live.coolant"), v?.let { CarFormat.number(it, 0) } ?: waiting, "°C",
                    when {
                        v == null -> ""
                        v >= t.coolantCriticalC -> tr("dash.diagnostics.live.state.very_hot")
                        v >= t.coolantWarnC -> tr("dash.diagnostics.live.state.hot")
                        v < 60 -> tr("dash.diagnostics.live.state.cold")
                        v < 75 -> tr("dash.diagnostics.live.state.warming")
                        else -> tr("dash.diagnostics.live.state.normal")
                    },
                    when {
                        v != null && v >= t.coolantCriticalC -> DashColors.Critical
                        v != null && v >= t.coolantWarnC -> DashColors.Warn
                        else -> DashColors.Muted
                    },
                    LiveSeries(
                        listOf(0x05),
                        references = listOf(t.coolantWarnC.toFloat(), t.coolantCriticalC.toFloat()),
                        referenceTones = listOf(DashColors.Warn, DashColors.Critical),
                    ),
                ),
            )
        }
        if (has(0x0C)) {
            add(
                LiveCell(
                    tr("dash.diagnostics.live.rpm"), rpm?.let { CarFormat.number(it, 0) } ?: waiting, "rpm",
                    when {
                        rpm == null -> ""
                        rpm < 1 -> tr("dash.diagnostics.live.state.engine_off")
                        rpm <= 1_100 -> tr("dash.diagnostics.live.state.idle")
                        rpm >= 4_500 -> tr("dash.diagnostics.live.state.high")
                        else -> tr("dash.diagnostics.live.state.normal")
                    },
                    series = LiveSeries(listOf(0x0C), floor = 0f),
                ),
            )
        }
        val volts = values[ObdPids.BATTERY_VOLTAGE]
        if (volts != null) {
            val (state, tone) = when {
                running && volts >= t.chargingHighVolts -> tr("dash.diagnostics.live.state.too_high") to DashColors.Warn
                running && volts >= 13.2 -> tr("dash.diagnostics.live.state.charging") to DashColors.Muted
                running && volts < t.chargingCriticalVolts -> tr("dash.diagnostics.live.state.not_charging") to DashColors.Critical
                running && volts < t.chargingLowVolts -> tr("dash.diagnostics.live.state.low_charge") to DashColors.Warn
                running -> tr("dash.diagnostics.live.state.normal") to DashColors.Muted
                volts < t.restingLowVolts -> tr("dash.diagnostics.live.state.weak_battery") to DashColors.Warn
                else -> tr("dash.diagnostics.live.state.battery_ok") to DashColors.Muted
            }
            add(LiveCell(tr("dash.diagnostics.live.voltage"), CarFormat.number(volts, 1), "V", state, tone, LiveSeries(listOf(ObdPids.BATTERY_VOLTAGE), decimals = 1)))
        }
        if (has(0x04)) {
            val v = values[0x04]
            add(
                LiveCell(
                    tr("dash.diagnostics.live.load"), v?.let { CarFormat.number(it, 0) } ?: waiting, "%",
                    when {
                        v == null -> ""
                        speed != null && speed < 1 -> tr("dash.diagnostics.live.state.stopped")
                        v < 30 -> tr("dash.diagnostics.live.state.light")
                        v < 70 -> tr("dash.diagnostics.live.state.medium")
                        else -> tr("dash.diagnostics.live.state.heavy")
                    },
                    series = LiveSeries(listOf(0x04), floor = 0f, ceiling = 100f),
                ),
            )
        }
        if (has(0x0B)) add(LiveCell(tr("dash.diagnostics.live.map"), values[0x0B]?.let { CarFormat.number(it, 0) } ?: waiting, "kPa", "MAP", series = LiveSeries(listOf(0x0B))))
        if (has(0x0F)) {
            val v = values[0x0F]
            add(
                LiveCell(
                    tr("dash.diagnostics.live.intake"), v?.let { CarFormat.number(it, 0) } ?: waiting, "°C",
                    when {
                        v == null -> ""
                        v >= 40 -> tr("dash.diagnostics.live.state.bay_heat")
                        else -> tr("dash.diagnostics.live.state.normal")
                    },
                    series = LiveSeries(listOf(0x0F)),
                ),
            )
        }
        if (has(0x06) || has(0x07)) {
            val short = values[0x06]
            val long = values[0x07]
            val shown = listOfNotNull(short, long).joinToString(" / ") { signed(it) }.ifEmpty { waiting }
            val sum = (short ?: 0.0) + (long ?: 0.0)
            add(
                LiveCell(
                    tr(if (long != null || has(0x07)) "dash.diagnostics.live.trims" else "dash.diagnostics.live.trim_short"), shown, "%",
                    when {
                        short == null && long == null -> ""
                        sum > TRIM_LIMIT -> tr("dash.diagnostics.live.state.lean")
                        sum < -TRIM_LIMIT -> tr("dash.diagnostics.live.state.rich")
                        else -> tr("dash.diagnostics.live.state.normal")
                    },
                    if (abs(sum) > TRIM_LIMIT) DashColors.Warn else DashColors.Muted,
                    LiveSeries(listOfNotNull(0x06.takeIf { has(it) }, 0x07.takeIf { has(it) }), references = listOf(0f)),
                ),
            )
        }
        if (has(0x0E)) {
            add(
                LiveCell(
                    tr("dash.diagnostics.live.advance"), values[0x0E]?.let { CarFormat.number(it, 0) } ?: waiting, "°",
                    tr("dash.diagnostics.live.state.curiosity"), series = LiveSeries(listOf(0x0E)),
                ),
            )
        }
        if (has(0x11)) {
            val v = values[0x11]
            add(
                LiveCell(
                    tr("dash.diagnostics.live.throttle"), v?.let { CarFormat.number(it, 0) } ?: waiting, "%",
                    when {
                        v == null -> ""
                        v < 5 -> tr("dash.diagnostics.live.state.closed")
                        v > 80 -> tr("dash.diagnostics.live.state.wide_open")
                        else -> tr("dash.diagnostics.live.state.partial")
                    },
                    series = LiveSeries(listOf(0x11), floor = 0f, ceiling = 100f),
                ),
            )
        }
    }
}

private const val TRIM_LIMIT = 10.0

/** "+2", "−1" with a true minus. */
private fun signed(value: Double): String {
    val rounded = Math.round(value)
    return when {
        rounded > 0 -> "+$rounded"
        rounded < 0 -> "−${-rounded}"
        else -> "0"
    }
}

/**
 * The status line, then either the grid of cells (each with the last 5 minutes as a thin line)
 * or, after a tap on a cell, that cell's chart ([LiveDetail]). [initialSelection] is the opened
 * cell's title, for previews.
 */
@Composable
internal fun LiveContent(ui: LiveUi, onAdapter: () -> Unit, initialSelection: String? = null) {
    val m = LocalDashMetrics.current
    var selected by rememberSaveable { mutableStateOf(initialSelection) }
    var window by rememberSaveable { mutableStateOf(LiveWindow.FIVE) }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.offset(m.d(72), m.d(118)).width(m.d(880))) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (ui.live) LiveDot(DashColors.Accent, px = 9) else Box(Modifier.size(m.d(9)).background(DashColors.Muted, CircleShape))
                Spacer(Modifier.width(m.d(12)))
                BasicText(statusLine(ui), style = DashText.body(16f, DashColors.Ink, line = 1.3f), maxLines = 1)
            }
            Gap(4)
            Body(
                if (ui.live) tr("dash.diagnostics.live.note") else tr("dash.diagnostics.live.off.note"),
                Modifier.padding(start = m.d(21)),
                size = 15f,
            )
        }
        if (!ui.live) {
            Column(Modifier.offset(m.d(72), m.d(200)).width(m.d(560))) {
                Serif(tr("dash.diagnostics.live.off.title"), 34f)
                Gap(10)
                Body(tr("dash.diagnostics.live.off.body"), size = 17f)
                Gap(22)
                Pill(tr("dash.diagnostics.live.off.adapter"), onAdapter, style = PillStyle.OUTLINE, padding = 22, fontSize = 19f)
            }
            return@Box
        }
        val open = ui.cells.firstOrNull { it.title == selected }
        if (open != null) {
            LiveDetail(
                open, ui.history, ui.nowMillis, window, onWindow = { window = it }, onBack = { selected = null },
                Modifier.offset(m.d(72), m.d(176)).width(m.d(880)),
            )
            return@Box
        }
        Column(Modifier.offset(m.d(72), m.d(186)).width(m.d(880)), verticalArrangement = Arrangement.spacedBy(m.d(12))) {
            for (row in ui.cells.chunked(3)) {
                Row(horizontalArrangement = Arrangement.spacedBy(m.d(14))) {
                    for (cell in row) CellCard(cell, ui) { selected = cell.title }
                }
            }
        }
    }
}

private fun statusLine(ui: LiveUi): String {
    if (!ui.live) return tr("dash.diagnostics.live.off.status")
    val count = ui.cells.size
    val rate = ui.rate ?: return tr("dash.diagnostics.live.status.count", "count" to count)
    val prefix = if (ui.rateEstimated) "~" else ""
    val period = if (rate > 0) count / rate else null
    return tr("dash.diagnostics.live.status", "count" to count, "rate" to prefix + CarFormat.number(rate, 1)) +
        (period?.let { " · " + tr("dash.diagnostics.live.status.period", "period" to CarFormat.number(it, 1)) } ?: "")
}

/** A cell: name, value, state, and its last 5 minutes underneath. A tap opens its chart. */
@Composable
private fun CellCard(cell: LiveCell, ui: LiveUi, onOpen: () -> Unit) {
    val m = LocalDashMetrics.current
    DashCard(
        Modifier
            .size(m.d(284), m.d(CELL_HEIGHT))
            .clickable(role = Role.Button, onClick = onOpen),
        padding = 0,
    ) {
        Column(Modifier.padding(start = m.d(18), end = m.d(18), top = m.d(12))) {
            Caps(cell.title, size = 14f, tracking = 0.1f)
            Row(Modifier.fillMaxWidth().padding(top = m.d(4)), verticalAlignment = Alignment.Bottom) {
                BasicText(cell.value, style = DashText.serif(38f, line = 1.1f), maxLines = 1, modifier = Modifier.alignByBaseline())
                Spacer(Modifier.width(m.d(6)))
                BasicText(cell.unit, style = DashText.body(17f, DashColors.Muted, line = 1.2f), maxLines = 1, modifier = Modifier.alignByBaseline())
                Spacer(Modifier.weight(1f))
                BasicText(
                    cell.state, style = DashText.body(15f, cell.tone, line = 1.2f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.alignByBaseline().padding(start = m.d(8)),
                )
            }
            LiveSparkline(cell.series, ui.history, ui.nowMillis, Modifier.fillMaxWidth().padding(top = m.d(8)).height(m.d(22)))
        }
    }
}

private const val CELL_HEIGHT = 118
