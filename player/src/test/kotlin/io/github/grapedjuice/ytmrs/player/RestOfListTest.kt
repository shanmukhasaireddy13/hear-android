package io.github.grapedjuice.ytmrs.player

import androidx.media3.common.C
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The rest of a list, added once it has loaded to the queue its first songs are playing in. */
class RestOfListTest {
    private fun playOrder(order: QueueShuffleOrder): List<Int> =
        generateSequence(order.firstIndex.takeIf { it != C.INDEX_UNSET }) { order.getNextIndex(it).takeIf { n -> n != C.INDEX_UNSET } }.toList()

    /** A queue with these [origins] and the one at [current] playing, after [more] songs ("r0"...) are added to it. */
    private fun added(origins: List<Origin>, current: Int, more: Int = 2): List<String> {
        val ids = origins.indices.mapTo(ArrayList()) { "s$it" }
        ids.addAll(QueuePlan.restAt(origins, current), (0 until more).map { "r$it" })
        return ids
    }

    @Test
    fun withShuffleTheRestIsMixedWithWhatIsToCome() {
        // 100 songs playing shuffled, ten of them played, then 1,600 more.
        val start = QueueShuffleOrder.startOrder(100, 42, emptyList(), Random(1))
        val before = start.take(10)
        val current = start[10]
        // By itself the player puts them all after the songs it had.
        val appended = playOrder(QueueShuffleOrder(start, Random(1)).cloneAndInsert(100, 1600) as QueueShuffleOrder)
        assertTrue(appended.take(100).all { it < 100 })

        val mixed = ShuffleRules.withRest(1700, current, before, emptyList(), emptySet(), emptyList(), Random(2)).toList()
        assertEquals((0 until 1700).toList(), mixed.sorted())
        assertEquals(before + current, mixed.take(11))
        assertTrue(mixed.subList(11, 31).any { it >= 100 }, "new songs are among the next ones")
    }

    @Test
    fun handQueuedSongsStayNext() {
        val mixed = ShuffleRules.withRest(30, 4, listOf(7, 2), listOf(5, 6), emptySet(), emptyList(), Random(3)).toList()
        assertEquals(listOf(7, 2, 4, 5, 6), mixed.take(5))
        assertEquals((0 until 30).toList(), mixed.sorted())
    }

    @Test
    fun heardAlbumTracksStillToComeGoBehind() {
        // "Shuffle only unplayed album tracks": 0 to 3 were heard, and playback is back on 1.
        val mixed = ShuffleRules.withRest(10, 1, listOf(0), emptyList(), setOf(0, 1, 2, 3), emptyList(), Random(4)).toList()
        assertEquals(listOf(2, 3, 0, 1), mixed.take(4))
        assertEquals((0 until 10).toList(), mixed.sorted())
    }

    @Test
    fun autoplaySongsStayLast() {
        // 5 to 9 came from autoplay and 10 to 19 are the rest of the list; 7 has been played.
        val mixed = ShuffleRules.withRest(20, 1, listOf(0, 7), listOf(2), setOf(0, 8), listOf(8, 5, 9, 6), Random(5)).toList()
        assertEquals(listOf(0, 7, 1, 2), mixed.take(4))
        assertEquals(listOf(8, 5, 9, 6), mixed.takeLast(4))
        assertEquals((0 until 20).toList(), mixed.sorted())
    }

    @Test
    fun withoutShuffleTheRestFollowsTheList() {
        assertEquals(listOf("s0", "s1", "s2", "r0", "r1"), added(List(3) { Origin.Context }, current = 0))
        // Added by hand on the last song: they keep their place.
        assertEquals(
            listOf("s0", "s1", "s2", "s3", "r0", "r1"),
            added(listOf(Origin.Context, Origin.Context, Origin.User, Origin.User), current = 1),
        )
        // Autoplay at the end stays after the list.
        assertEquals(
            listOf("s0", "s1", "s2", "r0", "r1", "s3", "s4"),
            added(listOf(Origin.Context, Origin.Context, Origin.User, Origin.Auto, Origin.Auto), current = 1),
        )
        // Already among the autoplay: the rest comes next, after what was added by hand.
        assertEquals(
            listOf("s0", "s1", "s2", "r0", "r1", "s3"),
            added(listOf(Origin.Context, Origin.Context, Origin.Auto, Origin.Auto), current = 2),
        )
        assertEquals(
            listOf("s0", "s1", "s2", "r0", "r1", "s3"),
            added(listOf(Origin.Context, Origin.Auto, Origin.User, Origin.Auto), current = 1),
        )
    }

    @Test
    fun anOldNumberAddsNothing() {
        val first = QueueStarts.next()
        val queued = listOf(first, first, -1)
        assertTrue(QueuePlan.takesRest(first, QueueStarts.last, queued))
        val second = QueueStarts.next()
        assertTrue(second > first)
        assertFalse(QueuePlan.takesRest(first, QueueStarts.last, queued))
        // Replaced without a start here (Undo, another device): none of its songs are left.
        assertFalse(QueuePlan.takesRest(second, QueueStarts.last, listOf(-1, -1)))
        assertFalse(QueuePlan.takesRest(0, 0, listOf(-1)))
    }
}
