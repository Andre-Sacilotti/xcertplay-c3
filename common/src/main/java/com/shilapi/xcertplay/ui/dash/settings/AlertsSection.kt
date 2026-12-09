package com.shilapi.xcertplay.ui.dash.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.shilapi.xcertplay.obd.insight.InsightSettings
import com.shilapi.xcertplay.obd.insight.LearnedRange
import com.shilapi.xcertplay.ui.car.CarFormat
import com.shilapi.xcertplay.ui.dash.DashColors
import com.shilapi.xcertplay.ui.dash.DashEnv
import com.shilapi.xcertplay.ui.dash.DashText
import com.shilapi.xcertplay.ui.dash.Gap
import com.shilapi.xcertplay.ui.dash.LocalDashMetrics
import com.shilapi.xcertplay.ui.dash.Rule
import com.shilapi.xcertplay.ui.i18n.tr
import kotlin.math.roundToInt

/** The four thresholds and the break reminder of Ajustes 4, in the steps the screen moves them. */
internal data class AlertLimits(
    val coolantWarnC: Int,
    val coolantCriticalC: Int,
    /** Tenths of a volt: 130 is 13,0 V. */
    val chargingWarnDeciVolts: Int,
    val chargingCriticalDeciVolts: Int,
    val breakReminder: Boolean,
) {
    fun applyTo(settings: InsightSettings): InsightSettings = settings.copy(
        thresholds = settings.thresholds.copy(
            coolantWarnC = coolantWarnC.toDouble(),
            coolantCriticalC = coolantCriticalC.toDouble(),
            chargingLowVolts = chargingWarnDeciVolts / 10.0,
            chargingCriticalVolts = chargingCriticalDeciVolts / 10.0,
        ),
        breakReminder = breakReminder,
    )

    companion object {
        fun of(settings: InsightSettings) = AlertLimits(
            coolantWarnC = settings.thresholds.coolantWarnC.roundToInt(),
            coolantCriticalC = settings.thresholds.coolantCriticalC.roundToInt(),
            chargingWarnDeciVolts = (settings.thresholds.chargingLowVolts * 10).roundToInt(),
            chargingCriticalDeciVolts = (settings.thresholds.chargingCriticalVolts * 10).roundToInt(),
            breakReminder = settings.breakReminder,
        )

        /** Where the steppers stop: the warning always stays a step below (or above, for volts) the critical. */
        val COOLANT = 95..125
        val VOLTS = 115..135
    }
}

/** Ajustes 4 with the real settings: every tap is saved through [com.shilapi.xcertplay.car.CarInsightsHost.updateSettings]. */
@Composable
internal fun AlertsSection(env: DashEnv) {
    val insights = env.insights
    val settings = insights?.settings ?: InsightSettings()
    val learned = insights?.snapshot?.coolantLearned
    val engineHours = insights?.snapshot?.engineHours
    // Shown at once; the host publishes the saved settings a moment later.
    var pending by remember { mutableStateOf<AlertLimits?>(null) }
    val saved = AlertLimits.of(settings)
    LaunchedEffect(saved, pending) { if (pending == saved) pending = null }
    AlertsContent(pending ?: saved, learned, engineHours) { next ->
        pending = next
        insights?.let { it.updateSettings(next.applyTo(it.settings)) }
    }
}

@Composable
internal fun AlertsContent(limits: AlertLimits, learned: LearnedRange?, engineHours: Double? = null, onChange: (AlertLimits) -> Unit) {
    val m = LocalDashMetrics.current
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.offset(m.d(312), m.d(120)).width(m.d(640))) {
            Caps(tr("dash.settings.alerts.kicker"))
            Gap(10)
            LimitBlock(
                title = tr("dash.settings.alerts.coolant"),
                note = learned?.let {
                    tr(
                        "dash.settings.alerts.coolant.learned",
                        "hours" to CarFormat.number(it.hours, 0), "low" to CarFormat.number(it.lowC, 0), "high" to CarFormat.number(it.highC, 0),
                    )
                } ?: engineHours?.takeIf { it >= 0.1 }?.let { tr("dash.settings.alerts.coolant.learning_hours", "hours" to CarFormat.number(it, 0)) }
                    ?: tr("dash.settings.alerts.coolant.learning"),
                warn = Stepper(
                    value = "${limits.coolantWarnC} °C",
                    canDown = limits.coolantWarnC > AlertLimits.COOLANT.first,
                    canUp = limits.coolantWarnC < limits.coolantCriticalC - 1,
                    down = { onChange(limits.copy(coolantWarnC = limits.coolantWarnC - 1)) },
                    up = { onChange(limits.copy(coolantWarnC = limits.coolantWarnC + 1)) },
                ),
                critical = Stepper(
                    value = "${limits.coolantCriticalC} °C",
                    canDown = limits.coolantCriticalC > limits.coolantWarnC + 1,
                    canUp = limits.coolantCriticalC < AlertLimits.COOLANT.last,
                    down = { onChange(limits.copy(coolantCriticalC = limits.coolantCriticalC - 1)) },
                    up = { onChange(limits.copy(coolantCriticalC = limits.coolantCriticalC + 1)) },
                ),
            )
            LimitBlock(
                title = tr("dash.settings.alerts.battery"),
                note = tr("dash.settings.alerts.battery.note"),
                warn = Stepper(
                    value = volts(limits.chargingWarnDeciVolts),
                    canDown = limits.chargingWarnDeciVolts > limits.chargingCriticalDeciVolts + 1,
                    canUp = limits.chargingWarnDeciVolts < AlertLimits.VOLTS.last,
                    down = { onChange(limits.copy(chargingWarnDeciVolts = limits.chargingWarnDeciVolts - 1)) },
                    up = { onChange(limits.copy(chargingWarnDeciVolts = limits.chargingWarnDeciVolts + 1)) },
                ),
                critical = Stepper(
                    value = volts(limits.chargingCriticalDeciVolts),
                    canDown = limits.chargingCriticalDeciVolts > AlertLimits.VOLTS.first,
                    canUp = limits.chargingCriticalDeciVolts < limits.chargingWarnDeciVolts - 1,
                    down = { onChange(limits.copy(chargingCriticalDeciVolts = limits.chargingCriticalDeciVolts - 1)) },
                    up = { onChange(limits.copy(chargingCriticalDeciVolts = limits.chargingCriticalDeciVolts + 1)) },
                ),
            )
            Rule()
            Row(
                Modifier.heightIn(min = m.d(72)).padding(top = m.d(8)),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(m.d(40)),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BasicText(tr("dash.settings.alerts.break"), style = DashText.body(18f, DashColors.Ink, FontWeight.SemiBold, line = 1.2f))
                    Spacer(Modifier.width(m.d(16)))
                    DashSwitch(limits.breakReminder, tr("dash.settings.alerts.break.description")) { onChange(limits.copy(breakReminder = it)) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column {
                        BasicText(tr("dash.settings.alerts.limit_sign"), style = DashText.body(18f, DashColors.Ink, FontWeight.SemiBold, line = 1.2f))
                        BasicText(tr("dash.settings.alerts.soon"), style = DashText.body(14f, DashColors.Muted, line = 1.2f))
                    }
                    Spacer(Modifier.width(m.d(16)))
                    // No speed-limit source yet: shown, off and not switchable.
                    DashSwitch(false, tr("dash.settings.alerts.limit_sign.description"), enabled = false) {}
                }
            }
        }
    }
}

private fun volts(deci: Int): String = CarFormat.number(deci / 10.0, 1) + " V"

private class Stepper(val value: String, val canDown: Boolean, val canUp: Boolean, val down: () -> Unit, val up: () -> Unit)

/** One 134 px block of Ajustes 4: the name and its note on the left, ATENÇÃO and CRÍTICO steppers on the right. */
@Composable
private fun LimitBlock(title: String, note: String, warn: Stepper, critical: Stepper) {
    val m = LocalDashMetrics.current
    Rule()
    Row(
        Modifier.fillMaxWidth().heightIn(min = m.d(133)).padding(vertical = m.d(8)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.width(m.d(300))) {
            BasicText(title, style = DashText.body(18f, DashColors.Ink, FontWeight.SemiBold, line = 1.2f))
            Gap(2)
            BasicText(note, style = DashText.body(15f, DashColors.Muted, line = 1.35f))
        }
        Spacer(Modifier.weight(1f))
        Column(verticalArrangement = Arrangement.spacedBy(m.d(6))) {
            StepperRow(tr("dash.settings.alerts.warn"), DashColors.Warn, warn)
            StepperRow(tr("dash.settings.alerts.critical"), DashColors.Critical, critical)
        }
    }
}

@Composable
private fun StepperRow(label: String, color: Color, stepper: Stepper) {
    val m = LocalDashMetrics.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        // The mockup gives the label 62 px and lets "ATENÇÃO" run into the 8 px gap.
        Box(Modifier.width(m.d(62))) { Caps(label, color = color, size = 14f, tracking = 0.1f) }
        Spacer(Modifier.width(m.d(8)))
        StepButton(SettingsIcons.minus, tr("dash.settings.alerts.down", "level" to label), stepper.canDown, stepper.down)
        Spacer(Modifier.width(m.d(8)))
        BasicText(
            stepper.value,
            style = DashText.serif(22f, line = 1.1f, align = TextAlign.Center),
            maxLines = 1,
            overflow = TextOverflow.Visible,
            softWrap = false,
            modifier = Modifier.width(m.d(76)),
        )
        Spacer(Modifier.width(m.d(8)))
        StepButton(SettingsIcons.plus, tr("dash.settings.alerts.up", "level" to label), stepper.canUp, stepper.up)
    }
}
