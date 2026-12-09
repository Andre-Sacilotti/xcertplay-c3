package com.shilapi.xcertplay.ui.dash.history

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.shilapi.xcertplay.obd.insight.FuelEfficiency
import com.shilapi.xcertplay.obd.insight.FuelType
import com.shilapi.xcertplay.obd.insight.PeriodTotals
import com.shilapi.xcertplay.ui.dash.DashCard
import com.shilapi.xcertplay.ui.dash.DashColors
import com.shilapi.xcertplay.ui.dash.DashEnv
import com.shilapi.xcertplay.ui.dash.DashHeader
import com.shilapi.xcertplay.ui.dash.DashRoute
import com.shilapi.xcertplay.ui.dash.DashText
import com.shilapi.xcertplay.ui.dash.HistoryTab
import com.shilapi.xcertplay.ui.dash.Kicker
import com.shilapi.xcertplay.ui.dash.LocalDashMetrics
import com.shilapi.xcertplay.ui.dash.PillButton
import com.shilapi.xcertplay.ui.dash.Rule
import com.shilapi.xcertplay.ui.dash.TabPills
import com.shilapi.xcertplay.ui.dash.home.DashNumbers
import com.shilapi.xcertplay.ui.dash.home.DashWhen
import com.shilapi.xcertplay.ui.dash.home.EmptyBlock
import com.shilapi.xcertplay.ui.dash.home.HomeIcons
import com.shilapi.xcertplay.ui.dash.home.MockupCanvas
import com.shilapi.xcertplay.ui.dash.home.TripView
import com.shilapi.xcertplay.ui.dash.home.CloseWhenMoving
import com.shilapi.xcertplay.ui.dash.home.at
import com.shilapi.xcertplay.ui.dash.home.cssLine
import com.shilapi.xcertplay.ui.dash.home.tripTitleText
import com.shilapi.xcertplay.ui.i18n.tr
import java.util.Locale

/*
 * Histórico 2–4: Viagens, Consumo and Gastos under one header. Tabs swap the screen in place
 * (nav.replace), so back returns to where Histórico was opened from.
 */

@Composable
internal fun HistoryFrame(env: DashEnv, tab: HistoryTab, parked: Boolean, content: @Composable () -> Unit) {
    CloseWhenMoving(env, parked)
    MockupCanvas {
        DashHeader(
            tr("dash.history.kicker"),
            tr("dash.history.title"),
            onBack = { env.nav.back() },
            backDescription = tr("dash.history.back"),
            badge = if (parked) tr("dash.history.parked") else null,
        ) {
            TabPills(
                listOf(
                    HistoryTab.TRIPS to tr("dash.history.tab.trips"),
                    HistoryTab.CONSUMPTION to tr("dash.history.tab.consumption"),
                    HistoryTab.SPENDING to tr("dash.history.tab.spending"),
                ),
                tab,
                { if (it != tab) env.nav.replace(DashRoute.History(it)) },
            )
        }
        content()
    }
}

// ---------------------------------------------------------------------------------------------
// Histórico 2 · Viagens
// ---------------------------------------------------------------------------------------------

/** Rows that fit between the table header and the footer. */
private const val VISIBLE_ROWS = 4

@Composable
internal fun TripsTab(model: TripsModel, env: DashEnv, resolve: @Composable (TripView) -> TripView = { it }) {
    val m = LocalDashMetrics.current
    if (model.trips.isEmpty()) {
        EmptyBlock(
            tr("dash.history.trips.empty_title"),
            tr("dash.history.trips.empty_detail"),
            Modifier.at(m, 72, 150).width(m.d(640)),
        )
        return
    }
    model.week?.let { WeekFigures(it) }

    val now = System.currentTimeMillis()
    // A column no trip has a value for (no price yet, no OBD fuel data) goes away; the route takes the room.
    val showKml = model.trips.any { it.kmPerLiter != null }
    val showCost = model.trips.any { it.costReais != null }
    Column(Modifier.at(m, 72, 208).width(m.d(880))) {
        TableRow(Modifier.height(m.d(28))) {
            val style = DashText.kicker(14f).copy(letterSpacing = 0.12.em)
            Cell(150) { BasicText(tr("dash.history.col.when").uppercase(PT), style = style, maxLines = 1) }
            CellFlex { BasicText(tr("dash.history.col.route").uppercase(PT), style = style, maxLines = 1) }
            Cell(100, end = true) { BasicText(tr("dash.history.col.distance").uppercase(PT), style = style, maxLines = 1) }
            Cell(90, end = true) { BasicText(tr("dash.history.col.time").uppercase(PT), style = style, maxLines = 1) }
            if (showKml) Cell(110, end = true) { BasicText(tr("dash.history.col.kml").uppercase(PT), style = style, maxLines = 1) }
            if (showCost) Cell(110, end = true) { BasicText(tr("dash.history.col.cost").uppercase(PT), style = style, maxLines = 1) }
        }
        val list = rememberLazyListState()
        LazyColumn(Modifier.height(m.d(64 * minOf(VISIBLE_ROWS, model.trips.size))), state = list) {
            items(model.trips, key = { it.startMillis }) { row ->
                val trip = resolve(row)
                TripTableRow(trip, now, showKml, showCost) { env.nav.open(DashRoute.TripSummary(trip.startMillis)) }
            }
        }
        val shown by remember(model.trips.size) {
            derivedStateOf {
                val info = list.layoutInfo
                // Rows wholly on screen; one cut by the edge still counts as "deslize para ver mais".
                val last = info.visibleItemsInfo.lastOrNull { it.offset + it.size <= info.viewportEndOffset + 1 }?.index ?: (VISIBLE_ROWS - 1)
                minOf(model.trips.size, last + 1)
            }
        }
        Spacer(Modifier.height(m.d(14)))
        val footer = when {
            model.trips.size <= VISIBLE_ROWS -> tr("dash.history.footer.all")
            shown >= model.trips.size -> tr("dash.history.footer.end", "shown" to shown, "total" to model.trips.size)
            else -> tr("dash.history.footer.more", "shown" to shown, "total" to model.trips.size)
        }
        BasicText(footer, style = DashText.body(15f, DashColors.Muted, line = 1.35f), maxLines = 1)
    }
}

/** "148 km esta semana · 9 viagens · ~R$ 71 combustível · ~8,7 km/l média" at the mockup's 200 px pitch. */
@Composable
private fun WeekFigures(week: PeriodTotals) {
    val m = LocalDashMetrics.current
    val figures = listOfNotNull(
        "${DashNumbers.km(week.distanceKm)} km" to tr("dash.history.week.km"),
        week.trips.toString() to tr(if (week.trips == 1) "dash.history.week.trip" else "dash.history.week.trips"),
        week.costReais?.let { "~R$ ${DashNumbers.whole(it)}" to tr("dash.history.week.cost") },
        week.kmPerLiter?.let { "~${DashNumbers.one(it)} km/l" to tr("dash.history.week.average") },
    )
    figures.forEachIndexed { i, (value, caption) ->
        Column(Modifier.at(m, 72 + 200 * i, 124).width(m.d(200))) {
            BasicText(value, style = DashText.serif(34f, line = 1.1f), maxLines = 1, modifier = Modifier.cssLine(m, 34f, 1.1f))
            Spacer(Modifier.height(m.d(2)))
            BasicText(caption, style = DashText.body(15f, DashColors.Muted, line = 1.3f), maxLines = 1)
        }
    }
}

/** The grid of the trip table: 150 · 1fr · 100 · 90 · 110 · 110 with 12 px gaps. */
@Composable
private fun TableRow(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    val m = LocalDashMetrics.current
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(m.d(12)), content = content)
}

@Composable
private fun RowScope.Cell(px: Int, end: Boolean = false, content: @Composable () -> Unit) {
    val m = LocalDashMetrics.current
    Box(Modifier.width(m.d(px)), contentAlignment = if (end) Alignment.CenterEnd else Alignment.CenterStart) { content() }
}

@Composable
private fun RowScope.CellFlex(content: @Composable () -> Unit) {
    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) { content() }
}

@Composable
private fun TripTableRow(trip: TripView, now: Long, showKml: Boolean, showCost: Boolean, onClick: () -> Unit) {
    val m = LocalDashMetrics.current
    Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick)) {
        Rule()
        TableRow(Modifier.height(m.d(63))) {
            Cell(150) { BasicText(DashWhen.shortDayTime(trip.startMillis, now), style = DashText.body(17f, DashColors.Muted, line = 1.2f), maxLines = 1) }
            CellFlex {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BasicText(
                        tripTitleText(trip),
                        style = DashText.body(19f, DashColors.Ink, line = 1.2f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    when {
                        trip.refueled -> RowTag(tr("dash.history.tag.refueled"))
                        trip.partial -> RowTag(tr("dash.history.tag.partial"))
                    }
                }
            }
            val number = DashText.serif(21f, line = 1.2f, align = TextAlign.End)
            Cell(100, end = true) { BasicText("${DashNumbers.km(trip.distanceKm)} km", style = number, maxLines = 1) }
            Cell(90, end = true) { BasicText(DashNumbers.duration(trip.durationMillis), style = number, maxLines = 1) }
            if (showKml) Cell(110, end = true) { trip.kmPerLiter?.let { BasicText("~" + DashNumbers.one(it), style = number, maxLines = 1) } }
            if (showCost) Cell(110, end = true) { trip.costReais?.let { BasicText("~R$ " + DashNumbers.money(it), style = number, maxLines = 1) } }
        }
    }
}

/** "abasteceu", "parcial": 14 px in a #2A303B ring, 10 px after the route. */
@Composable
private fun RowTag(text: String) {
    val m = LocalDashMetrics.current
    Spacer(Modifier.width(m.d(10)))
    Box(Modifier.border(1.dp, DashColors.Ring, RoundedCornerShape(m.d(10))).padding(horizontal = m.d(8), vertical = m.d(2))) {
        BasicText(text, style = DashText.body(14f, DashColors.Muted, line = 1.2f), maxLines = 1)
    }
}

// ---------------------------------------------------------------------------------------------
// Histórico 3 · Consumo
// ---------------------------------------------------------------------------------------------

@Composable
internal fun ConsumptionTab(model: ConsumptionModel, env: DashEnv, parked: Boolean) {
    val m = LocalDashMetrics.current
    if (model.tanks.isEmpty()) {
        EmptyBlock(
            tr("dash.history.consumption.empty_title"),
            tr("dash.history.consumption.empty_detail"),
            Modifier.at(m, 72, 150).width(m.d(520)),
        ) { RefuelButton(env, parked) }
    } else {
        Column(Modifier.at(m, 56, 124).width(m.d(560))) {
            ChartLegend(tr("dash.history.consumption.legend"))
            Spacer(Modifier.height(m.d(14)))
            val efficiency = model.efficiency
            val average = { fuel: FuelType ->
                val own = model.tanks.filter { it.fuel == fuel }.mapNotNull { it.kmPerLiter }
                when (fuel) {
                    FuelType.GASOLINA -> efficiency.gasolinaKmPerLiter
                    FuelType.ETANOL -> efficiency.etanolKmPerLiter
                } ?: own.takeIf { it.isNotEmpty() }?.average()
            }
            TankChart(model.tanks, average(FuelType.GASOLINA), average(FuelType.ETANOL))
        }
    }
    RatioCard(model.efficiency, Modifier.at(m, 656, 124))
}

/** "ETANOL × GASOLINA": the measured ratio (or the 70 % rule) and the break-even etanol price. */
@Composable
private fun RatioCard(efficiency: FuelEfficiency, modifier: Modifier) {
    val m = LocalDashMetrics.current
    SideCard(modifier) {
        Kicker(tr("dash.history.ratio.kicker"), size = 14f)
        Spacer(Modifier.height(m.d(10)))
        val percent = DashNumbers.whole(efficiency.ratio * 100)
        BasicText("$percent%", style = DashText.serif(64f, line = 1f), maxLines = 1, modifier = Modifier.cssLine(m, 64f, 1f))
        Spacer(Modifier.height(m.d(8)))
        val counts = tankCount(efficiency.etanolTanks, "etanol") + " " + tr("dash.history.ratio.and") + " " + tankCount(efficiency.gasolinaTanks, "gasolina")
        BasicText(
            if (efficiency.ratioMeasured) tr("dash.history.ratio.measured", "percent" to percent, "tanks" to counts)
            else tr("dash.history.ratio.rule", "tanks" to counts),
            style = DashText.body(16f, DashColors.Ink, line = 1.4f),
        )
        Spacer(Modifier.height(m.d(16)))
        Rule()
        Spacer(Modifier.height(m.d(14)))
        val breakEven = efficiency.breakEvenEtanolPrice
        val gasolina = efficiency.gasolinaPricePerLiter
        if (breakEven != null && gasolina != null) {
            BasicText(tr("dash.history.breakeven.label"), style = DashText.body(15f, DashColors.Muted, line = 1.35f))
            Spacer(Modifier.height(m.d(2)))
            BasicText("R$ " + DashNumbers.money(breakEven), style = DashText.serif(40f, line = 1.1f), maxLines = 1, modifier = Modifier.cssLine(m, 40f, 1.1f))
            BasicText(tr("dash.history.breakeven.with", "price" to DashNumbers.money(gasolina)), style = DashText.body(15f, DashColors.Muted, line = 1.35f))
        } else {
            BasicText(tr("dash.history.breakeven.no_price"), style = DashText.body(15f, DashColors.Muted, line = 1.4f))
        }
        if (efficiency.ratioMeasured) {
            Spacer(Modifier.height(m.d(14)))
            BasicText(tr("dash.history.ratio.note"), style = DashText.body(15f, DashColors.Muted, line = 1.4f))
        }
    }
}

/** "4 tanques de etanol", "1 de gasolina", "nenhum de gasolina". */
private fun tankCount(count: Int, fuel: String): String = when (count) {
    0 -> tr("dash.history.ratio.$fuel.none")
    1 -> tr("dash.history.ratio.$fuel.one")
    else -> tr("dash.history.ratio.$fuel.many", "count" to count)
}

/** The 296 × 400 panel on the right of Consumo and Gastos. */
@Composable
private fun SideCard(modifier: Modifier, content: @Composable () -> Unit) {
    val m = LocalDashMetrics.current
    DashCard(modifier.width(m.d(296)).height(m.d(400)), ring = DashColors.Ring, radius = 20, padding = 0) {
        Column(Modifier.padding(horizontal = m.d(24), vertical = m.d(22))) { content() }
    }
}

@Composable
private fun RefuelButton(env: DashEnv, parked: Boolean) {
    PillButton(tr("dash.history.refuel"), { env.nav.open(DashRoute.RefuelForm) }, icon = HomeIcons.pump, enabled = parked)
}

// ---------------------------------------------------------------------------------------------
// Histórico 4 · Gastos
// ---------------------------------------------------------------------------------------------

@Composable
internal fun SpendingTab(model: SpendingModel, env: DashEnv, parked: Boolean) {
    val m = LocalDashMetrics.current
    val spend = model.spend
    if (spend == null) {
        EmptyBlock(
            tr("dash.history.spending.empty_title"),
            tr("dash.history.spending.empty_detail"),
            Modifier.at(m, 72, 150).width(m.d(640)),
        ) { RefuelButton(env, parked) }
        return
    }
    Column(Modifier.at(m, 56, 124).width(m.d(560))) {
        ChartLegend(tr("dash.history.spending.legend"), tr("dash.history.spending.partial", "day" to spend.throughDay))
        Spacer(Modifier.height(m.d(14)))
        SpendChart(spend.months)
    }
    val current = spend.months.last()
    SideCard(Modifier.at(m, 656, 124)) {
        Kicker(tr("dash.history.spending.month_kicker", "month" to DashWhen.monthLong(current.startMillis)), size = 14f)
        Spacer(Modifier.height(m.d(8)))
        BasicText("R$ " + DashNumbers.whole(current.totalReais), style = DashText.serif(56f, line = 1.05f), maxLines = 1, modifier = Modifier.cssLine(m, 56f, 1.05f))
        val fuels = listOfNotNull(
            tr("dash.history.spending.etanol").takeIf { current.etanolReais > 0.5 },
            tr("dash.history.spending.gasolina").takeIf { current.gasolinaReais > 0.5 },
        )
        val count = when (current.refuels) {
            0 -> tr("dash.history.spending.count_none")
            1 -> tr("dash.history.spending.count_one")
            else -> tr("dash.history.spending.count", "count" to current.refuels)
        }
        BasicText(
            if (fuels.isEmpty()) count else count + " · " + fuels.joinToString(" " + tr("dash.history.ratio.and") + " "),
            style = DashText.body(15f, DashColors.Muted, line = 1.35f),
            maxLines = 1,
        )
        Spacer(Modifier.height(m.d(14)))
        spend.averageReais?.let { average ->
            val averaged = spend.months.filter { it.inAverage }
            val range = if (averaged.size <= 1) DashWhen.monthShort(averaged.first().startMillis)
            else DashWhen.monthShort(averaged.first().startMillis) + "–" + DashWhen.monthShort(averaged.last().startMillis)
            CardRow(tr("dash.history.spending.average", "range" to range), "R$ " + DashNumbers.whole(average))
        }
        model.costPerKm?.let { CardRow(tr("dash.history.spending.per_km"), "~R$ " + DashNumbers.money(it)) }
        model.cheapest?.let { station ->
            Rule()
            Spacer(Modifier.height(m.d(12)))
            BasicText(tr("dash.history.spending.cheapest"), style = DashText.body(15f, DashColors.Muted, line = 1.35f), maxLines = 1)
            Spacer(Modifier.height(m.d(2)))
            BasicText(station.name, style = DashText.body(18f, DashColors.Ink, FontWeight.SemiBold, line = 1.35f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicText(
                tr(
                    "dash.history.spending.cheapest_detail",
                    "fuel" to DashNumbers.fuelName(station.fuel).lowercase(PT),
                    "price" to DashNumbers.money(station.pricePerLiter),
                    "when" to DashWhen.onDay(station.atMillis, System.currentTimeMillis()),
                ),
                style = DashText.body(15f, DashColors.Muted, line = 1.35f),
                maxLines = 1,
            )
        }
    }
}

/** "Média jul–nov ...... R$ 416": 16 px label, 22 px Fraunces value, 10 px padding over a rule. */
@Composable
private fun CardRow(label: String, value: String) {
    val m = LocalDashMetrics.current
    Column(Modifier.fillMaxWidth()) {
        Rule()
        Row(Modifier.fillMaxWidth().padding(vertical = m.d(10))) {
            BasicText(label, style = DashText.body(16f, DashColors.Muted, line = 1.3f), maxLines = 1, modifier = Modifier.weight(1f).alignByBaseline())
            BasicText(value, style = DashText.serif(22f, line = 1.2f), maxLines = 1, modifier = Modifier.alignByBaseline())
        }
    }
}

private val PT = Locale.forLanguageTag("pt-BR")
