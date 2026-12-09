package com.shilapi.xcertplay.ui.car

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.shilapi.xcertplay.car.CarInsightsHost
import com.shilapi.xcertplay.car.CarObdController
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.obd.ObdPids
import com.shilapi.xcertplay.obd.ObdReading
import com.shilapi.xcertplay.obd.insight.AlertKind
import com.shilapi.xcertplay.obd.insight.AlertLevel
import com.shilapi.xcertplay.obd.insight.CarAlert
import com.shilapi.xcertplay.obd.insight.FuelComparison
import com.shilapi.xcertplay.obd.insight.InsightSnapshot
import com.shilapi.xcertplay.obd.insight.TripSummary
import com.shilapi.xcertplay.ui.components.LvIcon
import com.shilapi.xcertplay.ui.components.PillKind
import com.shilapi.xcertplay.ui.components.StatusPill
import com.shilapi.xcertplay.ui.i18n.tr
import com.shilapi.xcertplay.ui.theme.Radius
import com.shilapi.xcertplay.ui.theme.Space

/**
 * The car at a glance, over CarPlay (opened from the car icon in the CarPlay dock) or over the
 * home screen: alerts, engine temperature, battery, consumption, tank, the trip, etanol vs
 * gasolina, and the refuel button. It swallows every touch so nothing reaches CarPlay below.
 */
@Composable
fun CarPanel(
    phase: CarObdController.Phase,
    adapterChosen: Boolean,
    live: List<ObdReading>,
    snapshot: InsightSnapshot?,
    /** One sample a second from the OBD monitor; feeds the live charts. */
    history: List<CarInsightsHost.MetricSample>,
    onClose: () -> Unit,
    onRefuel: () -> Unit,
    onDismissAlert: (CarAlert) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    // A Surface, not a background: it also sets the text colour, which is black by default.
    Surface(
        Modifier
            .fillMaxSize()
            .clickable(remember { MutableInteractionSource() }, indication = null) {},
        color = scheme.surface,
        contentColor = scheme.onSurface,
    ) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = Space.s6, vertical = Space.s4),
        verticalArrangement = Arrangement.spacedBy(Space.s3),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.s3)) {
            Text(tr("car.title"), style = MaterialTheme.typography.headlineMedium)
            LinkPill(phase, adapterChosen)
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End) {
                FilledTonalButton(onClick = onOpenSettings, modifier = Modifier.heightIn(min = 56.dp)) {
                    LvIcon(R.drawable.ic_ms_settings, size = 20.dp)
                }
                Button(onClick = onRefuel, modifier = Modifier.heightIn(min = 56.dp).padding(start = Space.s2)) {
                    LvIcon(R.drawable.ic_ms_local_gas_station, size = 20.dp)
                    Text("  " + tr("car.refuel.button"), style = MaterialTheme.typography.titleMedium)
                }
                FilledTonalButton(onClick = onClose, modifier = Modifier.heightIn(min = 56.dp).padding(start = Space.s2)) {
                    Text(tr("car.back_to_carplay"), style = MaterialTheme.typography.titleMedium)
                }
            }
        }
        Column(
            Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(Space.s3),
        ) {
            snapshot?.alerts.orEmpty().forEach { alert ->
                AlertCard(alert, onDismiss = { onDismissAlert(alert) }, modifier = Modifier.fillMaxWidth())
            }
            Gauges(live, snapshot)
            Row(horizontalArrangement = Arrangement.spacedBy(Space.s3)) {
                TripCard(snapshot, Modifier.weight(1f))
                FuelCard(snapshot?.fuel, Modifier.weight(1f))
            }
            MaintenanceLine(snapshot)
            LiveCharts(history, Modifier.fillMaxWidth())
        }
    }
    }
}

@Composable
private fun LinkPill(phase: CarObdController.Phase, adapterChosen: Boolean) {
    val (kind, text) = when {
        !adapterChosen -> PillKind.IDLE to tr("car.link.none")
        phase == CarObdController.Phase.LIVE -> PillKind.OK to tr("obd.phase.live")
        phase == CarObdController.Phase.RETRYING -> PillKind.WARN to tr("car.link.waiting")
        phase == CarObdController.Phase.OFF -> PillKind.IDLE to tr("obd.phase.off")
        else -> PillKind.INFO to tr("obd.phase.connecting")
    }
    StatusPill(kind, R.drawable.ic_ms_directions_car, text)
}

@Composable
private fun Gauges(live: List<ObdReading>, snapshot: InsightSnapshot?) {
    fun value(pid: Int) = live.firstOrNull { it.pid == pid }?.value
    val alerts = snapshot?.alerts.orEmpty()
    fun level(vararg kinds: AlertKind): AlertLevel? = alerts.filter { it.kind in kinds }.maxByOrNull { it.level.ordinal }?.level
    Row(horizontalArrangement = Arrangement.spacedBy(Space.s3)) {
        val coolant = value(0x05)
        Tile(
            R.drawable.ic_ms_device_thermostat, tr("car.gauge.coolant"),
            coolant?.let { CarFormat.number(it, 0) + " °C" } ?: "—",
            detail = snapshot?.currentTrip?.maxCoolantC?.let { tr("car.gauge.max", "value" to CarFormat.number(it, 0) + " °C") },
            level = level(AlertKind.COOLANT_CRITICAL, AlertKind.COOLANT_HIGH, AlertKind.FAN_SUSPECT),
        )
        val volts = value(ObdPids.BATTERY_VOLTAGE)
        val rpm = value(0x0C)
        Tile(
            R.drawable.ic_ms_battery_full, tr("car.gauge.battery"),
            volts?.let { CarFormat.number(it, 1) + " V" } ?: "—",
            detail = when {
                volts == null -> snapshot?.restingVolts?.let { tr("car.gauge.resting", "value" to CarFormat.number(it, 1) + " V") }
                rpm != null && rpm > 400 -> if (volts >= 13.2) tr("car.gauge.charging") else tr("car.gauge.not_charging")
                else -> tr("car.gauge.engine_off")
            },
            level = level(AlertKind.CHARGING_LOW, AlertKind.CHARGING_HIGH, AlertKind.CRANK_WEAK, AlertKind.BATTERY_WEAK),
        )
        val economy = snapshot?.economy
        Tile(
            R.drawable.ic_ms_speed, tr("car.gauge.economy"),
            economy?.kmPerLiter?.let { CarFormat.number(it, 1) + " km/L" }
                ?: economy?.litersPerHour?.let { CarFormat.number(it, 1) + " L/h" } ?: "—",
            detail = snapshot?.currentTrip?.kmPerLiter?.let { tr("car.gauge.trip_average", "value" to CarFormat.number(it, 1)) },
        )
        val tank = snapshot?.tank
        Tile(
            R.drawable.ic_ms_local_gas_station, tr("car.gauge.tank"),
            tank?.let { CarFormat.number(it.liters, 0) + " L" } ?: "—",
            detail = when {
                tank == null -> tr("car.gauge.tank_unknown")
                tank.rangeKm != null -> tr("car.gauge.range", "value" to CarFormat.number(tank.rangeKm!!, 0))
                else -> null
            },
            level = level(AlertKind.LOW_FUEL),
        )
    }
}

@Composable
private fun TripCard(snapshot: InsightSnapshot?, modifier: Modifier) {
    val current = snapshot?.currentTrip
    val trip: TripSummary? = current ?: snapshot?.lastTrip
    Card(modifier, if (current != null) tr("car.trip.current") else tr("car.trip.last")) {
        if (trip == null) {
            Text(tr("car.trip.none"), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@Card
        }
        Text(
            "${CarFormat.km(trip.distanceKm)} · ${CarFormat.duration(trip.durationMillis)}",
            style = MaterialTheme.typography.headlineSmall,
        )
        val parts = listOfNotNull(
            trip.kmPerLiter?.let { CarFormat.number(it, 1) + " km/L" },
            trip.fuelLiters?.let { CarFormat.number(it, 1) + " L" },
            trip.costReais?.let { CarFormat.money(it) },
            trip.averageSpeedKmh?.let { tr("car.trip.average", "value" to CarFormat.number(it, 0)) },
        )
        if (parts.isNotEmpty()) Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodyLarge)
        if (trip.idleMillis > 60_000) {
            Text(
                tr("car.trip.idle", "value" to CarFormat.duration(trip.idleMillis)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun FuelCard(fuel: FuelComparison?, modifier: Modifier) {
    Card(modifier, tr("car.fuel.title")) {
        if (fuel?.cheaper == null) {
            Text(tr("car.fuel.need_prices"), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@Card
        }
        Text(
            tr("car.fuel.verdict", "fuel" to CarFormat.fuel(fuel.cheaper!!)),
            style = MaterialTheme.typography.headlineSmall,
        )
        val etanol = fuel.etanolCostPerKm
        val gasolina = fuel.gasolinaCostPerKm
        if (etanol != null && gasolina != null) {
            Text(
                tr(
                    "car.fuel.costs",
                    "etanol" to CarFormat.money(etanol * 100),
                    "gasolina" to CarFormat.money(gasolina * 100),
                ),
                style = MaterialTheme.typography.bodyLarge,
            )
        }
        Text(
            if (fuel.ratioMeasured) {
                tr("car.fuel.ratio_measured", "value" to CarFormat.number(fuel.efficiencyRatio * 100, 0))
            } else {
                tr("car.fuel.ratio_default")
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun MaintenanceLine(snapshot: InsightSnapshot?) {
    val due = snapshot?.maintenance.orEmpty().filter { it.due || it.soon }
    if (due.isEmpty()) return
    Card(Modifier.fillMaxWidth(), tr("car.maintenance.title")) {
        due.forEach { status ->
            Text(
                "${status.item.name}: " + maintenanceText(status),
                style = MaterialTheme.typography.bodyLarge,
                color = if (status.due) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
internal fun Card(modifier: Modifier, title: String, content: @Composable () -> Unit) {
    Column(
        modifier
            .background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(Radius.lg))
            .padding(Space.s4),
        verticalArrangement = Arrangement.spacedBy(Space.s1),
    ) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.material3.LocalContentColor provides MaterialTheme.colorScheme.onSurface,
        ) { content() }
    }
}
