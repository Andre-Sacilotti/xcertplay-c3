package com.shilapi.xcertplay.ui.dash

import androidx.compose.runtime.Composable
import com.shilapi.xcertplay.ui.dash.alerts.AlertPreviews
import com.shilapi.xcertplay.ui.dash.diagnostics.DiagnosticsPreviews
import com.shilapi.xcertplay.ui.dash.history.HistoryPreviews
import com.shilapi.xcertplay.ui.dash.home.HomePreviews
import com.shilapi.xcertplay.ui.dash.refuel.RefuelPreviews
import com.shilapi.xcertplay.ui.dash.settings.SettingsPreviews
import com.shilapi.xcertplay.ui.dash.strip.StripPreviews

/**
 * Screens with sample data, for checking a layout on the emulator without a car:
 * `adb shell am start -n com.shilapi.xcertplay/.CarPlayHostActivity --es dash_preview <name>`
 * (debuggable builds; `--es dash_preview list` logs every name).
 */
interface DashPreviewGroup {
    /** Names this group answers, e.g. "home.obd", "history.trips". */
    val names: List<String>

    /** Draws [name] full screen; only called with one of [names]. */
    @Composable
    fun Content(name: String, env: DashEnv)
}

object DashPreviews {
    val groups: List<DashPreviewGroup> = listOf(
        KitPreview, HomePreviews, HistoryPreviews, AlertPreviews, RefuelPreviews, SettingsPreviews, DiagnosticsPreviews, StripPreviews,
    )

    val names: List<String> get() = groups.flatMap { it.names }

    /** True when [name] exists and was drawn. */
    @Composable
    fun Show(name: String, env: DashEnv): Boolean {
        val group = groups.firstOrNull { name in it.names } ?: return false
        group.Content(name, env)
        return true
    }
}
