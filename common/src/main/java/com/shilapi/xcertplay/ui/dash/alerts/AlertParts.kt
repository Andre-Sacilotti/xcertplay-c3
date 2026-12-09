package com.shilapi.xcertplay.ui.dash.alerts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.shilapi.xcertplay.obd.insight.AlertLevel
import com.shilapi.xcertplay.ui.dash.DashColors
import com.shilapi.xcertplay.ui.dash.DashFonts
import com.shilapi.xcertplay.ui.dash.DashMetrics
import com.shilapi.xcertplay.ui.dash.DashText
import com.shilapi.xcertplay.ui.dash.LocalDashMetrics
import com.shilapi.xcertplay.ui.dash.lucide
import kotlin.math.roundToInt

/*
 * Pieces the alert and refuel surfaces share. Candidates for the kit: [OverlayLayer] (metrics
 * without DashSurface's ground and touch swallowing), [StripedPanel] (the CSS "border-left: 6px"
 * stripe that follows the rounded corner), [ThresholdChart] (dashed lines in their own colours)
 * and [CarPlayPlaceholder] for previews.
 */

internal object AlertIcons {
    val info by lazy { lucide("""<circle cx="12" cy="12" r="9"/><path d="M12 11v5"/><path d="M12 8h.01"/>""", 2.1f) }
    val warning by lazy {
        lucide("""<path d="M10.3 3.9 1.8 18a2 2 0 0 0 1.7 3h17a2 2 0 0 0 1.7-3L13.7 3.9a2 2 0 0 0-3.4 0z"/><path d="M12 9v4"/><path d="M12 17h.01"/>""", 2.1f)
    }
    val critical by lazy { lucide("""<path d="M7.9 2h8.2L22 7.9v8.2L16.1 22H7.9L2 16.1V7.9z"/><path d="M12 8v4.5"/><path d="M12 16h.01"/>""", 2.1f) }
    val battery by lazy { lucide("""<rect x="2" y="7" width="17" height="11" rx="2"/><path d="M22 11v3"/><path d="M10 9.5 8 12.5h3l-2 3"/>""", 2.1f) }
    val thermometer by lazy { lucide("""<path d="M14 4v10.54a4 4 0 1 1-4 0V4a2 2 0 0 1 4 0Z"/>""", 2.1f) }
    val fuel by lazy {
        lucide("""<path d="M4 21V5a2 2 0 0 1 2-2h6a2 2 0 0 1 2 2v16"/><path d="M3 21h12"/><path d="M4 10h10"/><path d="M14 8h2a2 2 0 0 1 2 2v6a1.5 1.5 0 0 0 3 0V9l-3-3"/>""")
    }
    val close by lazy { lucide("""<path d="M18 6 6 18"/><path d="m6 6 12 12"/>""", 1.8f) }
    val clock by lazy { lucide("""<circle cx="12" cy="12" r="9"/><path d="M12 7v5l3 2"/>""") }

    fun of(level: AlertLevel) = when (level) {
        AlertLevel.INFO -> info
        AlertLevel.WARNING -> warning
        AlertLevel.CRITICAL -> critical
    }
}

internal fun levelColor(level: AlertLevel): Color = when (level) {
    AlertLevel.INFO -> DashColors.Accent
    AlertLevel.WARNING -> DashColors.Warn
    AlertLevel.CRITICAL -> DashColors.Critical
}

/** Banner and card grounds: Info sits on the panel colour, the others on their tinted surfaces. */
internal fun levelSurface(level: AlertLevel): Color = when (level) {
    AlertLevel.INFO -> DashColors.Panel
    AlertLevel.WARNING -> DashColors.WarnSurface
    AlertLevel.CRITICAL -> DashColors.CriticalSurface
}

/**
 * The px-exact metrics of [com.shilapi.xcertplay.ui.dash.DashSurface] for things drawn over
 * CarPlay: no ground colour and no touch swallowing, so CarPlay stays usable around them.
 */
@Composable
internal fun OverlayLayer(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val displayDensity = androidx.compose.ui.platform.LocalResources.current.displayMetrics.density
    val physical = remember(displayDensity) { Density(displayDensity, fontScale = 1f) }
    CompositionLocalProvider(LocalDensity provides physical) {
        BoxWithConstraints(modifier.fillMaxSize()) {
            val m = remember(maxWidth, maxHeight) { DashMetrics.of(maxWidth, maxHeight) }
            CompositionLocalProvider(LocalDashMetrics provides m) { content() }
        }
    }
}

/** Keeps taps on a banner or card from reaching CarPlay underneath. */
@Composable
internal fun Modifier.swallowTouches(): Modifier = clickable(remember { MutableInteractionSource() }, indication = null) {}

internal enum class StripeSide { START, TOP }

/**
 * A rounded panel with a [ringPx] border and, optionally, a thicker [stripe] on one side that
 * curves with the corners the way CSS draws `border-left: 6px` on a rounded box.
 */
@Composable
internal fun StripedPanel(
    modifier: Modifier,
    radius: Int,
    background: Color,
    ring: Color = DashColors.Ring,
    ringPx: Int = 1,
    stripe: Color? = null,
    stripeSide: StripeSide = StripeSide.START,
    stripePx: Int = 6,
    content: @Composable BoxScope.() -> Unit,
) {
    val m = LocalDashMetrics.current
    val outer = RoundedCornerShape(m.d(radius))
    val thick = if (stripe != null) stripePx else ringPx
    val inner = when (stripeSide) {
        StripeSide.START -> RoundedCornerShape(
            topStart = m.d(radius - thick), bottomStart = m.d(radius - thick),
            topEnd = m.d(radius - ringPx), bottomEnd = m.d(radius - ringPx),
        )
        StripeSide.TOP -> RoundedCornerShape(
            topStart = m.d(radius - thick), topEnd = m.d(radius - thick),
            bottomStart = m.d(radius - ringPx), bottomEnd = m.d(radius - ringPx),
        )
    }
    Box(modifier.clip(outer).background(ring)) {
        if (stripe != null) {
            when (stripeSide) {
                StripeSide.START -> Box(Modifier.fillMaxHeight().width(m.d(stripePx + radius)).background(stripe))
                StripeSide.TOP -> Box(Modifier.fillMaxWidth().height(m.d(stripePx + radius)).background(stripe))
            }
        }
        val pad = when (stripeSide) {
            StripeSide.START -> Modifier.padding(start = m.d(thick), top = m.d(ringPx), end = m.d(ringPx), bottom = m.d(ringPx))
            StripeSide.TOP -> Modifier.padding(start = m.d(ringPx), top = m.d(thick), end = m.d(ringPx), bottom = m.d(ringPx))
        }
        Box(Modifier.matchParentSize().then(pad).clip(inner).background(background), content = content)
    }
}

/**
 * The alert charts: a 2.5 px line with an end dot over an optional normal [band] and dashed
 * [references] in their own colours (warning amber, critical coral). Nulls break the line.
 */
@Composable
internal fun ThresholdChart(
    values: List<Float?>,
    color: Color,
    modifier: Modifier,
    band: ClosedFloatingPointRange<Float>? = null,
    bandColor: Color = DashColors.Ok.copy(alpha = 0.12f),
    references: List<Pair<Float, Color>> = emptyList(),
    min: Float? = null,
    max: Float? = null,
) {
    val m = LocalDashMetrics.current
    Canvas(modifier) {
        val present = values.filterNotNull()
        if (present.isEmpty()) return@Canvas
        val all = present + references.map { it.first } + listOfNotNull(band?.start, band?.endInclusive)
        val rawLo = min ?: all.min()
        val rawHi = max ?: all.max()
        val pad = ((rawHi - rawLo).coerceAtLeast(0.5f)) * 0.08f
        val lo = min ?: (rawLo - pad)
        val hi = max ?: (rawHi + pad)
        val inset = 4f * m.k * density
        fun y(v: Float) = inset + (size.height - 2 * inset) * (1f - ((v - lo) / (hi - lo)).coerceIn(0f, 1f))
        fun x(i: Int) = if (values.size <= 1) size.width - inset else inset * 0.5f + (size.width - 1.5f * inset) * i / (values.size - 1)
        band?.let { b ->
            drawRect(bandColor, topLeft = Offset(0f, y(b.endInclusive)), size = Size(size.width, y(b.start) - y(b.endInclusive)))
        }
        // Dashed 4/5 by hand: Android 8's hardware canvas draws a line with a dash PathEffect
        // solid and grey.
        val on = 4f * m.k * density
        val period = on + 5f * m.k * density
        for ((value, c) in references) {
            val ry = y(value)
            var x0 = 0f
            while (x0 < size.width) {
                drawRect(c.copy(alpha = 0.7f), Offset(x0, ry - 0.5f * m.k * density), Size(minOf(on, size.width - x0), 1f * m.k * density))
                x0 += period
            }
        }
        val path = Path()
        var open = false
        var last: Offset? = null
        values.forEachIndexed { i, v ->
            if (v == null) {
                open = false
                return@forEachIndexed
            }
            val p = Offset(x(i), y(v))
            if (open) path.lineTo(p.x, p.y) else path.moveTo(p.x, p.y)
            open = true
            last = p
        }
        drawPath(path, color, style = Stroke(width = 2.5f * m.k * density, cap = StrokeCap.Round, join = StrokeJoin.Round))
        last?.let { drawCircle(color, radius = 4f * m.k * density, center = it) }
    }
}

/** The mockups' "CarPlay · vídeo do iPhone" stand-in, for previews of what is drawn over it. */
@Composable
internal fun CarPlayPlaceholder(modifier: Modifier = Modifier, labelBottomEnd: Boolean = false, widthPx: Int = 1024) {
    val m = LocalDashMetrics.current
    Box(modifier.fillMaxSize().background(Color(0xFF141922))) {
        Box(
            Modifier
                .fillMaxSize()
                .padding(m.d(14))
                .border(1.dp, DashColors.Ring, RoundedCornerShape(m.d(10))),
        )
        val label = @Composable {
            BasicText(
                "CARPLAY",
                style = DashText.body(22f, DashColors.Faint, FontWeight.SemiBold).copy(letterSpacing = 0.32.em),
            )
            BasicText("vídeo do iPhone · $widthPx × 600", style = DashText.body(15f, DashColors.Faint), modifier = Modifier.padding(top = m.d(6)))
        }
        if (labelBottomEnd) {
            Column(Modifier.align(Alignment.BottomEnd).padding(end = m.d(36), bottom = m.d(30)), horizontalAlignment = Alignment.End) { label() }
        } else {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) { label() }
        }
    }
}

/** Places [content] at the mockup's absolute ([x], [y]) px. */
@Composable
internal fun At(x: Int, y: Int, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val m = LocalDashMetrics.current
    Box(modifier.offset(m.d(x), m.d(y)), content = content)
}

/** An empty square of [px], for icon-sized gaps. */
@Composable
internal fun Square(px: Int) {
    val m = LocalDashMetrics.current
    Box(Modifier.size(m.d(px)))
}

/**
 * Compose gives a text whose line height is below the font's own (1.233 em for Fraunces, 1.21 for
 * Inter) its full font height anyway: it pads the first line's top and the last line's bottom back
 * to the font's ascent and descent. CSS does not, so a Fraunces number at line-height 1 sat 0.12 em
 * lower than in the mockups. This trims that padding, making the box the CSS line box; the glyphs
 * still draw whole (nothing clips them). The baselines stay where Compose put them; the box moves
 * to where CSS would have its top and bottom.
 */
internal fun Modifier.cssBox(style: TextStyle): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val first = placeable[FirstBaseline]
    val last = placeable[LastBaseline]
    val fontPx = style.fontSize.toPx()
    val linePx = when {
        style.lineHeight.isEm -> style.lineHeight.value * fontPx
        style.lineHeight.isSp -> style.lineHeight.toPx()
        else -> Float.NaN
    }
    // The font's ascent and descent (hhea), in em.
    val inter = style.fontFamily == DashFonts.Inter
    val ascent = (if (inter) 1984f / 2048f else 1956f / 2000f) * fontPx
    val descent = (if (inter) 494f / 2048f else 510f / 2000f) * fontPx
    if (first == AlignmentLine.Unspecified || last == AlignmentLine.Unspecified || linePx.isNaN() || linePx >= ascent + descent) {
        return@layout layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }
    // CSS puts the baseline half the leading below the line top: line/2 + (ascent - descent)/2.
    val aboveBaseline = linePx / 2f + (ascent - descent) / 2f
    val top = (first - aboveBaseline).roundToInt().coerceIn(0, placeable.height)
    val bottom = (last + linePx - aboveBaseline).roundToInt().coerceIn(top, placeable.height)
    layout(placeable.width, bottom - top) { placeable.place(0, -top) }
}

/** [BasicText] whose box is the CSS line box; see [cssBox]. */
@Composable
internal fun CssText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
) {
    BasicText(text, modifier.cssBox(style), style = style, maxLines = maxLines, overflow = overflow, softWrap = softWrap)
}
