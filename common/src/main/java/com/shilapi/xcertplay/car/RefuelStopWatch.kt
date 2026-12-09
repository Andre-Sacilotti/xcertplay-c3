package com.shilapi.xcertplay.car

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Notices fuel stops without asking the driver anything (plan, "Abastecimento"):
 * - [here]: the fuel station the car stands at right now (within [HERE_METERS] of an OSM
 *   station, with a fresh GPS fix), for the calculator at the pump and the form's title;
 * - [stop]: the engine was off for 2–30 min within [STOP_METERS] of a station and then started
 *   again, for the "Abasteceu?" card.
 *
 * The engine state comes from the OBD rpm ([CarObdController.latestRpm]). The head unit usually
 * loses power with the ignition, so the last moment and place the engine was seen running are
 * kept in preferences and compared at the next start. The position comes from the GPS through
 * [LocationManager]; without the location permission or the station asset nothing is detected
 * and the screens fall back to [CarInsightsHost.refuelSuspected] and the manual buttons.
 *
 * One per process; [start] is idempotent and runs on the main thread.
 */
object RefuelStopWatch {
    /** An engine stop next to a station. [stoppedAtMillis] is when the engine was last seen running. */
    data class StationStop(
        val station: String,
        val stoppedAtMillis: Long,
        val minutes: Int,
        val restartedAtMillis: Long,
    )

    /** The station the car is at now; null away from one or without a recent fix. */
    var here by mutableStateOf<FuelStations.Station?>(null)
        private set

    /** The last stop next to a station, until [consumeStop]. */
    var stop by mutableStateOf<StationStop?>(null)
        private set

    /** When the engine was last seen starting (wall clock); 0 before the first start this process saw. */
    var lastStartMillis by mutableStateOf(0L)
        private set

    /** False until the station table is loaded (or when it cannot be). */
    var stationsReady by mutableStateOf(false)
        private set

    private const val TAG = "xcertplay-refuel"
    private const val PREFS = "dash_refuel_watch"
    private const val KEY_RUN_AT = "running_at"
    private const val KEY_RUN_LAT = "running_lat"
    private const val KEY_RUN_LON = "running_lon"
    private const val POLL_MILLIS = 2_000L
    private const val SAVE_MILLIS = 10_000L
    private const val RPM_RUNNING = 300.0
    private const val RPM_FRESH_MILLIS = 10_000L
    private const val FIX_FRESH_MILLIS = 20_000L
    private const val FIX_MILLIS = 3_000L
    private const val MIN_STOP_MILLIS = 2 * 60_000L
    private const val MAX_STOP_MILLIS = 30 * 60_000L
    private const val LISTEN_RETRY_MILLIS = 30_000L
    /** How long [here] outlives the last fix (a fuel station's roof blocks GPS). */
    private const val HERE_STALE_MILLIS = 10 * 60_000L
    /** How long an engine start waits for the station table before it is let go. */
    private const val START_WAIT_MILLIS = 60_000L
    const val HERE_METERS = 40.0
    const val STOP_METERS = 60.0

    private val main = Handler(Looper.getMainLooper())
    private var context: Context? = null
    private var obd: CarObdController? = null
    private var prefs: SharedPreferences? = null
    private var started = false
    private var listening = false
    private var wasRunning: Boolean? = null
    private var lastSavedElapsed = 0L
    private var fix: Location? = null
    private var fixElapsed = 0L
    private var lastListenTry = 0L
    /** An engine start waiting for the station table (it loads in the background after boot). */
    private var pendingStart: PendingStart? = null

    /** The engine started at [atMillis]; it last ran at [lastRunningMillis], at [lat], [lon]. */
    private class PendingStart(val atMillis: Long, val lastRunningMillis: Long, val lat: Double, val lon: Double)

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            fix = location
            fixElapsed = SystemClock.elapsedRealtime()
        }

        // Android 8.1 has no default implementations of these.
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
    }

    private val poll = object : Runnable {
        override fun run() {
            runCatching { tick() }.onFailure { Log.w(TAG, "refuel watch tick failed", it) }
            main.postDelayed(this, POLL_MILLIS)
        }
    }

    /** Starts watching; safe to call on every composition. [obd] may arrive later. */
    fun start(context: Context, obd: CarObdController?) {
        if (obd != null) this.obd = obd
        if (started) {
            if (!listening) listen()
            return
        }
        started = true
        val app = context.applicationContext
        this.context = app
        prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        Thread({
            val table = FuelStations.load(app) { Log.i(TAG, it) }
            main.post { stationsReady = table != null }
        }, "fuel-stations").apply { isDaemon = true }.start()
        listen()
        main.post(poll)
    }

    /** The "Abasteceu?" question was answered or turned into a reminder. */
    fun consumeStop() {
        stop = null
    }

    /** For previews and tests: pretend the car stopped at [station]. */
    fun simulateStop(value: StationStop?) {
        stop = value
    }

    /** The station within [maxMeters] of the latest fix, for a title; null without one. */
    fun stationNear(maxMeters: Double = STOP_METERS): FuelStations.Station? {
        val location = freshFix() ?: return null
        return FuelStations.ifLoaded()?.nearest(location.latitude, location.longitude, maxMeters)
    }

    @SuppressLint("MissingPermission")
    private fun listen() {
        val app = context ?: return
        lastListenTry = SystemClock.elapsedRealtime()
        if (app.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
        val manager = app.getSystemService(LocationManager::class.java) ?: return
        try {
            manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, FIX_MILLIS, 0f, listener, Looper.getMainLooper())
            listening = true
            manager.getLastKnownLocation(LocationManager.GPS_PROVIDER)?.let { known ->
                if (System.currentTimeMillis() - known.time <= FIX_FRESH_MILLIS) {
                    fix = known
                    fixElapsed = SystemClock.elapsedRealtime() - (System.currentTimeMillis() - known.time).coerceAtLeast(0)
                }
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "no location permission: ${e.message}")
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "no GPS provider: ${e.message}")
        }
    }

    private fun freshFix(): Location? = fix?.takeIf { SystemClock.elapsedRealtime() - fixElapsed <= FIX_FRESH_MILLIS }

    private fun tick() {
        val location = freshFix()
        val stations = FuelStations.ifLoaded()
        // A pump roof can hide the sky: without a fresh fix the station stays for a while.
        val keep = location == null && fix != null && SystemClock.elapsedRealtime() - fixElapsed <= HERE_STALE_MILLIS
        val near = when {
            keep -> here
            location != null && stations != null -> stations.nearest(location.latitude, location.longitude, HERE_METERS)
            else -> null
        }
        // Only a different station is news: the distance changes with every fix.
        if (near?.lat != here?.lat || near?.lon != here?.lon) {
            Log.i(TAG, if (near != null) "at a fuel station (${near.distanceMeters.toInt()} m)" else "away from fuel stations")
            here = near
        }
        val elapsed = SystemClock.elapsedRealtime()
        // The location permission may come after the first start.
        if (!listening && elapsed - lastListenTry >= LISTEN_RETRY_MILLIS) listen()

        val rpm = obd?.latestRpm ?: return
        val running = rpm.first >= RPM_RUNNING && elapsed - rpm.second <= RPM_FRESH_MILLIS
        val previous = wasRunning
        wasRunning = running
        if (!running) return
        val now = System.currentTimeMillis()
        if (previous != true) {
            pendingStart = startFromSaved(now)
            lastStartMillis = now
        }
        pendingStart?.let { start ->
            if (stations != null) {
                pendingStart = null
                onEngineStart(start, location, stations)
            } else if (now - start.atMillis > START_WAIT_MILLIS) {
                pendingStart = null
            }
        }
        if (elapsed - lastSavedElapsed >= SAVE_MILLIS || previous != true) {
            lastSavedElapsed = elapsed
            prefs?.edit()?.apply {
                putLong(KEY_RUN_AT, now)
                if (location != null) {
                    putFloat(KEY_RUN_LAT, location.latitude.toFloat())
                    putFloat(KEY_RUN_LON, location.longitude.toFloat())
                } else {
                    remove(KEY_RUN_LAT)
                    remove(KEY_RUN_LON)
                }
            }?.apply()
        }
    }

    /**
     * Where and when the engine last ran, read before this start overwrites it; null when the
     * stop was too short or too long for a refuel, or its place is unknown.
     */
    private fun startFromSaved(now: Long): PendingStart? {
        val saved = prefs ?: return null
        val lastRunning = saved.getLong(KEY_RUN_AT, 0L)
        if (lastRunning <= 0L || !saved.contains(KEY_RUN_LAT)) return null
        if (now - lastRunning !in MIN_STOP_MILLIS..MAX_STOP_MILLIS) return null
        return PendingStart(now, lastRunning, saved.getFloat(KEY_RUN_LAT, 0f).toDouble(), saved.getFloat(KEY_RUN_LON, 0f).toDouble())
    }

    /** The engine runs again after a refuel-sized stop: was the car next to a station? */
    private fun onEngineStart(start: PendingStart, location: Location?, stations: FuelStations) {
        // Where the car stands now must be where it stopped (a fix may not be back yet).
        if (location != null) {
            val moved = FloatArray(1)
            Location.distanceBetween(start.lat, start.lon, location.latitude, location.longitude, moved)
            if (moved[0] > 2 * STOP_METERS) return
        }
        val station = stations.nearest(start.lat, start.lon, STOP_METERS) ?: return
        val off = start.atMillis - start.lastRunningMillis
        Log.i(TAG, "engine off ${off / 60_000} min next to a fuel station (${station.distanceMeters.toInt()} m)")
        stop = StationStop(station.name, start.lastRunningMillis, ((off + 30_000) / 60_000).toInt(), start.atMillis)
    }
}
