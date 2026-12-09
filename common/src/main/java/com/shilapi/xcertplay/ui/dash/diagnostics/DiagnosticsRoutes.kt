package com.shilapi.xcertplay.ui.dash.diagnostics

import androidx.compose.runtime.Composable
import com.shilapi.xcertplay.ui.dash.DashEnv
import com.shilapi.xcertplay.ui.dash.DashPreviewGroup
import com.shilapi.xcertplay.ui.dash.DiagnosticsTab

/** Host callbacks the Diagnóstico screens need; add members with default bodies. */
interface DiagnosticsActions

/** Diagnóstico 1–3. Owned by the settings/diagnostics group. */
object DiagnosticsRoutes {
    @Composable fun Diagnostics(env: DashEnv, tab: DiagnosticsTab) {}
    @Composable fun ClearCodes(env: DashEnv) {}
}

object DiagnosticsPreviews : DashPreviewGroup {
    override val names: List<String> = emptyList()
    @Composable override fun Content(name: String, env: DashEnv) {}
}
