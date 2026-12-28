package io.github.grapedjuice.ytmrs.ui

import android.os.SystemClock
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize

/** The menu a row is in, when it is one a finger can slide along ([slideToChoose]). */
internal val LocalMenuTouch = staticCompositionLocalOf<MenuTouch?> { null }

/** Something in an open menu to slide to: a row, a round button, Like. */
@Stable
internal class MenuSpot(private val touch: MenuTouch?) {
    /** Where it is, and what choosing it does. */
    var at: LayoutCoordinates? = null
    var choose: () -> Unit = {}

    /** Whether the sliding finger is on it. */
    val lit: Boolean get() = touch != null && touch.lit === this
}

/** What an open menu knows of the finger sliding along it: everything there is to slide to, and the one it is on. */
@Stable
internal class MenuTouch {
    private val spots = mutableListOf<MenuSpot>()

    /** The menu's own place, which the finger is read in. */
    var menu: LayoutCoordinates? = null

    var lit by mutableStateOf<MenuSpot?>(null)
        private set

    fun add(spot: MenuSpot) {
        spots.add(spot)
    }

    fun remove(spot: MenuSpot) {
        spots.remove(spot)
        if (lit === spot) lit = null
    }

    /** The finger is [at] a place in the menu, or gone. */
    fun point(at: Offset?) {
        lit = if (at == null) null else under(at)
    }

    /** What is at [at]; nothing between the groups and outside the menu. */
    private fun under(at: Offset): MenuSpot? {
        val menu = menu?.takeIf { it.isAttached } ?: return null
        if (!Rect(Offset.Zero, menu.size.toSize()).contains(at)) return null
        return spots.firstOrNull { s ->
            val place = s.at
            place != null && place.isAttached && menu.localBoundingBoxOf(place).contains(at)
        }
    }
}

/**
 * This row as something to slide to, when the menu around it can be slid along. [choose] is what
 * a tap on it does. Put `onPlaced { spot.at = it }` on it, and [light] in how it is drawn.
 */
@Composable
internal fun rememberMenuSpot(enabled: Boolean, choose: () -> Unit): MenuSpot {
    val touch = LocalMenuTouch.current
    val spot = remember(touch) { MenuSpot(touch) }
    SideEffect { spot.choose = choose }
    DisposableEffect(spot, enabled) {
        if (enabled) touch?.add(spot)
        onDispose { touch?.remove(spot) }
    }
    return spot
}

/** How lit it is, 0 to 1: it lights up in 90 ms as the finger comes, and goes out the same way. */
@Composable
internal fun MenuSpot.light(): State<Float> {
    val on by remember(this) { derivedStateOf { lit } }
    return animateFloatAsState(if (on) 1f else 0f, LocalMotion.current.fadeTween(90, ColorEase), label = "menuLight")
}

/**
 * Hold a finger down in the menu, slide it along, and let go on a row to choose it; letting go
 * anywhere else chooses nothing. A quick tap is left to the row's own click, which screen readers
 * and keyboards use too, and a finger that moves before it was held scrolls the menu ([scroll]).
 * Held near the top or the bottom, a menu with more to show scrolls under the finger.
 * [open] is asked again as the finger lets go, since the menu can close under it.
 */
internal fun Modifier.slideToChoose(touch: MenuTouch, scroll: ScrollState, open: () -> Boolean): Modifier =
    onPlaced { touch.menu = it }.pointerInput(touch, scroll) {
        awaitEachGesture {
            // Seen before the rows and the scrolling, which get what is not taken here.
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (!held(down)) return@awaitEachGesture
            val chosen = slide(down, touch, scroll)
            if (open()) chosen?.choose?.invoke()
        }
    }

/** Whether the finger stays down and in its place for [HOLD_MS]. */
private suspend fun AwaitPointerEventScope.held(down: PointerInputChange): Boolean {
    val left = withTimeoutOrNull(HOLD_MS) {
        var still = true
        while (still) {
            val c = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id }
            still = c != null && c.pressed && (c.position - down.position).getDistance() <= viewConfiguration.touchSlop
        }
        true
    }
    return left == null
}

/** Follows the finger until it lets go, and says what it was on then. */
private suspend fun AwaitPointerEventScope.slide(down: PointerInputChange, touch: MenuTouch, scroll: ScrollState): MenuSpot? {
    var at = down.position
    var moved = false
    var last = SystemClock.uptimeMillis()
    touch.point(at)
    try {
        while (true) {
            val speed = if (moved) edgeSpeed(at.y, size.height.toFloat(), EDGE.toPx(), EDGE_SPEED.toPx()) else 0f
            val scrolls = if (speed > 0f) scroll.canScrollForward else speed < 0f && scroll.canScrollBackward
            val event = if (scrolls) withTimeoutOrNull(FRAME_MS) { awaitPointerEvent(PointerEventPass.Initial) } else awaitPointerEvent(PointerEventPass.Initial)
            val now = SystemClock.uptimeMillis()
            if (scrolls) scroll.dispatchRawDelta(speed * (now - last).coerceAtMost(2 * FRAME_MS))
            last = now
            if (event != null) {
                val c = event.changes.firstOrNull { it.id == down.id } ?: return null
                // The phone took the finger over, for its own back swipe or a call: nothing is chosen.
                val taken = c.isConsumed
                event.changes.forEach { it.consume() }
                at = c.position
                if (!moved) moved = (at - down.position).getDistance() > viewConfiguration.touchSlop
                if (!c.pressed) {
                    touch.point(at)
                    return if (taken) null else touch.lit
                }
            }
            touch.point(at)
        }
    } finally {
        touch.point(null)
    }
}

/**
 * How fast the menu scrolls under a finger at [y] in its [height]: faster the nearer it is to the
 * top (negative) or the bottom, up to [most], and not at all further than [edge] from both.
 */
internal fun edgeSpeed(y: Float, height: Float, edge: Float, most: Float): Float = when {
    y < 0f || y > height -> 0f
    y < edge -> -most * (edge - y) / edge
    y > height - edge -> most * (y - height + edge) / edge
    else -> 0f
}

/** Long enough that a scroll or a tap has begun or ended, short enough not to be waited for. */
private const val HOLD_MS = 180L
private const val FRAME_MS = 16L

/** How near the top or bottom the menu begins to scroll, and by how much in a millisecond at most. */
private val EDGE = 48.dp
private val EDGE_SPEED = 0.6.dp
