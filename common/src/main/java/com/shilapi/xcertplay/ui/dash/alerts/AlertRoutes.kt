package com.shilapi.xcertplay.ui.dash.alerts

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import com.shilapi.xcertplay.ui.dash.DashEnv
import com.shilapi.xcertplay.ui.dash.DashPreviewGroup

/** Host callbacks the alert surfaces need; add members with default bodies. */
interface AlertActions

/** Alerta 1–5: banners and cards over CarPlay, the full-screen critical. Owned by the alerts/refuel group. */
object AlertRoutes {
    /** Banners (moving) and cards (stopped) drawn over CarPlay or the home; called by the host every frame. */
    @Composable fun Overlay(scope: BoxScope, env: DashEnv) {}
    @Composable fun CriticalStopped(env: DashEnv, key: String) {}
}

object AlertPreviews : DashPreviewGroup {
    override val names: List<String> = emptyList()
    @Composable override fun Content(name: String, env: DashEnv) {}
}
