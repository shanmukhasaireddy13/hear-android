package io.github.grapedjuice.ytmrs.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A menu opened on a row of Up next acts on that row: the song is not put in a second time. */
class QueueRowTest {
    private val ids = listOf("a", "b", "c", "d", "e")

    @Test
    fun theRowIsStillWhereItWas() {
        assertEquals(3, QueuePlan.queuedRow(ids, current = 0, index = 3, id = "d"))
    }

    @Test
    fun theRowIsFoundAgainAfterTheListChanged() {
        // A song before it went: the row moved up one.
        assertEquals(2, QueuePlan.queuedRow(listOf("a", "c", "d", "e"), current = 0, index = 3, id = "d"))
    }

    @Test
    fun aSongThatLeftTheQueueOrPlaysNowIsLeftAlone() {
        assertNull(QueuePlan.queuedRow(listOf("a", "b", "c"), current = 0, index = 3, id = "d"))
        assertNull(QueuePlan.queuedRow(ids, current = 3, index = 3, id = "d"))
    }

    @Test
    fun aSongQueuedTwiceIsOnlyActedOnAtItsOwnRow() {
        val twice = listOf("a", "d", "c", "d", "e")
        assertEquals(3, QueuePlan.queuedRow(twice, current = 0, index = 3, id = "d"))
        // Its row is gone and two others hold the song: which one was meant cannot be told.
        assertNull(QueuePlan.queuedRow(listOf("a", "d", "c", "e", "d"), current = 0, index = 3, id = "d"))
        // The other copy is the current song: the queued one is the row.
        assertEquals(4, QueuePlan.queuedRow(listOf("d", "a", "c", "e", "d"), current = 0, index = 3, id = "d"))
    }

    @Test
    fun playNextOnAQueuedRowMovesItAndAddsNothing() {
        // Row 4 of a queue of six, the first playing: it lands right after the current song.
        val q = object : QueueList {
            override val size = 6
            override val currentIndex = 0
            override fun origin(index: Int) = Origin.Context
            override fun nextIndex(index: Int) = if (index + 1 < size) index + 1 else -1
            override fun previousIndex(index: Int) = index - 1
        }
        val at = QueuePlan.queuedRow(listOf("a", "b", "c", "d", "e", "f"), q.currentIndex, 4, "e")!!
        assertEquals(1, QueuePlan.moveToNextAt(q, at))
        // Undo puts it back where it came from.
        assertEquals(4, QueuePlan.moveBackAt(from = 4, to = 1, after = 3))
    }
}
