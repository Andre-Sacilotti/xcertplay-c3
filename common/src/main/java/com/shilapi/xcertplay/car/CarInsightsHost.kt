package com.shilapi.xcertplay.car

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.shilapi.xcertplay.obd.DtcReport
import com.shilapi.xcertplay.obd.ObdReading
import com.shilapi.xcertplay.obd.ObdSurveyResult
import com.shilapi.xcertplay.obd.insight.CarAlert
import com.shilapi.xcertplay.obd.insight.CarInsights
import com.shilapi.xcertplay.obd.insight.InsightEvent
import com.shilapi.xcertplay.obd.insight.InsightSettings
import com.shilapi.xcertplay.obd.insight.InsightSnapshot
import com.shilapi.xcertplay.obd.insight.MaintenanceItem
import com.shilapi.xcertplay.obd.insight.Refuel
import com.shilapi.xcertplay.obd.insight.TripSummary
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * Runs [CarInsights] for the app: feeds it the OBD readings, keeps its state in a file (the head
 * unit loses power with the ignition, so the state is saved every 30 s and on refuels and trip ends, not on exit), and
 * publishes what the UI shows as Compose state on the main thread.
 */
class CarInsightsHost(context: Context, private val log: (String) -> Unit) : CarObdController.Observer {
    private val appContext = context.applicationContext
    private val file = File(appContext.filesDir, STATE_FILE)
    private val insights = CarInsights()
    private val main = Handler(Looper.getMainLooper())
    private val worker: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "car-insights").apply { isDaemon = true }
    }
    @Volatile private var dirty = false
    @Volatile private var live = false
    @Volatile private var lastPublishMillis = 0L

    /** Everything the car screens show; refreshed every second while the OBD link is live. */
    var snapshot by mutableStateOf<InsightSnapshot?>(null)
        private set

    /** The thresholds and options the settings screen edits; see [updateSettings]. */
    var settings by mutableStateOf(InsightSettings())
        private set

    /**
     * The car is standing still: speed 0 for [PARKED_AFTER_MILLIS], from the OBD speed while the
     * link is live, else the GPS speed. Also true when no speed is known at all (none for
     * [UNKNOWN_AFTER_MILLIS]: a short GPS gap in a tunnel keeps the last answer). Screens with
     * forms show only while this is true.
     */
    var parked by mutableStateOf(true)
        private set

    /** Start of the trip in progress, for the GPS track; any thread. */
    @Volatile var currentTripStartMillis: Long? = null
        private set

    /** Called on the main thread when a trip ends, after it is in [snapshot]'s trips. */
    var onTripEnded: ((TripSummary) -> Unit)? = null

    @Volatile private var obdSpeed: Pair<Double, Long>? = null
    @Volatile private var gpsSpeed: Pair<Double, Long>? = null
    private var stillSince: Long? = null
    private var lastSpeedKnown: Long? = null
    private var parkedNow = true

    /** One second of live values for the charts. */
    data class MetricSample(val atMillis: Long, val values: Map<Int, Float>)

    private val latestValues = java.util.concurrent.ConcurrentHashMap<Int, Float>()
    private val history = ArrayDeque<MetricSample>()
    private val historyLock = Any()
    @Volatile private var lastHistoryMillis = 0L

    /** The last [HISTORY_CAPACITY] seconds of live readings, oldest first; feeds the charts. */
    var chartHistory by mutableStateOf<List<MetricSample>>(emptyList())
        private set

    /** Active alerts only, so the banner over CarPlay recomposes when they change, not every second. */
    var alerts by mutableStateOf<List<CarAlert>>(emptyList())
        private set

    /** Set when the fuel level jumped between trips; the UI offers the refuel form while stopped. */
    var refuelSuspected by mutableStateOf<InsightEvent.RefuelSuspected?>(null)

    /** Called on the main thread when an alert becomes active, for the sound. */
    var onAlertRaised: ((CarAlert) -> Unit)? = null

    init {
        insights.listener = ::onEvent
        worker.execute {
            val now = System.currentTimeMillis()
            restoreState(now)
            if (insights.migrateLegacyCoolantThresholds()) {
                log("insight: coolant thresholds updated to the measured fan: warn 110, critical 115, fan 107 °C")
                save()
            }
            publish(now)
        }
        worker.scheduleWithFixedDelay({ tick() }, TICK_MILLIS, TICK_MILLIS, TimeUnit.MILLISECONDS)
    }

    override fun onReading(reading: ObdReading, atMillis: Long) {
        live = true
        reading.value?.let { latestValues[reading.pid] = it.toFloat() }
        if (reading.pid == SPEED_PID) reading.value?.let { obdSpeed = it to SystemClock.elapsedRealtime() }
        insights.onReading(reading, atMillis)
        dirty = true
    }

    override fun onLinkDown(atMillis: Long) {
        live = false
        insights.onLinkDown(atMillis)
        dirty = true
        worker.execute { publish(atMillis) }
    }

    override fun onDiagnostics(report: DtcReport, atMillis: Long) {
        insights.onDiagnostics(report)
        dirty = true
        worker.execute {
            save()
            publish(System.currentTimeMillis())
        }
    }

    /** A GPS speed, from the trip track recorder; feeds [parked] when the OBD link is not live. */
    fun onGpsSpeed(kmh: Double) {
        if (kmh.isFinite()) gpsSpeed = kmh to SystemClock.elapsedRealtime()
    }

    /** Called on the main thread after the survey report was written, so the stick can be synced. */
    var onReportSaved: (() -> Unit)? = null

    override fun onSurvey(result: ObdSurveyResult, atMillis: Long) {
        // The readable report is what a person (and the stick) gets; save it even if the
        // survey failed halfway, because the error lines matter then.
        worker.execute {
            CarReport.write(appContext, result, snapshot, atMillis)
            log("car report: ${CarReport.NAME} saved, ${result.readings.size} readings, ok=${result.ok}")
            main.post { onReportSaved?.invoke() }
        }
        val codes = result.storedDtcs?.map { it.code } ?: return
        insights.onDtcs(codes, result.monitor?.milOn == true, atMillis)
        dirty = true
    }

    fun addRefuel(refuel: Refuel) = change {
        insights.addRefuel(refuel)
        log(
            "insight: refuel %.2f L %s R$ %.2f full=%s odometer=%s".format(
                Locale.US, refuel.liters, refuel.fuel, refuel.totalReais, refuel.fullTank, refuel.odometerKm,
            ),
        )
    }

    fun deleteRefuel(atMillis: Long) = change { insights.deleteRefuel(atMillis) }
    fun setOdometer(km: Double) = change {
        insights.setOdometer(km, System.currentTimeMillis())
        log("insight: odometer set to %.0f km".format(Locale.US, km))
    }
    fun markMaintenanceDone(id: String, atKm: Double?) = change { insights.markMaintenanceDone(id, atKm, System.currentTimeMillis()) }
    fun updateMaintenanceItem(item: MaintenanceItem) = change { insights.updateMaintenanceItem(item) }
    fun dismiss(alertKey: String) = change { insights.dismiss(alertKey, System.currentTimeMillis()) }

    /** Thresholds, the break reminder and the rest of [InsightSettings]; saved with the state. */
    fun updateSettings(settings: InsightSettings) = change {
        insights.updateSettings(settings)
        val t = settings.thresholds
        log(
            "insight: settings coolant %.0f/%.0f °C, charging %.1f/%.1f V, break reminder %s".format(
                Locale.US, t.coolantWarnC, t.coolantCriticalC, t.chargingLowVolts, t.chargingCriticalVolts, settings.breakReminder,
            ),
        )
    }

    /**
     * "Marcar": something odd just happened. Logs it with the current values and writes the last
     * [MARK_WINDOW_MILLIS] of [chartHistory] to `files/marks/mark-<stamp>.csv` (copied to the
     * stick's `marcas/`). [note] is an optional word for the log.
     */
    fun markEvent(note: String? = null) {
        val now = System.currentTimeMillis()
        val samples = synchronized(historyLock) { history.filter { it.atMillis >= now - MARK_WINDOW_MILLIS } }
        val values = HashMap(latestValues)
        worker.execute {
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date(now))
            val name = "mark-$stamp.csv"
            val written = runCatching {
                val dir = marksDirectory(appContext)
                dir.mkdirs()
                File(dir, name).writeText(MarkCsv.format(samples))
                dir.listFiles { f -> f.name.startsWith("mark-") && f.name.endsWith(".csv") }.orEmpty()
                    .sortedByDescending { it.name }.drop(MAX_MARKS).forEach { it.delete() }
            }
            val summary = MarkCsv.ORDER.mapNotNull { pid -> values[pid]?.let { "${MarkCsv.columnName(pid)}=%.1f".format(Locale.US, it) } }.joinToString(" ")
            log(
                "insight: mark $stamp${note?.let { " \"$it\"" } ?: ""}: ${samples.size} s of readings" +
                    (if (written.isSuccess) " in marks/$name" else " not saved (${written.exceptionOrNull()})") +
                    if (summary.isNotEmpty()) "; now $summary" else "",
            )
        }
    }

    /** The saved state as text, for the log export and the USB stick copy. */
    fun exportText(): String = insights.save()

    fun close() {
        worker.execute { save() }
        worker.shutdown()
        runCatching { worker.awaitTermination(2, TimeUnit.SECONDS) }
        main.removeCallbacksAndMessages(null)
    }

    private fun change(action: () -> Unit) {
        worker.execute {
            runCatching(action).onFailure { log("insight: update failed: $it") }
            save()
            publish(System.currentTimeMillis())
        }
    }

    private fun tick() {
        try {
            val now = System.currentTimeMillis()
            if (now - lastInsightTickMillis >= INSIGHT_TICK_MILLIS) {
                lastInsightTickMillis = now
                insights.onTick(now)
            }
            if (live) sampleHistory(now)
            updateParked()
            if (live || now - lastPublishMillis >= IDLE_PUBLISH_MILLIS) publish(now)
            if (dirty && now - lastSaveMillis >= SAVE_MILLIS) save()
        } catch (e: Throwable) {
            // A throw would cancel the schedule for good: no more saving or refreshing.
            logThrottled("insight: tick failed: $e")
        }
    }

    @Volatile private var lastSaveMillis = 0L
    private var lastInsightTickMillis = 0L

    private fun save() {
        if (saveBlocked) return
        dirty = false
        lastSaveMillis = System.currentTimeMillis()
        runCatching {
            val temp = File(file.parentFile, "$STATE_FILE.tmp")
            temp.writeText(insights.save())
            if (!temp.renameTo(file)) {
                file.delete()
                temp.renameTo(file)
            }
            backupDaily()
        }.onFailure { log("insight: save failed: $it") }
    }

    /** Set when the state file exists but no copy of it could be read: saving would erase the history. */
    @Volatile private var saveBlocked = false

    /**
     * Loads the saved state; when it cannot be read, keeps it aside and falls back to the newest
     * daily backup, so an update with a bug in the reader never wipes the trips and refuels.
     */
    private fun restoreState(now: Long) {
        if (!file.exists()) return
        val main = runCatching { file.readText() }.getOrNull()
        val first = main?.let { text -> runCatching { insights.restore(text, now) } }
        if (first?.getOrNull() == 0) return
        log(
            if (first?.isSuccess == true) "insight: restore skipped ${first.getOrNull()} unreadable line(s)"
            else "insight: restore failed: ${first?.exceptionOrNull()}",
        )
        val kept = File(appContext.filesDir, "car-insights.unreadable-${System.currentTimeMillis()}.txt")
        runCatching { file.copyTo(kept, overwrite = true) }
            .onSuccess { log("insight: kept the original state as ${kept.name}") }
        // Load whichever readable copy holds the most history: the partial main file or a backup.
        var best: Pair<String, Int>? = if (first?.isSuccess == true && main != null) main to historySize(now) else null
        var bestName = STATE_FILE
        for (backup in backups()) {
            val text = runCatching { backup.readText() }.getOrNull() ?: continue
            if (runCatching { insights.restore(text, now) }.getOrNull() != 0) continue
            val size = historySize(now)
            if (best == null || size > best.second) {
                best = text to size
                bestName = backup.name
            }
        }
        val chosen = best
        if (chosen != null) {
            insights.restore(chosen.first, now)
            log("insight: loaded $bestName (${chosen.second} trips and refuels)")
        } else {
            insights.restore("", now)
        }
        if (chosen == null && !kept.exists()) {
            // Nothing readable and not even a copy could be made: leave the file alone.
            saveBlocked = true
            log("insight: saving disabled so the unreadable state is not overwritten")
        }
    }

    private fun historyLines(f: File): Int =
        runCatching { f.useLines { lines -> lines.count { it.startsWith("trip\t") || it.startsWith("refuel\t") } } }.getOrDefault(0)

    private fun historySize(now: Long): Int = insights.snapshot(now).let { it.trips.size + it.refuels.size }

    private val backupDir get() = File(appContext.filesDir, BACKUP_DIR)

    /** Newest first. */
    fun backups(): List<File> =
        backupDir.listFiles { f -> f.name.startsWith("car-insights-") && f.name.endsWith(".txt") }
            .orEmpty().sortedByDescending { it.name }

    /** One copy a day of the saved state, the last [BACKUP_DAYS] days. */
    private fun backupDaily() {
        val day = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.ROOT).format(java.util.Date())
        val target = File(backupDir, "car-insights-$day.txt")
        if (target.exists() && System.currentTimeMillis() - target.lastModified() < BACKUP_REFRESH_MILLIS) return
        // Never replace a backup with one holding less history: that is the copy a bad load would need.
        if (target.exists() && historyLines(file) < historyLines(target)) return
        backupDir.mkdirs()
        file.copyTo(target, overwrite = true)
        backups().drop(BACKUP_DAYS).forEach { it.delete() }
    }

    private var lastThrottledLog = 0L

    /** Repeating failures log once a minute, not once a second. */
    private fun logThrottled(message: String) {
        val now = System.currentTimeMillis()
        if (now - lastThrottledLog < 60_000L) return
        lastThrottledLog = now
        log(message)
    }

    /** On the worker, every tick. */
    private fun updateParked() {
        val now = SystemClock.elapsedRealtime()
        val obd = obdSpeed?.takeIf { live && now - it.second <= OBD_SPEED_FRESH_MILLIS }
        val gps = gpsSpeed?.takeIf { now - it.second <= GPS_SPEED_FRESH_MILLIS }
        val moving = when {
            obd != null -> obd.first > 0.0
            gps != null -> gps.first > GPS_MOVING_KMH
            else -> null
        }
        if (moving != null) lastSpeedKnown = now
        val next = when (moving) {
            true -> {
                stillSince = null
                false
            }
            false -> {
                val since = stillSince ?: now.also { stillSince = it }
                // Already parked (speed was unknown, e.g. OBD just connected) stays parked; only a
                // car that was moving waits the 3 s.
                parkedNow || now - since >= PARKED_AFTER_MILLIS
            }
            null -> {
                stillSince = null
                // Nothing known: parked, unless a moment ago the car was known to be moving.
                parkedNow || lastSpeedKnown.let { it == null || now - it >= UNKNOWN_AFTER_MILLIS }
            }
        }
        if (next == parkedNow) return
        parkedNow = next
        main.post { parked = next }
    }

    /** One sample a second, so a chart of the last [HISTORY_CAPACITY] seconds stays small. */
    private fun sampleHistory(now: Long) {
        if (now - lastHistoryMillis < HISTORY_STEP_MILLIS) return
        lastHistoryMillis = now
        val sample = MetricSample(now, HashMap(latestValues))
        val copy = synchronized(historyLock) {
            history.addLast(sample)
            while (history.size > HISTORY_CAPACITY) history.removeFirst()
            ArrayList(history)
        }
        main.post { chartHistory = copy }
    }

    private fun publish(now: Long) {
        lastPublishMillis = now
        val next = runCatching { insights.snapshot(now) }.getOrElse {
            logThrottled("insight: snapshot failed: $it")
            return
        }
        currentTripStartMillis = next.currentTrip?.startMillis
        val nextSettings = insights.settings
        main.post {
            snapshot = next
            alerts = next.alerts
            if (settings != nextSettings) settings = nextSettings
        }
    }

    private fun onEvent(event: InsightEvent) {
        when (event) {
            is InsightEvent.TripEnded -> {
                log("insight: trip ended ${describe(event.trip)}")
                dirty = true
                worker.execute {
                    save()
                    publish(System.currentTimeMillis())
                    main.post { onTripEnded?.invoke(event.trip) }
                }
            }
            is InsightEvent.AlertRaised -> {
                log("insight: alert ${event.alert.key} ${event.alert.level}: ${event.alert.title}: ${event.alert.message}")
                main.post { onAlertRaised?.invoke(event.alert) }
            }
            is InsightEvent.RefuelSuspected -> {
                log("insight: refuel suspected ${event.levelBeforePercent}% -> ${event.levelAfterPercent}%")
                main.post { refuelSuspected = event }
            }
        }
    }

    private fun describe(trip: TripSummary): String =
        ("%.1f km in %d min, max %.0f km/h, fuel %s L, coolant max %s, volts %s-%s, " +
            "eco %s, hard brakes %s accels %s, cold revs %s, engine brake %s km, idle fuel %s L, max rpm %s").format(
            Locale.US, trip.distanceKm, trip.durationMillis / 60_000, trip.maxSpeedKmh,
            trip.fuelLiters?.let { "%.2f".format(Locale.US, it) } ?: "?",
            trip.maxCoolantC?.let { "%.0f".format(Locale.US, it) } ?: "?",
            trip.minVolts?.let { "%.1f".format(Locale.US, it) } ?: "?",
            trip.maxVolts?.let { "%.1f".format(Locale.US, it) } ?: "?",
            trip.ecoScore ?: "?", trip.hardBrakes ?: "?", trip.hardAccels ?: "?", trip.coldEngineRevs ?: "?",
            trip.engineBrakeKm?.let { "%.2f".format(Locale.US, it) } ?: "?",
            trip.idleFuelLiters?.let { "%.2f".format(Locale.US, it) } ?: "?",
            trip.maxRpm?.let { "%.0f".format(Locale.US, it) } ?: "?",
        )

    companion object {
        const val STATE_FILE = "car-insights.txt"
        const val BACKUP_DIR = "car-insights-backup"
        const val MARKS_DIR = "marks"

        /** `files/marks/`: the black-box CSVs of [markEvent]. */
        fun marksDirectory(context: Context): File = File(context.filesDir, MARKS_DIR)

        private const val MARK_WINDOW_MILLIS = 3 * 60_000L
        private const val MAX_MARKS = 200
        private const val SPEED_PID = 0x0D
        private const val PARKED_AFTER_MILLIS = 3_000L
        private const val UNKNOWN_AFTER_MILLIS = 60_000L
        private const val OBD_SPEED_FRESH_MILLIS = 5_000L
        private const val GPS_SPEED_FRESH_MILLIS = 5_000L

        /** GPS speed wanders a few km/h standing still. */
        private const val GPS_MOVING_KMH = 5.0
        private const val BACKUP_DAYS = 14
        // Today's copy is refreshed at most every 10 min, so it follows the day's drives.
        private const val BACKUP_REFRESH_MILLIS = 10 * 60_000L
        private const val TICK_MILLIS = 1_000L
        private const val SAVE_MILLIS = 30_000L
        private const val INSIGHT_TICK_MILLIS = 10_000L
        private const val HISTORY_STEP_MILLIS = 1_000L

        /** 20 minutes, the longest window the charts and the alert cards show. */
        private const val HISTORY_CAPACITY = 1_200
        private const val IDLE_PUBLISH_MILLIS = 15_000L
    }
}
