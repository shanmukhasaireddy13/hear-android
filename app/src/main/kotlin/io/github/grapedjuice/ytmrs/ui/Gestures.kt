package io.github.grapedjuice.ytmrs.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.unit.Velocity
import kotlin.math.abs

enum class Axis { X, Y }

/**
 * One drag at a time, locked to the axis it starts along (as the mockup's gesture tracker
 * does). [accept] can turn an axis down, leaving the touch to whatever else wants it.
 * [onDrag] gets the total offset since the touch went down; [onEnd] the release velocity
 * in px/s. A touch that does not move is a tap, or a long press after 480 ms.
 *
 * What is dragged may move with the finger, this node included: a touch's place on such a node
 * hardly changes, so its places say nothing about the finger. Distance and speed come from the
 * steps between them instead, which are right wherever the node is by then. A node that is also
 * scaled or turned gets its own measure of them: put the gesture on one that isn't.
 *
 * [caught] may name an axis as the touch goes down: the drag starts there and then, without the
 * usual slack, for something that is taken hold of while it still moves. Such a drag gets its touch
 * before anything that lies inside, or that comes after it on the same node, can use it up.
 *
 * Every drag that got its [onStart] ends once: with [onEnd], or with [onCancel] when the system or
 * another gesture took the touch, or this node went away.
 */
suspend fun PointerInputScope.axisDrags(
    onTap: (() -> Unit)? = null,
    onLongPress: (() -> Unit)? = null,
    caught: () -> Axis? = { null },
    accept: (Axis) -> Boolean = { true },
    onStart: (Axis) -> Unit = {},
    onDrag: (Axis, Offset) -> Unit,
    onEnd: (Axis, Velocity) -> Unit,
    onCancel: (Axis) -> Unit = { onEnd(it, Velocity.Zero) },
) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val tracker = VelocityTracker()
        tracker.addPosition(down.uptimeMillis, Offset.Zero)
        var axis: Axis? = null
        var total = Offset.Zero
        val deadline = down.uptimeMillis + LONG_PRESS_MS
        var last = down.uptimeMillis
        // When the finger last moved: one that rested before it let go has no speed left.
        var moved = down.uptimeMillis
        val held = caught()
        if (held != null) {
            down.consume()
            axis = held
            onStart(held)
        }
        // First in line, so that a lifted finger that is used up already can only be one the system took away.
        val pass = if (held != null) PointerEventPass.Initial else PointerEventPass.Main
        try {
            while (true) {
                val event = if (axis == null && onLongPress != null) {
                    withTimeoutOrNull((deadline - last).coerceAtLeast(1)) { awaitPointerEvent() }
                } else {
                    awaitPointerEvent(pass)
                }
                if (event == null) {
                    onLongPress?.invoke()
                    // The rest of this touch belongs to the long press.
                    do {
                        val e = awaitPointerEvent()
                        e.changes.forEach { it.consume() }
                    } while (e.changes.any { it.pressed })
                    return@awaitEachGesture
                }
                val change = event.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                last = change.uptimeMillis
                if (!change.pressed) {
                    val a = axis
                    if (a == null) {
                        if (!change.isConsumed && onTap != null) {
                            change.consume()
                            onTap()
                        }
                    } else if (!change.isConsumed) {
                        change.consume()
                        axis = null
                        onEnd(a, if (change.uptimeMillis - moved > REST_MS) Velocity.Zero else tracker.calculateVelocity())
                    }
                    // A touch the system takes away comes as a lifted finger that is already used up.
                    return@awaitEachGesture
                }
                val step = change.positionChangeIgnoreConsumed()
                // The points between two frames count for the speed too.
                change.historical.forEach { tracker.addPosition(it.uptimeMillis, total + (it.position - change.previousPosition)) }
                total += step
                tracker.addPosition(change.uptimeMillis, total)
                if (step != Offset.Zero) moved = change.uptimeMillis
                if (axis == null) {
                    if (change.isConsumed) return@awaitEachGesture
                    if (total.getDistance() > viewConfiguration.touchSlop) {
                        val a = if (abs(total.x) > abs(total.y)) Axis.X else Axis.Y
                        if (!accept(a)) return@awaitEachGesture
                        axis = a
                        onStart(a)
                    }
                }
                val a = axis
                if (a != null) {
                    change.consume()
                    onDrag(a, total)
                }
            }
        } finally {
            axis?.let(onCancel)
        }
    }
}

/** A finger that has not moved for this long stands still. */
private const val REST_MS = 40L

const val LONG_PRESS_MS = 480L

/** The velocity along [axis]. */
fun Velocity.along(axis: Axis): Float = if (axis == Axis.X) x else y
