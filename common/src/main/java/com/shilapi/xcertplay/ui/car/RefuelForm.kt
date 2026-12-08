package com.shilapi.xcertplay.ui.car

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.shilapi.xcertplay.obd.insight.FuelType
import com.shilapi.xcertplay.obd.insight.InsightSnapshot
import com.shilapi.xcertplay.obd.insight.Refuel
import com.shilapi.xcertplay.ui.i18n.tr

/**
 * Registers a refuel: litres and amount paid from the pump display, the fuel, whether the tank
 * was filled, and optionally the other fuel's price for the etanol vs gasolina comparison. The
 * odometer is prefilled from the app's estimate; correcting it also calibrates the distance.
 */
@Composable
fun RefuelForm(
    snapshot: InsightSnapshot?,
    onDismiss: () -> Unit,
    onSave: (refuel: Refuel, typedOdometerKm: Double?) -> Unit,
) {
    val lastFuel = snapshot?.refuels?.firstOrNull()?.fuel ?: FuelType.ETANOL
    var fuel by remember { mutableStateOf(lastFuel) }
    var full by remember { mutableStateOf(true) }
    val estimatedOdometer = snapshot?.odometerKm
    val liters = remember { KeypadField("liters", tr("car.refuel.liters"), suffix = "L", range = 1.0..80.0) }
    val total = remember { KeypadField("total", tr("car.refuel.total"), prefix = "R$", range = 1.0..2_000.0) }
    val odometer = remember {
        KeypadField(
            "odometer", tr("car.refuel.odometer"),
            initial = estimatedOdometer?.let { CarFormat.edit(it, 0) }.orEmpty(),
            decimals = false, suffix = "km", optional = true, range = 0.0..999_999.0,
        )
    }
    val other = remember { KeypadField("other", tr("car.refuel.other_price"), prefix = "R$", suffix = "/L", optional = true, range = 1.0..20.0) }
    val perLiter = liters.value?.let { l -> total.value?.takeIf { l > 0 }?.div(l) }
    KeypadForm(
        title = tr("car.refuel.title"),
        fields = listOf(liters, total, odometer, other),
        onDismiss = onDismiss,
        note = listOfNotNull(
            perLiter?.let { tr("car.refuel.per_liter", "value" to CarFormat.money(it)) },
            tr("car.refuel.other_help", "fuel" to CarFormat.fuel(if (fuel == FuelType.ETANOL) FuelType.GASOLINA else FuelType.ETANOL)),
        ).joinToString("\n"),
        onSave = {
            val typed = odometer.value
            // Only a value the driver changed counts as a reading of the dashboard.
            val changed = typed != null && (estimatedOdometer == null || Math.abs(typed - estimatedOdometer) >= 1.0)
            onSave(
                Refuel(
                    atMillis = System.currentTimeMillis(),
                    odometerKm = typed ?: estimatedOdometer,
                    liters = liters.value ?: return@KeypadForm,
                    totalReais = total.value ?: return@KeypadForm,
                    fuel = fuel,
                    fullTank = full,
                    otherFuelPricePerLiter = other.value,
                ),
                if (changed) typed else null,
            )
        },
    ) {
        Text(tr("car.refuel.fuel"), style = MaterialTheme.typography.titleSmall)
        ChoiceChips(
            options = listOf(FuelType.ETANOL to CarFormat.fuel(FuelType.ETANOL), FuelType.GASOLINA to CarFormat.fuel(FuelType.GASOLINA)),
            selected = fuel,
            onSelected = { fuel = it },
        )
        Text(tr("car.refuel.full"), style = MaterialTheme.typography.titleSmall)
        ChoiceChips(
            options = listOf(true to tr("car.refuel.full.yes"), false to tr("car.refuel.full.no")),
            selected = full,
            onSelected = { full = it },
        )
    }
}
