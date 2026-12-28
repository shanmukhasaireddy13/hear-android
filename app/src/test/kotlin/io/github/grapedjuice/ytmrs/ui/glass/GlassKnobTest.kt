package io.github.grapedjuice.ytmrs.ui.glass

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GlassKnobTest {
    @Test
    fun `a knob grows from its size at rest to the full one`() {
        assertEquals(14f, KnobRules.grown(14f, 44f, 0f), 0.001f)
        assertEquals(29f, KnobRules.grown(14f, 44f, 0.5f), 0.001f)
        assertEquals(44f, KnobRules.grown(14f, 44f, 1f), 0.001f)
        // The spring goes past both ends for a moment.
        assertTrue(KnobRules.grown(14f, 44f, 1.1f) > 44f)
        assertEquals(0f, KnobRules.grown(1f, 44f, -0.1f), 0.001f)
    }

    @Test
    fun `it stretches the same both ways and only so far`() {
        assertEquals(1f, KnobRules.along(0f), 0.001f)
        assertEquals(1f, KnobRules.across(0f), 0.001f)
        assertEquals(KnobRules.along(900f), KnobRules.along(-900f), 0.001f)
        assertTrue(KnobRules.along(900f) > 1f)
        assertTrue(KnobRules.across(900f) < 1f)
        assertEquals(1.25f, KnobRules.along(100_000f), 0.001f)
        assertEquals(0.8f, KnobRules.across(100_000f), 0.001f)
    }

    @Test
    fun `the thumb of a segmented control is over its segment`() {
        // Three segments of 98 in 310, with a rim of 4 and 4 between them.
        assertEquals(98f, SegmentRules.wide(3, 310f, 4f, 4f), 0.001f)
        assertEquals(53f, SegmentRules.middle(0f, 3, 310f, 4f, 4f, rtl = false), 0.01f)
        assertEquals(155f, SegmentRules.middle(1f, 3, 310f, 4f, 4f, rtl = false), 0.01f)
        assertEquals(257f, SegmentRules.middle(2f, 3, 310f, 4f, 4f, rtl = false), 0.01f)
        // Read from the right, the first one is at the right.
        assertEquals(257f, SegmentRules.middle(0f, 3, 310f, 4f, 4f, rtl = true), 0.01f)
    }

    @Test
    fun `a control with no room yet has no thumb`() {
        assertEquals(0f, SegmentRules.wide(3, 0f, 4f, 4f), 0.001f)
    }
}
