package com.shilapi.xcertplay.ui.dash.refuel

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.shilapi.xcertplay.obd.insight.FuelEfficiency
import com.shilapi.xcertplay.obd.insight.FuelType
import com.shilapi.xcertplay.obd.insight.Refuel
import com.shilapi.xcertplay.obd.insight.TankInterval
import com.shilapi.xcertplay.ui.dash.DashColors
import com.shilapi.xcertplay.ui.dash.DashEnv
import com.shilapi.xcertplay.ui.dash.DashIcon
import com.shilapi.xcertplay.ui.dash.DashPreviewGroup
import com.shilapi.xcertplay.ui.dash.DashText
import com.shilapi.xcertplay.ui.dash.HGap
import com.shilapi.xcertplay.ui.dash.LocalDashMetrics
import com.shilapi.xcertplay.ui.dash.VerticalRule
import com.shilapi.xcertplay.ui.dash.alerts.AlertIcons
import com.shilapi.xcertplay.ui.dash.alerts.CarPlayPlaceholder
import com.shilapi.xcertplay.ui.dash.alerts.OverCarPlay
import com.shilapi.xcertplay.ui.dash.alerts.OverlayToast
import com.shilapi.xcertplay.ui.i18n.tr
import java.util.Calendar

/** The mockups' numbers: R$ 6,29 gasolina, R$ 4,19 etanol, 11,9 and 8,4 km/L measured over 10 tanks. */
internal object RefuelSamples {
    const val STATION = "Auto Posto Norte-Sul"

    val measured = FuelEfficiency(
        gasolinaKmPerLiter = 11.89,
        gasolinaTanks = 5,
        etanolKmPerLiter = 8.397,
        etanolTanks = 5,
        ratio = 8.397 / 11.89,
        ratioMeasured = true,
        gasolinaPricePerLiter = 6.29,
        etanolPricePerLiter = 4.19,
    )

    fun refuel(now: Long, full: Boolean = true, otherPrice: Double? = 6.29) =
        Refuel(now, 48_210.0, 40.6, 170.11, FuelType.ETANOL, full, otherPrice, STATION)

    fun interval(now: Long) = TankInterval(
        startMillis = now - 18 * 86_400_000L,
        endMillis = now,
        distanceKm = 498.0,
        liters = 41.8,
        costReais = 262.92,
        fuel = FuelType.GASOLINA,
        fuelShare = 1.0,
        kmPerLiter = 498.0 / 41.8,
        estimatedKmPerLiter = 12.4,
        counted = true,
    )

    fun earlier(now: Long) = Refuel(now - 18 * 86_400_000L, 47_712.0, 38.2, 240.28, FuelType.GASOLINA, true)

    /** 18:14 today, the mockup's stop. */
    fun stopTime(): Long = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 18)
        set(Calendar.MINUTE, 14)
    }.timeInMillis
}

/** `--es dash_preview refuel.calculator|refuel.calculator.keypad|refuel.asked|refuel.form|refuel.saved|refuel.saved.first|refuel.saved.partial|refuel.chip`. */
object RefuelPreviews : DashPreviewGroup {
    override val names: List<String> = listOf(
        "refuel.calculator",
        "refuel.calculator.keypad",
        "refuel.asked",
        "refuel.form",
        "refuel.saved",
        "refuel.saved.first",
        "refuel.saved.partial",
        "refuel.chip",
    )

    @Composable
    override fun Content(name: String, env: DashEnv) {
        val now = remember { System.currentTimeMillis() }
        val s = RefuelSamples
        when (name) {
            "refuel.calculator", "refuel.calculator.keypad" -> OverCarPlay(labelBottomEnd = true) {
                val state = remember(name) {
                    CalculatorState(6.29, 4.19).also { if (name.endsWith("keypad")) it.focus(PriceField.ETANOL) }
                }
                CalculatorCard(state, s.measured, s.STATION, tyres = tr("dash.refuel.calc.tyres_days", "days" to 34), onTyresDone = {}, onClose = {})
            }
            "refuel.asked" -> OverCarPlay(labelBottomEnd = true) {
                AskedCard(RefuelQuestion(s.STATION, minutes = 7, stoppedAtMillis = s.stopTime()), onYes = {}, onNo = {})
            }
            "refuel.form" -> {
                val state = remember {
                    RefuelFormState(
                        RefuelDraft(
                            fuel = DraftFuel.ETANOL,
                            liters = "40,6",
                            total = "170,11",
                            sources = listOf(RefuelField.LITERS, RefuelField.TOTAL),
                            full = true,
                            focus = RefuelField.TOTAL,
                            station = s.STATION,
                        ),
                    )
                }
                RefuelFormScreen(state, onChange = {}, onCancel = {}, onSave = {})
            }
            "refuel.saved" -> SavedScreen(savedModel(s.refuel(now), s.interval(now), s.earlier(now), s.measured), onDone = {})
            "refuel.saved.first" -> SavedScreen(savedModel(s.refuel(now), null, null, FuelEfficiency()), onDone = {})
            "refuel.saved.partial" -> SavedScreen(
                savedModel(s.refuel(now, full = false, otherPrice = null), null, s.earlier(now), s.measured),
                onDone = {},
            )
            "refuel.chip" -> ChipPreview()
        }
    }
}

/** Abastecer 5 as the strip group will show it: the strip (a stand-in here) and the toast over CarPlay. */
@Composable
private fun ChipPreview() {
    val m = LocalDashMetrics.current
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().padding(start = m.d(200))) { CarPlayPlaceholder(widthPx = 824) }
        // Stand-in for the strip group's chip, only so the preview reads like the mockup.
        Box(Modifier.width(m.d(200)).fillMaxHeight().background(DashColors.Ground))
        VerticalRule(Modifier.offset(m.d(199)).fillMaxHeight())
        val shape = RoundedCornerShape(m.d(16))
        Row(
            Modifier
                .offset(m.d(18), m.d(428))
                .size(m.d(164), m.d(64))
                .background(DashColors.Raised, shape)
                .border(1.dp, DashColors.Accent, shape)
                .padding(start = m.d(12), end = m.d(10)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DashIcon(AlertIcons.fuel, DashColors.Accent, px = 22)
            HGap(8)
            Column {
                BasicText("Abastecimento", style = DashText.body(15f, DashColors.Ink, FontWeight.SemiBold, line = 1.25f), maxLines = 1)
                BasicText("quando parar", style = DashText.body(15f, DashColors.Muted, line = 1.25f), maxLines = 1)
            }
        }
        OverlayToast(tr("dash.refuel.when_parked"), leftPx = 216)
    }
}
