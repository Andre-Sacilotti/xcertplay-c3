package com.shilapi.xcertplay.ui.dash.settings

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.OnNmeaMessageListener
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import com.shilapi.xcertplay.ui.car.CarFormat
import com.shilapi.xcertplay.ui.dash.DashCard
import com.shilapi.xcertplay.ui.dash.DashColors
import com.shilapi.xcertplay.ui.dash.DashEnv
import com.shilapi.xcertplay.ui.dash.DashText
import com.shilapi.xcertplay.ui.dash.Gap
import com.shilapi.xcertplay.ui.dash.LocalDashMetrics
import com.shilapi.xcertplay.ui.dash.PillStyle
import com.shilapi.xcertplay.ui.dash.Rule
import com.shilapi.xcertplay.ui.i18n.tr
import java.io.BufferedWriter
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** One satellite of the C/N0 chart: "G12" and its signal in dB-Hz. */
internal data class SatelliteBar(val label: String, val cn0: Float, val used: Boolean)

/** What Ajustes 3 shows. [fixAgeMillis] is null when the unit never had a fix. */
internal data class GpsUi(
    val state: GpsState,
    val satellites: List<SatelliteBar>,
    val fixAgeMillis: Long?,
    val accuracyMeters: Float?,
    val runningMillis: Long,
    val recording: Boolean,
    val recordedLines: Int,
)

internal enum class GpsState { NO_PERMISSION, NO_GPS, DISABLED, RUNNING }

internal class GpsCallbacks(
    val retest: () -> Unit = {},
    val record: () -> Unit = {},
    val allow: () -> Unit = {},
)

/**
 * The head unit's own GPS, watched while Ajustes 3 is open: satellites and their C/N0 from
 * [LocationManager.registerGnssStatusCallback], fixes from the GPS provider, and an optional raw
 * NMEA recording to `files/gps/nmea-<time>.txt` (the host's GnssDiagnostics only logs a summary).
 * Main thread only; the NMEA file is written on its own thread.
 */
internal class GpsTest(context: Context, private val log: (String) -> Unit) {
    private val appContext = context.applicationContext
    private val manager = appContext.getSystemService(LocationManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var running = false

    var state by mutableStateOf(GpsState.RUNNING)
        private set
    var satellites by mutableStateOf<List<SatelliteBar>>(emptyList())
        private set
    /** [SystemClock.elapsedRealtimeNanos] of the newest fix; this test's or the last one Android kept. */
    var fixNanos by mutableStateOf<Long?>(null)
        private set
    var accuracy by mutableStateOf<Float?>(null)
        private set
    var startedAt by mutableLongStateOf(SystemClock.elapsedRealtime())
        private set
    var recording by mutableStateOf(false)
        private set
    var recordedLines by mutableIntStateOf(0)
        private set

    private var writer: BufferedWriter? = null
    private var recordFile: File? = null
    private var recordStarted = 0L
    private var io: ExecutorService? = null

    private val status = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(status: GnssStatus) {
            satellites = (0 until status.satelliteCount).map { i ->
                SatelliteBar(constellation(status.getConstellationType(i)) + status.getSvid(i), status.getCn0DbHz(i), status.usedInFix(i))
            }
        }
    }

    private val locations = object : LocationListener {
        override fun onLocationChanged(location: Location) = take(location)

        @Deprecated("Required on API < 29")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        override fun onProviderEnabled(provider: String) = Unit
        override fun onProviderDisabled(provider: String) = Unit
    }

    private val nmea = OnNmeaMessageListener { message, _ ->
        val out = writer ?: return@OnNmeaMessageListener
        recordedLines++
        io?.execute { runCatching { out.write(message.trimEnd()); out.newLine() } }
        if (SystemClock.elapsedRealtime() - recordStarted > MAX_RECORD_MILLIS) stopRecording()
    }

    fun hasPermission(): Boolean =
        appContext.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun start() {
        if (running) return
        val lm = manager
        if (lm == null || LocationManager.GPS_PROVIDER !in runCatching { lm.allProviders }.getOrDefault(emptyList())) {
            state = GpsState.NO_GPS
            return
        }
        if (!hasPermission()) {
            state = GpsState.NO_PERMISSION
            return
        }
        try {
            lm.registerGnssStatusCallback(status, handler)
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1_000L, 0f, locations, Looper.getMainLooper())
            lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)?.let(::take)
        } catch (error: SecurityException) {
            state = GpsState.NO_PERMISSION
            return
        } catch (error: RuntimeException) {
            log("gps: settings test could not start: ${error.message}")
            state = GpsState.NO_GPS
            return
        }
        running = true
        startedAt = SystemClock.elapsedRealtime()
        state = if (runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(true)) GpsState.RUNNING else GpsState.DISABLED
        log("gps: settings test started; ${state.name.lowercase()}")
    }

    fun stop() {
        stopRecording()
        if (!running) return
        running = false
        manager?.let { lm ->
            runCatching { lm.unregisterGnssStatusCallback(status) }
            runCatching { lm.removeUpdates(locations) }
        }
        log("gps: settings test stopped; ${satellites.size} satellites, ${satellites.count { it.used }} used, fix ${fixNanos?.let { "${(SystemClock.elapsedRealtimeNanos() - it) / 1_000_000_000} s ago" } ?: "never"}")
    }

    /** "Testar de novo": forget what was seen and listen again. */
    fun restart() {
        val wasRecording = recording
        stop()
        satellites = emptyList()
        accuracy = null
        start()
        if (wasRecording) startRecording()
    }

    @SuppressLint("MissingPermission")
    fun startRecording() {
        val lm = manager ?: return
        if (recording || !running) return
        val dir = nmeaDirectory(appContext).apply { mkdirs() }
        dir.listFiles { f -> f.name.startsWith("nmea-") }.orEmpty().sortedByDescending { it.name }.drop(KEEP_FILES - 1).forEach { it.delete() }
        val file = File(dir, "nmea-${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date())}.txt")
        val out = runCatching { file.bufferedWriter() }.getOrElse {
            log("gps: cannot write ${file.name}: $it")
            return
        }
        val added = runCatching {
            @Suppress("DEPRECATION")
            lm.addNmeaListener(nmea, handler)
        }.getOrDefault(false)
        if (!added) {
            runCatching { out.close() }
            log("gps: NMEA listener refused")
            return
        }
        io = Executors.newSingleThreadExecutor { Thread(it, "gps-nmea").apply { isDaemon = true } }
        writer = out
        recordFile = file
        recordStarted = SystemClock.elapsedRealtime()
        recordedLines = 0
        recording = true
        log("gps: recording NMEA to ${file.name}")
    }

    fun stopRecording() {
        if (!recording) return
        recording = false
        runCatching { manager?.removeNmeaListener(nmea) }
        val out = writer
        writer = null
        io?.let { executor ->
            executor.execute { runCatching { out?.close() } }
            executor.shutdown()
        }
        io = null
        log("gps: NMEA recording ${recordFile?.name} stopped after $recordedLines lines")
    }

    private fun take(location: Location) {
        val known = fixNanos
        if (known != null && location.elapsedRealtimeNanos < known) return
        fixNanos = location.elapsedRealtimeNanos
        accuracy = if (location.hasAccuracy()) location.accuracy else null
    }

    companion object {
        /** Where "Gravar NMEA" writes; the host may add it to the stick copy. */
        fun nmeaDirectory(context: Context): File = File(context.filesDir, "gps")

        private const val KEEP_FILES = 10
        private const val MAX_RECORD_MILLIS = 30 * 60_000L

        fun constellation(type: Int): String = when (type) {
            GnssStatus.CONSTELLATION_GPS -> "G"
            GnssStatus.CONSTELLATION_GLONASS -> "R"
            GnssStatus.CONSTELLATION_GALILEO -> "E"
            GnssStatus.CONSTELLATION_BEIDOU -> "C"
            GnssStatus.CONSTELLATION_QZSS -> "J"
            GnssStatus.CONSTELLATION_SBAS -> "S"
            7 -> "I" // IRNSS (API 29)
            else -> "?"
        }
    }
}

/** Ajustes 3 with the real GPS: starts the test while the section is open. */
@Composable
internal fun GpsSection(env: DashEnv) {
    val context = LocalContext.current
    val test = remember { GpsTest(context, env.settings::log) }
    DisposableEffect(test) {
        test.start()
        onDispose { test.stop() }
    }
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtimeNanos()) }
    LaunchedEffect(test) {
        while (true) {
            kotlinx.coroutines.delay(1_000L)
            now = SystemClock.elapsedRealtimeNanos()
            // The permission may arrive while the screen is open.
            if (test.state == GpsState.NO_PERMISSION && test.hasPermission()) test.start()
        }
    }
    val ui = GpsUi(
        state = test.state,
        satellites = test.satellites,
        fixAgeMillis = test.fixNanos?.let { (now - it).coerceAtLeast(0L) / 1_000_000 },
        accuracyMeters = test.accuracy,
        runningMillis = now / 1_000_000 - test.startedAt,
        recording = test.recording,
        recordedLines = test.recordedLines,
    )
    GpsContent(
        ui,
        GpsCallbacks(
            retest = test::restart,
            record = { if (test.recording) test.stopRecording() else test.startRecording() },
            allow = { env.settings.requestPermissions(listOf(Manifest.permission.ACCESS_FINE_LOCATION)) },
        ),
    )
}

@Composable
internal fun GpsContent(ui: GpsUi, callbacks: GpsCallbacks) {
    val m = LocalDashMetrics.current
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.offset(m.d(312), m.d(124)).width(m.d(340))) {
            Caps(tr("dash.settings.gps.kicker"))
            Gap(6)
            val (title, body) = gpsTexts(ui)
            Serif(title, 32f, maxLines = 2)
            Gap(8)
            Body(body, size = 17f)
            if (ui.state == GpsState.RUNNING || ui.state == GpsState.DISABLED) {
                Gap(4)
                SignalChart(ui.satellites)
            }
            Gap(16)
            Row(horizontalArrangement = Arrangement.spacedBy(m.d(10))) {
                when (ui.state) {
                    GpsState.NO_PERMISSION -> Pill(tr("dash.settings.gps.allow"), callbacks.allow, style = PillStyle.PRIMARY, padding = 24)
                    GpsState.NO_GPS -> Unit
                    else -> {
                        Pill(tr("dash.settings.gps.retest"), callbacks.retest, padding = 18)
                        Pill(
                            if (ui.recording) tr("dash.settings.gps.recording", "lines" to ui.recordedLines) else tr("dash.settings.gps.record"),
                            callbacks.record,
                            style = PillStyle.GHOST,
                            padding = 14,
                            color = if (ui.recording) DashColors.Accent else null,
                        )
                    }
                }
            }
        }
        DashCard(
            Modifier.offset(m.d(676), m.d(124)).size(m.d(300), m.d(360)),
            ring = DashColors.Ring,
            radius = 20,
            padding = 0,
        ) {
            Column(Modifier.padding(horizontal = m.d(22), vertical = m.d(20))) {
                Caps(tr("dash.settings.gps.without.kicker"), size = 14f)
                Gap(12)
                Column(verticalArrangement = Arrangement.spacedBy(m.d(10))) {
                    for (key in listOf("refuel", "trips", "calculator", "dates")) {
                        CheckLine(tr("dash.settings.gps.without.$key"))
                    }
                }
                Gap(14)
                Rule()
                Gap(12)
                Body(tr("dash.settings.gps.without.stops"), size = 15f, line = 1.4f)
            }
        }
    }
}

/** One sentence (the title) and the detail under it. */
private fun gpsTexts(ui: GpsUi): Pair<String, String> {
    val visible = ui.satellites.size
    val used = ui.satellites.count { it.used }
    val fresh = ui.fixAgeMillis != null && ui.fixAgeMillis < FRESH_FIX_MILLIS
    return when {
        ui.state == GpsState.NO_PERMISSION -> tr("dash.settings.gps.no_permission.title") to tr("dash.settings.gps.no_permission.body")
        ui.state == GpsState.NO_GPS -> tr("dash.settings.gps.no_gps.title") to tr("dash.settings.gps.no_gps.body")
        ui.state == GpsState.DISABLED -> tr("dash.settings.gps.disabled.title") to tr("dash.settings.gps.disabled.body")
        fresh -> tr("dash.settings.gps.ok.title") to (
            tr("dash.settings.gps.ok.body", "used" to used, "visible" to visible) +
                (ui.accuracyMeters?.let { " " + tr("dash.settings.gps.ok.accuracy", "meters" to CarFormat.number(it.toDouble(), 0)) } ?: "")
            )
        else -> {
            val title = ui.fixAgeMillis?.let { tr("dash.settings.gps.lost.title", "age" to age(it)) } ?: tr("dash.settings.gps.never.title")
            val body = when {
                visible == 0 && ui.runningMillis >= NO_ANTENNA_MILLIS -> tr("dash.settings.gps.none_visible")
                visible == 0 -> tr("dash.settings.gps.searching")
                used == 0 -> tr("dash.settings.gps.visible_unused", "visible" to visible) + " " + tr("dash.settings.gps.check_antenna")
                else -> tr("dash.settings.gps.visible_used", "visible" to visible, "used" to used)
            }
            title to body
        }
    }
}

private fun age(millis: Long): String {
    val seconds = millis / 1000
    return when {
        seconds < 60 -> tr("dash.settings.gps.age.seconds", "value" to seconds)
        seconds < 3600 -> tr("dash.settings.gps.age.minutes", "value" to seconds / 60)
        seconds < 48 * 3600 -> tr("dash.settings.gps.age.hours", "value" to seconds / 3600)
        else -> tr("dash.settings.gps.age.days", "value" to seconds / 86_400)
    }
}

private const val FRESH_FIX_MILLIS = 10_000L
private const val NO_ANTENNA_MILLIS = 120_000L

/**
 * The 340 × 152 C/N0 chart of Ajustes 3: up to 8 bars, 28 px wide every 42 px, 2 px per dB on a
 * baseline at y 130, the dashed "bom a partir de 30 dB" line, the dB over each bar and the
 * satellite under it; empty slots are 4 px stubs.
 */
@Composable
private fun SignalChart(satellites: List<SatelliteBar>) {
    val m = LocalDashMetrics.current
    val bars = satellites.sortedWith(compareByDescending<SatelliteBar> { it.used }.thenByDescending { it.cn0 }).take(SLOTS)
    val goodY = BASELINE - GOOD_DB * PX_PER_DB
    // The legend hugs the 30 dB line as in the mockup, unless bars under it would cross it: then it goes to the top.
    val crowded = bars.drop(4).any { it.cn0 >= 22f }
    Box(Modifier.size(m.d(340), m.d(152))) {
        Canvas(Modifier.fillMaxSize()) {
            val k = m.k * density
            drawLine(
                DashColors.ButtonRing, Offset(0f, goodY * k), Offset(size.width, goodY * k), strokeWidth = 1f * density,
                pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(3f * k, 4f * k)),
            )
            for (slot in 0 until SLOTS) {
                val x = (6 + 42 * slot) * k
                val bar = bars.getOrNull(slot)
                if (bar == null) {
                    drawRoundRect(DashColors.Rule, Offset(x, (BASELINE - 4) * k), Size(28 * k, 4 * k), CornerRadius(2 * k))
                } else {
                    val h = (bar.cn0.coerceIn(1f, MAX_DB) * PX_PER_DB) * k
                    drawRoundRect(
                        if (bar.used) DashColors.Accent else DashColors.Muted,
                        Offset(x, BASELINE * k - h), Size(28 * k, h), CornerRadius(3 * k),
                    )
                }
            }
            drawLine(DashColors.ButtonRing, Offset(0f, BASELINE * k), Offset(size.width, BASELINE * k), strokeWidth = 1f * density)
        }
        BasicText(
            tr("dash.settings.gps.chart.good"),
            style = DashText.body(14f, DashColors.Muted, line = 1.2f, align = TextAlign.End),
            modifier = Modifier.fillMaxWidth().offset(y = m.d(if (crowded) 0f else goodY - 20)),
        )
        bars.forEachIndexed { slot, bar ->
            val top = BASELINE - bar.cn0.coerceIn(1f, MAX_DB) * PX_PER_DB
            val x = 6 + 42 * slot - 7
            BasicText(
                CarFormat.number(bar.cn0.toDouble(), 0),
                style = DashText.body(13f, DashColors.Ink, line = 1.2f, align = TextAlign.Center),
                modifier = Modifier.offset(m.d(x), m.d(top - 18)).width(m.d(42)),
            )
            BasicText(
                bar.label,
                style = DashText.body(13f, DashColors.Muted, line = 1.2f, align = TextAlign.Center),
                modifier = Modifier.offset(m.d(x), m.d(BASELINE + 5)).width(m.d(42)),
            )
        }
    }
}

private const val SLOTS = 8
private const val BASELINE = 130f
private const val PX_PER_DB = 2f
private const val GOOD_DB = 30f
private const val MAX_DB = 50f
