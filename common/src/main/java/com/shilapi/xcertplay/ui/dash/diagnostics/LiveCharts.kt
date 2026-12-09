package com.shilapi.xcertplay.ui.dash.diagnostics

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.text.style.TextOverflow
import com.shilapi.xcertplay.car.CarInsightsHost
import com.shilapi.xcertplay.ui.car.CarFormat
import com.shilapi.xcertplay.ui.dash.DashColors
import com.shilapi.xcertplay.ui.dash.DashIcons
import com.shilapi.xcertplay.ui.dash.DashText
import com.shilapi.xcertplay.ui.dash.Gap
import com.shilapi.xcertplay.ui.dash.LineChart
import com.shilapi.xcertplay.ui.dash.LocalDashMetrics
import com.shilapi.xcertplay.ui.dash.PillStyle
import com.shilapi.xcertplay.ui.dash.TabPills
import com.shilapi.xcertplay.ui.dash.settings.Caps
import com.shilapi.xcertplay.ui.dash.settings.Pill
import com.shilapi.xcertplay.ui.i18n.tr
import kotlin.math.abs

/**
 * What a Motor ao vivo cell draws over time: one line per PID (the trims have two), from
 * [CarInsightsHost.chartHistory]. [floor] and [ceiling] pin the scale (0–100 % for load and
 * throttle); [references] are dashed limits (the coolant alerts, 0 for the trims).
 */
internal data class LiveSeries(
    val pids: List<Int>,
    val decimals: Int = 0,
    val references: List<Float> = emptyList(),
    /** The colour of each reference line and its label; the rest are muted. */
    val referenceTones: List<Color> = emptyList(),
    val floor: Float? = null,
    val ceiling: Float? = null,
)

/** [value] with [decimals], never "-0". */
internal fun liveNumber(value: Float, decimals: Int): String {
    val scale = Math.pow(10.0, decimals.toDouble())
    val rounded = Math.round(value * scale) / scale
    return CarFormat.number(if (rounded == 0.0) 0.0 else rounded, decimals)
}

/** The chart's time span; the history holds the last 20 minutes. */
internal enum class LiveWindow(val millis: Long, val labelKey: String) {
    ONE(60_000L, "dash.diagnostics.live.window.1"),
    FIVE(300_000L, "dash.diagnostics.live.window.5"),
    TWENTY(1_200_000L, "dash.diagnostics.live.window.20"),
}

/** The colours of a cell's lines, in [LiveSeries.pids] order. */
private val LINE_COLORS = listOf(DashColors.Accent, DashColors.Warn)

/** The cell sparklines span this much time. */
internal val SPARK_WINDOW = LiveWindow.FIVE

/**
 * [pid]'s readings in [history] over the [windowMillis] before [nowMillis], averaged into
 * evenly spaced buckets of at least [MIN_BUCKET_MILLIS] (the history has one sample a second),
 * oldest first. A bucket without a reading is null, so the line breaks where the adapter was
 * offline; a single empty bucket between two readings is filled in, from sampling jitter.
 */
internal fun liveTrace(
    history: List<CarInsightsHost.MetricSample>,
    pid: Int,
    nowMillis: Long,
    windowMillis: Long,
    maxBuckets: Int = 200,
): List<Float?> {
    val buckets = (windowMillis / MIN_BUCKET_MILLIS).toInt().coerceIn(2, maxBuckets)
    val start = nowMillis - windowMillis
    val step = windowMillis.toDouble() / buckets
    val sums = DoubleArray(buckets)
    val counts = IntArray(buckets)
    for (sample in history) {
        if (sample.atMillis < start || sample.atMillis > nowMillis) continue
        val value = sample.values[pid] ?: continue
        val index = ((sample.atMillis - start) / step).toInt().coerceIn(0, buckets - 1)
        sums[index] += value
        counts[index]++
    }
    val trace = MutableList<Float?>(buckets) { if (counts[it] == 0) null else (sums[it] / counts[it]).toFloat() }
    for (i in 1 until buckets - 1) {
        val before = trace[i - 1]
        val after = trace[i + 1]
        if (trace[i] == null && before != null && after != null) trace[i] = (before + after) / 2f
    }
    return trace
}

private const val MIN_BUCKET_MILLIS = 2_000L

/** The scale of a chart: its own values, the references and the pinned ends, with a little air. */
internal fun liveScale(traces: List<List<Float?>>, series: LiveSeries): ClosedFloatingPointRange<Float>? {
    val present = traces.flatten().filterNotNull()
    if (present.isEmpty()) return null
    val all = present + series.references
    var lo = series.floor ?: all.min()
    var hi = series.ceiling ?: all.max()
    if (hi - lo < MIN_SPAN) {
        val mid = (hi + lo) / 2f
        lo = mid - MIN_SPAN / 2f
        hi = mid + MIN_SPAN / 2f
    }
    val air = (hi - lo) * 0.08f
    if (series.floor == null) lo -= air
    if (series.ceiling == null) hi += air
    return lo..hi
}

private const val MIN_SPAN = 2f

/** The thin line at the bottom of a cell: the last [SPARK_WINDOW] of its value. */
@Composable
internal fun LiveSparkline(series: LiveSeries, history: List<CarInsightsHost.MetricSample>, nowMillis: Long, modifier: Modifier = Modifier) {
    val traces = series.pids.map { liveTrace(history, it, nowMillis, SPARK_WINDOW.millis, maxBuckets = 75) }
    val scale = liveScale(traces, series) ?: return
    Box(modifier) {
        traces.forEachIndexed { index, trace ->
            LineChart(
                trace, Modifier.fillMaxSize(), color = LINE_COLORS[index % LINE_COLORS.size].copy(alpha = 0.85f),
                min = scale.start, max = scale.endInclusive, endDot = false, strokePx = 1.5f,
            )
        }
    }
}

/** Min, max and average of what the chart shows, for the line over it. */
internal data class LiveStats(val min: Float, val max: Float, val average: Float)

internal fun liveStats(trace: List<Float?>): LiveStats? {
    val present = trace.filterNotNull()
    if (present.isEmpty()) return null
    return LiveStats(present.min(), present.max(), present.average().toFloat())
}

/**
 * Motor ao vivo with one cell opened: its value over [window], with the scale, the time axis,
 * the alert limits, and min / max / average. "Todos os dados" goes back to the grid.
 */
@Composable
internal fun LiveDetail(
    cell: LiveCell,
    history: List<CarInsightsHost.MetricSample>,
    nowMillis: Long,
    window: LiveWindow,
    onWindow: (LiveWindow) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val m = LocalDashMetrics.current
    val series = cell.series
    val traces = series.pids.map { liveTrace(history, it, nowMillis, window.millis) }
    val scale = liveScale(traces, series)
    Column(modifier) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Pill(tr("dash.diagnostics.live.all"), onBack, style = PillStyle.OUTLINE, icon = DashIcons.back, padding = 20, fontSize = 18f)
            Spacer(Modifier.weight(1f))
            TabPills(LiveWindow.entries.map { it to tr(it.labelKey) }, window, onWindow)
        }
        Gap(18)
        Caps(cell.title, size = 14f, tracking = 0.1f)
        Row(Modifier.fillMaxWidth().padding(top = m.d(2)), verticalAlignment = Alignment.Bottom) {
            BasicText(cell.value, style = DashText.serif(42f, line = 1.1f), maxLines = 1, modifier = Modifier.alignByBaseline())
            Spacer(Modifier.width(m.d(6)))
            BasicText(cell.unit, style = DashText.body(18f, DashColors.Muted, line = 1.2f), maxLines = 1, modifier = Modifier.alignByBaseline())
            Spacer(Modifier.width(m.d(14)))
            BasicText(cell.state, style = DashText.body(17f, cell.tone, line = 1.2f), maxLines = 1, modifier = Modifier.alignByBaseline())
            Spacer(Modifier.weight(1f))
            val stats = liveStats(traces.first())
            if (stats != null) {
                BasicText(
                    tr(
                        "dash.diagnostics.live.stats",
                        "min" to liveNumber(stats.min, series.decimals),
                        "max" to liveNumber(stats.max, series.decimals),
                        "avg" to liveNumber(stats.average, series.decimals),
                    ),
                    style = DashText.body(16f, DashColors.Muted, line = 1.2f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.alignByBaseline(),
                )
            }
        }
        if (series.pids.size > 1) {
            Gap(6)
            Row(horizontalArrangement = Arrangement.spacedBy(m.d(18)), verticalAlignment = Alignment.CenterVertically) {
                listOf("dash.diagnostics.live.legend.short", "dash.diagnostics.live.legend.long").take(series.pids.size).forEachIndexed { index, key ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(m.d(10)).background(LINE_COLORS[index % LINE_COLORS.size], CircleShape))
                        Spacer(Modifier.width(m.d(8)))
                        BasicText(tr(key), style = DashText.body(15f, DashColors.Muted, line = 1.2f), maxLines = 1)
                    }
                }
            }
        }
        Gap(14)
        Row(Modifier.fillMaxWidth().height(m.d(CHART_HEIGHT))) {
            Box(Modifier.weight(1f).fillMaxHeight()) {
                if (scale == null) {
                    BasicText(
                        tr("dash.diagnostics.live.chart.empty"),
                        style = DashText.body(17f, DashColors.Muted, line = 1.3f),
                        modifier = Modifier.align(Alignment.Center),
                    )
                } else {
                    Grid(series, scale, Modifier.fillMaxSize())
                    traces.forEachIndexed { index, trace ->
                        LineChart(
                            trace, Modifier.fillMaxSize(), color = LINE_COLORS[index % LINE_COLORS.size],
                            min = scale.start, max = scale.endInclusive, endDot = index == 0,
                        )
                    }
                }
            }
            if (scale != null) Axis(series, scale, Modifier.width(m.d(64)).fillMaxHeight().padding(start = m.d(10)))
        }
        Gap(6)
        Row(Modifier.fillMaxWidth().padding(end = m.d(64))) {
            BasicText(tr("dash.diagnostics.live.axis.ago", "span" to tr(window.labelKey)), style = DashText.body(14f, DashColors.Faint, line = 1.1f))
            Spacer(Modifier.weight(1f))
            BasicText(tr("dash.diagnostics.live.axis.now"), style = DashText.body(14f, DashColors.Faint, line = 1.1f))
        }
    }
}

/** Where [value] sits on [scale], from 0 at the top to 1 at the bottom. */
private fun fractionDown(value: Float, scale: ClosedFloatingPointRange<Float>): Float =
    (1f - (value - scale.start) / (scale.endInclusive - scale.start)).coerceIn(0f, 1f)

private fun referenceTone(series: LiveSeries, index: Int): Color = series.referenceTones.getOrNull(index) ?: DashColors.Muted

/** Faint lines at the top and bottom of the scale, and the dashed reference lines in their colours. */
@Composable
private fun Grid(series: LiveSeries, scale: ClosedFloatingPointRange<Float>, modifier: Modifier) {
    val m = LocalDashMetrics.current
    Canvas(modifier) {
        for (fraction in listOf(0f, 1f)) {
            val y = size.height * fraction
            drawLine(DashColors.Rule, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
        }
        val dash = PathEffect.dashPathEffect(floatArrayOf(6f * m.k * density, 6f * m.k * density))
        series.references.forEachIndexed { index, value ->
            val y = size.height * fractionDown(value, scale)
            drawLine(referenceTone(series, index).copy(alpha = 0.7f), Offset(0f, y), Offset(size.width, y), strokeWidth = 1.5f * density, pathEffect = dash)
        }
    }
}

/** The scale's top and bottom, and each reference at its height in its colour. */
@Composable
private fun Axis(series: LiveSeries, scale: ClosedFloatingPointRange<Float>, modifier: Modifier) {
    val m = LocalDashMetrics.current
    BoxWithConstraints(modifier) {
        val labelHeight = m.d(AXIS_LABEL_HEIGHT)
        val labels = buildList {
            add(Triple(scale.endInclusive, DashColors.Faint, 0f))
            add(Triple(scale.start, DashColors.Faint, 1f))
            series.references.forEachIndexed { index, value ->
                add(Triple(value, referenceTone(series, index), fractionDown(value, scale)))
            }
        }
        // A reference drawn on top of the scale's end replaces that end's label.
        val shown = labels.filterIndexed { index, (_, _, fraction) ->
            index >= 2 || labels.drop(2).none { abs(it.third - fraction) * maxHeight.value < labelHeight.value }
        }
        // Centred on its line and kept inside the chart; labels that would overlap are spread apart.
        val tops = shown.map { (_, _, fraction) -> (maxHeight * fraction - labelHeight / 2).coerceIn(0.dp, maxHeight - labelHeight) }
        val placed = spreadLabels(tops.map { it.value }, labelHeight.value, (maxHeight - labelHeight).value)
        shown.forEachIndexed { index, (value, tone, _) ->
            BasicText(
                liveNumber(value, series.decimals),
                style = DashText.body(14f, tone, line = 1.1f), maxLines = 1,
                modifier = Modifier.offset(y = placed[index].dp).height(labelHeight),
            )
        }
    }
}

private const val AXIS_LABEL_HEIGHT = 18

/**
 * [tops] moved apart so labels [height] tall don't overlap, in their order on screen, and kept
 * between 0 and [bottom]. Returned in [tops]' order.
 */
internal fun spreadLabels(tops: List<Float>, height: Float, bottom: Float): List<Float> {
    val order = tops.indices.sortedBy { tops[it] }
    val placed = FloatArray(tops.size)
    var next = 0f
    for (index in order) {
        placed[index] = maxOf(tops[index], next)
        next = placed[index] + height
    }
    // Pushed past the bottom: shift the stack back up from there.
    var limit = bottom
    for (index in order.reversed()) {
        placed[index] = minOf(placed[index], limit)
        limit = placed[index] - height
    }
    return placed.map { it.coerceAtLeast(0f) }
}

private const val CHART_HEIGHT = 200
