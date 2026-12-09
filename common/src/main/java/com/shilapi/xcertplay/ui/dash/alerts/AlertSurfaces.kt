package com.shilapi.xcertplay.ui.dash.alerts

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.shilapi.xcertplay.obd.insight.AlertLevel
import com.shilapi.xcertplay.ui.dash.DashColors
import com.shilapi.xcertplay.ui.dash.DashIcon
import com.shilapi.xcertplay.ui.dash.DashText
import com.shilapi.xcertplay.ui.dash.Gap
import com.shilapi.xcertplay.ui.dash.HGap
import com.shilapi.xcertplay.ui.dash.LocalDashMetrics
import com.shilapi.xcertplay.ui.dash.PillButton
import com.shilapi.xcertplay.ui.dash.PillStyle
import com.shilapi.xcertplay.ui.dash.RoundIconButton
import com.shilapi.xcertplay.ui.dash.VerticalRule
import com.shilapi.xcertplay.ui.i18n.tr
import java.util.Locale

private val ptBR = Locale.forLanguageTag("pt-BR")

/**
 * Alerta 1, 2 and 4: the banner at the top edge of CarPlay (24, 20, 976 px wide). Info and
 * Atenção carry a 6 px stripe in their colour; Crítico a 2 px coral ring all round. 96 px tall
 * with one line, 112 px with the [AlertView.subline].
 */
@Composable
internal fun AlertBanner(view: AlertView, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val m = LocalDashMetrics.current
    val critical = view.level == AlertLevel.CRITICAL
    val color = levelColor(view.level)
    StripedPanel(
        modifier
            .offset(m.d(24), m.d(20))
            .size(m.d(976), m.d(if (view.subline != null) 112 else 96))
            .swallowTouches()
            .semantics(mergeDescendants = true) {},
        radius = 18,
        background = levelSurface(view.level),
        ring = if (critical) DashColors.Critical else DashColors.Ring,
        ringPx = if (critical) 2 else 1,
        stripe = if (critical) null else color,
    ) {
        Row(
            Modifier.fillMaxSize().padding(start = m.d(22), end = m.d(12)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DashIcon(AlertIcons.of(view.level), color, px = 32)
            HGap(18)
            Column(Modifier.weight(1f)) {
                CssText(view.bannerKicker.uppercase(ptBR), style = DashText.kicker(14f, color), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Gap(4)
                BasicText(
                    view.sentence,
                    style = DashText.body(24f, DashColors.Ink, FontWeight.SemiBold, line = 1.25f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                view.subline?.let {
                    Gap(2)
                    BasicText(it, style = DashText.body(16f, DashColors.Muted, line = 1.3f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            view.number?.let {
                HGap(18)
                CssText(it, style = DashText.serif(46f, line = 1f), maxLines = 1)
            }
            HGap(18)
            RoundIconButton(
                AlertIcons.close,
                tr(if (critical) "dash.alerts.collapse" else "dash.alerts.dismiss"),
                onClose,
                px = 72,
                iconPx = 26,
            )
        }
    }
}

/**
 * Alerta 3: a warning explained, over the left of CarPlay while parked (24, 24, 600 × 552): the
 * kicker, the sentence, the number with what is normal, the recent chart, the advice, Entendi
 * and one link.
 */
@Composable
internal fun AlertCard(view: AlertView, onGotIt: () -> Unit, onLink: (AlertLink) -> Unit, modifier: Modifier = Modifier) {
    val m = LocalDashMetrics.current
    val color = levelColor(view.level)
    StripedPanel(
        modifier.offset(m.d(24), m.d(24)).size(m.d(600), m.d(552)).swallowTouches(),
        radius = 20,
        background = DashColors.Panel,
        stripe = color,
        stripeSide = StripeSide.TOP,
        stripePx = 4,
    ) {
        Column(Modifier.fillMaxSize().padding(start = m.d(32), top = m.d(26), end = m.d(32))) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                DashIcon(view.cardIcon, color, px = 22)
                HGap(10)
                CssText(view.cardKicker.uppercase(ptBR), style = DashText.kicker(15f, color), maxLines = 1)
            }
            Gap(10)
            CssText(view.title, style = DashText.serif(36f, line = 1.15f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (view.value != null || view.valueNote != null) {
                Gap(14)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    view.value?.let { value ->
                        ValueWithUnit(value, view.unit, valueSize = 72f, unitSize = 24f, unitSerif = false)
                        HGap(22)
                    }
                    view.valueNote?.let { BasicText(it, style = DashText.body(17f, DashColors.Muted, line = 1.35f), maxLines = 3) }
                }
            }
            view.chart?.let { chart ->
                Gap(14)
                ThresholdChart(
                    chart.values, chart.color, Modifier.width(m.d(530)).height(m.d(56)),
                    band = chart.band, references = chart.references.takeIf { chart.band == null }.orEmpty(),
                )
                // 2 px plus the 4 px descender gap under the mockup's inline SVG.
                Row(Modifier.width(m.d(534)).padding(top = m.d(6)), horizontalArrangement = Arrangement.SpaceBetween) {
                    BasicText(chart.caption, style = DashText.body(15f, DashColors.Muted, line = 1.35f), maxLines = 1)
                    BasicText(tr("dash.alerts.now"), style = DashText.body(15f, DashColors.Muted, line = 1.35f), maxLines = 1)
                }
            }
            view.advice?.let {
                Gap(14)
                BasicText(it, style = DashText.body(18f, DashColors.Ink, line = 1.4f), maxLines = 4, overflow = TextOverflow.Ellipsis)
            }
            Gap(20)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(m.d(14))) {
                PillButton(tr("dash.alerts.got_it"), onGotIt, style = PillStyle.PRIMARY, minWidth = 180, fontSize = 22f)
                view.link?.let { link ->
                    PillButton(linkLabel(link), { onLink(link) }, style = PillStyle.GHOST, fontSize = 19f)
                }
            }
        }
    }
}

internal fun linkLabel(link: AlertLink): String = tr(
    when (link) {
        AlertLink.BATTERY_HISTORY -> "dash.alerts.link.battery"
        AlertLink.ENGINE_LIVE -> "dash.alerts.link.engine"
        AlertLink.DIAGNOSTICS -> "dash.alerts.link.diagnostics"
        AlertLink.CALCULATOR -> "dash.alerts.link.calculator"
    },
)

/** A Fraunces number with its unit on the same baseline; the unit in Inter or Fraunces, muted. */
@Composable
internal fun ValueWithUnit(
    value: String,
    unit: String?,
    valueSize: Float,
    unitSize: Float,
    unitSerif: Boolean,
    unitGap: Int = 6,
    line: Float = 1f,
    tracking: Float = 0f,
) {
    val m = LocalDashMetrics.current
    Row {
        CssText(
            value,
            style = DashText.serif(valueSize, line = line).let { if (tracking != 0f) it.copy(letterSpacing = tracking.em) else it },
            maxLines = 1,
            modifier = Modifier.alignByBaseline(),
        )
        if (unit != null) {
            Box(Modifier.width(m.d(unitGap)))
            CssText(
                unit,
                style = if (unitSerif) DashText.serif(unitSize, DashColors.Muted, line = line) else DashText.body(unitSize, DashColors.Muted, line = 1.2f),
                maxLines = 1,
                modifier = Modifier.alignByBaseline(),
            )
        }
    }
}

/**
 * Alerta 5: a critical alert while parked, full screen. The number, the sentence, the hold rule
 * and the chart on the left; "O que fazer" with three steps and Entendi on the right.
 */
@Composable
internal fun CriticalScreen(view: AlertView, onGotIt: () -> Unit) {
    val m = LocalDashMetrics.current
    val coral = DashColors.Critical
    Box(Modifier.fillMaxSize().semantics { contentDescription = view.cardKicker }) {
        At(72, 52) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                DashIcon(AlertIcons.critical, coral, px = 24)
                HGap(10)
                CssText(view.cardKicker.uppercase(ptBR), style = DashText.kicker(16f, coral), maxLines = 1)
            }
        }
        Column(Modifier.offset(m.d(72), m.d(86)).width(m.d(500))) {
            if (view.value != null) {
                ValueWithUnit(view.value, view.unit, valueSize = 150f, unitSize = 56f, unitSerif = true, unitGap = 8, line = 0.95f, tracking = -0.02f)
                Gap(10)
            }
            CssText(view.title, style = DashText.serif(40f, line = 1.12f), maxLines = 3)
            view.holdRule?.let {
                Gap(10)
                BasicText(it, style = DashText.body(18f, DashColors.Muted, line = 1.35f), maxLines = 2)
            }
            view.chart?.let { chart ->
                Gap(34)
                ThresholdChart(chart.values, chart.color, Modifier.width(m.d(480)).height(m.d(80)), band = null, references = chart.references)
                // 4 px plus the 4 px descender gap under the mockup's inline SVG.
                Row(Modifier.width(m.d(480)).padding(top = m.d(8)), horizontalArrangement = Arrangement.SpaceBetween) {
                    BasicText(chart.caption, style = DashText.body(15f, DashColors.Muted, line = 1.35f), maxLines = 1)
                    BasicText(tr("dash.alerts.now"), style = DashText.body(15f, DashColors.Muted, line = 1.35f), maxLines = 1)
                }
            }
        }
        VerticalRule(Modifier.offset(m.d(616), m.d(96)).height(m.d(400)))
        Column(Modifier.offset(m.d(648), m.d(96)).width(m.d(328))) {
            CssText(tr("dash.alerts.what_to_do").uppercase(ptBR), style = DashText.kicker(15f), maxLines = 1)
            Gap(12)
            view.steps.take(3).forEachIndexed { index, step ->
                Box(Modifier.fillMaxWidth().height(1.dp).background(DashColors.Rule))
                Row(Modifier.fillMaxWidth().padding(vertical = m.d(12))) {
                    CssText("${index + 1}", style = DashText.serif(26f, coral, line = 1.1f), modifier = Modifier.width(m.d(22)))
                    HGap(16)
                    BasicText(step, style = DashText.body(19f, DashColors.Ink, line = 1.35f))
                }
            }
        }
        At(648, 440) {
            PillButton(tr("dash.alerts.got_it"), onGotIt, style = PillStyle.PRIMARY, minWidth = 200, fontSize = 22f)
        }
    }
}

/**
 * A one-line note over CarPlay ("Disponível quando o carro parar."): 64 px, the panel colour, a
 * lavender clock. [leftPx] is 216 beside the strip, 24 without it.
 */
@Composable
internal fun OverlayToast(text: String, leftPx: Int, topPx: Int = 428) {
    val m = LocalDashMetrics.current
    val shape = RoundedCornerShape(m.d(16))
    Row(
        Modifier
            .offset(m.d(leftPx), m.d(topPx))
            .height(m.d(64))
            .swallowTouches()
            .background(DashColors.Panel, shape)
            .border(1.dp, DashColors.Ring, shape)
            .padding(horizontal = m.d(20)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DashIcon(AlertIcons.clock, DashColors.Accent, px = 22)
        HGap(12)
        BasicText(text, style = DashText.body(18f, DashColors.Ink, line = 1.3f), maxLines = 1)
    }
}
