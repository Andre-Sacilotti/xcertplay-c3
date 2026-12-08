package com.shilapi.xcertplay.ui.home

import android.os.SystemClock
import android.text.format.DateFormat
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.ui.components.LvIcon
import com.shilapi.xcertplay.ui.i18n.I18n
import com.shilapi.xcertplay.ui.i18n.tr
import com.shilapi.xcertplay.ui.i18n.trOr
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/*
 * Ambient home screen, design variant C ("Ambiente"): a greeting and a big clock while no iPhone
 * is plugged in, then the handshake as one sentence beside a numbered stage list, a failure page
 * with a retry countdown, and a short "all set" before the video appears.
 *
 * The mockups are drawn in px for a 1024×600 mdpi head unit. The screen lays out in the display's
 * real dp (it undoes the theme's ProvideScaledDensity) and scales every mockup size by one factor
 * taken from the space it gets: 1.0 at 1024×600, 0.92 at 1024×552 under the status bar.
 *
 * GPU budget (AC8227L): solid colours only, no blur, shadow or gradient. The pulsing dots are the
 * only per-frame work; each animates alpha in its own small graphics layer, so nothing recomposes
 * per frame. The clock recomposes once a minute and the retry countdown a few times a second.
 */

enum class AmbientStageState { PENDING, ACTIVE, DONE, FAILED }

data class AmbientStage(val label: String, val state: AmbientStageState)

sealed interface AmbientHomeState {
    /** No iPhone plugged in (design C1). */
    data object Waiting : AmbientHomeState

    /** Handshake in progress; exactly five stages, already translated (C2). */
    data class Connecting(val stages: List<AmbientStage>) : AmbientHomeState

    /**
     * A failure (C3). retryAtElapsedMillis is SystemClock.elapsedRealtime() of the next automatic
     * retry, or null; paused = automatic retries stopped.
     */
    data class Failed(
        val stages: List<AmbientStage>,
        val retryAtElapsedMillis: Long?,
        val paused: Boolean,
    ) : AmbientHomeState

    /** Handshake done, video about to appear (C4). */
    data object Connected : AmbientHomeState
}

/**
 * The ambient home. It paints its own deep blue-black ground edge to edge and pads its content
 * by the safe-drawing insets.
 */
@Composable
fun AmbientHomeScreen(
    state: AmbientHomeState,
    onOpenSettings: () -> Unit,
    onRetryNow: () -> Unit,
    onShowDetails: () -> Unit,
    onExportLog: () -> Unit,
    modifier: Modifier = Modifier,
    /** Opens the car panel (OBD data, refuels); null hides the button. */
    onOpenCar: (() -> Unit)? = null,
) {
    val displayDensity = LocalResources.current.displayMetrics.density
    val physical = remember(displayDensity) { Density(displayDensity, fontScale = 1f) }
    Box(modifier.fillMaxSize().background(AmbientPalette.Ground)) {
        CompositionLocalProvider(
            LocalDensity provides physical,
            LocalContentColor provides AmbientPalette.Ink,
        ) {
            BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                val m = remember(maxWidth, maxHeight) { AmbientMetrics.of(maxWidth, maxHeight) }
                val showClock = state != AmbientHomeState.Waiting
                if (m.wide) {
                    Face(state, m, onRetryNow, onShowDetails, onExportLog)
                    if (showClock) {
                        SmallClock(m, Modifier.align(Alignment.TopStart).padding(start = m.d(72), top = m.d(40)))
                    }
                    Row(
                        Modifier.align(Alignment.TopEnd).padding(top = m.d(24), end = m.d(24)),
                        horizontalArrangement = Arrangement.spacedBy(m.d(16)),
                    ) {
                        if (onOpenCar != null) {
                            GearButton(m, onOpenCar, icon = R.drawable.ic_ms_directions_car, description = tr("car.open"))
                        }
                        GearButton(m, onOpenSettings)
                    }
                } else {
                    // Narrow or portrait: one scrolling column under a clock-and-gear bar.
                    Column(
                        Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = m.d(40), vertical = m.d(24)),
                    ) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            if (showClock) SmallClock(m)
                            Spacer(Modifier.weight(1f))
                            if (onOpenCar != null) {
                                GearButton(m, onOpenCar, icon = R.drawable.ic_ms_directions_car, description = tr("car.open"))
                                Spacer(Modifier.width(m.d(16)))
                            }
                            GearButton(m, onOpenSettings)
                        }
                        Spacer(Modifier.height(m.d(32)))
                        Face(state, m, onRetryNow, onShowDetails, onExportLog)
                    }
                }
            }
        }
    }
}

@Composable
private fun Face(
    state: AmbientHomeState,
    m: AmbientMetrics,
    onRetryNow: () -> Unit,
    onShowDetails: () -> Unit,
    onExportLog: () -> Unit,
) {
    when (state) {
        AmbientHomeState.Waiting -> WaitingFace(m)
        is AmbientHomeState.Connecting -> ConnectingFace(state.stages, m, onShowDetails)
        is AmbientHomeState.Failed -> FailedFace(state, m, onRetryNow, onShowDetails, onExportLog)
        AmbientHomeState.Connected -> ConnectedFace(m)
    }
}

// ---------------------------------------------------------------------------------------------
// C1 · Waiting
// ---------------------------------------------------------------------------------------------

/** C1 without the last-trip panel (no trip logger yet): the clock block owns the screen. */
@Composable
private fun WaitingFace(m: AmbientMetrics) {
    val frame = if (m.wide) {
        Modifier.fillMaxSize().padding(start = m.d(72), top = m.d(72), end = m.d(48), bottom = m.d(56))
    } else {
        Modifier.fillMaxWidth()
    }
    Column(frame) {
        // Keep the greeting clear of the settings button in the top-right corner.
        ClockBlock(m, Modifier.padding(end = if (m.wide) m.gearReserve else 0.dp))
        Spacer(if (m.wide) Modifier.weight(1f) else Modifier.height(m.d(48)))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Pulse(AmbientPalette.Accent, Modifier.size(m.d(10)), CircleShape)
            Spacer(Modifier.width(m.d(16)))
            BasicText(
                tr("ambient.waiting.title"),
                Modifier.semantics { heading() },
                style = m.text(28, Inter, AmbientPalette.Ink, FontWeight.Medium, line = 1.25f),
            )
        }
        Spacer(Modifier.height(m.d(8)))
        BasicText(
            tr("ambient.waiting.subtitle"),
            Modifier.padding(start = m.d(26)).widthIn(max = m.d(720)),
            style = m.text(20, Inter, AmbientPalette.Muted, line = 1.35f),
        )
    }
}

/** Greeting, big clock and date. Recomposes once a minute; nothing here animates. */
@Composable
private fun ClockBlock(m: AmbientMetrics, modifier: Modifier = Modifier) {
    val now by rememberMinuteClock()
    val formats = rememberClockFormats()
    val hour = Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.HOUR_OF_DAY)
    val greeting = when (hour) {
        in 5..11 -> "ambient.greeting.morning"
        in 12..17 -> "ambient.greeting.afternoon"
        else -> "ambient.greeting.night"
    }
    val date = Date(now)
    Column(modifier) {
        BasicText(
            tr(greeting),
            style = m.text(32, FrauncesText, AmbientPalette.Muted, FontWeight.Light, line = 1.25f, italic = true),
        )
        Spacer(Modifier.height(m.d(4)))
        BasicText(
            formats.time.format(date),
            style = m.text(184, FrauncesDisplay, AmbientPalette.Ink, FontWeight.Light, line = 0.95f, tracking = -0.03f),
            maxLines = 1,
            softWrap = false,
        )
        Spacer(Modifier.height(m.d(8)))
        BasicText(formats.date.format(date), style = m.text(32, FrauncesText, AmbientPalette.Muted, line = 1.25f))
    }
}

// ---------------------------------------------------------------------------------------------
// C2 · Connecting
// ---------------------------------------------------------------------------------------------

@Composable
private fun ConnectingFace(stages: List<AmbientStage>, m: AmbientMetrics, onShowDetails: () -> Unit) {
    if (m.wide) {
        Row(Modifier.fillMaxSize()) {
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(start = m.d(72), top = m.d(150), bottom = m.d(56)),
            ) {
                StageSentence(stages, m)
                Spacer(Modifier.weight(1f))
                // Not in the mockup: keeps the technical log one tap away while connecting.
                PillButton(tr("ambient.action.details"), AmbientIcons.terminal, onShowDetails, m, compact = true)
            }
            Spacer(Modifier.width(m.d(44)))
            VerticalRule(m)
            Spacer(Modifier.width(m.d(32)))
            StageList(stages, m, Modifier.width(m.d(328)).padding(top = m.d(130)))
            Spacer(Modifier.width(m.d(48)))
        }
    } else {
        Column(Modifier.fillMaxWidth()) {
            StageSentence(stages, m)
            Spacer(Modifier.height(m.d(32)))
            StageList(stages, m, Modifier.fillMaxWidth())
            Spacer(Modifier.height(m.d(24)))
            PillButton(tr("ambient.action.details"), AmbientIcons.terminal, onShowDetails, m, compact = true)
        }
    }
}

/** "Etapa 4 de 5", the current stage as a sentence, and the unlock hint. */
@Composable
private fun StageSentence(stages: List<AmbientStage>, m: AmbientMetrics) {
    val current = currentStageIndex(stages)
    Column {
        if (current >= 0) {
            Kicker(
                tr("home.step_of", "step" to current + 1, "total" to stages.size),
                AmbientPalette.Accent,
                m,
                lead = { Pulse(AmbientPalette.Accent, Modifier.size(m.d(10)), CircleShape) },
            )
            Spacer(Modifier.height(m.d(20)))
        }
        Headline(sentence(stages.getOrNull(current)?.label ?: tr("home.starting")), m)
        Spacer(Modifier.height(m.d(28)))
        BasicText(
            tr("ambient.connecting.hint"),
            Modifier.widthIn(max = m.d(440)),
            style = m.text(24, Inter, AmbientPalette.Muted, line = 1.35f),
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun StageList(stages: List<AmbientStage>, m: AmbientMetrics, modifier: Modifier = Modifier) {
    Column(modifier) {
        stages.forEachIndexed { index, stage -> StageRow(index + 1, stage, m) }
        Box(Modifier.fillMaxWidth().height(1.dp).background(AmbientPalette.Rule))
    }
}

@Composable
private fun StageRow(number: Int, stage: AmbientStage, m: AmbientMetrics) {
    val emphasised = stage.state == AmbientStageState.ACTIVE || stage.state == AmbientStageState.FAILED
    val textColor = when (stage.state) {
        AmbientStageState.DONE -> AmbientPalette.Muted
        AmbientStageState.ACTIVE, AmbientStageState.FAILED -> AmbientPalette.Ink
        AmbientStageState.PENDING -> AmbientPalette.Faint
    }
    val markColor = when (stage.state) {
        AmbientStageState.ACTIVE -> AmbientPalette.Accent
        AmbientStageState.FAILED -> AmbientPalette.Alert
        else -> null
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(markColor ?: AmbientPalette.Rule))
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = m.d(if (emphasised) 84 else 72))
            .padding(vertical = m.d(10))
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(
            number.toString(),
            Modifier.width(m.d(28)),
            style = m.text(if (emphasised) 30 else 26, FrauncesText, markColor ?: textColor, line = 1.15f),
            maxLines = 1,
            softWrap = false,
        )
        Spacer(Modifier.width(m.d(16)))
        BasicText(
            stage.label,
            Modifier.weight(1f),
            style = if (emphasised) {
                m.text(23, Inter, textColor, FontWeight.SemiBold, line = 1.2f)
            } else {
                m.text(20, Inter, textColor, line = 1.25f)
            },
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.width(m.d(16)))
        when (stage.state) {
            AmbientStageState.DONE ->
                Icon(AmbientIcons.check, null, Modifier.size(m.d(22)), tint = AmbientPalette.Accent)
            AmbientStageState.ACTIVE ->
                Pulse(AmbientPalette.Accent, Modifier.padding(horizontal = m.d(5)).size(m.d(12)), CircleShape)
            AmbientStageState.FAILED ->
                Icon(AmbientIcons.cross, null, Modifier.size(m.d(22)), tint = AmbientPalette.Alert)
            AmbientStageState.PENDING -> Spacer(Modifier.width(m.d(22)))
        }
    }
}

@Composable
private fun VerticalRule(m: AmbientMetrics) {
    Box(
        Modifier
            .padding(top = m.d(128), bottom = m.d(56))
            .fillMaxHeight()
            .width(1.dp)
            .background(AmbientPalette.Rule),
    )
}

// ---------------------------------------------------------------------------------------------
// C3 · Failed
// ---------------------------------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FailedFace(
    state: AmbientHomeState.Failed,
    m: AmbientMetrics,
    onRetryNow: () -> Unit,
    onShowDetails: () -> Unit,
    onExportLog: () -> Unit,
) {
    val failed = state.stages.indexOfFirst { it.state == AmbientStageState.FAILED }
    // The mockup's "Sem conexão" has no key; name the stage that failed instead, when known.
    val kicker = if (failed >= 0) {
        tr("home.step_of", "step" to failed + 1, "total" to state.stages.size) + " · " + state.stages[failed].label
    } else {
        trOr("ambient.error.kicker", tr("home.state.failed"))
    }
    val frame = if (m.wide) {
        Modifier.fillMaxSize().padding(start = m.d(72), top = m.d(132), end = m.d(48), bottom = m.d(56))
    } else {
        Modifier.fillMaxWidth()
    }
    val retryAt = state.retryAtElapsedMillis
    Column(frame) {
        Kicker(kicker, AmbientPalette.Alert, m)
        Spacer(Modifier.height(m.d(22)))
        Headline(tr("ambient.error.title"), m, Modifier.widthIn(max = m.d(720)))
        Spacer(Modifier.height(m.d(28)))
        when {
            state.paused -> BasicText(
                tr("ambient.error.paused"),
                Modifier.widthIn(max = m.d(720)),
                style = m.text(24, Inter, AmbientPalette.Muted, line = 1.35f),
            )
            retryAt != null -> RetryCountdown(retryAt, m)
        }
        Spacer(if (m.wide) Modifier.weight(1f) else Modifier.height(m.d(40)))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(m.d(16)),
            verticalArrangement = Arrangement.spacedBy(m.d(12)),
        ) {
            PillButton(tr("ambient.action.retry"), AmbientIcons.retry, onRetryNow, m, primary = true)
            PillButton(tr("ambient.action.details"), AmbientIcons.terminal, onShowDetails, m)
            PillButton(tr("ambient.action.export"), AmbientIcons.download, onExportLog, m)
        }
    }
}

/**
 * Ring and "Tentando de novo em N s". Ticks every [COUNTDOWN_TICK_MILLIS]; the ring reads the
 * time left in the draw phase only, and the text recomposes once a second.
 */
@Composable
private fun RetryCountdown(retryAt: Long, m: AmbientMetrics) {
    // The model has no start time, so the ring spans the wait left when this retry first showed.
    val total = remember(retryAt) { (retryAt - SystemClock.elapsedRealtime()).coerceAtLeast(1L) }
    val left = remember(retryAt) {
        mutableLongStateOf((retryAt - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
    }
    LaunchedEffect(retryAt) {
        while (left.longValue > 0L) {
            delay(COUNTDOWN_TICK_MILLIS)
            left.longValue = (retryAt - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        }
    }
    val seconds by remember(retryAt) { derivedStateOf { ((left.longValue + 999L) / 1000L).toInt() } }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(m.d(44))) {
            val side = size.minDimension
            val stroke = side * 3f / 44f
            val radius = side * 18f / 44f
            val center = side / 2f
            drawCircle(AmbientPalette.Rule, radius = radius, style = Stroke(stroke))
            val fraction = (left.longValue.toFloat() / total).coerceIn(0f, 1f)
            if (fraction > 0f) {
                drawArc(
                    color = AmbientPalette.Accent,
                    startAngle = -90f,
                    sweepAngle = 360f * fraction,
                    useCenter = false,
                    topLeft = Offset(center - radius, center - radius),
                    size = Size(radius * 2f, radius * 2f),
                    style = Stroke(stroke, cap = StrokeCap.Round),
                )
            }
        }
        Spacer(Modifier.width(m.d(16)))
        BasicText(retryText(seconds), style = m.text(26, Inter, AmbientPalette.Muted, line = 1.3f))
    }
}

/** "Tentando de novo em **4 s**": the number (and a short unit after it) is set brighter. */
private fun retryText(seconds: Int): AnnotatedString {
    val template = tr("ambient.error.retry_in")
    val at = template.indexOf(SECONDS_PLACEHOLDER)
    if (at < 0) return AnnotatedString(tr("ambient.error.retry_in", "seconds" to seconds))
    val after = template.substring(at + SECONDS_PLACEHOLDER.length)
    val unit = if (after.trim().length <= 2) after else ""
    return buildAnnotatedString {
        append(template.substring(0, at))
        withStyle(SpanStyle(color = AmbientPalette.Ink, fontWeight = FontWeight.Medium)) {
            append(seconds.toString())
            append(unit)
        }
        append(after.substring(unit.length))
    }
}

// ---------------------------------------------------------------------------------------------
// C4 · Connected
// ---------------------------------------------------------------------------------------------

@Composable
private fun ConnectedFace(m: AmbientMetrics) {
    val text: @Composable () -> Unit = {
        Kicker(
            trOr("ambient.connected.kicker", tr("home.connected")),
            AmbientPalette.Accent,
            m,
            gap = 14,
            lead = { Icon(AmbientIcons.check, null, Modifier.size(m.d(24)), tint = AmbientPalette.Accent) },
        )
        Spacer(Modifier.height(m.d(18)))
        Headline(
            tr("ambient.connected.title"),
            m,
            size = 128,
            family = FrauncesDisplay,
            line = 1f,
            tracking = -0.025f,
        )
        Spacer(Modifier.height(m.d(18)))
        BasicText(
            tr("ambient.connected.subtitle"),
            style = m.text(34, FrauncesText, AmbientPalette.Muted, FontWeight.Light, line = 1.25f, italic = true),
        )
    }
    if (m.wide) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.padding(start = m.d(72), top = m.d(170), end = m.d(132))) { text() }
            ProgressRule(
                m,
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = m.d(72), end = m.d(72), bottom = m.d(64)),
            )
        }
    } else {
        Column(Modifier.fillMaxWidth()) {
            text()
            Spacer(Modifier.height(m.d(48)))
            ProgressRule(m)
        }
    }
}

/** The mockup's 2 px rule, 70 % lit; the lit part pulses while the video starts. */
@Composable
private fun ProgressRule(m: AmbientMetrics, modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .height(m.d(2).coerceAtLeast(1.dp))
            .background(AmbientPalette.Rule),
    ) {
        Pulse(AmbientPalette.Accent, Modifier.fillMaxWidth(0.7f).fillMaxHeight())
    }
}

// ---------------------------------------------------------------------------------------------
// Shared pieces
// ---------------------------------------------------------------------------------------------

/** Small uppercase line above a headline, with an optional dot or icon before it. */
@Composable
private fun Kicker(
    text: String,
    color: Color,
    m: AmbientMetrics,
    gap: Int = 12,
    lead: (@Composable () -> Unit)? = null,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (lead != null) {
            lead()
            Spacer(Modifier.width(m.d(gap)))
        }
        BasicText(
            text.uppercase(textLocale()),
            style = m.text(18, Inter, color, FontWeight.SemiBold, line = 1.3f, tracking = 0.14f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Serif display headline; shrinks (never below half size) to fit two lines and its space. */
@Composable
private fun Headline(
    text: String,
    m: AmbientMetrics,
    modifier: Modifier = Modifier,
    size: Int = 68,
    family: FontFamily = FrauncesHeading,
    line: Float = 1.04f,
    tracking: Float = -0.015f,
) {
    BasicText(
        text,
        modifier.semantics { heading() },
        style = m.text(size, family, AmbientPalette.Ink, FontWeight.Light, line, tracking),
        overflow = TextOverflow.Ellipsis,
        maxLines = 2,
        autoSize = TextAutoSize.StepBased(minFontSize = m.s(size / 2), maxFontSize = m.s(size), stepSize = 1.sp),
    )
}

/** Hour-and-minute clock of the top-left corner (C2–C4). */
@Composable
private fun SmallClock(m: AmbientMetrics, modifier: Modifier = Modifier) {
    val now by rememberMinuteClock()
    val formats = rememberClockFormats()
    BasicText(
        formats.time.format(Date(now)),
        modifier,
        style = m.text(30, FrauncesText, AmbientPalette.Muted, line = 1.2f),
        maxLines = 1,
        softWrap = false,
    )
}

@Composable
private fun GearButton(
    m: AmbientMetrics,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    @androidx.annotation.DrawableRes icon: Int = R.drawable.ic_ms_settings,
    description: String = tr("home.open_settings"),
) {
    Box(
        modifier
            .size(m.touch)
            .clip(CircleShape)
            .border(1.5.dp, AmbientPalette.GearRing, CircleShape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        LvIcon(
            icon,
            tint = AmbientPalette.Muted,
            size = m.d(30),
            description = description,
        )
    }
}

/** Pill button: filled ink when [primary], outlined otherwise; [compact] is the 64 dp variant. */
@Composable
private fun PillButton(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    m: AmbientMetrics,
    primary: Boolean = false,
    compact: Boolean = false,
) {
    val content = if (primary) AmbientPalette.Ground else AmbientPalette.Ink
    val surface = if (primary) {
        Modifier.background(AmbientPalette.Ink, CircleShape)
    } else {
        Modifier.border(1.5.dp, AmbientPalette.ButtonRing, CircleShape)
    }
    // The ripple takes LocalContentColor, so it stays visible on the light primary pill.
    CompositionLocalProvider(LocalContentColor provides content) {
        Row(
            Modifier
                .heightIn(min = if (compact) MIN_TOUCH else m.touch)
                .clip(CircleShape)
                .then(surface)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = m.d(if (compact) 24 else if (primary) 36 else 32)),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(m.d(if (compact) 10 else 12)),
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(m.d(if (compact) 22 else 24)), tint = content)
            BasicText(
                label,
                style = m.text(
                    if (compact) 20 else 23,
                    Inter,
                    content,
                    if (primary) FontWeight.SemiBold else FontWeight.Medium,
                    line = 1.2f,
                ),
                maxLines = 1,
            )
        }
    }
}

/**
 * Solid shape whose alpha breathes 1 → 0.3 → 1 every 2 s, as the mockup's CSS `pulse`. The value
 * is read inside graphicsLayer, so each frame only redraws this layer.
 */
@Composable
private fun Pulse(color: Color, modifier: Modifier, shape: Shape = RectangleShape) {
    val transition = rememberInfiniteTransition(label = "pulse")
    val alpha = transition.animateFloat(
        initialValue = 1f,
        targetValue = 0.3f,
        animationSpec = infiniteRepeatable(tween(1000, easing = CssEaseInOut), RepeatMode.Reverse),
        label = "pulse-alpha",
    )
    Box(modifier.graphicsLayer { this.alpha = alpha.value }.background(color, shape))
}

/** Wall-clock time that updates on each minute boundary. */
@Composable
private fun rememberMinuteClock(): State<Long> {
    val now = remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            val time = System.currentTimeMillis()
            delay(MINUTE_MILLIS - time % MINUTE_MILLIS + 20L)
            now.longValue = System.currentTimeMillis()
        }
    }
    return now
}

private class AmbientClockFormats(val time: SimpleDateFormat, val date: SimpleDateFormat)

/** Device-locale time ("21:47", 12 h when the system says so) and date ("domingo, 6 de dezembro"). */
@Composable
private fun rememberClockFormats(): AmbientClockFormats {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()
    val is24Hour = DateFormat.is24HourFormat(context)
    return remember(locale, is24Hour) {
        AmbientClockFormats(
            time = SimpleDateFormat(if (is24Hour) "HH:mm" else "h:mm", locale),
            date = SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, "EEEEdMMMM"), locale),
        )
    }
}

/** Locale of the strings on screen, for case mapping. */
private fun textLocale(): Locale = Locale.forLanguageTag(I18n.activeLanguage)

/** The stage the sentence names: the running one, else the failed one, else the next to run. */
private fun currentStageIndex(stages: List<AmbientStage>): Int {
    for (wanted in arrayOf(AmbientStageState.ACTIVE, AmbientStageState.FAILED, AmbientStageState.PENDING)) {
        val index = stages.indexOfFirst { it.state == wanted }
        if (index >= 0) return index
    }
    return stages.lastIndex
}

/** "Autenticando com o iPhone" → "Autenticando com o iPhone…". */
private fun sentence(label: String): String {
    val trimmed = label.trimEnd()
    return if (trimmed.endsWith('…') || trimmed.endsWith('.')) trimmed else "$trimmed…"
}

// ---------------------------------------------------------------------------------------------
// Tokens
// ---------------------------------------------------------------------------------------------

/**
 * Mockup px → dp. [k] is 1 on the 1024×600 mockup and scales every size; [wide] picks the
 * two-column layouts, otherwise a single scrolling column is used.
 */
@Immutable
private class AmbientMetrics(val k: Float, val wide: Boolean) {
    fun d(px: Int): Dp = (px * k).dp

    /** Font sizes; the screen runs at font scale 1, so sp equals dp. */
    fun s(px: Int): TextUnit = (px * k).sp

    /** The mockup's 72 px buttons, never below [MIN_TOUCH]. */
    val touch: Dp = maxOf(72f * k, MIN_TOUCH.value).dp

    /** Room the top-right settings button takes from content beside it. */
    val gearReserve: Dp get() = d(24) + touch + d(16)

    companion object {
        fun of(width: Dp, height: Dp): AmbientMetrics {
            val wide = width >= 560.dp && width >= height * 1.25f
            val k = if (wide) {
                minOf(width.value / 1024f, height.value / 600f).coerceIn(0.5f, 1.6f)
            } else {
                (width.value / 600f).coerceIn(0.55f, 1.2f)
            }
            return AmbientMetrics(k, wide)
        }
    }
}

private object AmbientPalette {
    val Ground = Color(0xFF0E1117)
    val Ink = Color(0xFFEDE8DF)
    val Muted = Color(0xFF9BA3AF)
    val Faint = Color(0xFF7F8896)
    val Rule = Color(0xFF252B36)
    val GearRing = Color(0xFF2A303B)
    val ButtonRing = Color(0xFF3A4150)
    val Accent = Color(0xFFAEBBFF)
    val Alert = Color(0xFFFF9B85)
}

/** Fraunces 144 pt optical size, Light: the big clock and "Tudo pronto.". */
private val FrauncesDisplay = FontFamily(Font(R.font.fraunces_display_light, FontWeight.Light))

/** Fraunces 72 pt optical size, Light: 68 px headlines. */
private val FrauncesHeading = FontFamily(Font(R.font.fraunces_light, FontWeight.Light))

/** Fraunces 28 pt optical size: date, small clock, stage numbers, italic greeting. */
private val FrauncesText = FontFamily(
    Font(R.font.fraunces_regular, FontWeight.Normal),
    Font(R.font.fraunces_light_italic, FontWeight.Light, FontStyle.Italic),
)

private val Inter = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
)

/** CSS leading: extra line height is split evenly above and below each line. */
private val CssLeading = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)

private val CssEaseInOut = CubicBezierEasing(0.42f, 0f, 0.58f, 1f)

private val MIN_TOUCH = 64.dp
private const val COUNTDOWN_TICK_MILLIS = 250L
private const val MINUTE_MILLIS = 60_000L
private const val SECONDS_PLACEHOLDER = "{seconds}"

private fun AmbientMetrics.text(
    size: Int,
    family: FontFamily,
    color: Color,
    weight: FontWeight = FontWeight.Normal,
    line: Float = 1.25f,
    tracking: Float = 0f,
    italic: Boolean = false,
) = TextStyle(
    color = color,
    fontSize = s(size),
    fontWeight = weight,
    fontStyle = if (italic) FontStyle.Italic else FontStyle.Normal,
    fontFamily = family,
    letterSpacing = tracking.em,
    lineHeight = line.em,
    lineHeightStyle = CssLeading,
)

/** Lucide stroke icons from the mockups (24 × 24 viewport, round caps and joins). */
private object AmbientIcons {
    val check by lazy { stroke("M20 6L9 17l-5-5", 2.4f) }
    val cross by lazy { stroke("M18 6L6 18M6 6l12 12", 2.4f) }
    val retry by lazy {
        stroke("M3 12a9 9 0 0 1 15.5-6.2L21 8M21 3v5h-5M21 12a9 9 0 0 1-15.5 6.2L3 16M3 21v-5h5", 2.2f)
    }
    val terminal by lazy { stroke("M4 17l6-6l-6-6M12 19h8", 2f) }
    val download by lazy { stroke("M12 3v12M7 10l5 5l5-5M5 21h14", 2f) }

    private fun stroke(path: String, width: Float): ImageVector =
        ImageVector.Builder(
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).addPath(
            pathData = addPathNodes(path),
            fill = null,
            stroke = SolidColor(Color.White),
            strokeLineWidth = width,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ).build()
}

// ---------------------------------------------------------------------------------------------
// Previews (strings are injected, so no Context-backed I18n.init is needed)
// ---------------------------------------------------------------------------------------------

@Composable
private fun AmbientPreview(state: AmbientHomeState) {
    remember {
        I18n.inject(
            JSONObject(
                mapOf(
                    "home.open_settings" to "Abrir configurações",
                    "home.step_of" to "Etapa {step} de {total}",
                    "home.connected" to "Conectado",
                    "ambient.greeting.morning" to "Bom dia",
                    "ambient.greeting.afternoon" to "Boa tarde",
                    "ambient.greeting.night" to "Boa noite",
                    "ambient.waiting.title" to "Conecte o iPhone no cabo USB",
                    "ambient.waiting.subtitle" to "O CarPlay abre sozinho quando o iPhone for conectado.",
                    "ambient.connecting.hint" to "Desbloqueie o iPhone e toque em Confiar se aparecer.",
                    "ambient.error.title" to "Não consegui falar com o iPhone",
                    "ambient.error.retry_in" to "Tentando de novo em {seconds} s",
                    "ambient.error.paused" to "Tentativas automáticas pausadas. Replugue o iPhone ou toque em Tentar agora.",
                    "ambient.action.retry" to "Tentar agora",
                    "ambient.action.details" to "Detalhes",
                    "ambient.action.export" to "Exportar log",
                    "ambient.connected.title" to "Tudo pronto.",
                    "ambient.connected.subtitle" to "Abrindo o CarPlay… boa viagem.",
                ),
            ).toString(),
        )
    }
    AmbientHomeScreen(state, onOpenSettings = {}, onRetryNow = {}, onShowDetails = {}, onExportLog = {})
}

private fun previewStages(current: Int, failed: Boolean = false): List<AmbientStage> = listOf(
    "Chip de autenticação pronto",
    "iPhone detectado",
    "Ativando modo CarPlay no USB",
    "Autenticando com o iPhone",
    "Abrindo o CarPlay",
).mapIndexed { index, label ->
    val state = when {
        index < current -> AmbientStageState.DONE
        index == current -> if (failed) AmbientStageState.FAILED else AmbientStageState.ACTIVE
        else -> AmbientStageState.PENDING
    }
    AmbientStage(label, state)
}

@Preview(name = "C1 Espera", widthDp = 1024, heightDp = 552)
@Composable
private fun AmbientWaitingPreview() = AmbientPreview(AmbientHomeState.Waiting)

@Preview(name = "C2 Conectando", widthDp = 1024, heightDp = 552)
@Composable
private fun AmbientConnectingPreview() = AmbientPreview(AmbientHomeState.Connecting(previewStages(current = 3)))

@Preview(name = "C3 Erro", widthDp = 1024, heightDp = 552)
@Composable
private fun AmbientFailedPreview() = AmbientPreview(
    AmbientHomeState.Failed(
        previewStages(current = 3, failed = true),
        retryAtElapsedMillis = SystemClock.elapsedRealtime() + 4_000L,
        paused = false,
    ),
)

@Preview(name = "C4 Conectado", widthDp = 1024, heightDp = 552)
@Composable
private fun AmbientConnectedPreview() = AmbientPreview(AmbientHomeState.Connected)
