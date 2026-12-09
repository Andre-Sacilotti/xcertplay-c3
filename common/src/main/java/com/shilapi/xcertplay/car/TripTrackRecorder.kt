package com.shilapi.xcertplay.car

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.shilapi.xcertplay.obd.insight.TripSummary
import java.io.File
import java.io.FileWriter
import java.io.IOException
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.roundToLong

/**
 * Records a GPS track for every trip [CarInsightsHost] sees: while a trip is current, a fix every
 * ~2 s (or every 15 m) goes to `files/trips/<tripStartMillis>.csv` (`t,lat,lon,speed`). When the
 * trip ends the track is cut down to at most [MAX_POINTS] points (Douglas–Peucker) and its two
 * ends get place names from the system geocoder in pt-BR (neighbourhood, else street, else town),
 * retried every few minutes while offline. The user's own names ([placeNames], "Casa") take
 * precedence. Keeps the newest [MAX_TRIPS] tracks.
 *
 * Needs the fine location permission; [start] does nothing without it, so the activity calls it
 * again once the permission is granted. File and geocoder work runs on one worker thread.
 */
class TripTrackRecorder(
    context: Context,
    private val host: CarInsightsHost,
    private val log: (String) -> Unit,
) {
    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "trip-track").apply { isDaemon = true }
    }

    /** `files/trips/`: one CSV per trip, plus [NAMES_FILE]. */
    val directory = File(appContext.filesDir, DIRECTORY)

    /** The geocoded names of the trip ends, `start<TAB>startName<TAB>endName<TAB>misses`. */
    val namesFile = File(directory, NAMES_FILE)

    /** The user's names for places, `files/places.txt`. */
    val placeNames = PlaceNames(File(appContext.filesDir, PlaceNames.FILE_NAME))

    /** Bumped when a track is finished, a place gets a name or tracks are pruned, so screens reload. */
    var revision by mutableIntStateOf(0)
        private set

    private class Names(val startName: String?, val endName: String?, val misses: Int)

    // Worker-thread state.
    private var recordingTrip: Long? = null
    private var lastWritten: TrackPoint? = null
    private var lastFix: TrackPoint? = null
    private var names: MutableMap<Long, Names>? = null
    private val geocodeCache = HashMap<Pair<Long, Long>, String?>()

    private val trackCache = object : LinkedHashMap<Long, List<TrackPoint>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, List<TrackPoint>>?) = size > TRACK_CACHE
    }

    private var listening = false
    private var retryScheduled = false

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) = onFix(location)

        // Android 8.1 has no default implementations of these.
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
    }

    /** Starts listening to the GPS, when the permission is there; call on the main thread, any number of times. */
    fun start() {
        if (!retryScheduled) {
            retryScheduled = true
            runCatching { worker.scheduleWithFixedDelay({ guarded("retry") { retryPending() } }, RETRY_FIRST_MILLIS, RETRY_MILLIS, TimeUnit.MILLISECONDS) }
        }
        if (listening) return
        if (appContext.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
        val manager = appContext.getSystemService(LocationManager::class.java) ?: return
        try {
            manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, FIX_MILLIS, 0f, listener, Looper.getMainLooper())
            listening = true
            log("trip track: listening to the GPS")
        } catch (e: SecurityException) {
            log("trip track: no location permission: ${e.message}")
        } catch (e: IllegalArgumentException) {
            log("trip track: no GPS provider: ${e.message}")
        }
    }

    fun close() {
        if (listening) runCatching { appContext.getSystemService(LocationManager::class.java)?.removeUpdates(listener) }
        listening = false
        worker.shutdown()
        runCatching { worker.awaitTermination(2, TimeUnit.SECONDS) }
        main.removeCallbacksAndMessages(null)
    }

    /** Wire to [CarInsightsHost.onTripEnded]; main thread. */
    fun onTripEnded(trip: TripSummary) {
        execute("finish") {
            finish(trip.startMillis)
            geocode(trip.startMillis)
            prune()
            bump()
        }
    }

    /**
     * The track of the trip that started at [startMillis], oldest point first; null when none was
     * recorded. The current trip's track is read fresh (it is still growing); finished ones are
     * cached. Reads a small file: fine from a `remember` on the main thread.
     */
    fun track(startMillis: Long): List<TrackPoint>? {
        if (startMillis != host.currentTripStartMillis) synchronized(trackCache) { trackCache[startMillis]?.let { return it } }
        val file = trackFile(startMillis)
        if (!file.isFile) return null
        val points = runCatching { TrackMath.parse(file.readText()) }.getOrNull() ?: return null
        if (points.isEmpty()) return null
        if (startMillis != host.currentTripStartMillis) synchronized(trackCache) { trackCache[startMillis] = points }
        return points
    }

    /** Where the trip that started at [startMillis] began and ended; null without a track. */
    fun places(startMillis: Long): TripPlaces? {
        val points = track(startMillis) ?: return null
        val first = points.first()
        val last = points.last()
        val geocoded = names()[startMillis]
        return TripPlaces(
            startName = placeNames.nameNear(first.lat, first.lon) ?: geocoded?.startName,
            endName = placeNames.nameNear(last.lat, last.lon) ?: geocoded?.endName,
            startLatLon = LatLon(first.lat, first.lon),
            endLatLon = LatLon(last.lat, last.lon),
        )
    }

    /** The user's name for a place within ~150 m, or null. */
    fun nameNear(lat: Double, lon: Double): String? = placeNames.nameNear(lat, lon)

    /** Names the place (replacing names within ~150 m; blank removes them) and refreshes the screens. */
    fun setName(lat: Double, lon: Double, name: String) {
        execute("name") {
            placeNames.setName(lat, lon, name)
            log("trip track: place %.4f,%.4f named \"%s\"".format(Locale.US, lat, lon, name.trim()))
            bump()
        }
    }

    /** The track CSVs, for the stick's `viagens/` folder. */
    fun trackFiles(): List<File> = directory.listFiles { f -> f.isFile && f.name.endsWith(".csv") }.orEmpty().sortedBy { it.name }

    // --- recording, on the main thread then the worker ---------------------------------------

    private fun onFix(location: Location) {
        val kmh = if (location.hasSpeed()) location.speed * 3.6 else null
        kmh?.let { host.onGpsSpeed(it) }
        val point = TrackPoint(System.currentTimeMillis(), location.latitude, location.longitude, kmh)
        execute("fix") { record(point) }
    }

    private fun record(point: TrackPoint) {
        val previousFix = lastFix
        lastFix = point
        val trip = host.currentTripStartMillis
        if (trip == null) {
            recordingTrip = null
            return
        }
        if (trip != recordingTrip) {
            recordingTrip = trip
            lastWritten = null
            // The fix just before the engine started is where the car was parked.
            if (previousFix != null && point.atMillis - previousFix.atMillis <= START_FIX_MAX_AGE_MILLIS && !trackFile(trip).exists()) {
                append(trip, previousFix)
            }
        }
        val last = lastWritten
        if (last != null && point.atMillis - last.atMillis < MIN_STEP_MILLIS && TrackMath.distanceMeters(last, point) < MIN_STEP_M) return
        append(trip, point)
    }

    private fun append(trip: Long, point: TrackPoint) {
        try {
            directory.mkdirs()
            val file = trackFile(trip)
            val fresh = !file.exists()
            FileWriter(file, true).use { out ->
                if (fresh) out.write(TrackMath.HEADER + "\n")
                out.write(TrackMath.format(point) + "\n")
            }
            if (fresh) log("trip track: recording trips/${file.name}")
            lastWritten = point
        } catch (e: IOException) {
            log("trip track: cannot write: ${e.message}")
        }
    }

    // --- finishing and naming, on the worker ----------------------------------------------------

    private fun finish(start: Long) {
        if (recordingTrip == start) {
            recordingTrip = null
            lastWritten = null
        }
        val file = trackFile(start)
        if (!file.isFile) {
            log("trip track: trip $start has no GPS track")
            return
        }
        val points = TrackMath.parse(file.readText())
        if (points.isEmpty()) {
            file.delete()
            return
        }
        val kept = TrackMath.simplify(points, MAX_POINTS)
        if (kept.size != points.size) {
            val temp = File(file.path + ".tmp")
            temp.writeText(TrackMath.format(kept))
            if (!temp.renameTo(file)) {
                file.delete()
                temp.renameTo(file)
            }
        }
        synchronized(trackCache) { trackCache.remove(start) }
        val names = names()
        if (start !in names) names[start] = Names(null, null, 0)
        saveNames()
        log("trip track: trips/${file.name} finished, ${points.size} fixes kept as ${kept.size}")
    }

    /** Fills the missing names of one trip; true when something changed. */
    private fun geocode(start: Long): Boolean {
        val entry = names()[start] ?: return false
        if (entry.startName != null && entry.endName != null) return false
        if (entry.misses >= MAX_MISSES || !Geocoder.isPresent()) return false
        val points = runCatching { TrackMath.parse(trackFile(start).readText()) }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return false
        var missed = false
        var offline = false
        fun lookup(point: TrackPoint): String? {
            if (offline) return null
            return try {
                lookupName(point.lat, point.lon).also { if (it == null) missed = true }
            } catch (e: IOException) {
                offline = true
                null
            }
        }
        val startName = entry.startName ?: lookup(points.first())
        val endName = entry.endName ?: lookup(points.last())
        if (startName == entry.startName && endName == entry.endName && !missed) return false
        names()[start] = Names(startName, endName, entry.misses + if (missed) 1 else 0)
        saveNames()
        if (startName != entry.startName || endName != entry.endName) {
            log("trip track: trip $start from ${startName ?: "?"} to ${endName ?: "?"}")
            return true
        }
        return false
    }

    /** subLocality, else thoroughfare, else locality; null when the geocoder knows nothing here. */
    @Throws(IOException::class)
    private fun lookupName(lat: Double, lon: Double): String? {
        // ~100 m cells, so the same garage is asked once.
        val key = (lat * 1_000).roundToLong() to (lon * 1_000).roundToLong()
        if (key in geocodeCache) return geocodeCache[key]
        val address: Address? = try {
            @Suppress("DEPRECATION")
            Geocoder(appContext, Locale("pt", "BR")).getFromLocation(lat, lon, 1)?.firstOrNull()
        } catch (e: IllegalArgumentException) {
            null
        }
        val name = address?.let { it.subLocality ?: it.thoroughfare ?: it.locality }?.trim()?.takeIf { it.isNotEmpty() }
        geocodeCache[key] = name
        return name
    }

    private fun retryPending() {
        val current = host.currentTripStartMillis
        val now = System.currentTimeMillis()
        var changed = false
        // A track left behind when the app died mid-trip.
        for (file in trackFiles()) {
            val start = file.name.removeSuffix(".csv").toLongOrNull() ?: continue
            if (start == current || start == recordingTrip || start in names()) continue
            if (now - file.lastModified() < ORPHAN_AGE_MILLIS) continue
            finish(start)
            changed = true
        }
        if (Geocoder.isPresent()) {
            val pending = names().filter { (_, n) -> (n.startName == null || n.endName == null) && n.misses < MAX_MISSES }.keys
                .sortedDescending().take(GEOCODE_PER_RUN)
            for (start in pending) changed = geocode(start) || changed
        }
        if (changed) {
            prune()
            bump()
        }
    }

    private fun prune() {
        val old = trackFiles().sortedByDescending { it.name.removeSuffix(".csv").toLongOrNull() ?: 0L }.drop(MAX_TRIPS)
        if (old.isEmpty()) return
        for (file in old) {
            val start = file.name.removeSuffix(".csv").toLongOrNull()
            file.delete()
            if (start != null) {
                names().remove(start)
                synchronized(trackCache) { trackCache.remove(start) }
            }
        }
        saveNames()
        log("trip track: pruned ${old.size} old tracks")
    }

    private fun names(): MutableMap<Long, Names> = synchronized(this) { names ?: readNames().also { names = it } }

    private fun readNames(): MutableMap<Long, Names> {
        val text = runCatching { if (namesFile.isFile) namesFile.readText() else "" }.getOrDefault("")
        val map = java.util.concurrent.ConcurrentHashMap<Long, Names>()
        for (line in text.lineSequence()) {
            val parts = line.split('\t')
            val start = parts.getOrNull(0)?.toLongOrNull() ?: continue
            map[start] = Names(
                parts.getOrNull(1)?.takeIf { it.isNotEmpty() },
                parts.getOrNull(2)?.takeIf { it.isNotEmpty() },
                parts.getOrNull(3)?.toIntOrNull() ?: 0,
            )
        }
        return map
    }

    private fun saveNames() {
        runCatching {
            directory.mkdirs()
            val text = names().entries.sortedBy { it.key }.joinToString("") { (start, n) ->
                "$start\t${clean(n.startName)}\t${clean(n.endName)}\t${n.misses}\n"
            }
            val temp = File(namesFile.path + ".tmp")
            temp.writeText(text)
            if (!temp.renameTo(namesFile)) {
                namesFile.delete()
                temp.renameTo(namesFile)
            }
        }.onFailure { log("trip track: cannot save names: $it") }
    }

    private fun clean(name: String?): String = name?.replace(Regex("[\\t\\r\\n]+"), " ") ?: ""

    private fun trackFile(start: Long) = File(directory, "$start.csv")

    private fun bump() {
        main.post { revision++ }
    }

    private fun execute(what: String, action: () -> Unit) {
        runCatching { worker.execute { guarded(what, action) } }
    }

    private fun guarded(what: String, action: () -> Unit) {
        try {
            action()
        } catch (e: Throwable) {
            log("trip track: $what failed: $e")
        }
    }

    companion object {
        const val DIRECTORY = "trips"
        const val NAMES_FILE = "names.txt"
        const val MAX_POINTS = 200
        const val MAX_TRIPS = 200
        private const val FIX_MILLIS = 2_000L
        private const val MIN_STEP_MILLIS = 2_000L
        private const val MIN_STEP_M = 15.0
        private const val START_FIX_MAX_AGE_MILLIS = 120_000L
        private const val RETRY_FIRST_MILLIS = 30_000L
        private const val RETRY_MILLIS = 5 * 60_000L
        private const val ORPHAN_AGE_MILLIS = 10 * 60_000L
        private const val GEOCODE_PER_RUN = 10
        private const val MAX_MISSES = 5
        private const val TRACK_CACHE = 24
    }
}
