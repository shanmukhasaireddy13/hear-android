package io.github.grapedjuice.ytmrs.ui.material

import org.junit.Assert.assertEquals
import org.junit.Test

class MaterialControlsTest {
    /** Each gap splits the box once, in any order; one at an edge leaves no empty part. */
    @Test
    fun aGroupIsCutAtItsGaps() {
        assertEquals(listOf(0f to 100f), groupParts(100f, emptyList(), 2f))
        assertEquals(listOf(0f to 40f, 42f to 70f, 72f to 100f), groupParts(100f, listOf(70f, 40f), 2f))
        assertEquals(listOf(2f to 98f), groupParts(100f, listOf(0f, 98f), 2f))
        assertEquals(emptyList<Pair<Float, Float>>(), groupParts(0f, emptyList(), 2f))
    }

    /** A volume: filled from its start, open after the handle. */
    @Test
    fun aLineFillsFromItsStart() {
        assertEquals(listOf(LinePart(0f, 42f, true), LinePart(58f, 100f, false)), lineParts(100f, handle = 50f, origin = 0f, room = 8f, notch = 1f))
        assertEquals(listOf(LinePart(10f, 100f, false)), lineParts(100f, handle = 2f, origin = 0f, room = 8f, notch = 1f))
        assertEquals(listOf(LinePart(0f, 90f, true)), lineParts(100f, handle = 98f, origin = 0f, room = 8f, notch = 1f))
    }

    /** A balance: filled from the middle, either way, and not at all when the handle is there. */
    @Test
    fun aLineFillsFromItsMiddle() {
        assertEquals(
            listOf(LinePart(0f, 49f, false), LinePart(51f, 72f, true), LinePart(88f, 100f, false)),
            lineParts(100f, handle = 80f, origin = 50f, room = 8f, notch = 1f),
        )
        assertEquals(
            listOf(LinePart(0f, 12f, false), LinePart(28f, 49f, true), LinePart(51f, 100f, false)),
            lineParts(100f, handle = 20f, origin = 50f, room = 8f, notch = 1f),
        )
        assertEquals(listOf(LinePart(0f, 42f, false), LinePart(58f, 100f, false)), lineParts(100f, handle = 50f, origin = 50f, room = 8f, notch = 1f))
        // So near that the fill has no room: the open parts still keep away from the handle.
        assertEquals(listOf(LinePart(0f, 45f, false), LinePart(61f, 100f, false)), lineParts(100f, handle = 53f, origin = 50f, room = 8f, notch = 1f))
    }
}
