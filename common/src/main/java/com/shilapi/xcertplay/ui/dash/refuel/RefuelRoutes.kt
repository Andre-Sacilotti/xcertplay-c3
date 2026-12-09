package com.shilapi.xcertplay.ui.dash.refuel

import androidx.compose.runtime.Composable
import com.shilapi.xcertplay.ui.dash.DashEnv
import com.shilapi.xcertplay.ui.dash.DashPreviewGroup

/** Host callbacks the refuel screens need; add members with default bodies. */
interface RefuelActions {
    /** A refuel form left half-filled when the car moved (Abastecer 5): the strip shows a chip for it. */
    fun pendingDraft(): Boolean = false

    /** Reopens that form (tapping the chip while parked). */
    fun openDraft() {}
}

/** Abastecer 1–5. Owned by the alerts/refuel group. */
object RefuelRoutes {
    @Composable fun Calculator(env: DashEnv) {}
    @Composable fun Form(env: DashEnv) {}
    @Composable fun Saved(env: DashEnv, atMillis: Long) {}
}

object RefuelPreviews : DashPreviewGroup {
    override val names: List<String> = emptyList()
    @Composable override fun Content(name: String, env: DashEnv) {}
}
