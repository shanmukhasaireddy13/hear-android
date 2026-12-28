package io.github.grapedjuice.ytmrs.player

import androidx.media3.common.C
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * A queue in memory that changes the way the player's does: inserting, moving and removing
 * keep the current item current, and the shuffle order is updated with the same calls.
 */
private data class MovedFake(val from: Int, val to: Int, val after: Int, val was: Pair<String, Origin>)

private class FakeQueue(vararg origins: Origin, current: Int = 0, val shuffle: Boolean = false) : QueueList {
    val items = origins.mapIndexed { i, o -> "s$i" to o }.toMutableList()
    var order: QueueShuffleOrder = QueueShuffleOrder(IntArray(0), Random(1)).cloneAndInsert(0, items.size) as QueueShuffleOrder
    override var currentIndex = current
    override val size get() = items.size
    override fun origin(index: Int) = items[index].second
    override fun nextIndex(index: Int): Int =
        if (shuffle) order.getNextIndex(index).let { if (it == C.INDEX_UNSET) -1 else it } else if (index + 1 < size) index + 1 else -1
    override fun previousIndex(index: Int): Int =
        if (shuffle) order.getPreviousIndex(index).let { if (it == C.INDEX_UNSET) -1 else it } else index - 1

    fun insert(at: Int, id: String, origin: Origin) {
        items.add(at, id to origin)
        if (at <= currentIndex) currentIndex++
        order = order.cloneAndInsert(at, 1) as QueueShuffleOrder
    }

    fun remove(at: Int): Pair<String, Origin> {
        val x = items.removeAt(at)
        if (at < currentIndex) currentIndex--
        order = order.cloneAndRemove(at, at + 1) as QueueShuffleOrder
        return x
    }

    fun move(from: Int, to: Int) {
        val cur = items[currentIndex]
        val x = items.removeAt(from)
        items.add(to, x)
        currentIndex = items.indexOf(cur)
        // As the player does: the shuffle order hears of the move itself.
        order = order.cloneAndMove(from, from + 1, to) as QueueShuffleOrder
    }

    /** As PlayerController.moveToNext: marked as added by the person, then moved. */
    fun moveToNext(index: Int): MovedFake? {
        val to = QueuePlan.moveToNextAt(this, index) ?: return null
        val after = previousIndex(index)
        val was = items[index]
        items[index] = was.first to Origin.User
        if (to != index) move(index, to)
        return MovedFake(index, to, after, was)
    }

    /** As PlayerController.undoMoveToNext. */
    fun undoMoveToNext(m: MovedFake) {
        val back = QueuePlan.moveBackAt(m.from, m.to, m.after)
        if (back != m.to) move(m.to, back)
        items[back] = m.was
    }

    fun playNext(id: String) = insert(QueuePlan.playNextAt(this), id, Origin.User)
    fun addToQueue(id: String) = insert(QueuePlan.addToQueueAt(this), id, Origin.User)
    fun ids(list: List<Int>) = list.map { items[it].first }

    /** Plays from the start with this exact shuffle order. */
    fun shuffled(vararg playOrder: Int) {
        order = QueueShuffleOrder(playOrder, Random(1))
    }
}

class QueueTest {
    @Test
    fun addedSongsComeBeforeTheListAndItsAutoplay() {
        val q = FakeQueue(Origin.Context, Origin.Context, Origin.Auto, Origin.Auto)
        q.playNext("x")
        q.addToQueue("y")
        assertEquals(listOf("x", "y"), q.ids(QueuePlan.user(q)))
        assertEquals(listOf("s1", "s2", "s3"), q.ids(QueuePlan.rest(q)))
        // Play next goes before the songs already added; Add to queue after them.
        q.playNext("z")
        q.addToQueue("w")
        assertEquals(listOf("z", "x", "y", "w"), q.ids(QueuePlan.user(q)))
    }

    @Test
    fun addedSongsStayAheadAsTheQueueMovesOn() {
        val q = FakeQueue(Origin.Context, Origin.Context, Origin.Context)
        q.addToQueue("x")
        q.addToQueue("y")
        q.currentIndex = QueuePlan.upcoming(q).first() // "x" plays
        assertEquals(listOf("y"), q.ids(QueuePlan.user(q)))
        q.addToQueue("z")
        assertEquals(listOf("y", "z"), q.ids(QueuePlan.user(q)))
        assertEquals(listOf("s1", "s2"), q.ids(QueuePlan.rest(q)))
    }

    @Test
    fun emptyQueueAddsAtTheStart() {
        val q = FakeQueue(current = -1)
        assertEquals(0, QueuePlan.playNextAt(q))
        assertEquals(0, QueuePlan.addToQueueAt(q))
        assertEquals(emptyList(), QueuePlan.upcoming(q))
    }

    @Test
    fun reorderMovesWithinAddedSongsOnly() {
        val q = FakeQueue(Origin.Context, Origin.Auto)
        q.addToQueue("a")
        q.addToQueue("b")
        q.addToQueue("c")
        val (from, to) = QueuePlan.move(q, 0, 2)!!
        q.move(from, to)
        assertEquals(listOf("b", "c", "a"), q.ids(QueuePlan.user(q)))
        assertEquals(listOf("s1"), q.ids(QueuePlan.rest(q)))
        assertNull(QueuePlan.move(q, 0, 3), "past the added songs")
        assertNull(QueuePlan.move(q, 1, 1))
    }

    @Test
    fun removeAndUndoPutTheSongBackInItsPlace() {
        val q = FakeQueue(Origin.Context, Origin.Context, Origin.Auto)
        q.addToQueue("a")
        q.addToQueue("b")
        val before = q.ids(QueuePlan.upcoming(q))
        val at = QueuePlan.user(q)[0]
        val removed = q.remove(at)
        assertEquals(listOf("b"), q.ids(QueuePlan.user(q)))
        q.insert(at, removed.first, removed.second)
        assertEquals(before, q.ids(QueuePlan.upcoming(q)))
        assertEquals(listOf("a", "b"), q.ids(QueuePlan.user(q)))
    }

    @Test
    fun removingASongBeforeTheCurrentOneKeepsTheCurrentOne() {
        val q = FakeQueue(Origin.Context, Origin.Context, Origin.Context, current = 2)
        q.remove(0)
        assertEquals(1, q.currentIndex)
        assertEquals("s2", q.items[q.currentIndex].first)
    }

    @Test
    fun withShuffleAddedSongsStillPlayNext() {
        val q = FakeQueue(Origin.Context, Origin.Context, Origin.Context, Origin.Context, current = 2, shuffle = true)
        q.shuffled(1, 3, 2, 0) // s1, s3, s2 (current), s0
        q.playNext("x")
        q.addToQueue("y")
        assertEquals(listOf("x", "y"), q.ids(QueuePlan.user(q)))
        assertEquals(listOf("s0"), q.ids(QueuePlan.rest(q)))
        val (from, to) = QueuePlan.move(q, 1, 0)!!
        q.move(from, to)
        assertEquals(listOf("y", "x"), q.ids(QueuePlan.user(q)))
        assertEquals(listOf("s0"), q.ids(QueuePlan.rest(q)))
    }

    @Test
    fun swipedSongPlaysNextInAddedByYou() {
        val q = FakeQueue(Origin.Context, Origin.Context, Origin.Context, Origin.Auto, Origin.Auto)
        q.addToQueue("a")
        // s3 (autoplay) is swiped right: it goes before "a", into "Added by you".
        val at = QueuePlan.upcoming(q)[q.ids(QueuePlan.upcoming(q)).indexOf("s3")]
        val before = q.ids(QueuePlan.upcoming(q))
        val moved = q.moveToNext(at)!!
        assertEquals("s0", q.items[q.currentIndex].first)
        assertEquals(listOf("s3", "a"), q.ids(QueuePlan.user(q)))
        assertEquals(listOf("s1", "s2", "s4"), q.ids(QueuePlan.rest(q)))
        q.undoMoveToNext(moved)
        assertEquals(before, q.ids(QueuePlan.upcoming(q)))
        assertEquals(listOf("a"), q.ids(QueuePlan.user(q)))
        assertEquals(Origin.Auto, q.items.first { it.first == "s3" }.second)
    }

    @Test
    fun swipingAnAddedSongMovesItToTheFront() {
        val q = FakeQueue(Origin.Context, Origin.Context)
        q.addToQueue("a")
        q.addToQueue("b")
        q.moveToNext(QueuePlan.user(q)[1])
        assertEquals(listOf("b", "a"), q.ids(QueuePlan.user(q)))
        assertEquals(listOf("s1"), q.ids(QueuePlan.rest(q)))
    }

    @Test
    fun theCurrentSongCannotBeMovedToNext() {
        val q = FakeQueue(Origin.Context, Origin.Context, current = 1)
        assertNull(QueuePlan.moveToNextAt(q, 1))
        assertNull(QueuePlan.moveToNextAt(q, 2))
        assertNull(QueuePlan.moveToNextAt(q, -1))
        assertEquals(1, QueuePlan.moveToNextAt(q, 0), "a song before the current one lands right after it")
    }

    @Test
    fun withShuffleASwipedSongPlaysNext() {
        val q = FakeQueue(Origin.Context, Origin.Context, Origin.Context, Origin.Context, Origin.Context, current = 2, shuffle = true)
        q.shuffled(1, 2, 4, 0, 3) // s1, s2 (current), s4, s0, s3
        q.playNext("x")
        assertEquals(listOf("x"), q.ids(QueuePlan.user(q)))
        assertEquals(listOf("s4", "s0", "s3"), q.ids(QueuePlan.rest(q)))
        val before = q.ids(QueuePlan.playOrder(q))
        val beforeList = q.items.toList()
        // s0 sits before the current song in the list, but after it in play order.
        val moved = q.moveToNext(q.items.indexOfFirst { it.first == "s0" })!!
        assertEquals("s2", q.items[q.currentIndex].first)
        assertEquals(listOf("s0", "x"), q.ids(QueuePlan.user(q)))
        assertEquals(listOf("s4", "s3"), q.ids(QueuePlan.rest(q)))
        // Played songs stay played.
        assertEquals(listOf("s1"), q.ids(QueuePlan.playOrder(q)).takeWhile { it != "s2" })
        // Undo: the same play order, and s0 out of "Added by you" again.
        q.undoMoveToNext(moved)
        assertEquals(before, q.ids(QueuePlan.playOrder(q)))
        assertEquals(listOf("x"), q.ids(QueuePlan.user(q)))
        assertEquals(Origin.Context, q.items.first { it.first == "s0" }.second)
        assertEquals("s2", q.items[q.currentIndex].first)
        // s3, after the current song in the list: plays next, and its undo restores the play order.
        val m3 = q.moveToNext(q.items.indexOfFirst { it.first == "s3" })!!
        assertEquals(listOf("s3", "x"), q.ids(QueuePlan.user(q)))
        assertEquals(listOf("s4", "s0"), q.ids(QueuePlan.rest(q)))
        q.undoMoveToNext(m3)
        assertEquals(before, q.ids(QueuePlan.playOrder(q)))
        assertEquals(beforeList.size, q.items.size)
    }

    @Test
    fun playedSongsAreTheOnesBeforeInPlayOrder() {
        val q = FakeQueue(Origin.Context, Origin.Context, Origin.Context, Origin.Context, current = 3)
        assertEquals(listOf("s0", "s1", "s2"), q.ids(QueuePlan.played(q, 100)))
        // Only the last ones when there are more.
        assertEquals(listOf("s1", "s2"), q.ids(QueuePlan.played(q, 2)))
        q.currentIndex = 0
        assertEquals(emptyList(), QueuePlan.played(q, 100))
        assertEquals(emptyList(), QueuePlan.played(FakeQueue(current = -1), 100))
    }

    @Test
    fun withShufflePlayedSongsFollowTheShuffle() {
        val q = FakeQueue(Origin.Context, Origin.Context, Origin.Context, Origin.Context, current = 2, shuffle = true)
        q.shuffled(1, 3, 2, 0) // s1, s3, s2 (current), s0
        assertEquals(listOf("s1", "s3"), q.ids(QueuePlan.played(q, 100)))
        assertEquals(QueuePlan.playOrder(q), QueuePlan.played(q, 100) + q.currentIndex + QueuePlan.upcoming(q))
    }

    @Test
    fun withoutShuffleUndoRestoresTheListPlace() {
        val q = FakeQueue(Origin.Context, Origin.Context, Origin.Context, Origin.Auto)
        q.playNext("x")
        val before = q.items.toList()
        q.undoMoveToNext(q.moveToNext(q.items.indexOfFirst { it.first == "s2" })!!)
        assertEquals(before, q.items)
        // Swiping the song that already plays next changes nothing, and neither does its undo.
        q.undoMoveToNext(q.moveToNext(1)!!)
        assertEquals(before, q.items)
    }

    @Test
    fun shuffleOrderMoveGoesAfterTheNewNeighbor() {
        val order = QueueShuffleOrder(intArrayOf(1, 2, 4, 0, 3)) // current 2
        // List item 0 moves to 2 (after the current song, which becomes 1).
        val moved = order.cloneAndMove(0, 1, 2)
        val played = generateSequence(moved.firstIndex) { moved.getNextIndex(it).takeIf { n -> n != C.INDEX_UNSET } }.toList()
        assertEquals(listOf(0, 1, 2, 4, 3), played) // s1, s2, s0, s4, s3
        assertEquals(order, order.cloneAndMove(1, 2, 1))
    }

    @Test
    fun shuffleStartsWithTheCurrentSongAndTheAddedOnes() {
        val order = QueueShuffleOrder.startingWith(6, first = 2, keep = listOf(3, 4), random = Random(7))
        val played = generateSequence(order.firstIndex) { order.getNextIndex(it).takeIf { n -> n != C.INDEX_UNSET } }.toList()
        assertEquals(listOf(2, 3, 4), played.take(3))
        assertEquals(setOf(0, 1, 5), played.drop(3).toSet())
    }

    @Test
    fun shuffleOrderRemovesAndAppends() {
        val order = QueueShuffleOrder(intArrayOf(2, 0, 3, 1))
        val removed = order.cloneAndRemove(1, 3) // drops 1 and 2; 3 becomes 1
        assertEquals(2, removed.length)
        assertEquals(0, removed.firstIndex)
        assertEquals(1, removed.getNextIndex(0))
        val appended = removed.cloneAndInsert(2, 3) // a batch of autoplay at the end
        assertEquals(5, appended.length)
        assertEquals(0, appended.firstIndex)
        assertEquals(1, appended.getNextIndex(0))
        assertEquals(setOf(2, 3, 4), generateSequence(appended.getNextIndex(1)) { appended.getNextIndex(it).takeIf { n -> n != C.INDEX_UNSET } }.toSet())
        assertEquals(0, appended.cloneAndClear().length)
    }
}

class SleepTimerTest {
    private var now = 0L
    private val pending = mutableListOf<Pair<Long, () -> Unit>>()
    private var cancelled = 0
    private val timer = SleepTimer(now = { now }) { delay, block ->
        val entry = (now + delay) to block
        pending += entry
        ({ pending.remove(entry); cancelled++ })
    }
    private var paused = 0
    private var pauseAtEnd: Boolean? = null

    init {
        timer.target = object : SleepTarget {
            override val playing = true
            override fun pause() { paused++ }
            override fun pauseAtEndOfSong(on: Boolean) { pauseAtEnd = on }
            override fun fade(ms: Long) {}
            override fun unfade() {}
        }
    }

    private fun advance(ms: Long) {
        now += ms
        pending.filter { it.first <= now }.forEach { pending.remove(it); it.second() }
    }

    @Test
    fun pausesWhenTheMinutesRunOut() {
        timer.set(15)
        assertEquals(Sleep.After(15, 15 * 60_000L), timer.state.value)
        advance(14 * 60_000L)
        assertEquals(1, timer.minutesLeft())
        assertEquals(0, paused)
        advance(60_000L)
        assertEquals(1, paused)
        assertEquals(Sleep.Off, timer.state.value)
        assertNull(timer.minutesLeft())
    }

    @Test
    fun aNewTimeReplacesTheOldOne() {
        timer.set(30)
        timer.set(15)
        assertEquals(1, cancelled)
        advance(15 * 60_000L)
        assertEquals(1, paused)
        advance(30 * 60_000L)
        assertEquals(1, paused)
    }

    @Test
    fun offCancels() {
        timer.set(45)
        timer.off()
        advance(60 * 60_000L)
        assertEquals(0, paused)
        assertEquals(Sleep.Off, timer.state.value)
    }

    @Test
    fun endOfSongPausesAtTheEndAndThenTurnsOff() {
        timer.endOfSong()
        assertEquals(true, pauseAtEnd)
        assertEquals(Sleep.EndOfSong, timer.state.value)
        timer.songEnded()
        assertEquals(Sleep.Off, timer.state.value)
        assertEquals(false, pauseAtEnd)
    }

    @Test
    fun switchingFromEndOfSongToMinutesStopsPausingAtTheEnd() {
        timer.endOfSong()
        timer.set(60)
        assertEquals(false, pauseAtEnd)
        timer.songEnded()
        assertEquals(Sleep.After(60, 60 * 60_000L), timer.state.value)
    }

    @Test
    fun hideExplicitLeavesThemOutAndKeepsTheChosenSong() {
        fun tr(id: String, e: Boolean = false) = io.github.grapedjuice.ytmrs.innertube.Track(id, id, explicit = e)
        val l = listOf(tr("a"), tr("b", true), tr("c"), tr("d", true), tr("e"))
        val (kept, at) = QueuePlan.withoutExplicit(l, 2, hide = true)
        assertEquals(listOf("a", "c", "e"), kept.map { it.id })
        assertEquals(1, at)
        // An explicit one chosen: the next one that stays starts.
        assertEquals(2, QueuePlan.withoutExplicit(l, 3, hide = true).second)
        assertEquals(l to 3, QueuePlan.withoutExplicit(l, 3, hide = false))
        assertEquals(0, QueuePlan.withoutExplicit(listOf(tr("x", true)), 0, hide = true).first.size)
    }
}
