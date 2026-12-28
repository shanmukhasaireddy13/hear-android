package io.github.grapedjuice.ytmrs.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class MenuTouchTest {
    private fun speed(y: Float) = edgeSpeed(y, height = 600f, edge = 50f, most = 2f)

    @Test
    fun theMenuScrollsOnlyNearItsEdges() {
        assertEquals(0f, speed(300f), 0f)
        assertEquals(0f, speed(50f), 0f)
        assertEquals(0f, speed(550f), 0f)
    }

    @Test
    fun fasterTheNearerTheEdge() {
        assertEquals(-1f, speed(25f), 0.001f)
        assertEquals(-2f, speed(0f), 0.001f)
        assertEquals(1f, speed(575f), 0.001f)
        assertEquals(2f, speed(600f), 0.001f)
    }

    @Test
    fun aFingerOutsideScrollsNothing() {
        assertEquals(0f, speed(-10f), 0f)
        assertEquals(0f, speed(640f), 0f)
    }
}
