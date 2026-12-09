package com.shilapi.xcertplay.ui.dash.home

import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.shilapi.xcertplay.ui.dash.DashColors
import com.shilapi.xcertplay.ui.dash.DashEnv
import com.shilapi.xcertplay.ui.dash.DashIcon
import com.shilapi.xcertplay.ui.dash.DashIcons
import com.shilapi.xcertplay.ui.dash.DashLevel
import com.shilapi.xcertplay.ui.dash.DashRoute
import com.shilapi.xcertplay.ui.dash.DashText
import com.shilapi.xcertplay.ui.dash.DiagnosticsTab
import com.shilapi.xcertplay.ui.dash.HistoryTab
import com.shilapi.xcertplay.ui.dash.Kicker
import com.shilapi.xcertplay.ui.dash.LiveDot
import com.shilapi.xcertplay.ui.dash.LocalDashMetrics
import com.shilapi.xcertplay.ui.dash.RoundIconButton
import com.shilapi.xcertplay.ui.dash.Rule
import com.shilapi.xcertplay.ui.dash.SettingsSection
import com.shilapi.xcertplay.ui.dash.TrackMap
import com.shilapi.xcertplay.ui.dash.VerticalRule
import com.shilapi.xcertplay.ui.i18n.tr
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/*
 * Início 1 (com dados do carro) and Início 2 (só GPS, antes do OBD): the home while CarPlay is
 * not showing. Every block sits at its mockup position on the 1024 × 600 canvas. Taps open the
 * stopped screens, so they only work parked; the clock and the connection line are for reading.
 */

@Composable
internal fun HomeScreen(model: HomeModel, env: DashEnv) {
    val m = LocalDashMetrics.current
    val nav = env.nav
    val parked = model.parked
    fun open(route: DashRoute) { if (parked) nav.open(route) }
    MockupCanvas {
        Row(
            Modifier.align(Alignment.TopEnd).padding(top = m.d(24), end = m.d(24)),
            horizontalArrangement = Arrangement.spacedBy(m.d(12)),
        ) {
            if (env.home.overCarPlay()) NavPill(tr("dash.home.carplay"), DashIcons.back, { nav.closeAll() })
            NavPill(tr("dash.home.history"), HomeIcons.history, { open(DashRoute.History(HistoryTab.TRIPS)) }, parked)
            NavPill(tr("dash.home.diagnostics"), HomeIcons.wrench, { open(DashRoute.Diagnostics(DiagnosticsTab.CODES)) }, parked)
            RoundIconButton(
                DashIcons.settings, tr("dash.home.settings"), { if (parked) env.home.openSettings(nav) },
                Modifier.alpha(if (parked) 1f else 0.4f),
            )
        }

        ClockBlock()

        Box(Modifier.at(m, 72, 280).width(m.d(480))) {
            val autonomy = model.autonomy
            if (model.obd && autonomy != null) {
                AutonomyBlock(autonomy) { open(DashRoute.History(HistoryTab.CONSUMPTION)) }
            } else {
                FuelBlock(model.fuelHint, parked) { open(DashRoute.RefuelForm) }
            }
        }

        Box(Modifier.at(m, 72, 404).width(m.d(480))) {
            if (model.obd) {
                model.notice?.let { NoticeBlock(it) { open(DashRoute.Diagnostics(DiagnosticsTab.CODES)) } }
            } else {
                // One target for both lines (each is 30 px, under the 64 px minimum): pairing the
                // adapter is what this phase needs; with one paired, the GPS settings.
                val section = if (model.adapter?.target == StatusTarget.ADAPTER && !model.obd) SettingsSection.ADAPTER else SettingsSection.GPS
                Column(
                    Modifier
                        .heightIn(min = m.d(64))
                        .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button) { open(DashRoute.Settings(section)) },
                    verticalArrangement = Arrangement.spacedBy(m.d(8)),
                ) {
                    listOfNotNull(model.gps, model.adapter).forEach { StatusLine(it) }
                }
            }
        }

        // 64 px tall around the mockup's 30 px line at y 496, so it is a real target.
        ConnectionLine(model, env, Modifier.at(m, 72, 479).width(m.d(480)).heightIn(min = m.d(64)))

        VerticalRule(Modifier.at(m, 616, 112).height(m.d(416)))

        Box(Modifier.at(m, 648, 104).width(m.d(328))) {
            val trip = model.lastTrip
            if (trip == null) NoTripYet(model.obd) else LastTripBlock(trip, model.obd) { open(DashRoute.TripSummary(trip.startMillis)) }
        }

        Box(Modifier.at(m, 648, 458).width(m.d(328))) {
            val pending = model.pending
            val tank = model.lastTank
            when {
                pending != null -> PendingSlot(pending, parked) {
                    if (!parked) return@PendingSlot
                    when (pending.kind) {
                        PendingKind.REFUEL_DRAFT -> env.refuel.openDraft()
                        PendingKind.REFUEL_SUSPECTED -> nav.open(DashRoute.RefuelForm)
                    }
                }
                tank != null -> TankSlot(tank, parked) { open(DashRoute.History(HistoryTab.CONSUMPTION)) }
            }
        }
    }
}

/** Greeting, big clock and date at the mockup positions; like the ambient home's, smaller. */
@Composable
private fun ClockBlock() {
    val m = LocalDashMetrics.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(60_000L - System.currentTimeMillis() % 60_000L + 20L)
            now = System.currentTimeMillis()
        }
    }
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()
    val is24Hour = DateFormat.is24HourFormat(context)
    val formats = remember(locale, is24Hour) {
        SimpleDateFormat(if (is24Hour) "HH:mm" else "h:mm", locale) to
            SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, "EEEEdMMMM"), locale)
    }
    val hour = Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.HOUR_OF_DAY)
    val greeting = when (hour) {
        in 5..11 -> "ambient.greeting.morning"
        in 12..17 -> "ambient.greeting.afternoon"
        else -> "ambient.greeting.night"
    }
    Box(Modifier.at(m, 72, 64)) {
        BasicText(tr(greeting), style = DashText.serif(30f, DashColors.Muted, line = 1.2f, italic = true), maxLines = 1)
    }
    Box(Modifier.at(m, 72, 100)) {
        BasicText(
            formats.first.format(Date(now)),
            style = DashText.serif(116f, line = 0.95f).copy(letterSpacing = (-0.03).em),
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.cssLine(m, 116f, 0.95f),
        )
    }
    Box(Modifier.at(m, 72, 214)) {
        BasicText(formats.second.format(Date(now)), style = DashText.serif(26f, DashColors.Muted, line = 1.2f), maxLines = 1)
    }
}

/** "AUTONOMIA ESTIMADA · ~230 km · ±15 km · etanol ~92% / calibrado em 3 tanques cheios" and the bar. */
@Composable
private fun AutonomyBlock(autonomy: AutonomyView, onClick: () -> Unit) {
    val m = LocalDashMetrics.current
    Column(Modifier.clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClick = onClick)) {
        Kicker(tr("dash.home.autonomy.kicker"))
        Spacer(Modifier.height(m.d(6)))
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(m.d(20))) {
            Row {
                BasicText("~" + DashNumbers.whole(autonomy.rangeKm), style = DashText.serif(64f, line = 1f), maxLines = 1, modifier = Modifier.cssLine(m, 64f, 1f).alignByBaseline())
                Spacer(Modifier.width(m.d(8)))
                BasicText("km", style = DashText.body(22f, DashColors.Muted, line = 1.2f), modifier = Modifier.alignByBaseline())
            }
            BasicText(
                autonomyMix(autonomy) + "\n" + calibrationLine(autonomy.calibratedTanks),
                style = DashText.body(16f, DashColors.Muted, line = 1.35f),
                modifier = Modifier.padding(bottom = m.d(4)),
            )
        }
        Spacer(Modifier.height(m.d(12)))
        RangeBar(autonomy)
    }
}

private fun autonomyMix(a: AutonomyView): String {
    val margin = tr("dash.home.autonomy.margin", "km" to DashNumbers.whole(a.marginKm))
    val fuel = when {
        a.ethanolFraction >= 0.97 -> tr("dash.home.autonomy.etanol")
        a.ethanolFraction <= a.gasolineEthanolFraction + 0.02 -> tr("dash.home.autonomy.gasolina")
        else -> tr("dash.home.autonomy.mix", "percent" to DashNumbers.whole(a.ethanolFraction * 100))
    }
    return "$margin · $fuel"
}

private fun calibrationLine(tanks: Int): String = when (tanks) {
    0 -> tr("dash.home.autonomy.uncalibrated")
    1 -> tr("dash.home.autonomy.calibrated_one")
    else -> tr("dash.home.autonomy.calibrated", "tanks" to tanks)
}

/** The tank bar with the hatched margin around its end (the mockup's 135° stripes at 60 %). */
@Composable
private fun RangeBar(a: AutonomyView) {
    val m = LocalDashMetrics.current
    Canvas(Modifier.fillMaxWidth().height(m.d(8))) {
        val r = CornerRadius(size.height / 2)
        drawRoundRect(DashColors.Rule, cornerRadius = r)
        val fill = a.tankFraction.coerceIn(0.0, 1.0).toFloat()
        if (fill > 0f) drawRoundRect(DashColors.Accent, size = Size(size.width * fill, size.height), cornerRadius = r)
        val fullRange = if (a.tankFraction > 0.02) a.rangeKm / a.tankFraction else return@Canvas
        val half = (a.marginKm / fullRange).toFloat().coerceIn(0.01f, 0.2f)
        val left = size.width * (fill - half).coerceAtLeast(0f)
        val right = size.width * (fill + half).coerceAtMost(1f)
        // repeating-linear-gradient(135deg, accent 0 3px, transparent 3px 6px): "/" stripes 6 px apart.
        clipRect(left, 0f, right, size.height) {
            val step = 6f * 1.4142f * m.k * density
            var x = left - size.height
            while (x < right + size.height) {
                drawLine(DashColors.Accent.copy(alpha = 0.6f), Offset(x, size.height), Offset(x + size.height, 0f), strokeWidth = 3f * m.k * density)
                x += step
            }
        }
    }
}

/** Início 2's "COMBUSTÍVEL · Abasteci" block; also Início 1's before the first full tank. */
@Composable
private fun FuelBlock(hint: FuelHint, parked: Boolean, onRefuel: () -> Unit) {
    val m = LocalDashMetrics.current
    Column {
        Kicker(tr("dash.home.fuel.kicker"))
        Spacer(Modifier.height(m.d(10)))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(m.d(20))) {
            val shape = RoundedCornerShape(50)
            Row(
                Modifier
                    .width(m.d(220))
                    .heightIn(min = maxOf(m.d(72), 64.dp))
                    .clip(shape)
                    .background(RefuelButtonGround, shape)
                    .border(1.5.dp, DashColors.Ring, shape)
                    .alpha(if (parked) 1f else 0.4f)
                    .clickable(enabled = parked, role = Role.Button, onClick = onRefuel),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                DashIcon(HomeIcons.pump, DashColors.Ink, px = 24)
                Spacer(Modifier.width(m.d(12)))
                BasicText(tr("dash.home.fuel.button"), style = DashText.body(22f, DashColors.Ink, FontWeight.SemiBold, line = 1.2f), maxLines = 1)
            }
            BasicText(
                tr(if (hint == FuelHint.MISSED_REFUEL) "dash.home.fuel.hint_missed" else "dash.home.fuel.hint"),
                style = DashText.body(16f, DashColors.Muted, line = 1.35f),
            )
        }
    }
}

/** "1 aviso para quando parar" over the engine, battery and oil line; "Tudo normal" when quiet. */
@Composable
private fun NoticeBlock(notice: NoticeView, onClick: () -> Unit) {
    val m = LocalDashMetrics.current
    val (icon, color) = when (notice.level) {
        DashLevel.CRITICAL -> DashIcons.critical to DashColors.Critical
        DashLevel.WARNING -> DashIcons.warning to DashColors.Warn
        DashLevel.INFO -> HomeIcons.info to DashColors.Accent
        DashLevel.OK, null -> HomeIcons.ok to DashColors.Ok
    }
    Row(
        Modifier
            .heightIn(min = m.d(64))
            .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(m.d(14)),
    ) {
        DashIcon(icon, color, px = 26)
        Column {
            val title = when (notice.count) {
                0 -> tr("dash.home.notice.none")
                1 -> tr("dash.home.notice.one")
                else -> tr("dash.home.notice.many", "count" to notice.count)
            }
            BasicText(title, style = DashText.body(21f, DashColors.Ink, FontWeight.Medium, line = 1.3f), maxLines = 1)
            notice.detail?.let { BasicText(it, style = DashText.body(17f, DashColors.Muted, line = 1.4f), maxLines = 1) }
        }
    }
}

/** "● GPS  9 satélites · posição em 42 s". */
@Composable
private fun StatusLine(line: StatusLineView) {
    val m = LocalDashMetrics.current
    Row(
        Modifier.heightIn(min = m.d(30)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(m.d(14)),
    ) {
        Box(Modifier.size(m.d(10)).background(line.dot, CircleShape))
        BasicText(line.label, style = DashText.body(19f, DashColors.Ink, FontWeight.Medium, line = 1.2f), maxLines = 1)
        BasicText(line.detail, style = DashText.body(17f, DashColors.Muted, line = 1.2f), maxLines = 1)
    }
}

/** "● Conecte o iPhone no cabo USB" with the pulsing dot; coral and still when it failed. */
@Composable
private fun ConnectionLine(model: HomeModel, env: DashEnv, modifier: Modifier) {
    val m = LocalDashMetrics.current
    Row(
        modifier.clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button) { env.home.openConnectionDetails() },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(m.d(16)),
    ) {
        LiveDot(if (model.connectionFailed) DashColors.Critical else DashColors.Accent, px = 10, pulsing = !model.connectionFailed)
        BasicText(model.connection, style = DashText.body(24f, DashColors.Ink, FontWeight.Medium, line = 1.25f), maxLines = 2)
    }
}

/** The right column: "ÚLTIMA VIAGEM", the route, the map and four rows. */
@Composable
private fun LastTripBlock(trip: TripView, obd: Boolean, onClick: () -> Unit) {
    val m = LocalDashMetrics.current
    val now = System.currentTimeMillis()
    Column(Modifier.clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClick = onClick)) {
        Kicker(tr(if (trip.engineData) "dash.home.last_trip" else "dash.home.last_trip_gps"))
        Spacer(Modifier.height(m.d(12)))
        BasicText(tripTitle(trip), style = DashText.serif(28f, line = 1.15f), maxLines = 1, softWrap = false)
        Spacer(Modifier.height(m.d(4)))
        BasicText(
            DashWhen.dayTime(trip.startMillis, now) + " · " + DashNumbers.duration(trip.durationMillis),
            style = DashText.body(17f, DashColors.Muted, line = 1.2f),
            maxLines = 1,
        )
        Spacer(Modifier.height(m.d(11)))
        TrackMap(trip.track, Modifier.width(m.d(328)).height(m.d(56)), strokePx = 3f)
        Spacer(Modifier.height(m.d(10)))
        TripRow(tr("dash.home.row.distance")) { RowValue(DashNumbers.km(trip.distanceKm), "km") }
        if (obd && trip.engineData) {
            trip.kmPerLiter?.let { TripRow(tr("dash.home.row.consumption")) { RowValue("~" + DashNumbers.one(it), "km/l") } }
            trip.costReais?.let { TripRow(tr("dash.home.row.cost")) { RowValue("~R$ " + DashNumbers.money(it)) } }
            trip.maxCoolantC?.let { c ->
                val hot = c >= trip.coolantWarnC
                TripRow(tr("dash.home.row.engine")) {
                    BasicText(
                        tr(if (hot) "dash.home.row.engine_hot" else "dash.home.row.engine_normal", "value" to DashNumbers.whole(c)),
                        style = DashText.serif(20f, if (hot) DashColors.Warn else DashColors.Ink, line = 1.2f),
                        maxLines = 1,
                    )
                }
            }
        } else {
            if (trip.idleMillis >= 60_000L) TripRow(tr("dash.home.row.idle")) { RowValue(DashNumbers.whole(trip.idleMillis / 60_000.0), "min") }
            trip.averageKmh?.let { TripRow(tr("dash.home.row.speed")) { RowValue(DashNumbers.whole(it), "km/h") } }
            TripRow(tr("dash.home.row.consumption")) {
                BasicText(tr("dash.home.row.consumption_needs_obd"), style = DashText.body(16f, DashColors.Muted, line = 1.2f), maxLines = 1)
            }
        }
    }
}

/** A 45 px row under a rule: 18 px label, the value on the right. */
@Composable
private fun TripRow(label: String, value: @Composable () -> Unit) {
    val m = LocalDashMetrics.current
    Column(Modifier.fillMaxWidth()) {
        Rule()
        Row(Modifier.fillMaxWidth().height(m.d(44)), verticalAlignment = Alignment.CenterVertically) {
            BasicText(label, style = DashText.body(18f, DashColors.Muted, line = 1.2f), maxLines = 1, modifier = Modifier.weight(1f))
            value()
        }
    }
}

@Composable
private fun RowValue(value: String, unit: String? = null) {
    SerifValue(value, 22f, unit, unitSize = 16f, line = 1.2f)
}

@Composable
private fun NoTripYet(obd: Boolean) {
    val m = LocalDashMetrics.current
    Column {
        Kicker(tr("dash.home.last_trip"))
        Spacer(Modifier.height(m.d(12)))
        BasicText(tr("dash.home.trip_none"), style = DashText.serif(28f, line = 1.15f), maxLines = 1)
        Spacer(Modifier.height(m.d(8)))
        BasicText(
            tr(if (obd) "dash.home.trip_none_detail" else "dash.home.trip_none_detail_gps"),
            style = DashText.body(17f, DashColors.Muted, line = 1.4f),
        )
    }
}

/** "Completar abastecimento / sábado · Posto Norte-Sul". */
@Composable
private fun PendingSlot(pending: PendingView, enabled: Boolean, onClick: () -> Unit) {
    SlotCard(onClick, enabled, DashColors.Panel, Modifier.fillMaxWidth()) {
        DashIcon(HomeIcons.pump, DashColors.Accent, px = 24)
        Column(Modifier.weight(1f)) {
            BasicText(pending.title, style = DashText.body(16f, DashColors.Ink, FontWeight.SemiBold, line = 1.2f), maxLines = 1)
            pending.detail?.let { BasicText(it, style = DashText.body(15f, DashColors.Muted, line = 1.2f), maxLines = 1) }
        }
    }
}

/** "Tanque anterior · medido / 11,9 km/l · gasolina ›". */
@Composable
private fun TankSlot(tank: LastTankView, enabled: Boolean, onClick: () -> Unit) {
    SlotCard(onClick, enabled, androidx.compose.ui.graphics.Color.Transparent, Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f)) {
            BasicText(tr("dash.home.tank.kicker"), style = DashText.body(15f, DashColors.Muted, line = 1.2f), maxLines = 1)
            BasicText(
                tr("dash.home.tank.value", "kml" to DashNumbers.one(tank.kmPerLiter), "fuel" to DashNumbers.fuelName(tank.fuel).lowercase(Locale.forLanguageTag("pt-BR"))),
                style = DashText.serif(24f, line = 1.15f),
                maxLines = 1,
            )
        }
        DashIcon(DashIcons.chevronRight, DashColors.Muted, px = 22)
    }
}

/** The Abasteci pill's ground, a step above the page (#1A1F29 in the mockup). */
private val RefuelButtonGround = androidx.compose.ui.graphics.Color(0xFF1A1F29)
