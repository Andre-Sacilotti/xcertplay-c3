package com.shilapi.xcertplay.ui.dash

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.shilapi.xcertplay.host.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/*
 * The car screens' design kit: design "C · Ambiente" extended (the planned screens in the
 * "Dados do carro: possibilidades e telas" canvas). Every size is in the mockup's CSS px at
 * 1024 × 600 and scales with the screen through [DashMetrics]: write `m.d(24)` for 24 px and
 * `m.s(18)` for an 18 px font.
 *
 * Rules from the plan that the kit encodes: night first (#0E1117 ground, #EDE8DF text, only the
 * main button is light); no blur, no big shadows, no animation but the opacity of the live dot;
 * targets of 72 px, never under 64; estimates carry "~".
 */

/** Colours of the plan ("Linguagem visual · design C estendido"). */
object DashColors {
    val Ground = Color(0xFF0E1117)
    val Panel = Color(0xFF151922)
    /** Raised panel: the selected tab, a chosen chip, a pressed row. */
    val Raised = Color(0xFF1C2130)
    val Ink = Color(0xFFEDE8DF)
    val Muted = Color(0xFF9BA3AF)
    val Faint = Color(0xFF8A93A0)
    val Rule = Color(0xFF252B36)
    val Ring = Color(0xFF2A303B)
    val ButtonRing = Color(0xFF3A4150)
    /** Info and the accent (links, selected outlines, the live dot). */
    val Accent = Color(0xFFAEBBFF)
    val AccentLight = Color(0xFFD3DBFF)
    val Warn = Color(0xFFE9C27A)
    val Critical = Color(0xFFFF9B85)
    val Ok = Color(0xFF9FD3B8)
    /** Chart series, validated for colour blindness on the dark ground. */
    val Gasoline = Color(0xFF8494F5)
    val Ethanol = Color(0xFF45B07F)
    /** Banner and card backgrounds of the alert levels. */
    val WarnSurface = Color(0xFF2A2416)
    val CriticalSurface = Color(0xFF2A1A17)
    val InfoSurface = Color(0xFF141922)
}

/** Alert levels of the plan: Crítico (coral, octagon), Atenção (amber, triangle), Info (lavender, circle). */
enum class DashLevel(val color: Color, val surface: Color) {
    INFO(DashColors.Accent, DashColors.InfoSurface),
    WARNING(DashColors.Warn, DashColors.WarnSurface),
    CRITICAL(DashColors.Critical, DashColors.CriticalSurface),
    OK(DashColors.Ok, DashColors.Panel),
}

object DashFonts {
    /** Fraunces 144 pt optical size, Light: the big clock and the hero numbers. */
    val Display = FontFamily(Font(R.font.fraunces_display_light, FontWeight.Light))
    /** Fraunces 72 pt, Light: titles and numbers from ~34 px up. */
    val Heading = FontFamily(Font(R.font.fraunces_light, FontWeight.Light))
    /** Fraunces 28 pt: small numbers, the clock in the header, the italic greeting. */
    val Text = FontFamily(
        Font(R.font.fraunces_regular, FontWeight.Normal),
        Font(R.font.fraunces_light_italic, FontWeight.Light, FontStyle.Italic),
    )
    val Inter = FontFamily(
        Font(R.font.inter_regular, FontWeight.Normal),
        Font(R.font.inter_medium, FontWeight.Medium),
        Font(R.font.inter_semibold, FontWeight.SemiBold),
    )
}

/** Mockup px → dp at this screen's size. 1.0 on the head unit (1024 × 600 dp at density 1). */
class DashMetrics(val k: Float) {
    fun d(px: Int): Dp = (px * k).dp
    fun d(px: Float): Dp = (px * k).dp
    fun s(px: Int): TextUnit = (px * k).sp
    fun s(px: Float): TextUnit = (px * k).sp
    /** The 72 px target, never under 64 dp. */
    val touch: Dp get() = maxOf(72f * k, 64f).dp

    companion object {
        fun of(width: Dp, height: Dp): DashMetrics =
            DashMetrics(minOf(width.value / 1024f, height.value / 600f).coerceIn(0.5f, 1.6f))
    }
}

val LocalDashMetrics = staticCompositionLocalOf { DashMetrics(1f) }

/** CSS leading: the extra line height is split evenly above and below each line. */
private val CssLeading = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)

/** Text styles of the mockups. Sizes in px. */
object DashText {
    fun style(
        size: Float,
        family: FontFamily = DashFonts.Inter,
        color: Color = DashColors.Ink,
        weight: FontWeight = FontWeight.Normal,
        line: Float = 1.3f,
        tracking: Float = 0f,
        italic: Boolean = false,
        align: TextAlign = TextAlign.Unspecified,
        m: DashMetrics,
    ) = TextStyle(
        color = color,
        fontSize = m.s(size),
        fontWeight = weight,
        fontStyle = if (italic) FontStyle.Italic else FontStyle.Normal,
        fontFamily = family,
        letterSpacing = tracking.em,
        lineHeight = line.em,
        lineHeightStyle = CssLeading,
        textAlign = align,
        fontFeatureSettings = if (family == DashFonts.Inter) null else "lnum, tnum",
    )

    /** Inter body text. */
    @Composable
    fun body(size: Float = 18f, color: Color = DashColors.Ink, weight: FontWeight = FontWeight.Normal, line: Float = 1.35f, align: TextAlign = TextAlign.Unspecified) =
        style(size, DashFonts.Inter, color, weight, line, align = align, m = LocalDashMetrics.current)

    /** Kicker: Inter semibold, caps, 0.14em. */
    @Composable
    fun kicker(size: Float = 15f, color: Color = DashColors.Muted) =
        style(size, DashFonts.Inter, color, FontWeight.SemiBold, 1.2f, tracking = 0.14f, m = LocalDashMetrics.current)

    /**
     * Fraunces light number or title. Picks the optical size by [size]: Display from 80 px,
     * Heading from 30 px, Text below.
     */
    @Composable
    fun serif(size: Float, color: Color = DashColors.Ink, line: Float = 1.1f, italic: Boolean = false, align: TextAlign = TextAlign.Unspecified): TextStyle {
        val family = when {
            italic -> DashFonts.Text
            size >= 80f -> DashFonts.Display
            size >= 30f -> DashFonts.Heading
            else -> DashFonts.Text
        }
        val weight = if (italic || size >= 30f) FontWeight.Light else FontWeight.Normal
        return style(size, family, color, weight, line, italic = italic, align = align, m = LocalDashMetrics.current)
    }
}

/**
 * Root of every car screen: physical density at font scale 1 (the mockups are px-exact), the
 * ground colour, and the [DashMetrics] for the available size. Swallows touches so nothing
 * under the screen (CarPlay's touch layer) receives them.
 */
@Composable
fun DashSurface(
    modifier: Modifier = Modifier,
    background: Color = DashColors.Ground,
    content: @Composable BoxScope.() -> Unit,
) {
    // The display's own density, as the ambient home does: the app scales LocalDensity for its
    // Material screens, and the mockups are px-exact at the panel's real density.
    val displayDensity = androidx.compose.ui.platform.LocalResources.current.displayMetrics.density
    val physical = remember(displayDensity) { Density(displayDensity, fontScale = 1f) }
    CompositionLocalProvider(LocalDensity provides physical) {
        BoxWithConstraints(
            modifier
                .fillMaxSize()
                .background(background)
                .clickable(remember { MutableInteractionSource() }, indication = null) {},
        ) {
            val m = remember(maxWidth, maxHeight) { DashMetrics.of(maxWidth, maxHeight) }
            CompositionLocalProvider(LocalDashMetrics provides m) {
                content()
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Icons: Lucide strokes, pasted from the mockups' inline SVG
// ---------------------------------------------------------------------------------------------

/**
 * Builds a Lucide icon from the inner markup of its `<svg viewBox="0 0 24 24">`: `path`, `circle`,
 * `ellipse`, `rect`, `line`, `polyline` and `polygon` elements, so an icon can be copied from a
 * mockup's HTML as is. Drawn with round caps and joins in white; tint it at the call site.
 */
fun lucide(svgInner: String, strokeWidth: Float = 2f): ImageVector {
    val builder = ImageVector.Builder(
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    )
    for (d in LucideSvg.toPaths(svgInner)) {
        builder.addPath(
            pathData = addPathNodes(d),
            fill = null,
            stroke = SolidColor(Color.White),
            strokeLineWidth = strokeWidth,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
    }
    return builder.build()
}

internal object LucideSvg {
    private val element = Regex("""<(path|circle|ellipse|rect|line|polyline|polygon)\b([^>]*)/?>""")
    private val attribute = Regex("""([a-zA-Z-]+)\s*=\s*"([^"]*)"""")

    fun toPaths(svg: String): List<String> = element.findAll(svg).mapNotNull { match ->
        val a = attribute.findAll(match.groupValues[2]).associate { it.groupValues[1] to it.groupValues[2] }
        fun f(key: String) = a[key]?.toFloatOrNull() ?: 0f
        when (match.groupValues[1]) {
            "path" -> a["d"]
            "circle" -> ellipse(f("cx"), f("cy"), f("r"), f("r"))
            "ellipse" -> ellipse(f("cx"), f("cy"), f("rx"), f("ry"))
            "line" -> "M${f("x1")} ${f("y1")}L${f("x2")} ${f("y2")}"
            "polyline" -> points(a["points"])
            "polygon" -> points(a["points"])?.plus("Z")
            "rect" -> rect(f("x"), f("y"), f("width"), f("height"), a["rx"]?.toFloatOrNull() ?: a["ry"]?.toFloatOrNull() ?: 0f)
            else -> null
        }
    }.toList()

    private fun ellipse(cx: Float, cy: Float, rx: Float, ry: Float) =
        "M${cx - rx} ${cy}a$rx $ry 0 1 0 ${2 * rx} 0a$rx $ry 0 1 0 ${-2 * rx} 0Z"

    private fun points(value: String?): String? {
        val n = value?.trim()?.split(Regex("[\\s,]+"))?.mapNotNull { it.toFloatOrNull() } ?: return null
        if (n.size < 4) return null
        return n.chunked(2).mapIndexed { i, (x, y) -> (if (i == 0) "M" else "L") + "$x $y" }.joinToString("")
    }

    private fun rect(x: Float, y: Float, w: Float, h: Float, r0: Float): String {
        val r = r0.coerceAtMost(minOf(w, h) / 2)
        if (r <= 0f) return "M$x ${y}h${w}v${h}h${-w}Z"
        return "M${x + r} ${y}h${w - 2 * r}a$r $r 0 0 1 $r ${r}v${h - 2 * r}a$r $r 0 0 1 ${-r} ${r}" +
            "h${-(w - 2 * r)}a$r $r 0 0 1 ${-r} ${-r}v${-(h - 2 * r)}a$r $r 0 0 1 $r ${-r}Z"
    }
}

/** Icons the shared parts use. Screen groups keep their own icons next to their screens. */
object DashIcons {
    val back by lazy { lucide("""<path d="m12 19-7-7 7-7"/><path d="M19 12H5"/>""") }
    val close by lazy { lucide("""<path d="M18 6 6 18"/><path d="m6 6 12 12"/>""") }
    val check by lazy { lucide("""<path d="M20 6 9 17l-5-5"/>""", 2.2f) }
    val chevronRight by lazy { lucide("""<path d="m9 18 6-6-6-6"/>""") }
    val info by lazy { lucide("""<circle cx="12" cy="12" r="10"/><path d="M12 16v-4"/><path d="M12 8h.01"/>""") }
    val warning by lazy {
        lucide("""<path d="m21.73 18-8-14a2 2 0 0 0-3.48 0l-8 14A2 2 0 0 0 4 21h16a2 2 0 0 0 1.73-3"/><path d="M12 9v4"/><path d="M12 17h.01"/>""")
    }
    val critical by lazy {
        lucide("""<path d="M12 16h.01"/><path d="M12 8v4"/><path d="M15.312 2a2 2 0 0 1 1.414.586l4.688 4.688A2 2 0 0 1 22 8.688v6.624a2 2 0 0 1-.586 1.414l-4.688 4.688a2 2 0 0 1-1.414.586H8.688a2 2 0 0 1-1.414-.586l-4.688-4.688A2 2 0 0 1 2 15.312V8.688a2 2 0 0 1 .586-1.414l4.688-4.688A2 2 0 0 1 8.688 2z"/>""")
    }
    val settings by lazy {
        lucide("""<path d="M12.22 2h-.44a2 2 0 0 0-2 2v.18a2 2 0 0 1-1 1.73l-.43.25a2 2 0 0 1-2 0l-.15-.08a2 2 0 0 0-2.73.73l-.22.38a2 2 0 0 0 .73 2.73l.15.1a2 2 0 0 1 1 1.72v.51a2 2 0 0 1-1 1.74l-.15.09a2 2 0 0 0-.73 2.73l.22.38a2 2 0 0 0 2.73.73l.15-.08a2 2 0 0 1 2 0l.43.25a2 2 0 0 1 1 1.73V20a2 2 0 0 0 2 2h.44a2 2 0 0 0 2-2v-.18a2 2 0 0 1 1-1.73l.43-.25a2 2 0 0 1 2 0l.15.08a2 2 0 0 0 2.73-.73l.22-.39a2 2 0 0 0-.73-2.73l-.15-.08a2 2 0 0 1-1-1.74v-.5a2 2 0 0 1 1-1.74l.15-.09a2 2 0 0 0 .73-2.73l-.22-.38a2 2 0 0 0-2.73-.73l-.15.08a2 2 0 0 1-2 0l-.43-.25a2 2 0 0 1-1-1.73V4a2 2 0 0 0-2-2z"/><circle cx="12" cy="12" r="3"/>""", 1.8f)
    }
    val fuel by lazy {
        lucide("""<line x1="3" x2="15" y1="22" y2="22"/><line x1="4" x2="14" y1="9" y2="9"/><path d="M14 22V4a2 2 0 0 0-2-2H6a2 2 0 0 0-2 2v18"/><path d="M14 13h2a2 2 0 0 1 2 2v2a2 2 0 0 0 2 2a2 2 0 0 0 2-2V9.83a2 2 0 0 0-.59-1.42L18 5"/>""")
    }
    val thermometer by lazy { lucide("""<path d="M14 4v10.54a4 4 0 1 1-4 0V4a2 2 0 0 1 4 0Z"/>""") }
    val battery by lazy {
        lucide("""<path d="M15 7h1a2 2 0 0 1 2 2v6a2 2 0 0 1-2 2h-2"/><path d="M6 7H4a2 2 0 0 0-2 2v6a2 2 0 0 0 2 2h1"/><path d="m11 7-3 5h4l-3 5"/><line x1="22" x2="22" y1="11" y2="13"/>""")
    }
    val clock by lazy { lucide("""<circle cx="12" cy="12" r="10"/><polyline points="12 6 12 12 16 14"/>""") }
    val refresh by lazy {
        lucide("""<path d="M3 12a9 9 0 0 1 9-9 9.75 9.75 0 0 1 6.74 2.74L21 8"/><path d="M21 3v5h-5"/><path d="M21 12a9 9 0 0 1-9 9 9.75 9.75 0 0 1-6.74-2.74L3 16"/><path d="M8 16H3v5"/>""")
    }
}

/** A Lucide icon tinted with [color], [px] square. */
@Composable
fun DashIcon(icon: ImageVector, color: Color = DashColors.Muted, px: Int = 24, modifier: Modifier = Modifier) {
    val m = LocalDashMetrics.current
    androidx.compose.foundation.Image(
        painter = rememberVectorPainter(icon),
        contentDescription = null,
        colorFilter = ColorFilter.tint(color),
        modifier = modifier.size(m.d(px)),
    )
}

// ---------------------------------------------------------------------------------------------
// Text pieces
// ---------------------------------------------------------------------------------------------

/** "DADOS DO CARRO": caps, 0.14em, muted; optional leading icon. */
@Composable
fun Kicker(text: String, modifier: Modifier = Modifier, color: Color = DashColors.Muted, size: Float = 15f, icon: ImageVector? = null) {
    val m = LocalDashMetrics.current
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            DashIcon(icon, color, px = (size * 1.35f).toInt())
            Spacer(Modifier.width(m.d(10)))
        }
        BasicText(text.uppercase(Locale.forLanguageTag("pt-BR")), style = DashText.kicker(size, color), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * A Fraunces number with an optional Inter unit after it ("12,4 km", "~230 km"). The unit sits
 * on the number's baseline at [unitSize].
 */
@Composable
fun BigNumber(
    value: String,
    unit: String? = null,
    size: Float = 34f,
    modifier: Modifier = Modifier,
    color: Color = DashColors.Ink,
    unitSize: Float = (size * 0.42f).coerceIn(14f, 22f),
    unitColor: Color = DashColors.Muted,
) {
    val m = LocalDashMetrics.current
    Row(modifier, verticalAlignment = Alignment.Bottom) {
        BasicText(value, style = DashText.serif(size, color, line = 1.05f), maxLines = 1, modifier = Modifier.alignByBaseline())
        if (unit != null) {
            Spacer(Modifier.width(m.d(6)))
            BasicText(unit, style = DashText.body(unitSize, unitColor), maxLines = 1, modifier = Modifier.alignByBaseline())
        }
    }
}

/** A number over a muted caption ("148 km" / "esta semana"). */
@Composable
fun Figure(value: String, caption: String, modifier: Modifier = Modifier, size: Float = 34f, unit: String? = null, valueColor: Color = DashColors.Ink) {
    val m = LocalDashMetrics.current
    Column(modifier) {
        BigNumber(value, unit, size, color = valueColor)
        Spacer(Modifier.height(m.d(2)))
        BasicText(caption, style = DashText.body(15f, DashColors.Muted, line = 1.3f))
    }
}

/** The header clock: Fraunces 26 px, muted, updating each minute. */
@Composable
fun DashClock(modifier: Modifier = Modifier, size: Float = 26f, color: Color = DashColors.Muted) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(60_000L - System.currentTimeMillis() % 60_000L)
            now = System.currentTimeMillis()
        }
    }
    BasicText(SimpleDateFormat("HH:mm", Locale.ROOT).format(Date(now)), style = DashText.serif(size, color, line = 1.1f), modifier = modifier)
}

/** The only motion of the plan: the live dot's opacity, 2 s ease-in-out. */
@Composable
fun LiveDot(color: Color = DashColors.Accent, px: Int = 8, pulsing: Boolean = true, modifier: Modifier = Modifier) {
    val m = LocalDashMetrics.current
    val alpha = if (pulsing) {
        val transition = rememberInfiniteTransition(label = "live")
        transition.animateFloat(1f, 0.3f, infiniteRepeatable(tween(1000), RepeatMode.Reverse), label = "alpha").value
    } else 1f
    Box(modifier.size(m.d(px)).alpha(alpha).background(color, CircleShape))
}

// ---------------------------------------------------------------------------------------------
// Buttons, tabs, badges
// ---------------------------------------------------------------------------------------------

enum class PillStyle { PRIMARY, OUTLINE, GHOST, DANGER }

/**
 * The mockups' 72 px pill. PRIMARY is the one light button of a screen (Entendi, Salvar);
 * OUTLINE the ringed secondary; GHOST the bare text link ("Esquecer", "Ver histórico");
 * DANGER the coral outline ("Sim, apagar").
 */
@Composable
fun PillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: PillStyle = PillStyle.OUTLINE,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    height: Int = 72,
    fontSize: Float = 20f,
    minWidth: Int = 0,
) {
    val m = LocalDashMetrics.current
    val (bg, fg, ring) = when (style) {
        PillStyle.PRIMARY -> Triple(DashColors.Ink, DashColors.Ground, Color.Transparent)
        PillStyle.OUTLINE -> Triple(Color.Transparent, DashColors.Ink, DashColors.ButtonRing)
        PillStyle.GHOST -> Triple(Color.Transparent, DashColors.Muted, Color.Transparent)
        PillStyle.DANGER -> Triple(Color.Transparent, DashColors.Critical, DashColors.Critical)
    }
    val shape = RoundedCornerShape(50)
    Row(
        modifier
            .heightIn(min = maxOf(m.d(height), 64.dp))
            .then(if (minWidth > 0) Modifier.width(m.d(minWidth)) else Modifier)
            .clip(shape)
            .background(bg, shape)
            .then(if (ring != Color.Transparent) Modifier.border(1.5.dp, ring, shape) else Modifier)
            .alpha(if (enabled) 1f else 0.4f)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = m.d(if (style == PillStyle.GHOST) 12 else 32)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            DashIcon(icon, fg, px = 24)
            Spacer(Modifier.width(m.d(12)))
        }
        BasicText(text, style = DashText.body(fontSize, fg, FontWeight.SemiBold, line = 1.2f), maxLines = 1)
    }
}

/** The 72 px ringed circle of back, close and settings. */
@Composable
fun RoundIconButton(icon: ImageVector, description: String, onClick: () -> Unit, modifier: Modifier = Modifier, px: Int = 72, iconPx: Int = 30, ring: Color = DashColors.Ring, tint: Color = DashColors.Muted) {
    val m = LocalDashMetrics.current
    Box(
        modifier
            .size(maxOf(m.d(px), 64.dp))
            .clip(CircleShape)
            .border(1.5.dp, ring, CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { DashIcon(icon, tint, px = iconPx) }
}

/** Section tabs of the stopped screens (Viagens · Consumo · Gastos): 64 px pills. */
@Composable
fun <T> TabPills(tabs: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    val m = LocalDashMetrics.current
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(m.d(10))) {
        for ((key, label) in tabs) {
            val on = key == selected
            val shape = RoundedCornerShape(50)
            Box(
                Modifier
                    .height(maxOf(m.d(64), 56.dp))
                    .clip(shape)
                    .background(if (on) DashColors.Raised else Color.Transparent, shape)
                    .border(1.5.dp, if (on) DashColors.Accent else DashColors.Ring, shape)
                    .clickable(role = Role.Tab) { onSelect(key) }
                    .padding(horizontal = m.d(24)),
                contentAlignment = Alignment.Center,
            ) {
                BasicText(label, style = DashText.body(18f, if (on) DashColors.Ink else DashColors.Muted, FontWeight.SemiBold, line = 1.2f), maxLines = 1)
            }
        }
    }
}

/** "● PARADO" / "● EM MOVIMENTO · 42 KM/H": the state badge of the stopped screens. */
@Composable
fun StateBadge(text: String, modifier: Modifier = Modifier, dot: Color = DashColors.Ok) {
    val m = LocalDashMetrics.current
    val shape = RoundedCornerShape(50)
    Row(
        modifier
            .height(m.d(36))
            .border(1.dp, DashColors.Ring, shape)
            .padding(horizontal = m.d(14)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(m.d(8)).background(dot, CircleShape))
        Spacer(Modifier.width(m.d(8)))
        BasicText(text.uppercase(Locale.forLanguageTag("pt-BR")), style = DashText.kicker(15f).copy(letterSpacing = 0.12.em), maxLines = 1)
    }
}

/** A small rounded tag after a label ("abasteceu", "parcial", "confirmado"). */
@Composable
fun Tag(text: String, modifier: Modifier = Modifier, color: Color = DashColors.Muted, ring: Color = DashColors.Ring, background: Color = Color.Transparent) {
    val m = LocalDashMetrics.current
    val shape = RoundedCornerShape(50)
    Box(
        modifier
            .clip(shape)
            .background(background, shape)
            .border(1.dp, ring, shape)
            .padding(horizontal = m.d(10), vertical = m.d(3)),
    ) { BasicText(text, style = DashText.body(14f, color, line = 1.2f), maxLines = 1) }
}

// ---------------------------------------------------------------------------------------------
// Layout pieces
// ---------------------------------------------------------------------------------------------

/**
 * Header of the stopped screens (Histórico, Diagnóstico, Ajustes), at the mockup's positions:
 * back at (24, 24), kicker and title at x 116, tabs at x 300, the state badge and the clock on
 * the right.
 */
@Composable
fun DashHeader(
    kicker: String,
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    backDescription: String = "Voltar",
    badge: String? = null,
    badgeDot: Color = DashColors.Ok,
    showClock: Boolean = true,
    tabs: (@Composable () -> Unit)? = null,
) {
    val m = LocalDashMetrics.current
    Box(modifier.fillMaxWidth().height(m.d(120))) {
        RoundIconButton(DashIcons.back, backDescription, onBack, Modifier.padding(start = m.d(24), top = m.d(24)))
        Column(Modifier.padding(start = m.d(116), top = m.d(26))) {
            BasicText(kicker.uppercase(Locale.forLanguageTag("pt-BR")), style = DashText.kicker(15f), maxLines = 1)
            Spacer(Modifier.height(m.d(4)))
            BasicText(title, style = DashText.serif(34f, line = 1.15f), maxLines = 1)
        }
        if (tabs != null) Box(Modifier.padding(start = m.d(300), top = m.d(28))) { tabs() }
        Row(
            Modifier.align(Alignment.TopEnd).padding(top = m.d(40), end = m.d(24)),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(m.d(16)),
        ) {
            if (badge != null) StateBadge(badge, Modifier.padding(top = m.d(2)), badgeDot)
            if (showClock) DashClock()
        }
    }
}

/** A raised panel (#151922 with a #252B36 ring, 16 px corners); [accent] draws the alert stripe on top. */
@Composable
fun DashCard(
    modifier: Modifier = Modifier,
    background: Color = DashColors.Panel,
    ring: Color = DashColors.Rule,
    radius: Int = 16,
    accentTop: Color? = null,
    accentStart: Color? = null,
    padding: Int = 28,
    content: @Composable ColumnScope.() -> Unit,
) {
    val m = LocalDashMetrics.current
    val shape = RoundedCornerShape(m.d(radius))
    Box(
        modifier
            .clip(shape)
            .background(background, shape)
            .border(1.dp, ring, shape),
    ) {
        Column(Modifier.padding(m.d(padding)), content = content)
        if (accentTop != null || accentStart != null) {
            Box(Modifier.matchParentSize()) {
                if (accentTop != null) Box(Modifier.fillMaxWidth().height(m.d(4)).background(accentTop))
                if (accentStart != null) Box(Modifier.width(m.d(4)).fillMaxHeight().background(accentStart))
            }
        }
    }
}

/** A label-value row under a top rule ("Distância ...... 12,4 km"). */
@Composable
fun StatRow(label: String, value: String, modifier: Modifier = Modifier, unit: String? = null, height: Int = 45, valueSize: Float = 21f, labelSize: Float = 17f, valueColor: Color = DashColors.Ink) {
    val m = LocalDashMetrics.current
    Column(modifier.fillMaxWidth()) {
        Rule()
        Row(Modifier.fillMaxWidth().height(m.d(height)), verticalAlignment = Alignment.CenterVertically) {
            BasicText(label, style = DashText.body(labelSize, DashColors.Muted), maxLines = 1, modifier = Modifier.weight(1f))
            BigNumber(value, unit, valueSize, color = valueColor, unitSize = 15f)
        }
    }
}

/** A 1 px #252B36 line. */
@Composable
fun Rule(modifier: Modifier = Modifier, color: Color = DashColors.Rule) {
    Box(modifier.fillMaxWidth().height(1.dp).background(color))
}

/** A 1 px vertical line (the Início columns, the Ajustes menu). */
@Composable
fun VerticalRule(modifier: Modifier = Modifier, color: Color = DashColors.Rule) {
    Box(modifier.width(1.dp).background(color))
}

/** A row of a check, cross or dot and a sentence (lists of what works, steps). */
@Composable
fun MarkRow(text: String, modifier: Modifier = Modifier, icon: ImageVector = DashIcons.check, iconColor: Color = DashColors.Ok, size: Float = 17f, color: Color = DashColors.Ink) {
    val m = LocalDashMetrics.current
    Row(modifier, verticalAlignment = Alignment.Top) {
        DashIcon(icon, iconColor, px = 20, modifier = Modifier.padding(top = m.d(2)))
        Spacer(Modifier.width(m.d(12)))
        BasicText(text, style = DashText.body(size, color, line = 1.35f))
    }
}

// ---------------------------------------------------------------------------------------------
// Charts
// ---------------------------------------------------------------------------------------------

/**
 * The mockups' thin line chart: a 2 px line, an end dot, optional dashed reference lines and a
 * shaded normal band. [values] are evenly spaced in time, oldest first; nulls break the line.
 */
@Composable
fun LineChart(
    values: List<Float?>,
    modifier: Modifier = Modifier,
    color: Color = DashColors.Accent,
    min: Float? = null,
    max: Float? = null,
    references: List<Float> = emptyList(),
    referenceColor: Color = DashColors.Muted.copy(alpha = 0.6f),
    band: ClosedFloatingPointRange<Float>? = null,
    bandColor: Color = DashColors.Ring.copy(alpha = 0.9f),
    endDot: Boolean = true,
    strokePx: Float = 2.5f,
) {
    val m = LocalDashMetrics.current
    Canvas(modifier) {
        val present = values.filterNotNull()
        if (present.isEmpty()) return@Canvas
        val all = present + references + listOfNotNull(band?.start, band?.endInclusive)
        val lo = min ?: all.min()
        val hi = (max ?: all.max()).let { if (it - lo < 1e-3f) lo + 1f else it }
        fun y(v: Float) = size.height * (1f - ((v - lo) / (hi - lo)).coerceIn(0f, 1f))
        fun x(i: Int) = if (values.size <= 1) size.width else size.width * i / (values.size - 1)
        band?.let { b ->
            drawRect(bandColor, topLeft = Offset(0f, y(b.endInclusive)), size = androidx.compose.ui.geometry.Size(size.width, y(b.start) - y(b.endInclusive)))
        }
        val dash = PathEffect.dashPathEffect(floatArrayOf(6f * m.k, 6f * m.k))
        for (r in references) {
            drawLine(referenceColor, Offset(0f, y(r)), Offset(size.width, y(r)), strokeWidth = 1.5f * m.k, pathEffect = dash)
        }
        val path = Path()
        var open = false
        var last: Offset? = null
        values.forEachIndexed { i, v ->
            if (v == null) { open = false; return@forEachIndexed }
            val p = Offset(x(i), y(v))
            if (open) path.lineTo(p.x, p.y) else path.moveTo(p.x, p.y)
            open = true
            last = p
        }
        drawPath(path, color, style = Stroke(width = strokePx * m.k * density, cap = StrokeCap.Round, join = StrokeJoin.Round))
        if (endDot) last?.let { drawCircle(color, radius = 4f * m.k * density, center = it) }
    }
}

/**
 * The "mapinho": the trip's GPS trace drawn to fit, north up, with a filled dot at the start and
 * a ringed dot at the end, as in Início and the trip summary. [points] are (latitude, longitude).
 * With fewer than 2 points it draws a gentle placeholder curve, so the card never looks broken.
 */
@Composable
fun TrackMap(
    points: List<Pair<Double, Double>>,
    modifier: Modifier = Modifier,
    color: Color = DashColors.Accent,
    strokePx: Float = 2.5f,
) {
    val m = LocalDashMetrics.current
    Canvas(modifier) {
        val pad = 8f * m.k * density
        val w = size.width - 2 * pad
        val h = size.height - 2 * pad
        val path = Path()
        val start: Offset
        val end: Offset
        if (points.size >= 2) {
            val midLat = Math.toRadians(points.map { it.first }.average())
            val xs = points.map { it.second * kotlin.math.cos(midLat) }
            val ys = points.map { it.first }
            val minX = xs.min(); val maxX = xs.max(); val minY = ys.min(); val maxY = ys.max()
            val span = maxOf(maxX - minX, maxY - minY, 1e-6)
            val scale = minOf(w / (maxX - minX).coerceAtLeast(span * 0.05), h / (maxY - minY).coerceAtLeast(span * 0.05))
            val offX = pad + (w - (maxX - minX) * scale) / 2
            val offY = pad + (h - (maxY - minY) * scale) / 2
            fun at(i: Int) = Offset((offX + (xs[i] - minX) * scale).toFloat(), (offY + (maxY - ys[i]) * scale).toFloat())
            start = at(0)
            path.moveTo(start.x, start.y)
            for (i in 1 until points.size) at(i).let { path.lineTo(it.x, it.y) }
            end = at(points.size - 1)
        } else {
            start = Offset(pad, pad + h * 0.75f)
            end = Offset(pad + w, pad + h * 0.1f)
            path.moveTo(start.x, start.y)
            path.cubicTo(pad + w * 0.3f, pad + h * 0.3f, pad + w * 0.55f, pad + h * 0.9f, pad + w * 0.75f, pad + h * 0.35f)
            path.quadraticTo(pad + w * 0.88f, pad + h * 0.15f, end.x, end.y)
        }
        drawPath(path, color, style = Stroke(width = strokePx * m.k * density, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawCircle(color, radius = 5f * m.k * density, center = start)
        drawCircle(DashColors.Ground, radius = 6.5f * m.k * density, center = end)
        drawCircle(color, radius = 6.5f * m.k * density, center = end, style = Stroke(width = 2.5f * m.k * density))
    }
}

/** Space in mockup px. */
@Composable
fun Gap(px: Int) {
    val m = LocalDashMetrics.current
    Spacer(Modifier.size(m.d(px)))
}

/** Space in mockup px inside a Row (width only). */
@Composable
fun RowScope.HGap(px: Int) {
    val m = LocalDashMetrics.current
    Spacer(Modifier.width(m.d(px)))
}
