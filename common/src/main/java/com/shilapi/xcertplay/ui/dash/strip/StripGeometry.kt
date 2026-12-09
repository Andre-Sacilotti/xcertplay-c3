package com.shilapi.xcertplay.ui.dash.strip

import com.shilapi.xcertplay.airplay.SafeAreaRect
import kotlin.math.roundToInt

/** Which side of CarPlay the strip sits on. The plan's default is the driver's side, the left. */
enum class StripSide { LEFT, RIGHT }

/*
 * How the strip and CarPlay share the screen (plan §2 "FAIXA", §6 "Lado da faixa").
 *
 * The phone keeps drawing the whole display (1024 × 600 on the head unit); the strip's view area
 * is the same size as the plain one and differs only in its safe area, which leaves out the
 * strip's column and has drawUIOutsideSafeArea off. So:
 * - the video stays one stream at the declared size, shown 1:1, never stretched or cropped;
 * - touch mapping does not change: a touch on CarPlay's pixels maps to the same display pixel
 *   whatever the phone does with the area, and the strip's column takes its own touches;
 * - it is the same kind of declaration as a safe area set in the display settings, which the
 *   phone already honours, rather than a view area with a non-zero origin, which xcertplay
 *   never declared and the phone may or may not honour.
 */
object StripGeometry {
    /** Mockup width of the strip at 1024 × 600. */
    const val MOCKUP_WIDTH = 200

    /**
     * The strip's width in pixels for a video frame of [widthPixels] × [heightPixels] at
     * [density]: 200 mockup px scaled like every car screen (DashMetrics), so the column the
     * phone leaves free is exactly the column the strip draws. 200 on the head unit.
     */
    fun widthPx(widthPixels: Int, heightPixels: Int, density: Float): Int {
        if (widthPixels <= 0 || heightPixels <= 0 || density <= 0f) return 0
        val k = minOf(widthPixels / density / 1024f, heightPixels / density / 600f).coerceIn(0.5f, 1.6f)
        return (MOCKUP_WIDTH * k * density).roundToInt()
    }

    /** A landscape frame that still leaves CarPlay at least as wide as it is tall. */
    fun eligible(widthPixels: Int, heightPixels: Int, stripPx: Int): Boolean =
        stripPx > 0 && widthPixels > heightPixels && widthPixels - stripPx >= heightPixels

    /**
     * The safe area of the strip's view area, in activity pixels: [userRect] (the safe area saved
     * in the display settings, or the whole frame) without the strip's column. Null when nothing
     * usable is left.
     */
    fun safeRect(widthPixels: Int, heightPixels: Int, side: StripSide, stripPx: Int, userRect: SafeAreaRect?): SafeAreaRect? {
        if (!eligible(widthPixels, heightPixels, stripPx)) return null
        val user = userRect?.clampTo(widthPixels, heightPixels) ?: SafeAreaRect(0, 0, widthPixels, heightPixels)
        val left = if (side == StripSide.LEFT) maxOf(user.left, stripPx) else user.left
        val right = if (side == StripSide.RIGHT) minOf(user.right, widthPixels - stripPx) else user.right
        if (right - left < heightPixels / 2 || user.bottom <= user.top) return null
        return SafeAreaRect(left, user.top, right, user.bottom)
    }

    /** Left edge of the strip's column in the frame. */
    fun stripLeft(widthPixels: Int, side: StripSide, stripPx: Int): Int =
        if (side == StripSide.LEFT) 0 else widthPixels - stripPx
}
