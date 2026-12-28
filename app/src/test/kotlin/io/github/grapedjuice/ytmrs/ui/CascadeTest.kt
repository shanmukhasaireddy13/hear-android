package io.github.grapedjuice.ytmrs.ui

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CascadeTest {
    private fun at(ms: Float, by: Entrance) = Cascade(done = false, by = by).also { runBlocking { it.clock.snapTo(ms) } }

    @Test
    fun aPageWaitsForItsSkeletonToFade() {
        assertEquals(0f, at(120f, Entrance.Page).shown(0), 0f)
        assertTrue(at(300f, Entrance.Page).shown(0) > 0f)
        assertEquals(1f, at(640f, Entrance.Page).shown(0), 0.001f)
    }

    @Test
    fun itsBlocksFollowOneAnotherAndTheLateOnesComeTogether() {
        val c = at(500f, Entrance.Page)
        assertTrue(c.shown(0) > c.shown(1))
        assertTrue(c.shown(5) > c.shown(6))
        assertEquals(c.shown(6), c.shown(13), 0f)
    }

    @Test
    fun everythingIsThereAtTheEnd() {
        assertEquals(1f, at(1000f, Entrance.Page).shown(20), 0.001f)
        assertEquals(1f, at(810f, Entrance.Rows).shown(20), 0.001f)
        assertEquals(1f, Cascade(done = true).shown(3), 0f)
    }
}
