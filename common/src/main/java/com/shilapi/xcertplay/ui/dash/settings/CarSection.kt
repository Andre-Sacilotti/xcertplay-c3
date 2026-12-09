package com.shilapi.xcertplay.ui.dash.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.shilapi.xcertplay.obd.insight.InsightSettings
import com.shilapi.xcertplay.obd.insight.MaintenanceItem
import com.shilapi.xcertplay.obd.insight.MaintenanceStatus
import com.shilapi.xcertplay.ui.car.CarFormat
import com.shilapi.xcertplay.ui.dash.BigNumber
import com.shilapi.xcertplay.ui.dash.DashColors
import com.shilapi.xcertplay.ui.dash.DashEnv
import com.shilapi.xcertplay.ui.dash.DashText
import com.shilapi.xcertplay.ui.dash.Gap
import com.shilapi.xcertplay.ui.dash.LocalDashMetrics
import com.shilapi.xcertplay.ui.dash.PillStyle
import com.shilapi.xcertplay.ui.dash.Rule
import com.shilapi.xcertplay.ui.i18n.tr
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** The Carro section: the odometer, the car's fixed numbers and the maintenance list. */
internal data class CarUi(
    val odometerKm: Double?,
    /** How much the app corrects the OBD distance, in %; null when it does not. */
    val correctionPercent: Double?,
    val tankLiters: Double,
    val gasolineEthanolPercent: Int,
    val displacementLiters: Double,
    val maintenance: List<MaintenanceRow>,
)

internal enum class RowTone { NORMAL, SOON, DUE, NEVER, DONE }

internal data class MaintenanceRow(val id: String, val name: String, val status: String, val tone: RowTone, val editable: Boolean)

internal class CarCallbacks(
    val editOdometer: () -> Unit = {},
    val done: (String) -> Unit = {},
    val undo: (String) -> Unit = {},
    val edit: (String) -> Unit = {},
)

/** Carro with the real data: odometer and maintenance through [com.shilapi.xcertplay.car.CarInsightsHost]. */
@Composable
internal fun CarSection(env: DashEnv) {
    val insights = env.insights
    val snapshot = insights?.snapshot
    val settings = insights?.settings ?: InsightSettings()
    var editingOdometer by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<String?>(null) }
    // "Feito" can be undone for a few seconds: the item as it was before.
    val undo = remember { mutableStateMapOf<String, MaintenanceItem>() }
    LaunchedEffect(undo.keys.toSet()) {
        if (undo.isEmpty()) return@LaunchedEffect
        kotlinx.coroutines.delay(UNDO_MILLIS)
        undo.clear()
    }
    val statuses = snapshot?.maintenance.orEmpty()
    val ui = CarUi(
        odometerKm = snapshot?.odometerKm,
        correctionPercent = snapshot?.speedCorrection?.takeIf { abs(it - 1.0) >= 0.001 }?.let { (it - 1.0) * 100 },
        tankLiters = settings.spec.tankLiters,
        gasolineEthanolPercent = (settings.spec.gasolineEthanolFraction * 100).roundToInt(),
        displacementLiters = settings.spec.displacementLiters,
        maintenance = statuses.map { maintenanceRow(it, justDone = it.item.id in undo) },
    )
    Box(Modifier.fillMaxSize()) {
        CarContent(
            ui,
            CarCallbacks(
                editOdometer = { editingOdometer = true },
                done = { id ->
                    statuses.firstOrNull { it.item.id == id }?.let { undo[id] = it.item }
                    insights?.markMaintenanceDone(id, null)
                },
                undo = { id -> undo.remove(id)?.let { insights?.updateMaintenanceItem(it) } },
                edit = { editing = it },
            ),
        )
        if (editingOdometer) {
            OdometerSheet(ui.odometerKm, onCancel = { editingOdometer = false }) { km ->
                insights?.setOdometer(km)
                editingOdometer = false
            }
        }
        statuses.firstOrNull { it.item.id == editing }?.let { status ->
            MaintenanceSheet(status.item, ui.odometerKm, onCancel = { editing = null }) { updated ->
                if (updated != status.item) insights?.updateMaintenanceItem(updated)
                editing = null
            }
        }
    }
}

private const val UNDO_MILLIS = 10_000L

internal fun maintenanceRow(status: MaintenanceStatus, justDone: Boolean): MaintenanceRow {
    val item = status.item
    val parts = buildList {
        status.remainingKm?.let { km ->
            add(
                if (km >= 0) tr("dash.settings.car.left_km", "value" to CarFormat.number(km, 0))
                else tr("dash.settings.car.over_km", "value" to CarFormat.number(-km, 0)),
            )
        }
        status.remainingDays?.let { days ->
            add(
                when {
                    days < 0 -> tr("dash.settings.car.over_days", "value" to -days)
                    days == 0 -> tr("dash.settings.car.today")
                    days > 60 -> tr("dash.settings.car.left_months", "value" to (days / 30.44).roundToInt())
                    else -> tr("dash.settings.car.left_days", "value" to days)
                },
            )
        }
    }
    val never = item.lastDoneMillis == null && item.lastDoneKm == null
    val text = when {
        justDone -> tr("dash.settings.car.done_now")
        never -> tr("dash.settings.car.never")
        parts.isEmpty() -> status.daysSinceDone?.let { tr("dash.settings.car.done_days_ago", "value" to it) } ?: tr("dash.settings.car.never")
        else -> parts.joinToString(" · ")
    }
    val tone = when {
        justDone -> RowTone.DONE
        status.due -> RowTone.DUE
        never -> RowTone.NEVER
        status.soon -> RowTone.SOON
        else -> RowTone.NORMAL
    }
    return MaintenanceRow(item.id, item.name, text, tone, editable = item.intervalKm != null)
}

@Composable
internal fun CarContent(ui: CarUi, callbacks: CarCallbacks) {
    val m = LocalDashMetrics.current
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.offset(m.d(312), m.d(124)).width(m.d(288))) {
            Caps(tr("dash.settings.car.odometer"))
            Gap(6)
            if (ui.odometerKm != null) {
                BigNumber(CarFormat.number(ui.odometerKm, 0), "km", size = 38f, unitSize = 18f)
                Gap(4)
                Body(
                    tr("dash.settings.car.odometer.note") +
                        (ui.correctionPercent?.let { " " + tr("dash.settings.car.odometer.correction", "value" to signed(it)) } ?: ""),
                    size = 15f,
                )
            } else {
                Serif(tr("dash.settings.car.odometer.unknown"), 32f)
                Gap(6)
                Body(tr("dash.settings.car.odometer.unknown.body"), size = 15f)
            }
            Gap(16)
            Pill(
                if (ui.odometerKm != null) tr("dash.settings.car.odometer.fix") else tr("dash.settings.car.odometer.set"),
                callbacks.editOdometer,
                style = if (ui.odometerKm != null) PillStyle.OUTLINE else PillStyle.PRIMARY,
                icon = SettingsIcons.gauge,
                padding = 20,
            )
            Gap(28)
            Caps(tr("dash.settings.car.spec"), size = 14f)
            Gap(10)
            DetailRow(tr("dash.settings.car.tank"), CarFormat.number(ui.tankLiters, 0) + " L")
            DetailRow(tr("dash.settings.car.blend"), "E${ui.gasolineEthanolPercent}")
            DetailRow(tr("dash.settings.car.engine"), String.format(Locale.US, "%.1f", ui.displacementLiters) + " flex")
            Rule()
            Gap(10)
            Body(tr("dash.settings.car.spec.note"), size = 15f, line = 1.4f)
        }
        Column(Modifier.offset(m.d(640), m.d(124)).width(m.d(336))) {
            Caps(tr("dash.settings.car.maintenance"), size = 14f)
            Gap(10)
            Column(Modifier.height(m.d(408)).verticalScroll(rememberScrollState())) {
                for (row in ui.maintenance) MaintenanceItemRow(row, callbacks)
                Rule()
                Gap(10)
                Body(tr("dash.settings.car.maintenance.note"), size = 14f, line = 1.4f)
            }
        }
    }
}

private fun signed(value: Double): String = (if (value >= 0) "+" else "−") + CarFormat.number(abs(value), 1)

@Composable
private fun MaintenanceItemRow(row: MaintenanceRow, callbacks: CarCallbacks) {
    val m = LocalDashMetrics.current
    val color: Color = when (row.tone) {
        RowTone.DUE -> DashColors.Warn
        RowTone.SOON -> DashColors.Ink
        RowTone.DONE -> DashColors.Ok
        RowTone.NEVER -> DashColors.Faint
        RowTone.NORMAL -> DashColors.Muted
    }
    Rule()
    Row(Modifier.fillMaxWidth().height(m.d(76)), verticalAlignment = Alignment.CenterVertically) {
        Column(
            Modifier
                .weight(1f)
                .then(if (row.editable) Modifier.clickable(role = Role.Button) { callbacks.edit(row.id) } else Modifier),
        ) {
            BasicText(row.name, style = DashText.body(16f, DashColors.Ink, FontWeight.SemiBold, line = 1.25f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Gap(2)
            BasicText(row.status, style = DashText.body(15f, color, line = 1.3f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(m.d(10)))
        if (row.tone == RowTone.DONE) {
            Pill(tr("dash.settings.car.undo"), { callbacks.undo(row.id) }, style = PillStyle.GHOST, padding = 12, fontSize = 17f)
        } else {
            Pill(tr("dash.settings.car.done"), { callbacks.done(row.id) }, padding = 18, fontSize = 17f)
        }
    }
}

/** The big keypad for the dashboard odometer. */
@Composable
internal fun OdometerSheet(currentKm: Double?, onCancel: () -> Unit, onSave: (Double) -> Unit) {
    val field = remember {
        KeypadEntry(
            "odometer", tr("dash.settings.car.odometer.field"), initial = currentKm?.let { CarFormat.edit(it, 0) }.orEmpty(),
            suffix = "km", range = 0.0..999_999.0,
        )
    }
    KeypadSheet(
        kicker = tr("dash.settings.car.odometer.sheet.kicker"),
        title = tr("dash.settings.car.odometer.sheet.title"),
        fields = listOf(field),
        note = tr("dash.settings.car.odometer.sheet.note"),
        saveLabel = tr("dash.settings.keypad.save"),
        onCancel = onCancel,
        onSave = { field.value?.let(onSave) },
    )
}

/** The keypad for one maintenance item: where it was last done and every how many km. */
@Composable
private fun MaintenanceSheet(item: MaintenanceItem, odometerKm: Double?, onCancel: () -> Unit, onSave: (MaintenanceItem) -> Unit) {
    val doneAt = remember(item.id) {
        KeypadEntry(
            "done", tr("dash.settings.car.item.done_at"), initial = item.lastDoneKm?.let { CarFormat.edit(it, 0) }.orEmpty(),
            suffix = "km", optional = true, range = 0.0..999_999.0,
        )
    }
    val interval = remember(item.id) {
        KeypadEntry(
            "interval", tr("dash.settings.car.item.interval"), initial = item.intervalKm?.let { CarFormat.edit(it, 0) }.orEmpty(),
            suffix = "km", optional = true, range = 500.0..200_000.0,
        )
    }
    val last = item.lastDoneMillis?.let { tr("dash.settings.car.item.last", "date" to CarFormat.date(it)) } ?: tr("dash.settings.car.never")
    val months = item.intervalMonths?.let { " " + tr("dash.settings.car.item.months", "value" to it) } ?: ""
    KeypadSheet(
        kicker = tr("dash.settings.car.item.kicker"),
        title = item.name,
        fields = listOf(doneAt, interval),
        note = "$last.$months" + (odometerKm?.let { " " + tr("dash.settings.car.item.now", "value" to CarFormat.number(it, 0)) } ?: ""),
        saveLabel = tr("dash.settings.keypad.save"),
        onCancel = onCancel,
        onSave = {
            val km = doneAt.value
            val changedDone = km != null && km != item.lastDoneKm
            onSave(
                item.copy(
                    intervalKm = interval.value,
                    lastDoneKm = km ?: item.lastDoneKm,
                    // A new "feito com" is a new service: dated today, as the old settings did.
                    lastDoneMillis = if (changedDone) System.currentTimeMillis() else item.lastDoneMillis,
                ),
            )
        },
    )
}
