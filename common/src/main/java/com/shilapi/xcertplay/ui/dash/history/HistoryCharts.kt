package com.shilapi.xcertplay.ui.dash.history

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.style.TextAlign
import com.shilapi.xcertplay.obd.insight.FuelType
import com.shilapi.xcertplay.obd.insight.MonthSpend
import com.shilapi.xcertplay.obd.insight.TankInterval
import com.shilapi.xcertplay.ui.dash.DashColors
import com.shilapi.xcertplay.ui.dash.DashText
import com.shilapi.xcertplay.ui.dash.LocalDashMetrics
import com.shilapi.xcertplay.ui.dash.home.DashNumbers
import com.shilapi.xcertplay.ui.dash.home.DashWhen
import com.shilapi.xcertplay.ui.dash.home.at
import com.shilapi.xcertplay.ui.i18n.tr
import java.util.Calendar

/*
 * The two bar charts of Histórico, drawn in the mockups' 540 × 330 SVG coordinates: the
 * baseline at y 300, month labels at y 322. Bars and lines go on a Canvas; labels are text
 * placed by their baseline, so they use the screen's fonts.
 */

private const val CHART_W = 540
private const val CHART_H = 330
private const val BASE_Y = 300f
private const val LABEL_Y = 322f

fun fuelColor(fuel: FuelType): Color = if (fuel == FuelType.ETANOL) DashColors.Ethanol else DashColors.Gasoline

/** The legend over a chart: "km/l por tanque cheio  ■ Gasolina  ■ Etanol  * até dia 6". */
@Composable
internal fun ChartLegend(title: String, note: String? = null, modifier: Modifier = Modifier) {
    val m = LocalDashMetrics.current
    val style = DashText.body(15f, DashColors.Muted, line = 1.2f)
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(m.d(20)), verticalAlignment = Alignment.CenterVertically) {
        BasicText(title, style = style, maxLines = 1)
        for (fuel in listOf(FuelType.GASOLINA, FuelType.ETANOL)) {
            Row(horizontalArrangement = Arrangement.spacedBy(m.d(6)), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(m.d(12)).background(fuelColor(fuel), RoundedCornerShape(m.d(3))))
                BasicText(DashNumbers.fuelName(fuel), style = style, maxLines = 1)
            }
        }
        if (note != null) BasicText(note, style = style, maxLines = 1)
    }
}

/** Text whose baseline sits at mockup ([x], [baselineY]), anchored like SVG's text-anchor. */
@Composable
private fun ChartLabel(text: String, x: Float, baselineY: Float, size: Float, color: Color, anchor: TextAlign) {
    val m = LocalDashMetrics.current
    val width = 120f
    val left = when (anchor) {
        TextAlign.End -> x - width
        TextAlign.Center -> x - width / 2
        else -> x
    }
    // Inter at line-height 1.2: the baseline is ~0.96 em under the top of the line box.
    Box(Modifier.at(m, left, baselineY - 0.96f * size).width(m.d(width))) {
        BasicText(text, style = DashText.body(size, color, line = 1.2f, align = anchor), maxLines = 1, modifier = Modifier.width(m.d(width)))
    }
}

/** A bar from [bottom] up to [top] (mockup y), with the SVG's 4 px rounded top corners when [rounded]. */
private fun DrawScope.bar(x: Float, width: Float, top: Float, bottom: Float, color: Color, rounded: Boolean, f: Float) {
    if (bottom - top <= 0f) return
    val r = if (rounded) minOf(4f, (bottom - top) / 2) else 0f
    val path = Path().apply {
        moveTo(x * f, bottom * f)
        lineTo(x * f, (top + r) * f)
        if (r > 0f) quadraticTo(x * f, top * f, (x + r) * f, top * f)
        lineTo((x + width - r) * f, top * f)
        if (r > 0f) quadraticTo((x + width) * f, top * f, (x + width) * f, (top + r) * f)
        lineTo((x + width) * f, bottom * f)
        close()
    }
    drawPath(path, color)
}

/**
 * Histórico 3: km/L per full tank, coloured by the main fuel, with each fuel's average as a
 * dashed line labelled on the right ("11,9 média") and the month under its first tank.
 */
@Composable
internal fun TankChart(tanks: List<TankInterval>, gasolinaAverage: Double?, etanolAverage: Double?, modifier: Modifier = Modifier) {
    val m = LocalDashMetrics.current
    val values = tanks.mapNotNull { it.kmPerLiter }
    val maxValue = (values + listOfNotNull(gasolinaAverage, etanolAverage)).maxOrNull() ?: 12.0
    // The mockup: 12,3 km/l tops out near y 54, 20 px per km/l, the 12 line at y 60.
    val topValue = maxOf(maxValue * 1.22, 8.0)
    fun y(v: Double) = (BASE_Y - v * BASE_Y / topValue).toFloat()
    val step = when {
        topValue <= 20 -> 4
        topValue <= 30 -> 5
        else -> 10
    }
    val ticks = generateSequence(step) { it + step }.takeWhile { y(it.toDouble()) >= 20f }.toList()
    val averages = listOfNotNull(
        gasolinaAverage?.let { Triple(FuelType.GASOLINA, it, y(it)) },
        etanolAverage?.let { Triple(FuelType.ETANOL, it, y(it)) },
    ).sortedBy { it.third }
    // Keep the two average labels 20 px apart when the fuels are close.
    val labelY = averages.map { it.third }.toMutableList()
    if (labelY.size == 2 && labelY[1] - labelY[0] < 20f) {
        val mid = (labelY[0] + labelY[1]) / 2
        labelY[0] = mid - 10f
        labelY[1] = mid + 10f
    }
    Box(modifier.size(m.d(CHART_W), m.d(CHART_H))) {
        Canvas(Modifier.fillMaxSize()) {
            val f = size.width / CHART_W
            for (t in ticks) drawLine(DashColors.Rule, Offset(40f * f, y(t.toDouble()) * f), Offset(440f * f, y(t.toDouble()) * f), strokeWidth = f)
            drawLine(DashColors.ButtonRing, Offset(40f * f, BASE_Y * f), Offset(440f * f, BASE_Y * f), strokeWidth = f)
            // The averages go under the bars, as in the mockup, dashed 4 on 4 (drawn as segments:
            // a dash path effect on a line is not reliable on the head unit's old GPU path).
            averages.forEachIndexed { i, (fuel, _, ay) ->
                var x = 40f
                while (x < 440f) {
                    drawLine(DashColors.Ink.copy(alpha = 0.5f), Offset(x * f, ay * f), Offset(minOf(x + 4f, 440f) * f, ay * f), strokeWidth = f)
                    x += 8f
                }
                drawCircle(fuelColor(fuel), radius = 5f * f, center = Offset(450f * f, labelY[i] * f))
            }
            tanks.forEachIndexed { i, tank ->
                val v = tank.kmPerLiter ?: return@forEachIndexed
                bar(50f + 39f * i, 26f, y(v), BASE_Y, fuelColor(tank.fuel), rounded = true, f = f)
            }
        }
        for (t in ticks) ChartLabel(t.toString(), 30f, y(t.toDouble()) + 5f, 14f, DashColors.Muted, TextAlign.End)
        var lastMonth = -1
        tanks.forEachIndexed { i, tank ->
            val month = Calendar.getInstance().apply { timeInMillis = tank.endMillis }.let { it.get(Calendar.YEAR) * 12 + it.get(Calendar.MONTH) }
            if (month != lastMonth) ChartLabel(DashWhen.monthShort(tank.endMillis), 63f + 39f * i, LABEL_Y, 14f, DashColors.Muted, TextAlign.Center)
            lastMonth = month
        }
        averages.forEachIndexed { i, (_, value, _) ->
            ChartLabel(tr("dash.history.consumption.average", "value" to DashNumbers.one(value)), 460f, labelY[i] + 5f, 15f, DashColors.Ink, TextAlign.Start)
        }
    }
}

/**
 * Histórico 4: fuel bought per month, gasolina under etanol with a 2 px gap, the total over
 * each bar and the month under it ("dez*" while it is under way).
 */
@Composable
internal fun SpendChart(months: List<MonthSpend>, modifier: Modifier = Modifier) {
    val m = LocalDashMetrics.current
    val maxTotal = maxOf(months.maxOfOrNull { it.totalReais } ?: 0.0, 50.0)
    // The mockup: 0,5 px per real, R$ 448 reaching y 74.
    val topValue = maxTotal * 1.34
    fun y(v: Double) = (BASE_Y - v * BASE_Y / topValue).toFloat()
    val step = listOf(25, 50, 100, 200, 250, 500, 1000, 2000, 5000).firstOrNull { s -> s <= maxTotal * 1.15 && 4 * s > maxTotal * 1.15 } ?: 10_000
    val ticks = generateSequence(step) { it + step }.takeWhile { it <= maxTotal * 1.15 }.toList()
    Box(modifier.size(m.d(CHART_W), m.d(CHART_H))) {
        Canvas(Modifier.fillMaxSize()) {
            val f = size.width / CHART_W
            for (t in ticks) drawLine(DashColors.Rule, Offset(48f * f, y(t.toDouble()) * f), Offset(530f * f, y(t.toDouble()) * f), strokeWidth = f)
            drawLine(DashColors.ButtonRing, Offset(48f * f, BASE_Y * f), Offset(530f * f, BASE_Y * f), strokeWidth = f)
            months.forEachIndexed { i, month ->
                val x = 70f + 78f * i
                val gasTop = y(month.gasolinaReais)
                val hasGas = month.gasolinaReais > 0.5
                val hasEtanol = month.etanolReais > 0.5
                if (hasGas) bar(x, 44f, gasTop, BASE_Y, DashColors.Gasoline, rounded = !hasEtanol, f = f)
                if (hasEtanol) {
                    val bottom = if (hasGas) gasTop - 2f else BASE_Y
                    val height = (month.etanolReais * BASE_Y / topValue).toFloat()
                    bar(x, 44f, bottom - height, bottom, DashColors.Ethanol, rounded = true, f = f)
                }
            }
        }
        for (t in ticks) ChartLabel(DashNumbers.whole(t.toDouble()), 38f, y(t.toDouble()) + 5f, 14f, DashColors.Muted, TextAlign.End)
        months.forEachIndexed { i, month ->
            val center = 92f + 78f * i
            val label = DashWhen.monthShort(month.startMillis) + if (month.partial) "*" else ""
            ChartLabel(label, center, LABEL_Y, 14f, DashColors.Muted, TextAlign.Center)
            if (month.refuels > 0) {
                val top = y(month.totalReais) - if (month.gasolinaReais > 0.5 && month.etanolReais > 0.5) 2f else 0f
                ChartLabel(DashNumbers.whole(month.totalReais), center, top - 10f, 15f, DashColors.Ink, TextAlign.Center)
            }
        }
    }
}
