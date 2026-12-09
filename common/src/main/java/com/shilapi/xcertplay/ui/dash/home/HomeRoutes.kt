package com.shilapi.xcertplay.ui.dash.home

import androidx.compose.runtime.Composable
import com.shilapi.xcertplay.ui.dash.DashEnv
import com.shilapi.xcertplay.ui.dash.DashPreviewGroup

/** Host callbacks the Início and trip-summary screens need; add members with default bodies. */
interface HomeActions

/** Início 1–2 and Histórico 1 (trip summary). Owned by the home/history screen group. */
object HomeRoutes {
    @Composable fun Home(env: DashEnv) {}
    @Composable fun TripSummary(env: DashEnv, startMillis: Long?) {}
}

object HomePreviews : DashPreviewGroup {
    override val names: List<String> = emptyList()
    @Composable override fun Content(name: String, env: DashEnv) {}
}
