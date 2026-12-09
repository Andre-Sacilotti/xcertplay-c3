package com.shilapi.xcertplay.ui.dash.strip

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** The strip's four modes (plan §3): tapping the mode title cycles them, also while moving. */
enum class StripMode { ESSENTIAL, ECONOMY, TRIP, DIAGNOSTIC }

/**
 * The strip's persisted choices: on or off, the side, and the last mode. Compose state, so the
 * legacy display settings, the Ajustes screens and the strip itself read the same values. Kept
 * in its own preferences file so it never collides with the app's settings.
 *
 * Defaults: on, left (the driver's side), Essencial. Off declares to the phone exactly what the
 * app declared before the strip existed, so turning it off is always the way back to full-screen
 * CarPlay.
 */
object StripSettings {
    private const val PREFS = "dash_strip"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_SIDE = "side"
    private const val KEY_MODE = "mode"

    private var prefs: SharedPreferences? = null

    var enabled by mutableStateOf(true)
        private set
    var side by mutableStateOf(StripSide.LEFT)
        private set
    var mode by mutableStateOf(StripMode.ESSENTIAL)
        private set

    /** Loads the saved values; the host calls it in onCreate. Safe to call again. */
    fun load(context: Context) {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        enabled = p.getBoolean(KEY_ENABLED, true)
        side = p.getString(KEY_SIDE, null)?.let { name -> StripSide.entries.firstOrNull { it.name == name } } ?: StripSide.LEFT
        mode = p.getString(KEY_MODE, null)?.let { name -> StripMode.entries.firstOrNull { it.name == name } } ?: StripMode.ESSENTIAL
    }

    /** The side the next CarPlay connection declares, or null when the strip is off. */
    val wantedSide: StripSide? get() = if (enabled) side else null

    fun changeEnabled(on: Boolean) {
        enabled = on
        prefs?.edit()?.putBoolean(KEY_ENABLED, on)?.apply()
    }

    fun changeSide(value: StripSide) {
        side = value
        prefs?.edit()?.putString(KEY_SIDE, value.name)?.apply()
    }

    fun changeMode(value: StripMode) {
        mode = value
        prefs?.edit()?.putString(KEY_MODE, value.name)?.apply()
    }

    fun nextMode() = changeMode(StripMode.entries[(mode.ordinal + 1) % StripMode.entries.size])
}
