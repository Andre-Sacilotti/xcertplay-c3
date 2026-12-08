package com.shilapi.xcertplay.ui.car

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.obd.insight.InsightSnapshot
import com.shilapi.xcertplay.obd.insight.MaintenanceItem
import com.shilapi.xcertplay.obd.insight.MaintenanceStatus
import com.shilapi.xcertplay.ui.components.HelpText
import com.shilapi.xcertplay.ui.components.ListRow
import com.shilapi.xcertplay.ui.components.SectionHeader
import com.shilapi.xcertplay.ui.components.SettingsGroup
import com.shilapi.xcertplay.ui.i18n.tr

/**
 * Settings page "Manutenção": the odometer (typed from the dashboard; the app keeps counting from
 * there and corrects its own distance) and the service items with what is left until each.
 */
@Composable
fun MaintenanceSettings(
    snapshot: InsightSnapshot?,
    onSetOdometer: (Double) -> Unit,
    onDone: (id: String, atKm: Double?) -> Unit,
    onUpdateItem: (MaintenanceItem) -> Unit,
) {
    var editingOdometer by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<MaintenanceItem?>(null) }
    val odometer = snapshot?.odometerKm

    SectionHeader(tr("car.section.odometer"))
    SettingsGroup {
        row {
            ListRow(
                headline = odometer?.let { CarFormat.number(it, 0) + " km" } ?: tr("car.odometer.unknown"),
                support = tr("car.odometer.support"),
                leadingIcon = R.drawable.ic_ms_speed,
                onClick = { editingOdometer = true },
            )
        }
        snapshot?.speedCorrection?.takeIf { Math.abs(it - 1.0) >= 0.001 }?.let { correction ->
            row { HelpText(tr("car.odometer.correction", "value" to CarFormat.number((correction - 1) * 100, 1))) }
        }
    }

    SectionHeader(tr("car.section.maintenance"))
    SettingsGroup {
        snapshot?.maintenance.orEmpty().forEach { status ->
            row {
                ListRow(
                    headline = status.item.name,
                    support = maintenanceText(status),
                    leadingIcon = if (status.due) R.drawable.ic_ms_warning_fill else R.drawable.ic_ms_build,
                    onClick = { editing = status.item },
                )
            }
        }
        row { HelpText(tr("car.maintenance.help")) }
    }

    if (editingOdometer) {
        val field = remember {
            KeypadField(
                "odometer", tr("car.refuel.odometer"), initial = odometer?.let { CarFormat.edit(it, 0) }.orEmpty(),
                decimals = false, suffix = "km", range = 0.0..999_999.0,
            )
        }
        KeypadForm(
            title = tr("car.odometer.title"),
            fields = listOf(field),
            note = tr("car.odometer.note"),
            onDismiss = { editingOdometer = false },
            onSave = {
                field.value?.let(onSetOdometer)
                editingOdometer = false
            },
        )
    }

    editing?.let { item ->
        val doneAt = remember(item.id) {
            KeypadField(
                "done", tr("car.maintenance.done_at"), initial = (item.lastDoneKm ?: odometer)?.let { CarFormat.edit(it, 0) }.orEmpty(),
                decimals = false, suffix = "km", optional = true, range = 0.0..999_999.0,
            )
        }
        val interval = remember(item.id) {
            KeypadField(
                "interval", tr("car.maintenance.interval"), initial = item.intervalKm?.let { CarFormat.edit(it, 0) }.orEmpty(),
                decimals = false, suffix = "km", optional = true, range = 500.0..200_000.0,
            )
        }
        KeypadForm(
            title = item.name,
            fields = listOf(doneAt, interval),
            saveLabel = tr("car.maintenance.save"),
            note = tr("car.maintenance.note") + (item.intervalMonths?.let { "\n" + tr("car.maintenance.months", "value" to it) } ?: ""),
            onDismiss = { editing = null },
            onSave = {
                val km = interval.value
                if (km != item.intervalKm) onUpdateItem(item.copy(intervalKm = km))
                onDone(item.id, doneAt.value)
                editing = null
            },
        ) {
            Text(
                item.lastDoneMillis?.let { tr("car.maintenance.last", "date" to CarFormat.date(it)) } ?: tr("car.maintenance.never"),
                style = MaterialTheme.typography.bodyLarge,
            )
        }
    }
}

internal fun maintenanceText(status: MaintenanceStatus): String {
    val parts = buildList {
        status.remainingKm?.let { km ->
            add(if (km >= 0) tr("car.maintenance.left_km", "value" to CarFormat.number(km, 0)) else tr("car.maintenance.over_km", "value" to CarFormat.number(-km, 0)))
        }
        status.remainingDays?.let { days ->
            add(if (days >= 0) tr("car.maintenance.left_days", "value" to days) else tr("car.maintenance.over_days", "value" to -days))
        }
    }
    return if (parts.isEmpty()) tr("car.maintenance.never") else parts.joinToString(" · ")
}
