package com.shilapi.xcertplay

import android.app.Application
import android.content.Context
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The app's own time zone. Generic head units ship set to China time (UTC+8), so in Brazil every
 * date the app showed or wrote was 11 hours ahead: an evening drive was listed as the next
 * morning. The app cannot change the system zone without root, so it sets the zone of its own
 * process instead, which every date format in the app follows.
 *
 * Mode "auto" (default) keeps the system zone unless it disagrees by 2 h or more with the
 * longitude of the last GPS fix; then it picks the zone for that place. "system" never
 * overrides; any other value is a zone id.
 */
object AppTimeZone {
    const val MODE_AUTO = "auto"
    const val MODE_SYSTEM = "system"

    /** The zone the head unit is set to, captured before any override. */
    @Volatile var systemZone: TimeZone = TimeZone.getDefault()
        private set

    /** Why the app zone differs from the system one, for the log and the settings; null when it does not. */
    @Volatile var note: String? = null
        private set

    private var captured = false

    @Synchronized
    fun apply(context: Context) {
        if (!captured) {
            systemZone = TimeZone.getDefault()
            captured = true
        }
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val mode = prefs.getString(KEY_MODE, MODE_AUTO) ?: MODE_AUTO
        val latitude = if (prefs.contains(KEY_LATITUDE)) prefs.getFloat(KEY_LATITUDE, 0f).toDouble() else null
        val longitude = if (prefs.contains(KEY_LONGITUDE)) prefs.getFloat(KEY_LONGITUDE, 0f).toDouble() else null
        val chosen = choose(mode, systemZone, latitude, longitude, System.currentTimeMillis())
        TimeZone.setDefault(chosen)
        note = if (chosen.id == systemZone.id) null else
            "system zone ${systemZone.id} (${offsetLabel(systemZone)}), app uses ${chosen.id} (${offsetLabel(chosen)})" +
                if (mode == MODE_AUTO) " from the GPS position" else ""
    }

    fun mode(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_MODE, MODE_AUTO) ?: MODE_AUTO

    fun setMode(context: Context, mode: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_MODE, mode).apply()
        apply(context)
    }

    /** Pure choice, for tests. */
    fun choose(mode: String, system: TimeZone, latitude: Double?, longitude: Double?, atMillis: Long): TimeZone {
        if (mode == MODE_SYSTEM) return system
        if (mode != MODE_AUTO) return TimeZone.getTimeZone(mode).takeIf { it.id == mode } ?: system
        if (latitude == null || longitude == null) return system
        val systemHours = system.getOffset(atMillis) / 3_600_000.0
        // Brazil dropped daylight saving in 2019, but Android 8.1's zone data still applies it
        // (São Paulo at UTC-2 in summer), so in Brazil the fixed offset wins whenever they differ.
        brazilOffsetHours(latitude, longitude)?.let { hours ->
            return if (systemHours == hours.toDouble()) system else fixedOffset(hours)
        }
        val expectedHours = (longitude / 15.0).roundToInt()
        if (abs(systemHours - expectedHours) < 2.0) return system
        return fixedOffset(expectedHours)
    }

    /** Brazil's offsets by longitude (Acre -5, the west -4, the rest -3); null outside Brazil's box. */
    internal fun brazilOffsetHours(latitude: Double, longitude: Double): Int? {
        if (latitude !in -34.0..6.0 || longitude !in -74.5..-32.0) return null
        return when {
            longitude < -67.0 -> -5
            longitude < -60.0 -> -4
            else -> -3
        }
    }

    /** "GMT-03:00": a fixed offset, with no daylight saving rules to go stale. */
    private fun fixedOffset(hours: Int): TimeZone =
        TimeZone.getTimeZone(if (hours < 0) "GMT-%02d:00".format(-hours) else "GMT+%02d:00".format(hours))

    private fun offsetLabel(zone: TimeZone): String {
        val minutes = zone.getOffset(System.currentTimeMillis()) / 60_000
        val sign = if (minutes < 0) "-" else "+"
        val h = abs(minutes) / 60
        val m = abs(minutes) % 60
        return if (m == 0) "UTC$sign$h" else "UTC$sign$h:%02d".format(m)
    }

    private const val PREFS = "xcertplay_c3"
    private const val KEY_MODE = "time_zone"
    // Written by the host's sunset location (CarPlayHostActivity.sunLocation).
    private const val KEY_LATITUDE = "sun_latitude"
    private const val KEY_LONGITUDE = "sun_longitude"
}

/** Sets the app's time zone before any activity, service or log formatter is created. */
class XcertplayApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        AppTimeZone.apply(this)
    }
}
