package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.Track
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LastQueueTest {
    /** One song per letter: `u` added by the person, `c` of the list played, `a` autoplay's. */
    private fun queue(songs: String, at: Int, order: List<Int>? = null) = SavedQueue(
        songs.mapIndexed { i, c -> SavedItem(Track(id = "$i", title = "$i"), when (c) { 'u' -> Origin.User; 'a' -> Origin.Auto; else -> Origin.Context }) },
        at, 0, shuffle = order != null, order = order,
    )

    @Test fun `only a queue with the person's songs still to come is kept`() {
        assertTrue(LastQueue.worthIt(queue("cuc", 0)))
        assertTrue(LastQueue.worthIt(queue("ccau", 1)))
        assertFalse(LastQueue.worthIt(queue("cuc", 1)), "that song plays already")
        assertFalse(LastQueue.worthIt(queue("cccaaa", 0)))
        assertFalse(LastQueue.worthIt(queue("c", 0)))
    }

    @Test fun `shuffled, what is to come goes by the play order`() {
        assertTrue(LastQueue.worthIt(queue("ucc", 1, order = listOf(1, 0, 2))))
        assertFalse(LastQueue.worthIt(queue("ucc", 1, order = listOf(0, 1, 2))))
    }

    @Test fun `it is put back once, playing as it did`() {
        val last = LastQueue()
        val back = ArrayList<Pair<SavedQueue, Boolean>>()
        last.restore = { q, play -> back += q to play }
        val old = queue("cuc", 0)
        last.replaced(old, wasPlaying = true)
        last.putBack()
        last.putBack()
        assertEquals(listOf(old to true), back)
        last.replaced(old, wasPlaying = true)
        last.replaced(queue("ccc", 0), wasPlaying = false)
        last.putBack()
        assertEquals(1, back.size, "the queue replaced last is the one Undo is about")
    }
}
