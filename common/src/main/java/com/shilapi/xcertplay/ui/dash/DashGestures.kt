package com.shilapi.xcertplay.ui.dash

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import kotlin.math.abs

/** How far a finger travels sideways before [horizontalSwipe] fires, in mockup pixels. */
const val SWIPE_TRIGGER_PX = 60

/**
 * A one-finger sideways swipe over this element and its children. It fires once per gesture as
 * soon as the finger has travelled [SWIPE_TRIGGER_PX] mostly sideways. From then on it consumes
 * the gesture, so a tap or a hold started on a child is cancelled. A vertical move, or a second
 * finger, leaves the gesture to the children. A null callback ignores that direction.
 *
 * It watches the Initial pass, ahead of the children, without consuming anything until it fires:
 * taps on buttons inside keep working.
 */
fun Modifier.horizontalSwipe(onSwipeLeft: (() -> Unit)?, onSwipeRight: (() -> Unit)?): Modifier = composed {
    val left = rememberUpdatedState(onSwipeLeft)
    val right = rememberUpdatedState(onSwipeRight)
    val m = LocalDashMetrics.current
    val trigger = with(LocalDensity.current) { m.d(SWIPE_TRIGGER_PX).toPx() }
    pointerInput(trigger) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            var fired = false
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) break
                if (fired) {
                    change.consume()
                    continue
                }
                if (event.changes.count { it.pressed } > 1) break
                val dx = change.position.x - down.position.x
                val dy = change.position.y - down.position.y
                if (abs(dy) >= trigger && abs(dy) > abs(dx)) break
                if (abs(dx) >= trigger && abs(dx) >= abs(dy) * SIDEWAYS_RATIO) {
                    val action = if (dx < 0) left.value else right.value
                    if (action == null) break
                    fired = true
                    change.consume()
                    action()
                }
            }
        }
    }
}

/** Sideways travel needed per unit of vertical travel. */
private const val SIDEWAYS_RATIO = 1.5f
