package com.shilapi.xcertplay.ui.dash.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.shilapi.xcertplay.ui.dash.DashCard
import com.shilapi.xcertplay.ui.dash.DashColors
import com.shilapi.xcertplay.ui.dash.DashEnv
import com.shilapi.xcertplay.ui.dash.DashIcon
import com.shilapi.xcertplay.ui.dash.DashIcons
import com.shilapi.xcertplay.ui.dash.DashRoute
import com.shilapi.xcertplay.ui.dash.DashText
import com.shilapi.xcertplay.ui.dash.HistoryTab
import com.shilapi.xcertplay.ui.dash.Kicker
import com.shilapi.xcertplay.ui.dash.LocalDashMetrics
import com.shilapi.xcertplay.ui.dash.PillButton
import com.shilapi.xcertplay.ui.dash.PillStyle
import com.shilapi.xcertplay.ui.dash.RoundIconButton
import com.shilapi.xcertplay.ui.dash.Rule
import com.shilapi.xcertplay.ui.dash.TrackMap
import com.shilapi.xcertplay.ui.i18n.tr

/*
 * Histórico 1 · resumo pós-viagem: the trip in one screen when the engine stops with the ACC on,
 * or from Início and the trip table. Figures without data drop out and the rest close up.
 */

data class TripSummaryModel(
    /** Null before the first trip. */
    val trip: TripView?,
    /** Full-to-full intervals behind the fuel calibration ("±6% após calibrar"). */
    val calibratedTanks: Int,
    val parked: Boolean = true,
    /** The trip has a GPS end point that can be named. */
    val canName: Boolean = false,
)

@Composable
internal fun TripSummaryScreen(
    model: TripSummaryModel,
    env: DashEnv,
    startNaming: Boolean = false,
    onName: (String) -> Unit,
) {
    val m = LocalDashMetrics.current
    val trip = model.trip
    var naming by remember { mutableStateOf(startNaming) }
    val now = System.currentTimeMillis()
    CloseWhenMoving(env, model.parked)
    MockupCanvas {
        Box(Modifier.at(m, 928, 24)) {
            RoundIconButton(DashIcons.close, tr("dash.home.summary.close"), { env.nav.back() })
        }
        if (trip == null) {
            Box(Modifier.at(m, 72, 40).width(m.d(700))) { Kicker(tr("dash.home.last_trip"), size = 16f) }
            EmptyBlock(
                tr("dash.home.trip_none"),
                tr("dash.home.trip_none_detail"),
                Modifier.at(m, 72, 80).width(m.d(700)),
            )
            return@MockupCanvas
        }

        val endDay = DashWhen.daysAgo(trip.endMillis, now)
        val endText = if (endDay == 0) DashWhen.time(trip.endMillis) else DashWhen.shortDayTime(trip.endMillis, now)
        Box(Modifier.at(m, 72, 40).width(m.d(700))) { Kicker(tr("dash.home.summary.kicker", "time" to endText), size = 16f) }
        Box(Modifier.at(m, 72, 66).width(m.d(820))) {
            BasicText(tripTitle(trip), style = DashText.serif(56f, line = 1.05f), maxLines = 1, softWrap = false, modifier = Modifier.cssLine(m, 56f, 1.05f))
        }
        Box(Modifier.at(m, 72, 134).width(m.d(820))) {
            BasicText(summaryLine(trip), style = DashText.body(20f, DashColors.Muted, line = 1.3f), maxLines = 1)
        }

        val figures = figures(trip, model.calibratedTanks)
        if (figures.isEmpty()) {
            Box(Modifier.at(m, 72, 200).width(m.d(820))) {
                BasicText(tr("dash.home.summary.needs_obd"), style = DashText.body(18f, DashColors.Muted, line = 1.4f))
            }
        }
        figures.forEachIndexed { i, figure ->
            Box(Modifier.at(m, 72 + 220 * i, 192).width(m.d(200))) { SummaryFigure(figure) }
        }

        Box(Modifier.at(m, 72, 314).width(m.d(880))) { Rule() }

        Column(Modifier.at(m, 72, 330).width(m.d(560))) {
            highlights(trip).forEach { (icon, text) ->
                Row(Modifier.height(m.d(34)), verticalAlignment = Alignment.CenterVertically) {
                    DashIcon(icon, DashColors.Accent, px = 22)
                    Spacer(Modifier.width(m.d(14)))
                    BasicText(text, style = DashText.body(18f, DashColors.Ink, line = 1.3f), maxLines = 1)
                }
            }
        }

        TrackMap(trip.track, Modifier.at(m, 680, 330).width(m.d(272)).height(m.d(100)), strokePx = 3f)

        Box(Modifier.at(m, 680, 456)) {
            PillButton(
                tr("dash.home.summary.open_history"),
                {
                    val stack = env.nav.stack
                    if (stack.getOrNull(stack.size - 2) is DashRoute.History) env.nav.back()
                    else env.nav.replace(DashRoute.History(HistoryTab.TRIPS))
                },
                height = 64, fontSize = 19f, minWidth = 272,
            )
        }

        if (model.canName && model.parked) {
            // Ghost: its 12 px padding puts the icon on the text column at x 72.
            Box(Modifier.at(m, 60, 456)) {
                PillButton(
                    tr(if (trip.to == null) "dash.home.summary.name_place" else "dash.home.summary.rename_place"),
                    { naming = true },
                    style = PillStyle.GHOST, icon = HomeIcons.pin, height = 64, fontSize = 18f,
                )
            }
        }

        if (naming && model.parked) {
            NamingSheet(
                current = trip.to,
                onPick = { name -> onName(name); naming = false },
                onCancel = { naming = false },
            )
        }
    }
}

/** "12,4 km em 31 min · 9 min parado · média 24 km/h". */
private fun summaryLine(trip: TripView): String = listOfNotNull(
    tr("dash.home.summary.distance", "km" to DashNumbers.km(trip.distanceKm), "duration" to DashNumbers.duration(trip.durationMillis)),
    trip.idleMillis.takeIf { it >= 60_000L }?.let { tr("dash.home.summary.idle", "duration" to DashNumbers.duration(it)) },
    trip.averageKmh?.let { tr("dash.home.summary.speed", "kmh" to DashNumbers.whole(it)) },
).joinToString(" · ")

private class FigureSpec(
    val value: String,
    val unit: String? = null,
    val prefix: String? = null,
    val captions: List<Pair<String, Color>>,
)

private fun figures(trip: TripView, calibratedTanks: Int): List<FigureSpec> = buildList {
    trip.kmPerLiter?.let {
        val margin = when {
            calibratedTanks >= 3 -> tr("dash.home.summary.consumption_calibrated")
            calibratedTanks >= 1 -> tr("dash.home.summary.consumption_calibrating")
            else -> tr("dash.home.summary.consumption_uncalibrated")
        }
        add(FigureSpec("~" + DashNumbers.one(it), unit = "km/l", captions = listOf(tr("dash.home.summary.consumption") to DashColors.Muted, margin to DashColors.Muted)))
    }
    trip.costReais?.let { cost ->
        val price = trip.pricePerLiter
        val fuel = trip.fuel
        val caption = if (price != null && fuel != null) {
            tr("dash.home.summary.price", "fuel" to DashNumbers.fuelName(fuel).lowercase(), "price" to DashNumbers.money(price))
        } else {
            tr("dash.home.summary.cost")
        }
        add(FigureSpec("~" + DashNumbers.money(cost), prefix = "R$", captions = listOf(caption to DashColors.Muted)))
    }
    trip.maxCoolantC?.let { c ->
        val hot = c >= trip.coolantWarnC
        add(
            FigureSpec(
                DashNumbers.whole(c), unit = "°C",
                captions = listOf(
                    tr("dash.home.summary.engine") to DashColors.Muted,
                    if (hot) tr("dash.home.summary.engine_hot", "value" to DashNumbers.whole(trip.coolantWarnC)) to DashColors.Warn
                    else tr("dash.home.summary.engine_normal") to DashColors.Muted,
                ),
            ),
        )
    }
    trip.ecoScore?.let { score ->
        val brakes = trip.hardBrakes?.let {
            when (it) {
                0 -> tr("dash.home.summary.brakes_none")
                1 -> tr("dash.home.summary.brakes_one")
                else -> tr("dash.home.summary.brakes", "count" to it)
            }
        }
        add(FigureSpec(score.toString(), captions = listOfNotNull(tr("dash.home.summary.eco") to DashColors.Muted, brakes?.let { it to DashColors.Muted })))
    }
}

@Composable
private fun SummaryFigure(figure: FigureSpec) {
    val m = LocalDashMetrics.current
    Column {
        SerifValue(figure.value, 48f, figure.unit, unitSize = 20f, prefix = figure.prefix, line = 1.08f)
        Spacer(Modifier.height(m.d(6)))
        figure.captions.forEach { (text, color) ->
            BasicText(text, style = DashText.body(16f, color, line = 1.35f), maxLines = 1)
        }
    }
}

/** Up to three sentences: engine braking, idling, cold engine, then hard accelerations. */
private fun highlights(trip: TripView): List<Pair<ImageVector, String>> = buildList {
    trip.engineBrakeKm?.takeIf { it >= 0.1 }?.let {
        add(HomeIcons.leaf to tr("dash.home.summary.engine_brake", "km" to DashNumbers.one(it)))
    }
    if (trip.idleMillis >= 60_000L) {
        val duration = DashNumbers.duration(trip.idleMillis)
        val liters = trip.idleFuelLiters?.takeIf { it >= 0.01 }
        val cost = trip.idleCostReais?.takeIf { it >= 0.01 }
        add(
            HomeIcons.clock to when {
                liters != null && cost != null -> tr("dash.home.summary.idle_cost", "duration" to duration, "liters" to DashNumbers.money(liters), "cost" to DashNumbers.money(cost))
                liters != null -> tr("dash.home.summary.idle_liters", "duration" to duration, "liters" to DashNumbers.money(liters))
                else -> tr("dash.home.summary.idle_only", "duration" to duration)
            },
        )
    }
    trip.coldEngineRevs?.takeIf { it > 0 }?.let { count ->
        val minutes = (trip.firstColdRevMinute ?: 0) + 1
        add(
            HomeIcons.thermometer to if (count == 1) tr("dash.home.summary.cold_once", "minutes" to minutes)
            else tr("dash.home.summary.cold_many", "count" to count, "minutes" to minutes),
        )
    }
    trip.hardAccels?.takeIf { it > 0 }?.let { count ->
        add(HomeIcons.gauge to if (count == 1) tr("dash.home.summary.accels_one") else tr("dash.home.summary.accels", "count" to count))
    }
}.take(3)

/**
 * "Nomear este lugar": a few common names as 72 px choices. Other names are typed on the iPhone
 * (plan rule 10), so there is no keyboard here.
 */
@Composable
private fun NamingSheet(current: String?, onPick: (String) -> Unit, onCancel: () -> Unit) {
    val m = LocalDashMetrics.current
    Box(
        Modifier
            .fillMaxSize()
            .background(DashColors.Ground.copy(alpha = 0.94f))
            .clickable(remember { MutableInteractionSource() }, indication = null) { onCancel() },
        contentAlignment = Alignment.Center,
    ) {
        DashCard(
            Modifier
                .width(m.d(600))
                .clickable(remember { MutableInteractionSource() }, indication = null) {},
            padding = 32,
        ) {
            Kicker(tr("dash.home.place.kicker"))
            Spacer(Modifier.height(m.d(6)))
            BasicText(tr("dash.home.place.title"), style = DashText.serif(34f, line = 1.15f))
            if (current != null) {
                Spacer(Modifier.height(m.d(4)))
                BasicText(tr("dash.home.place.now", "name" to current), style = DashText.body(17f, DashColors.Muted, line = 1.3f))
            }
            Spacer(Modifier.height(m.d(24)))
            val names = listOf("dash.home.place.home", "dash.home.place.work", "dash.home.place.school", "dash.home.place.gym").map { tr(it) }
            names.chunked(2).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(m.d(16))) {
                    row.forEach { name ->
                        PillButton(
                            name, { onPick(name) },
                            Modifier.weight(1f),
                            style = if (name == current) PillStyle.PRIMARY else PillStyle.OUTLINE,
                        )
                    }
                }
                Spacer(Modifier.height(m.d(12)))
            }
            Spacer(Modifier.height(m.d(8)))
            Row(verticalAlignment = Alignment.CenterVertically) {
                BasicText(tr("dash.home.place.other"), style = DashText.body(16f, DashColors.Muted, line = 1.35f), modifier = Modifier.weight(1f))
                PillButton(tr("dash.home.place.cancel"), onCancel, style = PillStyle.GHOST)
            }
        }
    }
}
