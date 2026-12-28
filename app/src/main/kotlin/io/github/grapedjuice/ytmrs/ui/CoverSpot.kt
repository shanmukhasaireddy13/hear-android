package io.github.grapedjuice.ytmrs.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.positionInRoot

/**
 * Where a row or a card has its cover on the screen, for the flight that starts there: worked
 * out when it is asked for, at a tap. Read as it is placed instead, it would have every row in
 * sight laid out again at each step of a scroll, to keep the answer right.
 */
internal class CoverSpot {
    /** The cover, or the row it leads; set as it is placed (`onPlaced`). */
    var at: LayoutCoordinates? = null

    /** Its box on the screen; an empty one while it isn't there. */
    fun box(): Rect = at?.takeIf { it.isAttached }?.boundsInRoot() ?: Rect.Zero

    /** The cover of a row that was placed: [size] px wide, [start] px from the row's left and in its middle. */
    fun lead(start: Float, size: Float): Rect {
        val row = at?.takeIf { it.isAttached } ?: return Rect.Zero
        return Rect(row.positionInRoot() + Offset(start, (row.size.height - size) / 2), Size(size, size))
    }
}
