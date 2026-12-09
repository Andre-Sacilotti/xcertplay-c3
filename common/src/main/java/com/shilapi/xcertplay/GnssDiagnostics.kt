package com.shilapi.xcertplay

import android.annotation.SuppressLint
import android.content.Context
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * Reports how well the head unit's own GPS works, to the session log, so a log export shows whether
 * the receiver has an antenna and gets a usable fix. Head units often ship with the GPS antenna
 * left unplugged: then satellites are never seen at all.
 *
 * Logs on the first fix and then a summary every [SUMMARY_PERIOD_MILLIS] for the first
 * [FAST_PHASE_MILLIS], then every [SLOW_PERIOD_MILLIS]. Runs on the main looper; callers must
 * hold ACCESS_FINE_LOCATION before [start].
 */
class GnssDiagnostics(context: Context, private val log: (String) -> Unit) {
    private val locationManager = context.getSystemService(LocationManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var startedAt = 0L
    private var running = false
    private var satellitesSeen = 0
    private var satellitesUsed = 0
    private var strongestCn0 = 0f
    private var firstFixMillis: Int? = null
    private var lastLocation: Location? = null
    private var maxSatellitesSeen = 0

    /** For Início 2's GPS line: a fix in the last 30 s, satellites used (or seen), time to first fix. */
    fun homeStatus(): com.shilapi.xcertplay.ui.dash.home.HomeGpsStatus? {
        if (!running) return null
        val location = lastLocation
        val fix = location != null && SystemClock.elapsedRealtime() - location.elapsedRealtimeNanos / 1_000_000 <= FIX_FRESH_MILLIS
        return com.shilapi.xcertplay.ui.dash.home.HomeGpsStatus(
            fix = fix,
            satellites = (if (fix) satellitesUsed else satellitesSeen).takeIf { it > 0 },
            firstFixSeconds = firstFixMillis?.let { it / 1000 },
        )
    }

    private val statusCallback = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(status: GnssStatus) {
            var used = 0
            var strongest = 0f
            for (index in 0 until status.satelliteCount) {
                if (status.usedInFix(index)) used++
                strongest = maxOf(strongest, status.getCn0DbHz(index))
            }
            satellitesSeen = status.satelliteCount
            satellitesUsed = used
            strongestCn0 = strongest
            maxSatellitesSeen = maxOf(maxSatellitesSeen, satellitesSeen)
        }

        override fun onFirstFix(ttffMillis: Int) {
            firstFixMillis = ttffMillis
            log("gps: first fix after ${ttffMillis / 1000} s; ${summary()}")
        }
    }

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            lastLocation = location
        }

        @Deprecated("Required on API < 29")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        override fun onProviderEnabled(provider: String) = Unit
        override fun onProviderDisabled(provider: String) = Unit
    }

    private val periodicSummary = object : Runnable {
        override fun run() {
            if (!running) return
            log("gps: ${summary()}")
            val elapsed = SystemClock.elapsedRealtime() - startedAt
            handler.postDelayed(this, if (elapsed < FAST_PHASE_MILLIS) SUMMARY_PERIOD_MILLIS else SLOW_PERIOD_MILLIS)
        }
    }

    @SuppressLint("MissingPermission")
    fun start() {
        if (running) return
        val manager = locationManager
        if (manager == null) {
            log("gps: no LocationManager on this device")
            return
        }
        val providers = runCatching { manager.allProviders }.getOrDefault(emptyList())
        if (LocationManager.GPS_PROVIDER !in providers) {
            log("gps: no GPS provider (providers=$providers)")
            return
        }
        val enabled = runCatching { manager.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)
        try {
            @Suppress("DEPRECATION")
            manager.registerGnssStatusCallback(statusCallback, handler)
            manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1_000L, 0f, locationListener, Looper.getMainLooper())
        } catch (error: SecurityException) {
            log("gps: location permission missing (${error.message})")
            return
        } catch (error: RuntimeException) {
            log("gps: could not start (${error.message})")
            return
        }
        running = true
        startedAt = SystemClock.elapsedRealtime()
        log("gps: test started; provider enabled=$enabled")
        handler.postDelayed(periodicSummary, SUMMARY_PERIOD_MILLIS)
    }

    fun stop() {
        if (!running) return
        running = false
        handler.removeCallbacks(periodicSummary)
        locationManager?.let { manager ->
            runCatching { manager.unregisterGnssStatusCallback(statusCallback) }
            runCatching { manager.removeUpdates(locationListener) }
        }
        log("gps: test stopped; ${summary()}")
    }

    private fun summary(): String {
        val seconds = (SystemClock.elapsedRealtime() - startedAt) / 1000
        val fix = lastLocation?.let { location ->
            val accuracy = if (location.hasAccuracy()) "${location.accuracy.toInt()} m" else "?"
            val speed = if (location.hasSpeed()) "${(location.speed * 3.6f).toInt()} km/h" else "?"
            "fix accuracy=$accuracy speed=$speed age=${(SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos) / 1_000_000_000} s"
        } ?: "no fix yet"
        val verdict = when {
            lastLocation != null -> "working"
            maxSatellitesSeen == 0 && seconds >= NO_ANTENNA_AFTER_SECONDS -> "no satellites at all; antenna probably unplugged"
            maxSatellitesSeen > 0 -> "searching (satellites seen, no fix yet)"
            else -> "starting"
        }
        return "after ${seconds}s: $verdict; satellites seen=$satellitesSeen (max $maxSatellitesSeen) used=$satellitesUsed " +
            "strongest=${strongestCn0.toInt()} dB-Hz; ttff=${firstFixMillis?.let { "${it / 1000} s" } ?: "-"}; $fix"
    }

    private companion object {
        private const val FIX_FRESH_MILLIS = 30_000L
        const val SUMMARY_PERIOD_MILLIS = 30_000L
        const val SLOW_PERIOD_MILLIS = 300_000L
        const val FAST_PHASE_MILLIS = 300_000L
        const val NO_ANTENNA_AFTER_SECONDS = 120L
    }
}
