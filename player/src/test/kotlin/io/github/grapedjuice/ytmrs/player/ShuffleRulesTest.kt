package io.github.grapedjuice.ytmrs.player

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ShuffleRulesTest {
    @Test
    fun shuffleStartsWithTheSongPlaying() {
        repeat(20) { seed ->
            val order = ShuffleRules.order(8, 3, emptyList(), emptySet(), unplayedOnly = false, Random(seed))
            assertEquals(3, order[0])
            assertEquals((0 until 8).toList(), order.sorted())
        }
    }

    @Test
    fun unplayedOnlyKeepsPlayedSongsBehindTheOnePlaying() {
        repeat(20) { seed ->
            // Tracks 0, 1 and 2 played, 2 is playing.
            val order = ShuffleRules.order(8, 2, emptyList(), setOf(0, 1, 2), unplayedOnly = true, Random(seed)).toList()
            assertEquals(listOf(0, 1, 2), order.take(3))
            assertEquals(listOf(3, 4, 5, 6, 7), order.drop(3).sorted())
        }
        // Over the seeds, what comes next is really shuffled.
        val nexts = (0 until 40).map { ShuffleRules.order(8, 2, emptyList(), setOf(0, 1, 2), true, Random(it))[3] }.toSet()
        assertTrue(nexts.size > 1)
    }

    @Test
    fun unplayedOnlyKeepsAJumpedBackToSongOutOfTheShuffle() {
        // 0..4 played, then back to 1: the other four stay behind it, in their order.
        val order = ShuffleRules.order(7, 1, emptyList(), setOf(0, 1, 2, 3, 4), unplayedOnly = true, Random(1)).toList()
        assertEquals(listOf(0, 2, 3, 4, 1), order.take(5))
        assertEquals(listOf(5, 6), order.drop(5).sorted())
    }

    @Test
    fun unplayedOnlyOffShufflesEverythingElse() {
        val seconds = (0 until 60).map { ShuffleRules.order(8, 2, emptyList(), setOf(0, 1, 2), false, Random(it))[1] }.toSet()
        assertTrue(0 in seconds || 1 in seconds, "played songs come up again")
    }

    @Test
    fun addedSongsStayNext() {
        val order = ShuffleRules.order(8, 2, listOf(6, 7), setOf(0, 2), unplayedOnly = true, Random(5)).toList()
        assertEquals(listOf(0, 2, 6, 7), order.take(4))
        assertEquals(listOf(1, 3, 4, 5), order.drop(4).sorted())
        val plain = ShuffleRules.order(8, 2, listOf(6, 7), emptySet(), unplayedOnly = false, Random(5)).toList()
        assertEquals(listOf(2, 6, 7), plain.take(3))
    }

    @Test
    fun emptyAndOutOfRangeAreStillAnOrder() {
        assertEquals(0, ShuffleRules.order(0, 0, emptyList(), emptySet(), true).size)
        assertEquals(listOf(0, 1, 2), ShuffleRules.order(3, -1, emptyList(), emptySet(), true, Random(1)).sorted())
        assertEquals(listOf(0), ShuffleRules.order(1, 0, emptyList(), setOf(0), true).toList())
    }

    /** Plays the slots out as the queue would: its own songs after the one playing, mixed ones as M. */
    private fun mixed(upcoming: Int, candidates: Int): List<String> {
        val out = (0 until upcoming).map { "s${it + 1}" }.toMutableList()
        ShuffleRules.mixSlots(upcoming, candidates).forEachIndexed { k, after -> out.add(after + k, "M$k") }
        return listOf("s0") + out
    }

    @Test
    fun smartShuffleMixesOneInAfterEveryThree() {
        // Eight songs with the first playing: mixed ones land fifth and ninth.
        val q = mixed(upcoming = 7, candidates = 5)
        assertEquals(listOf(4, 8), q.indices.filter { q[it].startsWith("M") })
        assertEquals(10, q.size)
        assertEquals(listOf(3, 6), ShuffleRules.mixSlots(7, 5))
    }

    @Test
    fun smartShuffleMixesNothingPastTheEnd() {
        assertEquals(emptyList(), ShuffleRules.mixSlots(2, 5))
        assertEquals(listOf(3), ShuffleRules.mixSlots(3, 5))
        assertEquals(listOf(3), ShuffleRules.mixSlots(30, 1))
        assertEquals(emptyList(), ShuffleRules.mixSlots(30, 0))
        // Mixed ones never sit side by side.
        val q = mixed(upcoming = 30, candidates = 10)
        for (i in 1 until q.size) assertTrue(!(q[i].startsWith("M") && q[i - 1].startsWith("M")))
    }

    @Test
    fun onlySongsNotInTheQueueAreMixedIn() {
        val radio = listOf("a", "x", "b", "x", "y", "e1", "z")
        val got = ShuffleRules.mixable(radio, { it }, queued = setOf("a", "b"), skip = { it.startsWith("e") })
        assertEquals(listOf("x", "y", "z"), got)
    }
}
