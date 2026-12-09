package com.shilapi.xcertplay.ui.car

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shilapi.xcertplay.car.CarInsightsHost.MetricSample
import com.shilapi.xcertplay.obd.ObdPids
import com.shilapi.xcertplay.ui.i18n.tr
import com.shilapi.xcertplay.ui.theme.Space

/** What each chart drew: the PID, its fixed vertical scale, reference lines and alert bounds. */
private data class ChartSpec(
    val pid: Int,
    val min: Float,
    val max: Float,
    val refs: List<Float> = emptyList(),
    val badHigh: Float? = null,
    val badLow: Float? = null,
)

private val CHARTS = listOf(
    // 105 °C is where this C3's fan starts (stage 2, measured); 110 is the warning.
    ChartSpec(0x05, 30f, 120f, refs = listOf(105f, 110f), badHigh = 110f),
    ChartSpec(ObdPids.BATTERY_VOLTAGE, 10f, 16f, refs = listOf(12.8f, 15f), badHigh = 15f, badLow = 12.8f),
    ChartSpec(0x0C, 0f, 6_000f),
    ChartSpec(0x0D, 0f, 140f),
    ChartSpec(0x0B, 0f, 110f),
    ChartSpec(0x04, 0f, 100f),
    ChartSpec(0x14, 0f, 1.2f),
    ChartSpec(0x15, 0f, 1.2f),
    ChartSpec(0x06, -25f, 25f),
    ChartSpec(0x07, -25f, 25f),
    ChartSpec(0x0E, -10f, 50f),
    ChartSpec(0x11, 0f, 100f),
    ChartSpec(0x0F, -10f, 80f),
)

/**
 * One small live chart per metric the car reports, two per row, over the last ten minutes.
 * The same readings are recorded as CSV and copied to the stick, so these charts are for
 * watching now (the fan test, a charging problem) and the CSVs are for analysing later.
 */
@Composable
fun LiveCharts(history: List<MetricSample>, modifier: Modifier = Modifier) {
    val specs = CHARTS.filter { spec -> history.any { it.values.containsKey(spec.pid) } }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Space.s3)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("car.charts.title"), style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.weight(1f))
            Text(tr("car.charts.window"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (specs.isEmpty()) {
            Card(Modifier.fillMaxWidth()) {
                Text(
                    tr("car.charts.empty"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(Space.s4),
                )
            }
            return@Column
        }
        specs.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(Space.s3)) {
                row.forEach { spec -> ChartCard(spec, history, Modifier.weight(1f)) }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        Text(
            tr("car.charts.logged"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ChartCard(spec: ChartSpec, history: List<MetricSample>, modifier: Modifier) {
    val definition = ObdPids.get(spec.pid)
    val series = history.mapNotNull { sample -> sample.values[spec.pid]?.let { sample.atMillis to it } }
    // Weak SoC: draw at most ~180 points per chart, which is plenty at 1 Hz over ten minutes.
    val stride = (series.size / MAX_POINTS).coerceAtLeast(1)
    val points = if (stride == 1) series else series.filterIndexed { index, _ -> index % stride == 0 || index == series.lastIndex }
    val last = series.lastOrNull()?.second
    val bad = last != null && ((spec.badHigh != null && last >= spec.badHigh) || (spec.badLow != null && last <= spec.badLow))
    val line = if (bad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    Card(modifier) {
        Column(Modifier.padding(Space.s3), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    definition?.namePt ?: "PID %02X".format(spec.pid),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    last?.let { definition?.format(it.toDouble()) } ?: "—",
                    style = MaterialTheme.typography.titleMedium,
                    color = line,
                )
            }
            Sparkline(points, spec, line, Modifier.fillMaxWidth().height(56.dp))
        }
    }
}

@Composable
private fun Sparkline(points: List<Pair<Long, Float>>, spec: ChartSpec, color: Color, modifier: Modifier) {
    val grid = MaterialTheme.colorScheme.outlineVariant
    val background = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
    Canvas(modifier) {
        drawRoundRect(color = background, cornerRadius = CornerRadius(6.dp.toPx()))
        if (points.size < 2) return@Canvas
        val start = points.first().first
        val end = points.last().first
        val span = (end - start).coerceAtLeast(1L)
        fun x(atMillis: Long) = (atMillis - start).toFloat() / span * size.width
        fun y(value: Float) = size.height * (1f - ((value - spec.min) / (spec.max - spec.min)).coerceIn(0f, 1f))
        val dash = PathEffect.dashPathEffect(floatArrayOf(8f, 6f))
        spec.refs.forEach { ref ->
            if (ref > spec.min && ref < spec.max) {
                val at = y(ref)
                drawLine(grid, Offset(0f, at), Offset(size.width, at), strokeWidth = 1.dp.toPx(), pathEffect = dash)
            }
        }
        val path = Path()
        points.forEachIndexed { index, (atMillis, value) ->
            if (index == 0) path.moveTo(x(atMillis), y(value)) else path.lineTo(x(atMillis), y(value))
        }
        drawPath(path, color, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawCircle(color, radius = 3.dp.toPx(), center = Offset(x(end), y(points.last().second)))
    }
}

private const val MAX_POINTS = 180
