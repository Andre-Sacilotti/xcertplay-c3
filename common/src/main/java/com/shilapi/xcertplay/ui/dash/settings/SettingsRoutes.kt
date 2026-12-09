package com.shilapi.xcertplay.ui.dash.settings

import androidx.compose.runtime.Composable
import com.shilapi.xcertplay.ui.dash.DashEnv
import com.shilapi.xcertplay.ui.dash.DashPreviewGroup
import com.shilapi.xcertplay.ui.dash.SettingsSection

/** Host callbacks the Ajustes screens need; add members with default bodies. */
interface SettingsActions {
    /** The app's original settings (CarPlay connection, display, audio…), kept as one entry of Ajustes. */
    fun openLegacySettings() {}
}

/** Ajustes 1–5 and the rest of its menu. Owned by the settings/diagnostics group. */
object SettingsRoutes {
    @Composable fun Settings(env: DashEnv, section: SettingsSection) {}
}

object SettingsPreviews : DashPreviewGroup {
    override val names: List<String> = emptyList()
    @Composable override fun Content(name: String, env: DashEnv) {}
}
