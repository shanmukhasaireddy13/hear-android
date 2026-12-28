package io.github.grapedjuice.ytmrs.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PullTest {
    private val pull = Pull(100f)

    @Test
    fun followsTheFingerDownAndUp() {
        assertEquals(40f, pull.drag(40f), 0f)
        assertEquals(0.4f, pull.at, 0.001f)
        assertEquals(-10f, pull.drag(-10f), 0f)
        assertEquals(0.3f, pull.at, 0.001f)
        // The rest of the way up is the list's.
        assertEquals(-30f, pull.drag(-50f), 0f)
        assertEquals(0f, pull.at, 0f)
        assertEquals(0f, pull.drag(-5f), 0f)
    }

    @Test
    fun isReadyAllTheWayDown() {
        pull.drag(99f)
        assertFalse(pull.ready)
        // All of the finger's way is taken, however far it goes.
        assertEquals(500f, pull.drag(500f), 0f)
        assertEquals(1f, pull.at, 0f)
        assertTrue(pull.ready)
        // A little back is still ready, more is not.
        pull.drag(-20f)
        assertTrue(pull.ready)
        pull.drag(-20f)
        assertFalse(pull.ready)
    }
}
