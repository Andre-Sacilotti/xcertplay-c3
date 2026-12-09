package com.shilapi.xcertplay.ui.dash.strip

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.shilapi.xcertplay.ui.dash.DashColors
import com.shilapi.xcertplay.ui.dash.DashIcon
import com.shilapi.xcertplay.ui.dash.DashIcons
import com.shilapi.xcertplay.ui.dash.DashLevel
import com.shilapi.xcertplay.ui.dash.DashRoute
import com.shilapi.xcertplay.ui.dash.DashText
import com.shilapi.xcertplay.ui.dash.DiagnosticsTab
import com.shilapi.xcertplay.ui.dash.LineChart
import com.shilapi.xcertplay.ui.dash.LocalDashMetrics
import com.shilapi.xcertplay.ui.dash.Rule
import com.shilapi.xcertplay.ui.dash.StateBadge
import com.shilapi.xcertplay.ui.dash.VerticalRule
import com.shilapi.xcertplay.ui.dash.lucide
import com.shilapi.xcertplay.ui.i18n.tr
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

/*
 * Faixa 1–4 and the Abastecer 5 chip, at the mockups' px (200 × 600 at 1024 × 600): the mode
 * title (64), three blocks of 120, the seal (56) or the chip (64), and the microphone and Marcar
 * at y 504. Only the column is drawn here; the host places it beside the CarPlay video.
 */

/** Icons of the strip, copied from the mockups' inline SVG. */
internal object StripIcons {
    val thermometer by lazy { lucide("""<path d="M14 14.76V4a2 2 0 0 0-4 0v10.76a4 4 0 1 0 4 0z"/>""") }
    val battery by lazy { lucide("""<rect x="2" y="7" width="17" height="11" rx="2"/><path d="M22 11v3"/><path d="M10 9.5 8 12.5h3l-2 3"/>""") }
    val fuel by lazy {
        lucide("""<path d="M4 21V5a2 2 0 0 1 2-2h6a2 2 0 0 1 2 2v16"/><path d="M3 21h12"/><path d="M4 10h10"/><path d="M14 8h2a2 2 0 0 1 2 2v6a1.5 1.5 0 0 0 3 0V9l-3-3"/>""")
    }
    val leaf by lazy { lucide("""<path d="M11 20A7 7 0 0 1 9.8 6.1C15.5 5 17 4.5 19 2c1 2 2 4.2 2 8 0 5.5-4.8 10-10 10z"/><path d="M2 21c0-3 1.9-5.4 5.5-6"/>""") }
    val route by lazy { lucide("""<circle cx="6" cy="19" r="2.5"/><circle cx="18" cy="5" r="2.5"/><path d="M8.5 19H16a3.5 3.5 0 0 0 0-7H8a3.5 3.5 0 0 1 0-7h7.5"/>""") }
    val car by lazy { lucide("""<path d="M5 17h14v-5l-2-5H7l-2 5z"/><path d="M3 12h18"/><circle cx="7.5" cy="17.5" r="1.5"/><circle cx="16.5" cy="17.5" r="1.5"/>""") }
    val clock by lazy { lucide("""<circle cx="12" cy="12" r="9"/><path d="M12 7v5l3 2"/>""") }
    val gauge by lazy { lucide("""<path d="m12 14 4-4"/><path d="M3.34 19a10 10 0 1 1 17.32 0"/>""") }
    val droplet by lazy { lucide("""<path d="M12 22a7 7 0 0 0 7-7c0-2-1-3.9-3-5.5s-3.5-4-4-6.5c-.5 2.5-2 4.9-4 6.5C6 11.1 5 13 5 15a7 7 0 0 0 7 7z"/>""") }
    val wind by lazy { lucide("""<path d="M12.8 19.6A2 2 0 1 0 14 16H2"/><path d="M17.5 8a2.5 2.5 0 1 1 2 4H2"/><path d="M9.8 4.4A2 2 0 1 1 11 8H2"/>""") }
    val mic by lazy { lucide("""<rect x="9" y="2.5" width="6" height="11.5" rx="3"/><path d="M5 10.5a7 7 0 0 0 14 0"/><path d="M12 17.5V21"/>""") }
    val flag by lazy { lucide("""<path d="M5 21V3.5"/><path d="M5 4h12l-2.5 4.5L17 13H5"/>""", 1.8f) }
    val check by lazy { lucide("""<path d="M20 6 9 17l-5-5"/>""", 2.2f) }
    val warning by lazy { lucide("""<path d="M10.3 3.9 1.8 18a2 2 0 0 0 1.7 3h17a2 2 0 0 0 1.7-3L13.7 3.9a2 2 0 0 0-3.4 0z"/><path d="M12 9v4"/><path d="M12 17h.01"/>""", 2.2f) }
    val thermometerBold by lazy { lucide("""<path d="M14 14.76V4a2 2 0 0 0-4 0v10.76a4 4 0 1 0 4 0z"/>""", 2.2f) }
    val noData by lazy { lucide("""<circle cx="12" cy="12" r="9"/><path d="M8 12h8"/>""") }

    val turnRight by lazy { lucide("""<path d="M6 21v-8a4 4 0 0 1 4-4h9"/><path d="m15 5 4 4-4 4"/>""", 2.2f) }
    val turnLeft by lazy { lucide("""<path d="M18 21v-8a4 4 0 0 0-4-4H5"/><path d="m9 5-4 4 4 4"/>""", 2.2f) }
    val straight by lazy { lucide("""<path d="M12 21V4"/><path d="m6 10 6-6 6 6"/>""", 2.2f) }
    val slightRight by lazy { lucide("""<path d="M7 21v-6.5a4 4 0 0 1 1.2-2.8L16 4"/><path d="M10 4h6v6"/>""", 2.2f) }
    val slightLeft by lazy { lucide("""<path d="M17 21v-6.5a4 4 0 0 0-1.2-2.8L8 4"/><path d="M14 4H8v6"/>""", 2.2f) }
    val uTurn by lazy { lucide("""<path d="M9 21V9a5 5 0 0 1 10 0v4"/><path d="m15 11 4 4 4-4"/>""", 2.2f) }
    val arrive by lazy { lucide("""<path d="M12 21s-7-6.2-7-11.5a7 7 0 0 1 14 0C19 14.8 12 21 12 21z"/><circle cx="12" cy="9.5" r="2.5"/>""", 2.2f) }

    fun of(icon: StripIcon): ImageVector = when (icon) {
        StripIcon.ENGINE -> thermometer
        StripIcon.BATTERY -> battery
        StripIcon.FUEL -> fuel
        StripIcon.LEAF -> leaf
        StripIcon.ROUTE -> route
        StripIcon.CAR -> car
        StripIcon.CLOCK -> clock
        StripIcon.GAUGE -> gauge
        StripIcon.DROPLET -> droplet
        StripIcon.WIND -> wind
    }

    fun of(maneuver: StripManeuver): ImageVector = when (maneuver) {
        StripManeuver.STRAIGHT -> straight
        StripManeuver.LEFT -> turnLeft
        StripManeuver.RIGHT -> turnRight
        StripManeuver.SLIGHT_LEFT -> slightLeft
        StripManeuver.SLIGHT_RIGHT -> slightRight
        StripManeuver.U_TURN -> uTurn
        StripManeuver.ARRIVE -> arrive
    }
}

/** What the strip can do; the overlay wires these to the env and its own state. */
internal class StripHandlers(
    val parked: Boolean,
    val onCycleMode: () -> Unit,
    /** The 1 s press on the title (plan §6: the shortcut to Ajustes, parked only). */
    val onHoldTitle: () -> Unit,
    val onOpen: (DashRoute) -> Unit,
    val onChip: () -> Unit,
    val onSiri: () -> Unit,
    val onMark: () -> Unit,
    val marked: Boolean,
)

private const val STRIP_WIDTH = 200
private const val HEADER = 64
private const val BLOCK = 120
private const val TITLE_HOLD_MILLIS = 1_000L

/** The 200 px column. [side] puts its divider on the CarPlay side. */
@Composable
internal fun StripPanel(view: StripView, side: StripSide, handlers: StripHandlers, modifier: Modifier = Modifier) {
    val m = LocalDashMetrics.current
    Box(
        modifier
            .width(m.d(STRIP_WIDTH))
            .fillMaxHeight()
            .background(DashColors.Ground)
            // The column is the strip's: nothing in it reaches CarPlay's touch layer below.
            .clickable(remember { MutableInteractionSource() }, indication = null) {},
    ) {
        val alert = view.alert
        if (alert != null) {
            AlertHeader(alert, handlers)
            AlertBody(alert, handlers, Modifier.padding(top = m.d(HEADER)))
        } else {
            ModeHeader(view.mode, handlers)
            Column(Modifier.padding(top = m.d(HEADER))) {
                for (block in view.blocks.take(3)) BlockView(block, handlers)
                Rule()
            }
            when {
                view.refuelChip -> RefuelChip(handlers.onChip, Modifier.offset(m.d(18), m.d(428)))
                view.seal != null -> SealView(view.seal, handlers, Modifier.padding(top = m.d(424)))
            }
        }
        StripButtons(handlers, Modifier.offset(m.d(18), m.d(504)))
        VerticalRule(Modifier.fillMaxHeight().align(if (side == StripSide.LEFT) Alignment.TopEnd else Alignment.TopStart))
    }
}

/** The mode title with its four dots: a tap cycles the mode (also moving); a 1 s hold opens Ajustes. */
@Composable
private fun ModeHeader(mode: StripMode, handlers: StripHandlers) {
    val m = LocalDashMetrics.current
    val name = tr("dash.strip.mode.${mode.name.lowercase(Locale.ROOT)}")
    Row(
        Modifier
            .width(m.d(STRIP_WIDTH))
            .height(m.d(HEADER))
            .titleGestures(handlers)
            .semantics {
                contentDescription = tr("dash.strip.mode.description", "mode" to name)
                role = Role.Button
            }
            .padding(horizontal = m.d(18)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        // "Diagnóstico" is longer than the mockups' titles: tighter, so it clears the dots.
        val long = name.length > 9
        BasicText(
            upper(name),
            style = if (long) DashText.kicker(14f).copy(letterSpacing = 0.04.em) else DashText.kicker(15f),
            maxLines = 1, overflow = TextOverflow.Clip, modifier = Modifier.weight(1f),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(m.d(5))) {
            for (each in StripMode.entries) {
                Box(Modifier.size(m.d(7)).background(if (each == mode) DashColors.Accent else DashColors.ButtonRing, CircleShape))
            }
        }
    }
}

/**
 * Tap → [StripHandlers.onCycleMode]; held for [TITLE_HOLD_MILLIS] → [StripHandlers.onHoldTitle].
 * A press cancelled before then (the strip's swipe consumed it, or the finger left) does neither.
 */
private fun Modifier.titleGestures(handlers: StripHandlers): Modifier = composed {
    val current = rememberUpdatedState(handlers)
    pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown()
            var cancelled = false
            val up = withTimeoutOrNull(TITLE_HOLD_MILLIS) {
                waitForUpOrCancellation().also { if (it == null) cancelled = true }
            }
            when {
                up != null -> current.value.onCycleMode()
                cancelled -> Unit
                else -> {
                    current.value.onHoldTitle()
                    waitForUpOrCancellation()
                }
            }
        }
    }
}

@Composable
private fun BlockView(block: StripBlock, handlers: StripHandlers) {
    val m = LocalDashMetrics.current
    val target = block.target
    Column(
        Modifier
            .width(m.d(STRIP_WIDTH))
            .height(m.d(BLOCK))
            // Parked only: moving, the blocks are not buttons (plan rule 9).
            .then(if (handlers.parked && target != null) Modifier.clickable(role = Role.Button) { handlers.onOpen(target) } else Modifier),
    ) {
        Rule()
        Column(Modifier.padding(horizontal = m.d(18), vertical = m.d(13))) {
            Row(Modifier.height(m.d(18)), verticalAlignment = Alignment.CenterVertically) {
                DashIcon(StripIcons.of(block.icon), block.iconColor, px = 16)
                Spacer(Modifier.width(m.d(8)))
                BasicText(
                    upper(block.kicker),
                    style = DashText.kicker(15f).copy(letterSpacing = 0.12.em),
                    maxLines = 1, overflow = TextOverflow.Clip,
                )
            }
            Spacer(Modifier.height(m.d(6)))
            val maneuver = block.maneuver
            if (maneuver != null) {
                Box(Modifier.height(m.d(44)), contentAlignment = Alignment.CenterStart) {
                    DashIcon(StripIcons.of(maneuver), DashColors.Accent, px = 40)
                }
            } else {
                Row(Modifier.height(m.d(44)), verticalAlignment = Alignment.Bottom) {
                    val style = if (block.italic) DashText.serif(36f, block.valueColor, line = 1.1f, italic = true) else DashText.serif(40f, block.valueColor, line = 1.1f)
                    BasicText(block.value, style = style, maxLines = 1, modifier = Modifier.alignByBaseline())
                    if (block.unit != null) {
                        Spacer(Modifier.width(m.d(6)))
                        BasicText(block.unit, style = DashText.body(18f, DashColors.Muted), maxLines = 1, modifier = Modifier.alignByBaseline())
                    }
                }
            }
            Spacer(Modifier.height(m.d(4)))
            BasicText(block.caption, style = DashText.body(15f, DashColors.Muted, line = 1.33f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun SealView(seal: StripSeal, handlers: StripHandlers, modifier: Modifier = Modifier) {
    val m = LocalDashMetrics.current
    val codes = DashRoute.Diagnostics(DiagnosticsTab.CODES)
    val (icon, color) = when (seal.level) {
        DashLevel.OK -> StripIcons.check to DashColors.Ok
        DashLevel.INFO -> DashIcons.info to DashColors.Accent
        DashLevel.WARNING -> StripIcons.warning to DashColors.Warn
        DashLevel.CRITICAL -> DashIcons.critical to DashColors.Critical
        null -> StripIcons.noData to DashColors.Faint
    }
    Column(
        modifier
            .width(m.d(STRIP_WIDTH))
            .height(m.d(56))
            .then(if (handlers.parked) Modifier.clickable(role = Role.Button) { handlers.onOpen(codes) } else Modifier),
    ) {
        Row(Modifier.padding(horizontal = m.d(18), vertical = m.d(8)), verticalAlignment = Alignment.CenterVertically) {
            DashIcon(icon, color, px = 20)
            Spacer(Modifier.width(m.d(10)))
            Column {
                BasicText(seal.title, style = DashText.body(16f, DashColors.Ink, FontWeight.SemiBold, line = 1.2f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                BasicText(seal.detail, style = DashText.body(15f, DashColors.Muted, line = 1.2f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Abastecer 5: "Abastecimento · quando parar". */
@Composable
private fun RefuelChip(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val m = LocalDashMetrics.current
    val shape = RoundedCornerShape(m.d(16))
    Row(
        modifier
            .width(m.d(164))
            .height(m.d(64))
            .clip(shape)
            .background(DashColors.Raised, shape)
            .border(1.5.dp, DashColors.Accent, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = tr("dash.strip.chip.description") }
            .padding(start = m.d(12), end = m.d(10)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DashIcon(StripIcons.fuel, DashColors.Accent, px = 22)
        Spacer(Modifier.width(m.d(8)))
        Column {
            BasicText(tr("dash.strip.chip.title"), style = DashText.body(15f, DashColors.Ink, FontWeight.SemiBold, line = 1.25f), maxLines = 1)
            BasicText(tr("dash.strip.chip.detail"), style = DashText.body(15f, DashColors.Muted, line = 1.25f), maxLines = 1)
        }
    }
}

/** The microphone (Siri on the iPhone) and Marcar: the two buttons allowed while moving. */
@Composable
private fun StripButtons(handlers: StripHandlers, modifier: Modifier = Modifier) {
    val m = LocalDashMetrics.current
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(m.d(20))) {
        CircleButton(StripIcons.mic, 30, DashColors.Accent, DashColors.Accent, tr("dash.strip.mic"), handlers.onSiri)
        if (handlers.marked) {
            CircleButton(StripIcons.check, 28, DashColors.Ok, DashColors.Ok, tr("dash.strip.marked"), handlers.onMark)
        } else {
            CircleButton(StripIcons.flag, 28, DashColors.Muted, DashColors.Ring, tr("dash.strip.mark"), handlers.onMark)
        }
    }
}

@Composable
private fun CircleButton(icon: ImageVector, iconPx: Int, tint: Color, ring: Color, description: String, onClick: () -> Unit) {
    val m = LocalDashMetrics.current
    Box(
        Modifier
            .size(maxOf(m.d(72), 64.dp))
            .clip(CircleShape)
            .border(1.5.dp, ring, CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { DashIcon(icon, tint, px = iconPx) }
}

// --- Faixa 4 -------------------------------------------------------------------------------

@Composable
private fun AlertHeader(alert: StripAlertView, handlers: StripHandlers) {
    val m = LocalDashMetrics.current
    val target = alert.target
    Row(
        Modifier
            .width(m.d(STRIP_WIDTH))
            .height(m.d(HEADER))
            .background(alert.level.surface)
            .then(if (handlers.parked && target != null) Modifier.clickable(role = Role.Button) { handlers.onOpen(target) } else Modifier)
            .semantics { contentDescription = alert.description }
            .padding(horizontal = m.d(18)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DashIcon(if (alert.level == DashLevel.CRITICAL) DashIcons.critical else StripIcons.warning, alert.level.color, px = 18)
        Spacer(Modifier.width(m.d(8)))
        BasicText(
            upper(tr(if (alert.level == DashLevel.CRITICAL) "dash.strip.alert.critical" else "dash.strip.alert.warning")),
            style = DashText.kicker(15f, alert.level.color), maxLines = 1,
        )
    }
}

@Composable
private fun AlertBody(alert: StripAlertView, handlers: StripHandlers, modifier: Modifier = Modifier) {
    val m = LocalDashMetrics.current
    Column(modifier.width(m.d(STRIP_WIDTH))) {
        Rule(color = alert.level.color)
        Column(Modifier.height(m.d(327)).padding(m.d(18))) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                DashIcon(if (alert.icon == StripIcon.ENGINE) StripIcons.thermometerBold else StripIcons.of(alert.icon), alert.level.color, px = 18)
                Spacer(Modifier.width(m.d(8)))
                BasicText(alert.title, style = DashText.body(17f, alert.level.color, FontWeight.SemiBold, line = 1.3f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (alert.value.isNotEmpty()) {
                val size = when {
                    alert.value.length <= 3 -> 76f
                    alert.value.length == 4 -> 60f
                    else -> 44f
                }
                Row(verticalAlignment = Alignment.Bottom) {
                    BasicText(alert.value, style = DashText.serif(size, line = 1f), maxLines = 1, modifier = Modifier.alignByBaseline())
                    if (alert.unit != null) {
                        Spacer(Modifier.width(m.d(4)))
                        BasicText(alert.unit, style = DashText.body(24f, DashColors.Muted), maxLines = 1, modifier = Modifier.alignByBaseline())
                    }
                }
            }
            BasicText(alert.line, style = DashText.body(17f, DashColors.Ink, line = 1.35f), maxLines = 3, overflow = TextOverflow.Ellipsis)
            alert.note?.let { BasicText(it, style = DashText.body(17f, DashColors.Muted, line = 1.35f), maxLines = 2, overflow = TextOverflow.Ellipsis) }
            if (alert.chart.isNotEmpty()) {
                Spacer(Modifier.height(m.d(14)))
                val present = alert.chart.filterNotNull() + listOfNotNull(alert.reference)
                val lo = present.min()
                val hi = present.max()
                // As the mockup: the latest point near the top, room below for the climb.
                val span = maxOf(hi - lo, 2f)
                LineChart(
                    alert.chart,
                    Modifier.width(m.d(164)).height(m.d(60)),
                    color = alert.level.color,
                    min = lo - span * 0.4f,
                    max = hi + span * 0.1f,
                    references = listOfNotNull(alert.reference),
                    referenceColor = DashColors.ButtonRing,
                )
                Spacer(Modifier.height(m.d(2)))
                Row(Modifier.width(m.d(164)), horizontalArrangement = Arrangement.SpaceBetween) {
                    BasicText(tr("dash.strip.alert.chart.start"), style = DashText.body(15f, DashColors.Muted, line = 1.3f))
                    BasicText(tr("dash.strip.alert.chart.end"), style = DashText.body(15f, DashColors.Muted, line = 1.3f))
                }
            }
        }
        for ((label, value) in alert.rows) {
            Rule()
            Row(
                Modifier.width(m.d(STRIP_WIDTH)).height(m.d(43)).padding(horizontal = m.d(18)),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                BasicText(label, style = DashText.body(16f, DashColors.Muted), maxLines = 1)
                BasicText(value, style = DashText.serif(20f, line = 1.2f), maxLines = 1)
            }
        }
    }
}

// --- Over CarPlay: the toast and the moving badge (Abastecer 5) ----------------------------

/** "Disponível quando o carro parar.": shown a few seconds over CarPlay, beside the strip. */
@Composable
internal fun StripToast(text: String, modifier: Modifier = Modifier) {
    val m = LocalDashMetrics.current
    val shape = RoundedCornerShape(m.d(16))
    Row(
        modifier
            .height(m.d(64))
            .clip(shape)
            .background(DashColors.Panel, shape)
            .border(1.dp, DashColors.Ring, shape)
            .padding(horizontal = m.d(20)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DashIcon(StripIcons.clock, DashColors.Accent, px = 22)
        Spacer(Modifier.width(m.d(12)))
        BasicText(text, style = DashText.body(18f), maxLines = 1)
    }
}

@Composable
internal fun MovingBadge(speedKmh: Double?, modifier: Modifier = Modifier) {
    val text = if (speedKmh != null) tr("dash.strip.badge.moving_speed", "speed" to speedKmh.toInt()) else tr("dash.strip.badge.moving")
    StateBadge(text, modifier, dot = DashColors.Accent)
}

private fun upper(text: String) = text.uppercase(Locale.forLanguageTag("pt-BR"))
