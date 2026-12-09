package com.shilapi.xcertplay.ui.dash.refuel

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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shilapi.xcertplay.obd.insight.FuelEfficiency
import com.shilapi.xcertplay.ui.car.CarFormat
import com.shilapi.xcertplay.ui.dash.DashColors
import com.shilapi.xcertplay.ui.dash.DashIcon
import com.shilapi.xcertplay.ui.dash.DashText
import com.shilapi.xcertplay.ui.dash.Gap
import com.shilapi.xcertplay.ui.dash.HGap
import com.shilapi.xcertplay.ui.dash.LocalDashMetrics
import com.shilapi.xcertplay.ui.dash.PillButton
import com.shilapi.xcertplay.ui.dash.PillStyle
import com.shilapi.xcertplay.ui.dash.RoundIconButton
import com.shilapi.xcertplay.ui.dash.Rule
import com.shilapi.xcertplay.ui.dash.alerts.AlertIcons
import com.shilapi.xcertplay.ui.dash.alerts.At
import com.shilapi.xcertplay.ui.dash.alerts.CssText
import com.shilapi.xcertplay.ui.dash.alerts.StripedPanel
import com.shilapi.xcertplay.ui.dash.alerts.ValueWithUnit
import com.shilapi.xcertplay.ui.dash.alerts.swallowTouches
import com.shilapi.xcertplay.ui.i18n.tr
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val ptBR = Locale.forLanguageTag("pt-BR")

/**
 * Abastecer 1: the calculator at the pump, a card over the left of CarPlay (24, 24, 600 × 552).
 * Tapping a price opens the big keypad beside it, over CarPlay, with "Pronto".
 */
@Composable
internal fun CalculatorCard(
    state: CalculatorState,
    efficiency: FuelEfficiency,
    station: String?,
    tyres: String?,
    onTyresDone: () -> Unit,
    onClose: () -> Unit,
) {
    val m = LocalDashMetrics.current
    val view = calculatorView(state, efficiency)
    Box(Modifier.fillMaxSize()) {
        StripedPanel(
            Modifier.offset(m.d(24), m.d(24)).size(m.d(600), m.d(552)).swallowTouches(),
            radius = 20,
            background = DashColors.Panel,
        ) {
            Column(Modifier.fillMaxSize().padding(start = m.d(32), top = m.d(28), end = m.d(32))) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    DashIcon(AlertIcons.fuel, DashColors.Muted, px = 20)
                    HGap(10)
                    CssText(
                        tr("dash.refuel.calc.kicker", "place" to (station?.takeIf { it.isNotBlank() } ?: tr("dash.refuel.calc.pump"))).uppercase(ptBR),
                        style = DashText.kicker(15f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.width(m.d(440)),
                    )
                }
                Gap(12)
                if (view.breakEven != null) {
                    CssText(tr("dash.refuel.calc.title"), style = DashText.serif(30f, line = 1.2f), maxLines = 1)
                    Gap(4)
                    CssText(view.breakEven, style = DashText.serif(72f, line = 1f), maxLines = 1)
                } else {
                    CssText(tr("dash.refuel.calc.ask"), style = DashText.serif(30f, line = 1.2f), maxLines = 2)
                }
                Gap(6)
                BasicText(view.ratioLine, style = DashText.body(15f, DashColors.Muted, line = 1.4f), maxLines = 2)
                Gap(18)
                Row(horizontalArrangement = Arrangement.spacedBy(m.d(24))) {
                    for (field in PriceField.entries) {
                        NumberField(
                            label = tr(if (field == PriceField.GASOLINA) "dash.refuel.calc.gasolina" else "dash.refuel.calc.etanol"),
                            value = state.text(field),
                            focused = state.focus == field,
                            onClick = { state.focus(if (state.focus == field) null else field) },
                            widthPx = 252,
                            heightPx = 64,
                            valueSize = 28f,
                            prefix = "R$",
                            background = DashColors.Ground,
                            paddingPx = 16,
                        )
                    }
                }
                view.result?.let { result ->
                    Gap(16)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        DashIcon(RefuelIcons.checkBold, DashColors.Ok, px = 20)
                        HGap(10)
                        BasicText(result, style = DashText.body(17f, line = 1.3f), maxLines = 1)
                    }
                }
                if (tyres != null) {
                    Gap(18)
                    Rule()
                    Row(Modifier.fillMaxWidth().padding(top = m.d(14)), verticalAlignment = Alignment.CenterVertically) {
                        BasicText(tyres, style = DashText.body(17f, DashColors.Muted, line = 1.3f), maxLines = 2, modifier = Modifier.weight(1f))
                        HGap(16)
                        SlimPill(tr("dash.refuel.calc.tyres_done"), RefuelIcons.check, onTyresDone)
                    }
                }
            }
            Box(Modifier.offset(m.d(536), m.d(16))) {
                RoundIconButton(AlertIcons.close, tr("dash.refuel.close"), onClose, px = 64, iconPx = 24)
            }
        }
        state.focus?.let { field ->
            PriceKeypadPanel(
                label = tr(if (field == PriceField.GASOLINA) "dash.refuel.calc.gasolina" else "dash.refuel.calc.etanol"),
                onKey = state::press,
                onDone = { state.focus(null) },
            )
        }
    }
}

/** The keypad beside the calculator (648, 24, 352 × 552), over CarPlay while a price is typed. */
@Composable
private fun PriceKeypadPanel(label: String, onKey: (String) -> Unit, onDone: () -> Unit) {
    val m = LocalDashMetrics.current
    StripedPanel(
        Modifier.offset(m.d(648), m.d(24)).size(m.d(352), m.d(552)).swallowTouches(),
        radius = 20,
        background = DashColors.Panel,
    ) {
        Column(Modifier.fillMaxSize().padding(m.d(20))) {
            BasicText(label, style = DashText.body(15f, DashColors.Muted, line = 1.3f), maxLines = 1, modifier = Modifier.height(m.d(20)))
            Gap(12)
            BigKeypad(onKey, keyWidth = 96, keyHeight = 90, gapX = 10, gapY = 10)
            Gap(16)
            PillButton(tr("dash.refuel.done"), onDone, Modifier.fillMaxWidth(), style = PillStyle.PRIMARY, height = 64, fontSize = 20f)
        }
    }
}

/** Abastecer 2: "Abasteceu no posto?" after an engine stop next to a station (24, 24, 560 × 420). */
@Composable
internal fun AskedCard(question: RefuelQuestion, onYes: () -> Unit, onNo: () -> Unit) {
    val m = LocalDashMetrics.current
    StripedPanel(
        Modifier.offset(m.d(24), m.d(24)).size(m.d(560), m.d(420)).swallowTouches(),
        radius = 20,
        background = DashColors.Panel,
    ) {
        Column(Modifier.fillMaxSize().padding(start = m.d(32), top = m.d(30), end = m.d(32))) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                DashIcon(AlertIcons.fuel, DashColors.Accent, px = 20)
                HGap(10)
                CssText(tr("dash.refuel.asked.kicker").uppercase(ptBR), style = DashText.kicker(15f, DashColors.Accent), maxLines = 1)
            }
            Gap(14)
            val title = when {
                question.station == null -> tr("dash.refuel.asked.title_level")
                question.station.isBlank() -> tr("dash.refuel.asked.title_unnamed")
                else -> tr("dash.refuel.asked.title", "station" to question.station)
            }
            CssText(title, style = DashText.serif(40f, line = 1.12f), maxLines = 3, overflow = TextOverflow.Ellipsis)
            val body = when {
                question.minutes != null && question.stoppedAtMillis != null -> tr(
                    "dash.refuel.asked.body",
                    "minutes" to question.minutes,
                    "time" to SimpleDateFormat("HH:mm", Locale.ROOT).format(Date(question.stoppedAtMillis)),
                )
                question.levelBefore != null && question.levelAfter != null ->
                    tr("dash.refuel.asked.body_level", "before" to question.levelBefore, "after" to question.levelAfter)
                else -> null
            }
            body?.let {
                Gap(10)
                BasicText(it, style = DashText.body(18f, DashColors.Muted, line = 1.35f), maxLines = 2)
            }
            Gap(24)
            Row(horizontalArrangement = Arrangement.spacedBy(m.d(12))) {
                PillButton(tr("dash.refuel.asked.yes"), onYes, style = PillStyle.PRIMARY, fontSize = 22f)
                PillButton(tr("dash.refuel.asked.no"), onNo, fontSize = 22f)
            }
            Gap(16)
            BasicText(tr("dash.refuel.asked.note"), style = DashText.body(15f, DashColors.Muted, line = 1.35f), maxLines = 2)
        }
    }
}

/**
 * Abastecer 3: the form with the big keypad, full screen while parked. Fuel, any two of litres,
 * total and price per litre, "Completou o tanque?", Cancelar and Salvar.
 */
@Composable
internal fun RefuelFormScreen(state: RefuelFormState, onChange: () -> Unit, onCancel: () -> Unit, onSave: () -> Unit) {
    val m = LocalDashMetrics.current
    Box(Modifier.fillMaxSize()) {
        At(40, 28) {
            val station = state.station?.takeIf { it.isNotBlank() }
            CssText(
                (if (station != null) tr("dash.refuel.form.kicker_station", "station" to station) else tr("dash.refuel.form.kicker")).uppercase(ptBR),
                style = DashText.kicker(15f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.width(m.d(480)),
            )
        }
        At(40, 64) {
            Row(horizontalArrangement = Arrangement.spacedBy(m.d(12))) {
                ChoicePill(tr("dash.refuel.fuel.etanol"), state.fuel == DraftFuel.ETANOL, { state.fuel = DraftFuel.ETANOL; onChange() }, 152, DashColors.Ethanol)
                ChoicePill(tr("dash.refuel.fuel.gasolina"), state.fuel == DraftFuel.GASOLINA, { state.fuel = DraftFuel.GASOLINA; onChange() }, 152, DashColors.Gasoline)
                ChoicePill(tr("dash.refuel.fuel.other"), state.fuel == DraftFuel.OUTRO, { state.fuel = DraftFuel.OUTRO; onChange() }, 152)
            }
        }
        At(40, 156) {
            Row(horizontalArrangement = Arrangement.spacedBy(m.d(12))) {
                for (field in RefuelField.entries) {
                    val computed = state.computed == field
                    NumberField(
                        label = tr(
                            when (field) {
                                RefuelField.LITERS -> "dash.refuel.form.liters"
                                RefuelField.TOTAL -> "dash.refuel.form.total"
                                RefuelField.PER_LITER -> "dash.refuel.form.per_liter"
                            },
                        ),
                        value = state.display(field),
                        focused = state.focus == field,
                        onClick = { state.focus = field; onChange() },
                        widthPx = 152,
                        heightPx = 72,
                        valueSize = 30f,
                        suffix = if (computed) tr("dash.refuel.form.calc") else null,
                        valueColor = if (computed) DashColors.Muted else DashColors.Ink,
                        valueWidthPx = if (computed) 70 else 110,
                    )
                }
            }
        }
        At(40, 274) {
            Column {
                BasicText(tr("dash.refuel.form.full_question"), style = DashText.body(17f, DashColors.Muted, line = 1.3f))
                Gap(8)
                Row(horizontalArrangement = Arrangement.spacedBy(m.d(12))) {
                    ChoicePill(tr("dash.refuel.form.full_yes"), state.full, { state.full = true; onChange() }, 234)
                    ChoicePill(tr("dash.refuel.form.full_no"), !state.full, { state.full = false; onChange() }, 234)
                }
            }
        }
        At(40, 396) {
            BasicText(tr("dash.refuel.form.note"), style = DashText.body(16f, DashColors.Muted, line = 1.35f), modifier = Modifier.width(m.d(480)))
        }
        // The mockup's Cancelar pads 20 px, the kit's ghost pill 12: start 8 px in.
        At(48, 440) {
            PillButton(tr("dash.refuel.form.cancel"), onCancel, style = PillStyle.GHOST, height = 64, fontSize = 20f)
        }
        At(548, 28) {
            BigKeypad({ key -> state.press(key); onChange() })
        }
        At(684, 440) {
            PillButton(
                tr("dash.refuel.form.save"), onSave,
                style = PillStyle.PRIMARY, icon = RefuelIcons.check, enabled = state.canSave, minWidth = 300, fontSize = 22f,
            )
        }
    }
}

/** Abastecer 4: saved, the previous tank measured and the etanol × gasolina verdict. */
@Composable
internal fun SavedScreen(model: SavedModel, onDone: () -> Unit) {
    val m = LocalDashMetrics.current
    Box(Modifier.fillMaxSize()) {
        At(72, 36) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                DashIcon(RefuelIcons.checkBold, DashColors.Ok, px = 22)
                HGap(10)
                CssText(model.kicker.uppercase(ptBR), style = DashText.kicker(16f, DashColors.Ok), maxLines = 1)
            }
        }
        At(72, 66) {
            CssText(model.headline, style = DashText.serif(52f, line = 1.1f), maxLines = 1)
        }
        SavedCard(72) {
            when (val tank = model.tank) {
                is TankCardModel.Measured -> {
                    CssText(tank.kicker.uppercase(ptBR), style = DashText.kicker(15f), maxLines = 1)
                    Gap(12)
                    ValueWithUnit(tank.kmPerLiter, tr("dash.refuel.saved.km_per_liter"), valueSize = 64f, unitSize = 22f, unitSerif = false, unitGap = 8)
                    Gap(12)
                    BasicText(tank.line, style = DashText.body(17f, line = 1.35f), maxLines = 2)
                    tank.note?.let {
                        Gap(10)
                        BasicText(it, style = DashText.body(15f, DashColors.Muted, line = 1.35f), maxLines = 3)
                    }
                }
                is TankCardModel.Message -> {
                    CssText(tank.kicker.uppercase(ptBR), style = DashText.kicker(15f), maxLines = 1)
                    Gap(12)
                    CssText(tank.title, style = DashText.serif(40f, line = 1.1f), maxLines = 2)
                    Gap(10)
                    BasicText(tank.body, style = DashText.body(17f, line = 1.35f), maxLines = 4)
                }
            }
        }
        SavedCard(532) {
            CssText(tr("dash.refuel.saved.verdict_kicker").uppercase(ptBR), style = DashText.kicker(15f), maxLines = 1)
            Gap(12)
            when (val verdict = model.verdict) {
                is VerdictModel.Verdict -> {
                    CssText(verdict.title, style = DashText.serif(if (verdict.title.length <= 18) 40f else 34f, line = 1.1f), maxLines = 1)
                    Gap(10)
                    BasicText(verdict.body, style = DashText.body(17f, line = 1.35f), maxLines = 3)
                    Gap(14)
                    CostBars(verdict)
                }
                is VerdictModel.Message -> {
                    CssText(verdict.title, style = DashText.serif(40f, line = 1.1f), maxLines = 2)
                    Gap(10)
                    BasicText(verdict.body, style = DashText.body(17f, line = 1.35f), maxLines = 4)
                }
            }
        }
        model.tip?.let { tip ->
            At(72, 452) {
                Row(Modifier.width(m.d(700))) {
                    DashIcon(RefuelIcons.info, DashColors.Accent, px = 22, modifier = Modifier.padding(top = m.d(2)))
                    HGap(12)
                    BasicText(tip, style = DashText.body(18f, line = 1.35f))
                }
            }
        }
        At(780, 440) {
            PillButton(tr("dash.refuel.saved.done"), onDone, style = PillStyle.PRIMARY, minWidth = 172, fontSize = 22f)
        }
    }
}

@Composable
private fun SavedCard(x: Int, content: @Composable () -> Unit) {
    val m = LocalDashMetrics.current
    val shape = RoundedCornerShape(m.d(20))
    Column(
        Modifier
            .offset(m.d(x), m.d(152))
            .size(m.d(420), m.d(270))
            .background(DashColors.Panel, shape)
            .border(1.dp, DashColors.Ring, shape)
            .padding(start = m.d(29), top = m.d(27), end = m.d(29)), // 28 / 26 inside the 1 px ring
    ) { content() }
}

/** Etanol and gasolina per 100 km: the dearer one 138 px long (126 when estimated), in the series colours. */
@Composable
private fun CostBars(verdict: VerdictModel.Verdict) {
    val m = LocalDashMetrics.current
    val longest = maxOf(verdict.etanolCost, verdict.gasolinaCost)
    val tilde = if (verdict.estimated) "~" else ""
    // "~" widens the cost by a character; shorten the bars so "/100 km" still fits the card.
    val barPx = if (verdict.estimated) 126 else 138
    Column(verticalArrangement = Arrangement.spacedBy(m.d(8))) {
        for ((label, cost, color) in listOf(
            Triple(tr("dash.refuel.fuel.etanol"), verdict.etanolCost, DashColors.Ethanol),
            Triple(tr("dash.refuel.fuel.gasolina"), verdict.gasolinaCost, DashColors.Gasoline),
        )) {
            Row(Modifier.height(m.d(24)), verticalAlignment = Alignment.CenterVertically) {
                BasicText(label, style = DashText.body(15f, DashColors.Muted, line = 1.2f), maxLines = 1, modifier = Modifier.width(m.d(76)))
                HGap(10)
                Box(
                    Modifier
                        .width(m.d((barPx * cost / longest).toFloat()))
                        .height(m.d(10))
                        .background(color, RoundedCornerShape(topEnd = m.d(4), bottomEnd = m.d(4))),
                )
                HGap(10)
                BasicText(
                    tr("dash.refuel.saved.per_100", "value" to tilde + CarFormat.money(cost)),
                    style = DashText.style(15f, com.shilapi.xcertplay.ui.dash.DashFonts.Inter, DashColors.Ink, FontWeight.Normal, 1.2f, m = m)
                        .copy(fontFeatureSettings = "tnum, lnum"),
                    maxLines = 1,
                )
            }
        }
    }
}
