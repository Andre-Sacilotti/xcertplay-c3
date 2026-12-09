package com.shilapi.xcertplay.ui.dash.strip

import androidx.compose.runtime.Composable
import com.shilapi.xcertplay.ui.dash.DashEnv
import com.shilapi.xcertplay.ui.dash.DashPreviewGroup

/** Host callbacks the strip needs (Siri, mark, view area); add members with default bodies. */
interface StripActions {
    /** True while the strip is drawn beside CarPlay: alerts then live in the strip, not in banners (plan §2). */
    fun visible(): Boolean = false
}

object StripPreviews : DashPreviewGroup {
    override val names: List<String> = emptyList()
    @Composable override fun Content(name: String, env: DashEnv) {}
}
