package io.github.grapedjuice.ytmrs.player

import androidx.media3.common.C
import androidx.media3.exoplayer.source.ShuffleOrder
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.TrackJson
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A queue as the player walks it: list order, or [order] with shuffle on. */
private class WalkedQueue(
    val origins: List<Origin>,
    override var currentIndex: Int,
    val shuffle: Boolean,
    val order: ShuffleOrder,
) : QueueList {
    override val size get() = origins.size
    override fun origin(index: Int) = origins[index]
    override fun nextIndex(index: Int): Int =
        if (shuffle) order.getNextIndex(index).let { if (it == C.INDEX_UNSET) -1 else it } else if (index + 1 < size) index + 1 else -1
    override fun previousIndex(index: Int): Int =
        if (shuffle) order.getPreviousIndex(index).let { if (it == C.INDEX_UNSET) -1 else it } else index - 1
}

/**
 * The queue saved as the service saves it, written to JSON and read back, then put back as
 * the service does: the saved order made pending, and the items set at the saved index.
 */
class QueueRestoreTest {
    private fun t(id: String) = Track(id, "Song $id", duration = 200)

    private fun items(vararg origins: Origin) = origins.mapIndexed { i, o -> SavedItem(t("s$i"), o) }

    private fun roundTrip(q: SavedQueue): SavedQueue = QueueJson.decode(TrackJson.read(TrackJson.write(QueueJson.encode(q))))!!

    /** What the player ends up walking after the restore. */
    private fun restore(saved: SavedQueue): WalkedQueue {
        val pending: ShuffleOrder = saved.shuffleOrder()?.let { QueueShuffleOrder.restoring(it, Random(7)) } ?: QueueShuffleOrder(IntArray(0), Random(7))
        // setMediaItems(items, index, position) on an empty player.
        val order = pending.cloneAndSet(saved.items.size, saved.index)
        assertEquals(saved.items.size, order.length)
        return WalkedQueue(saved.items.map { it.origin }, saved.index, saved.shuffle, order)
    }

    @Test
    fun shuffledQueueComesBackInTheSameOrder() {
        val origins = arrayOf(Origin.Context, Origin.Context, Origin.Context, Origin.Context, Origin.Context, Origin.Context)
        // Playing s4, third in the shuffle: s3 and s0 played before it, s1, s5 and s2 come after it.
        val before = WalkedQueue(origins.toList(), 4, true, QueueShuffleOrder(intArrayOf(3, 0, 4, 1, 5, 2)))
        val playOrder = QueuePlan.playOrder(before)
        assertEquals(listOf(3, 0, 4, 1, 5, 2), playOrder)

        val saved = roundTrip(SavedQueue(items(*origins), 4, 61_000, shuffle = true, repeatMode = 2, order = playOrder))
        assertEquals(playOrder, saved.order)
        assertEquals(2, saved.repeatMode)

        val after = restore(saved)
        assertEquals(listOf(1, 5, 2), QueuePlan.upcoming(after))
        // Next works, and so does Previous.
        assertEquals(1, after.nextIndex(4))
        assertEquals(0, after.previousIndex(4))
        assertEquals(playOrder, QueuePlan.playOrder(after))
    }

    @Test
    fun queueSavedWithoutItsOrderStillHasEverySongAfterTheCurrentOne() {
        // A file from before the order was kept: shuffle on, the index, no order.
        val json = """{"v":1,"index":2,"position":5000,"shuffle":true,"items":[""" +
            (0 until 6).joinToString(",") { """{"track":{"id":"s$it","title":"S$it"},"origin":"${if (it == 3 || it == 4) "User" else "Context"}"}""" } +
            "]}"
        val saved = QueueJson.decode(TrackJson.read(json))!!
        assertNull(saved.order)
        val after = restore(saved)
        val upcoming = QueuePlan.upcoming(after)
        // Everything else comes after it, the person's added songs first.
        assertEquals(5, upcoming.size)
        assertEquals(listOf(3, 4), upcoming.take(2))
        assertEquals(setOf(0, 1, 3, 4, 5), upcoming.toSet())
        assertTrue(after.nextIndex(2) >= 0)
    }

    @Test
    fun aBadSavedOrderIsReplacedWithOneStartingAtTheCurrentSong() {
        val json = """{"index":1,"shuffle":true,"order":[0,0,2],"items":[""" +
            (0 until 3).joinToString(",") { """{"track":{"id":"s$it","title":"S$it"},"origin":"Context"}""" } + "]}"
        val saved = QueueJson.decode(TrackJson.read(json))!!
        assertNull(saved.order)
        val after = restore(saved)
        assertEquals(1, QueuePlan.playOrder(after).first())
        assertEquals(2, QueuePlan.upcoming(after).size)
    }

    @Test
    fun anOrderIsDroppedWhenASongCouldNotBeRead() {
        // The second item has no track: its indices no longer match.
        val json = """{"index":0,"shuffle":true,"order":[2,0,1],"items":[""" +
            """{"track":{"id":"a","title":"A"}},{"origin":"Context"},{"track":{"id":"c","title":"C"}}]}"""
        val saved = QueueJson.decode(TrackJson.read(json))!!
        assertEquals(2, saved.items.size)
        assertNull(saved.order)
        assertEquals(listOf(1), QueuePlan.upcoming(restore(saved)))
    }

    @Test
    fun withShuffleOffNoOrderIsKeptAndTheListOrderComesBack() {
        val saved = roundTrip(SavedQueue(items(Origin.Context, Origin.User, Origin.Context, Origin.Auto), 1, 0, shuffle = false, repeatMode = 1, order = listOf(3, 2, 1, 0)))
        assertNull(saved.order)
        assertNull(saved.shuffleOrder())
        assertEquals(1, saved.repeatMode)
        val after = restore(saved)
        assertEquals(listOf(2, 3), QueuePlan.upcoming(after))
        assertEquals(0, after.previousIndex(1))
    }

    @Test
    fun aLongShuffledQueueKeepsTheOrderOfTheSongsItKeeps() {
        val n = 1200
        val order = (0 until n).shuffled(Random(3))
        val index = order[700]
        val saved = roundTrip(SavedQueue((0 until n).map { SavedItem(t("s$it"), Origin.Auto) }, index, 0, shuffle = true, order = order))
        assertEquals(QueueJson.MAX_ITEMS, saved.items.size)
        val kept = saved.items.map { it.track.id }
        val orderBack = assertNotNull(saved.order)
        // The same songs, in the same relative order as before.
        assertEquals(order.map { "s$it" }.filter { it in kept.toSet() }, orderBack.map { kept[it] })
        val after = restore(saved)
        assertEquals("s$index", kept[after.currentIndex])
        assertEquals(QueuePlan.playOrder(after).map { kept[it] }, orderBack.map { kept[it] })
    }

    @Test
    fun thePendingOrderWaitsForAListOfItsSize() {
        val pending = QueueShuffleOrder.restoring(intArrayOf(2, 0, 1))
        // Cleared or emptied first, as setting a list on a player that had one does.
        val cleared = pending.cloneAndClear().cloneAndRemove(0, 0)
        assertContentEquals(intArrayOf(2, 0, 1), walk(cleared.cloneAndSet(3, 0)))
        // Another size: a new list that starts with the song chosen.
        assertEquals(1, cleared.cloneAndSet(4, 1).firstIndex)
        // Used once: a later list does not get it again.
        val used = cleared.cloneAndSet(3, 0)
        assertEquals(1, used.cloneAndClear().cloneAndSet(3, 1).firstIndex)
        // Not a permutation: ignored.
        assertEquals(1, QueueShuffleOrder.restoring(intArrayOf(0, 0, 1)).cloneAndSet(3, 1).firstIndex)
    }

    @Test
    fun aPendingOrderIsDroppedAtTheFirstListWhetherUsedOrNot() {
        val saved = intArrayOf(2, 0, 1)
        // Unused: a list of another size is set first (the restore's own list never came).
        val afterSet = QueueShuffleOrder.restoring(saved).cloneAndSet(4, 1)
        // A later, unrelated list of the saved size starts with its chosen song, not the saved order.
        assertEquals(0, afterSet.cloneAndClear().cloneAndRemove(0, 0).cloneAndSet(3, 0).firstIndex)
        // The same when the first list came in as an insert.
        val afterInsert = QueueShuffleOrder.restoring(saved, Random(1)).cloneAndInsert(0, 2)
        assertEquals(0, afterInsert.cloneAndClear().cloneAndSet(3, 0).firstIndex)
        // An insert of the saved size uses it once; it is not used again after that.
        val used = QueueShuffleOrder.restoring(saved).cloneAndInsert(0, 3)
        assertContentEquals(saved, walk(used))
        assertEquals(0, used.cloneAndClear().cloneAndSet(3, 0).firstIndex)
    }

    @Test
    fun aNewListStartsWithTheSongChosen() {
        val o = QueueShuffleOrder(IntArray(0), Random(5)).cloneAndSet(10, 6)
        assertEquals(6, o.firstIndex)
        assertEquals((0 until 10).toSet(), walk(o).toSet())
    }

    @Test
    fun artistSourceComesBack() {
        val saved = roundTrip(SavedQueue(items(Origin.Context), 0, 0, source = PlaySource(SourceKind.Artist, "Someone", "UCx")))
        assertEquals(PlaySource(SourceKind.Artist, "Someone", "UCx"), saved.source)
        // Kinds are saved by name: an older file's kind still reads.
        val old = QueueJson.decode(TrackJson.read("""{"index":0,"source":{"kind":"Songs","name":"Mix"},"items":[{"track":{"id":"a","title":"A"}}]}"""))!!
        assertEquals(SourceKind.Songs, old.source?.kind)
    }

    private fun walk(o: ShuffleOrder): IntArray {
        val out = ArrayList<Int>()
        var i = o.firstIndex
        while (i != C.INDEX_UNSET) {
            out += i
            i = o.getNextIndex(i)
        }
        return out.toIntArray()
    }

    @Test
    fun aQueueThatStoppedOnAHiddenSongStaysAway() {
        val clean = t("clean")
        val explicit = t("loud").copy(explicit = true)
        val q = SavedQueue(listOf(SavedItem(clean, Origin.Context), SavedItem(explicit, Origin.Context)), 1, 0)
        assertEquals(false, q.allowed(hideExplicit = true))
        assertEquals(true, q.allowed(hideExplicit = false))
        // Only the song it stopped on decides.
        assertEquals(true, q.copy(index = 0).allowed(hideExplicit = true))
    }

    @Test
    fun resumedByTheSystemTheOrderIsKeptThoughTheQueueWasBackAlready() {
        val origins = Array(5) { Origin.Context }
        val saved = roundTrip(SavedQueue(items(*origins), 2, 9_000, shuffle = true, order = listOf(4, 2, 0, 3, 1)))
        val back = restore(saved)
        // The session sets the same songs again: emptied first, with their order waiting.
        val again = restore(saved.copy(order = QueuePlan.playOrder(back)))
        assertEquals(listOf(4, 2, 0, 3, 1), QueuePlan.playOrder(again))
        // Set over the songs still there, they would be shuffled anew from the current one.
        val over = back.order.cloneAndRemove(0, 5).cloneAndSet(5, 2)
        assertEquals(2, over.firstIndex)
    }
}
