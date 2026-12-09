package com.shilapi.xcertplay.ui.dash.history

import androidx.compose.runtime.Composable
import com.shilapi.xcertplay.ui.dash.DashEnv
import com.shilapi.xcertplay.ui.dash.DashPreviewGroup
import com.shilapi.xcertplay.ui.dash.HistoryTab

/** Histórico 2–4 (Viagens, Consumo, Gastos). Owned by the home/history screen group. */
object HistoryRoutes {
    @Composable fun History(env: DashEnv, tab: HistoryTab) {}
}

object HistoryPreviews : DashPreviewGroup {
    override val names: List<String> = emptyList()
    @Composable override fun Content(name: String, env: DashEnv) {}
}
