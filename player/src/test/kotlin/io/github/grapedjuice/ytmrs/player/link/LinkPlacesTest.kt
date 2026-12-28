package io.github.grapedjuice.ytmrs.player.link

import androidx.media3.common.C
import androidx.media3.exoplayer.source.ShuffleOrder
import io.github.grapedjuice.ytmrs.player.Origin
import io.github.grapedjuice.ytmrs.player.QueueList
import io.github.grapedjuice.ytmrs.player.QueuePlan
import io.github.grapedjuice.ytmrs.player.QueueShuffleOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LinkPlacesTest {
    /** The player's list of [songs], which play in [order]. */
    private class Songs(val songs: List<String>, val order: ShuffleOrder, override val currentIndex: Int, val added: Set<String> = emptySet()) : QueueList {
        override val size: Int get() = songs.size
        override fun origin(index: Int): Origin = if (songs[index] in added) Origin.User else Origin.Context
        override fun nextIndex(index: Int): Int = order.getNextIndex(index).let { if (it == C.INDEX_UNSET) -1 else it }
        override fun previousIndex(index: Int): Int = order.getPreviousIndex(index).let { if (it == C.INDEX_UNSET) -1 else it }
        fun plays(): String = QueuePlan.playOrder(this).joinToString("") { songs[it] }

        /** As the player does it: out, and in again. */
        fun after(l: LinkPlaces.Landing): Songs {
            val current = songs[currentIndex]
            val list = songs.toMutableList()
            list.add(l.to, list.removeAt(l.from))
            return Songs(list, order.cloneAndRemove(l.from, l.from + 1).cloneAndInsert(l.to, 1), list.indexOf(current), added)
        }
    }

    private fun check(q: Songs) {
        val before = q.plays()
        for (from in before.indices) for (to in before.indices) {
            val l = LinkPlaces.move(q, from, to)
            if (before[from].toString() == q.songs[q.currentIndex]) {
                assertNull(l)
                continue
            }
            val want = StringBuilder(before).deleteCharAt(from).insert(to, before[from]).toString()
            assertEquals(want, q.after(l!!).plays(), "$before: $from to $to")
        }
    }

    @Test
    fun `a song lands at the place it is asked for, shuffled or not`() {
        val songs = "abcde".map { it.toString() }
        for (current in songs.indices) {
            check(Songs(songs, QueueShuffleOrder(intArrayOf(0, 1, 2, 3, 4)), current))
            check(Songs(songs, QueueShuffleOrder(intArrayOf(3, 0, 4, 1, 2)), current))
        }
    }

    @Test
    fun `one that is to play next counts as added, one further on does not`() {
        val q = Songs("abcdef".map { it.toString() }, QueueShuffleOrder(intArrayOf(0, 1, 2, 3, 4, 5)), 1, added = setOf("c", "d"))
        fun added(from: Int, to: Int) = LinkPlaces.move(q, from, to)!!.added
        assertTrue(added(5, 2))
        assertTrue(added(5, 3))
        assertEquals(false, added(5, 4))
        assertEquals(false, added(5, 0))
        assertNull(LinkPlaces.move(q, 6, 2))
        assertNull(LinkPlaces.move(q, 2, 6))
    }

    @Test
    fun `a queue has a number of its own`() {
        val ids = List(600) { "song%07d".format(it) }
        val n = LinkPlaces.number(ids, 0)
        assertEquals(n, LinkPlaces.number(ids.toList(), 99))
        assertNotEquals(n, LinkPlaces.number(ids, 100), "the computer has another part of it")
        assertEquals(LinkPlaces.number(ids.take(500), 0), LinkPlaces.number(ids.take(500), 400))
        assertNotEquals(n, LinkPlaces.number(ids.reversed(), 0))
        for (i in 0..300) assertTrue(LinkPlaces.number(ids.drop(i), 0) in 0 until (1L shl 53))
    }
}
