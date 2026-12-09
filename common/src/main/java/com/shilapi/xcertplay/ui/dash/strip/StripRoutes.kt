package com.shilapi.xcertplay.ui.dash.strip

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.shilapi.xcertplay.car.CarInsightsHost
import com.shilapi.xcertplay.car.CarObdController
import com.shilapi.xcertplay.obd.DtcReport
import com.shilapi.xcertplay.obd.ObdPids
import com.shilapi.xcertplay.obd.insight.AlertKind
import com.shilapi.xcertplay.obd.insight.AlertLevel
import com.shilapi.xcertplay.obd.insight.AlertThresholds
import com.shilapi.xcertplay.obd.insight.CarAlert
import com.shilapi.xcertplay.obd.insight.FuelComparison
import com.shilapi.xcertplay.obd.insight.FuelEfficiency
import com.shilapi.xcertplay.obd.insight.FuelType
import com.shilapi.xcertplay.obd.insight.InsightSnapshot
import com.shilapi.xcertplay.obd.insight.LearnedRange
import com.shilapi.xcertplay.obd.insight.LiveEconomy
import com.shilapi.xcertplay.obd.insight.TankEstimate
import com.shilapi.xcertplay.obd.insight.TripSummary
import com.shilapi.xcertplay.ui.dash.DashColors
import com.shilapi.xcertplay.ui.dash.DashEnv
import com.shilapi.xcertplay.ui.dash.DashMetrics
import com.shilapi.xcertplay.ui.dash.DashPreviewGroup
import com.shilapi.xcertplay.ui.dash.DashRoute
import com.shilapi.xcertplay.ui.dash.DashText
import com.shilapi.xcertplay.ui.dash.LocalDashMetrics
import com.shilapi.xcertplay.ui.dash.horizontalSwipe
import com.shilapi.xcertplay.ui.dash.isParked
import com.shilapi.xcertplay.ui.i18n.tr
import java.util.Calendar
import kotlin.math.pow

/** Host callbacks the strip needs (Siri, mark, the strip setting); add members with default bodies. */
interface StripActions {
    /** True while the strip is drawn beside CarPlay: alerts then live in the strip, not in banners (plan §2). */
    fun visible(): Boolean = false

    /** The strip's microphone: Siri on the iPhone, through the CarPlay session. */
    fun siri() {}

    /** "Marcar": the black box of the last minutes (CarInsightsHost.markEvent). */
    fun mark() {}

    /** The strip setting: drawn beside CarPlay or not. Persisted; read it as Compose state. */
    fun enabled(): Boolean = StripSettings.enabled

    /**
     * Turns the strip on or off. Off is a live view-area switch (no reconnect). On, after a
     * connection that started with it off, needs CarPlay to reconnect (a few seconds without
     * video): the host does it at once, so offer this parked only.
     */
    fun setEnabled(on: Boolean) = StripSettings.changeEnabled(on)

    fun side(): StripSide = StripSettings.side

    /** Left (the driver's side, the default) or right; the host reconnects CarPlay to apply it (parked only). */
    fun setSide(side: StripSide) = StripSettings.changeSide(side)

    /** Opens the legacy display settings, where the strip's switch and side also live. */
    fun openSettings() {}

    /**
     * The swipe toward the screen edge: CarPlay takes the whole screen at once (a live view-area
     * switch), until a swipe in from that edge. The host also switches the view area.
     */
    fun hide() = StripSettings.changeHidden(true)

    /** The swipe toward CarPlay opened Início over it (for the host's log). */
    fun expanded() {}
}

/** Faixa 1–4 and the Abastecer 5 chip. Owned by the strip group. */
object StripRoutes {
    /**
     * The host's hook: the strip over the [side] column of the CarPlay video, [widthPx] wide (the
     * column the strip's view area leaves out, [StripGeometry.widthPx]), plus its short toasts
     * over CarPlay. [modifier] must place it exactly over the video frame. Only the column takes
     * touches; everywhere else they reach CarPlay.
     */
    @Composable
    fun Overlay(env: DashEnv, side: StripSide, widthPx: Int, modifier: Modifier = Modifier) {
        // The display's own density, as DashSurface: the mockups are px-exact on the panel.
        val density = LocalResources.current.displayMetrics.density
        val physical = remember(density) { Density(density, fontScale = 1f) }
        CompositionLocalProvider(LocalDensity provides physical) {
            BoxWithConstraints(modifier.fillMaxSize()) {
                val m = remember(maxWidth, maxHeight) { DashMetrics.of(maxWidth, maxHeight) }
                CompositionLocalProvider(LocalDashMetrics provides m) {
                    Frame(
                        env, side, (widthPx / density).dp, StripData.inputs(env),
                        mode = StripSettings.mode, onCycleMode = StripSettings::nextMode,
                    )
                }
            }
        }
    }

    /**
     * "Faixa escondida · …", for a few seconds after the strip is swiped away: at the bottom of the
     * edge it went into, over CarPlay. It takes no touches, so CarPlay under it keeps working.
     */
    @Composable
    fun HiddenHint(side: StripSide, modifier: Modifier = Modifier) {
        val density = LocalResources.current.displayMetrics.density
        val physical = remember(density) { Density(density, fontScale = 1f) }
        CompositionLocalProvider(LocalDensity provides physical) {
            BoxWithConstraints(modifier.fillMaxSize()) {
                val m = remember(maxWidth, maxHeight) { DashMetrics.of(maxWidth, maxHeight) }
                CompositionLocalProvider(LocalDashMetrics provides m) {
                    val shape = androidx.compose.foundation.shape.RoundedCornerShape(m.d(16))
                    Box(
                        Modifier
                            .align(if (side == StripSide.LEFT) Alignment.BottomStart else Alignment.BottomEnd)
                            .padding(horizontal = m.d(120), vertical = m.d(28))
                            .background(DashColors.Panel, shape)
                            .padding(horizontal = m.d(20), vertical = m.d(16)),
                    ) {
                        BasicText(tr("dash.strip.hidden.hint"), style = DashText.body(18f), maxLines = 1)
                    }
                }
            }
        }
    }

    /** The strip beside the CarPlay area, with its toast and badge over CarPlay. */
    @Composable
    internal fun Frame(
        env: DashEnv,
        side: StripSide,
        stripWidth: Dp,
        inputs: StripInputs,
        mode: StripMode,
        onCycleMode: () -> Unit,
        parked: Boolean = env.isParked(),
        initialToast: Boolean = false,
    ) {
        val m = LocalDashMetrics.current
        val view = StripModel.build(mode, inputs)
        var toast by remember { mutableIntStateOf(if (initialToast) 1 else 0) }
        var marked by remember { mutableStateOf(false) }
        LaunchedEffect(toast) {
            if (toast > 0 && !initialToast) {
                kotlinx.coroutines.delay(TOAST_MILLIS)
                toast = 0
            }
        }
        LaunchedEffect(marked) {
            if (marked) {
                kotlinx.coroutines.delay(MARKED_MILLIS)
                marked = false
            }
        }
        val handlers = StripHandlers(
            parked = parked,
            onCycleMode = onCycleMode,
            onHoldTitle = { if (parked) env.nav.open(DashRoute.Settings()) },
            onOpen = { route -> if (parked) env.nav.open(route) },
            onChip = { if (parked) env.refuel.openDraft() else toast++ },
            onSiri = { env.strip.siri() },
            onMark = {
                env.strip.mark()
                marked = true
            },
            marked = marked,
        )
        val start = side == StripSide.LEFT
        // Toward the screen edge hides the strip; toward CarPlay opens Início over it.
        val hide = { env.strip.hide() }
        val expand = {
            env.nav.closeAll()
            env.nav.open(DashRoute.Home)
            env.strip.expanded()
        }
        Box(Modifier.fillMaxSize()) {
            StripPanel(
                view, side, handlers,
                Modifier
                    .width(stripWidth)
                    .align(if (start) Alignment.TopStart else Alignment.TopEnd)
                    .horizontalSwipe(onSwipeLeft = if (start) hide else expand, onSwipeRight = if (start) expand else hide),
            )
            if (toast > 0) {
                val beside = stripWidth + m.d(16)
                val edge = if (start) Modifier.padding(start = beside) else Modifier.padding(end = beside)
                val align = if (start) Alignment.TopStart else Alignment.TopEnd
                MovingBadge(view.speedKmh, Modifier.align(align).then(edge).padding(top = m.d(24)))
                StripToast(tr("dash.strip.toast.when_parked"), Modifier.align(align).then(edge).padding(top = m.d(428)))
            }
        }
    }

    private const val TOAST_MILLIS = 3_000L
    private const val MARKED_MILLIS = 2_000L
}

/** Reads the strip's inputs from the app's live state. */
internal object StripData {
    @Composable
    fun inputs(env: DashEnv): StripInputs {
        val obd = env.obd
        val insights = env.insights
        val obdLive = obd?.phase == CarObdController.Phase.LIVE
        // Old values once the link dropped would read as current: the blocks hide instead.
        val readings = if (obdLive) obd?.live.orEmpty() else emptyList()
        val live = readings.mapNotNull { reading -> reading.value?.let { reading.pid to it } }.toMap()
        val tracker = remember { GearTracker() }
        val at = readings.firstOrNull { it.pid == SPEED }?.elapsedMillis ?: SystemClock.elapsedRealtime()
        val gear = tracker.update(live[SPEED], live[RPM], at)
        return StripInputs(
            live = live,
            obdLive = obdLive,
            snapshot = insights?.snapshot,
            alerts = insights?.alerts.orEmpty(),
            history = insights?.chartHistory.orEmpty(),
            thresholds = insights?.settings?.thresholds ?: AlertThresholds(),
            gear = gear,
            // TODO(data): the iPhone's route guidance (next maneuver, ETA) never reaches the app:
            // the iAP2 identification declares no RouteGuidanceDisplayComponent, so the phone
            // sends no RouteGuidanceUpdate/ManeuverUpdate. Viagem shows the current trip until then.
            guidance = null,
            refuelPending = env.refuel.pendingDraft(),
            nowMillis = System.currentTimeMillis(),
        )
    }

    private const val SPEED = 0x0D
    private const val RPM = 0x0C
}

/** Every strip state beside a CarPlay placeholder, as in the mockups. */
object StripPreviews : DashPreviewGroup {
    override val names: List<String> = listOf(
        "strip.essential", "strip.economy", "strip.trip", "strip.trip.noroute", "strip.diagnostic",
        "strip.alert", "strip.alert.battery", "strip.chip", "strip.right", "strip.nodata",
    )

    @Composable
    override fun Content(name: String, env: DashEnv) {
        val m = LocalDashMetrics.current
        val side = if (name == "strip.right") StripSide.RIGHT else StripSide.LEFT
        val initialMode = when (name) {
            "strip.economy" -> StripMode.ECONOMY
            "strip.trip", "strip.trip.noroute" -> StripMode.TRIP
            "strip.diagnostic" -> StripMode.DIAGNOSTIC
            else -> StripMode.ESSENTIAL
        }
        var mode by remember(name) { mutableStateOf(initialMode) }
        val inputs = remember(name) { Samples.inputs(name) }
        Box(Modifier.fillMaxSize()) {
            CarPlayPlaceholder(side, name)
            StripRoutes.Frame(
                env, side, m.d(StripGeometry.MOCKUP_WIDTH), inputs, mode,
                onCycleMode = { mode = StripMode.entries[(mode.ordinal + 1) % StripMode.entries.size] },
                parked = name != "strip.chip",
                initialToast = name == "strip.chip",
            )
        }
    }

    /** The mockups' dashed 824 × 600 "CARPLAY" area. */
    @Composable
    private fun CarPlayPlaceholder(side: StripSide, name: String) {
        val m = LocalDashMetrics.current
        Box(
            Modifier
                .fillMaxSize()
                .padding(start = if (side == StripSide.LEFT) m.d(200) else 0.dp, end = if (side == StripSide.RIGHT) m.d(200) else 0.dp)
                .background(DashColors.InfoSurface),
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(m.d(14))
                    .drawBehind {
                        val radius = m.d(10).toPx()
                        drawRoundRect(
                            DashColors.Ring,
                            cornerRadius = CornerRadius(radius, radius),
                            style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f))),
                        )
                    },
            )
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                BasicText("CARPLAY", style = DashText.body(22f, DashColors.Faint, FontWeight.SemiBold).copy(letterSpacing = 0.32.em))
                BasicText(
                    "vídeo do iPhone · 824 × 600" + if (name == "strip.trip") " · música em primeiro plano" else "",
                    style = DashText.body(15f, DashColors.Faint),
                    modifier = Modifier.padding(top = m.d(6)),
                )
            }
        }
    }

    /** Sample data with the mockups' numbers. */
    private object Samples {
        fun inputs(name: String): StripInputs {
            val now = System.currentTimeMillis()
            val live = mutableMapOf(
                0x05 to 90.0, ObdPids.BATTERY_VOLTAGE to 14.1, 0x0C to 2400.0, 0x0D to 63.0,
                0x04 to 42.0, 0x06 to 2.0, 0x07 to -1.0, 0x0F to 41.0, 0x0E to 12.0,
            )
            var range = 230.0
            var alerts = emptyList<CarAlert>()
            var history = emptyList<CarInsightsHost.MetricSample>()
            var guidance: StripGuidance? = null
            var learned: LearnedRange? = null
            var crank: com.shilapi.xcertplay.obd.insight.CrankEvent? = null
            when (name) {
                "strip.chip" -> live[0x0D] = 42.0
                "strip.trip" -> {
                    range = 158.0
                    guidance = StripGuidance(StripManeuver.RIGHT, 400, "Av. Norte-Sul", at(22, 15), 18.0, 24)
                }
                "strip.alert" -> {
                    live[0x05] = 108.0
                    live[ObdPids.BATTERY_VOLTAGE] = 14.0
                    range = 180.0
                    learned = LearnedRange(22.0, 88.0, 103.0)
                    alerts = listOf(CarAlert(AlertKind.COOLANT_HIGH, AlertLevel.WARNING, "Motor esquentando", "", now - 60_000))
                    history = series(now, 0x05) { minute -> if (minute < 7.0) 92.0 + 0.8 * minute / 7.0 else 92.8 + 15.2 * ((minute - 7.0) / 3.0).pow(1.6) }
                }
                "strip.alert.battery" -> {
                    live[ObdPids.BATTERY_VOLTAGE] = 12.1
                    live[0x0C] = 2100.0
                    range = 180.0
                    alerts = listOf(CarAlert(AlertKind.CHARGING_LOW, AlertLevel.CRITICAL, "Bateria não está carregando", "", now - 60_000))
                    history = series(now, ObdPids.BATTERY_VOLTAGE) { minute -> if (minute < 4.0) 14.1 else 14.1 - 2.0 * ((minute - 4.0) / 6.0) }
                    crank = null
                }
            }
            val tank = TankEstimate(liters = range / 11.2, fraction = range / 11.2 / 47.0, ethanolFraction = 0.0, rangeKm = range, known = true)
            val trip = TripSummary(
                startMillis = now - 24 * 60_000L, endMillis = now, distanceKm = 12.4, movingMillis = 20 * 60_000L,
                idleMillis = 4 * 60_000L, maxSpeedKmh = 72.0, fuelLiters = 12.4 / 11.6, maxCoolantC = 91.0,
                minVolts = 13.9, maxVolts = 14.2, fuel = FuelType.GASOLINA, costReais = 6.5,
            )
            val report = DtcReport(emptyList(), milOn = false, dtcCount = 0, distanceWithMilKm = null, monitors = emptyList(), freezeFrame = null, readAtMillis = now)
            val snapshot = InsightSnapshot(
                odometerKm = 84_210.0, currentTrip = trip, lastTrip = null, trips = emptyList(),
                economy = LiveEconomy(litersPerHour = 5.1, kmPerLiter = 12.4, speedKmh = 63.0),
                tank = tank, refuels = emptyList(),
                fuel = FuelComparison(4.39, 6.29, 7.8, 11.2, 0.70, false, FuelType.GASOLINA, 0.056, 0.056),
                fuelCalibration = 1.0, calibrationSamples = 3, speedCorrection = 1.0, maintenance = emptyList(),
                alerts = alerts, lastCrank = crank, restingVolts = 12.6, fuelLevelPercent = null,
                efficiency = FuelEfficiency(gasolinaKmPerLiter = 11.2, gasolinaTanks = 3),
                coolantLearned = learned, diagnostics = report,
            )
            val obdLive = name != "strip.nodata"
            return StripInputs(
                live = if (obdLive) live else emptyMap(),
                obdLive = obdLive,
                snapshot = snapshot,
                alerts = alerts,
                history = history,
                thresholds = AlertThresholds(),
                gear = if (obdLive) GearEstimator.gear(63.0, 2400.0) else null,
                guidance = guidance,
                refuelPending = name == "strip.chip",
                nowMillis = now,
            )
        }

        /** Ten minutes of one value a second, from [value] (minutes ago 10 → 0 as 0 → 10). */
        private fun series(now: Long, pid: Int, value: (Double) -> Double): List<CarInsightsHost.MetricSample> =
            (0..600).map { second ->
                CarInsightsHost.MetricSample(now - (600 - second) * 1_000L, mapOf(pid to value(second / 60.0).toFloat()))
            }

        private fun at(hour: Int, minute: Int): Long = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
        }.timeInMillis
    }
}
