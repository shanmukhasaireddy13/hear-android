package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.UploadProblem
import io.github.grapedjuice.ytmrs.innertube.Who
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UploadQueueTest {
    private val me = Who("me", null)
    private val other = Who("other", null)

    private fun song(name: String, size: Long = 100, problem: UploadProblem? = null) = PickedSong("content://songs/$name", name, size, problem)

    private fun list(vararg names: String) = UploadList().add(names.map { song(it) }, me)

    private fun UploadList.id(name: String) = items.single { it.name == name }.id

    private fun UploadList.sendNext() = sending(next()!!.id)

    @Test
    fun countsThroughABatch() {
        var l = list("a", "b", "c")
        assertTrue(l.busy)
        assertEquals(3, l.total)
        l = l.sendNext()
        assertEquals(1, l.place)
        assertEquals("b", l.next()!!.name)
        l = l.done(l.id("a"))
        assertEquals(2, l.place)
        assertEquals(1, l.finished)
        assertEquals(listOf("b", "c"), l.items.map { it.name })
        l = l.sendNext().let { it.fail(it.id("b"), UploadProblem.Refused) }
        assertEquals(3, l.place)
        assertEquals(1, l.failedInBatch)
        l = l.sendNext().let { it.done(it.id("c")) }
        assertFalse(l.busy)
        assertNull(l.next())
        assertEquals(3, l.place)
        assertEquals(2, l.finished)
        assertEquals(listOf("b"), l.failed.map { it.name })
    }

    @Test
    fun whatIsAddedMeanwhileJoinsTheBatchAndLaterOnesStartANewOne() {
        var l = list("a").sendNext().add(listOf(song("b")), me)
        assertEquals(2, l.total)
        l = l.done(l.id("a"))
        assertEquals(2, l.place)
        l = l.sendNext().let { it.fail(it.id("b"), UploadProblem.Offline) }
        assertEquals(1, l.failedInBatch)
        l = l.add(listOf(song("c")), me)
        assertEquals(1, l.total)
        assertEquals(1, l.place)
        // The one that failed before is still listed, but not part of this batch.
        assertEquals(0, l.failedInBatch)
        assertEquals(1, l.failed.size)
        assertEquals(1, l.finished)
    }

    @Test
    fun songsThatDoNotFitFailAtOnceAndAreNotCounted() {
        val l = UploadList().add(listOf(song("a", problem = UploadProblem.WrongType), song("b"), song("c", problem = UploadProblem.TooLarge)), me)
        assertEquals(1, l.total)
        assertEquals("b", l.next()!!.name)
        assertEquals(listOf(UploadProblem.WrongType, UploadProblem.TooLarge), l.failed.map { it.problem })
        assertEquals(0, l.failedInBatch)
        assertFalse(UploadList().add(listOf(song("a", problem = UploadProblem.WrongType)), me).busy)
    }

    @Test
    fun aSongIsOnlyInItOnce() {
        val l = list("a", "a").add(listOf(song("a"), song("b")), me)
        assertEquals(listOf("a", "b"), l.items.map { it.name })
        assertEquals(2, l.total)
        // Picked again after it failed, it takes that one's place.
        val again = l.fail(l.id("a"), UploadProblem.Offline).add(listOf(song("a")), me)
        assertEquals(listOf("b", "a"), again.items.map { it.name })
        assertTrue(again.failed.isEmpty())
        assertEquals(again.items.size, again.items.distinctBy { it.id }.size)
    }

    @Test
    fun aSongPickedAgainAfterItFailedCountsOnce() {
        var l = list("a", "b")
        l = l.sendNext().let { it.fail(it.id("a"), UploadProblem.Unreadable) }.sendNext()
        assertEquals(2, l.place)
        // It is larger by now.
        l = l.add(listOf(song("a", 300)), me)
        assertEquals(2, l.total)
        assertEquals(0, l.ended)
        assertEquals(1, l.place)
        assertEquals(0f, l.fraction)
        assertEquals(listOf("b", "a"), l.items.map { it.name })
        assertTrue(l.items.last().again)
        l = l.done(l.id("b"))
        assertEquals(0.25f, l.fraction)
        l = l.sendNext().let { it.done(it.id("a")) }
        assertEquals(2, l.ended)
        assertEquals(1f, l.fraction)
    }

    @Test
    fun aSongPickedAgainThatNoLongerFitsLeavesTheBatch() {
        var l = list("a", "b")
        l = l.fail(l.id("a"), UploadProblem.Unreadable).add(listOf(song("a", problem = UploadProblem.TooLarge)), me)
        assertEquals(1, l.total)
        assertEquals(1, l.place)
        // Nor does it count twice when it fits again.
        l = l.add(listOf(song("a")), me)
        assertEquals(2, l.total)
        assertEquals(1, l.place)
        // Without a batch there is nothing to leave.
        val unfit = listOf(song("a", problem = UploadProblem.TooLarge))
        assertEquals(0, UploadList().add(unfit, me).add(unfit, me).total)
    }

    @Test
    fun aSongPickedAgainLaterIsInTheNewBatch() {
        var l = list("a", "b").failAll(UploadProblem.Offline)
        l = l.add(listOf(song("a")), me)
        assertEquals(1, l.total)
        assertEquals(0, l.ended)
        assertEquals(1, l.place)
    }

    @Test
    fun allFailTogetherAndEachOnce() {
        var l = list("a", "b", "c").sendNext()
        val sent = l.id("a")
        l = l.failAll(UploadProblem.Offline)
        assertFalse(l.busy)
        assertNull(l.next())
        assertEquals(3, l.failedInBatch)
        assertEquals(3, l.ended)
        // What the song being sent says after that changes nothing.
        assertEquals(l, l.fail(sent, UploadProblem.Offline))
    }

    @Test
    fun aCanceledSongIsNotCounted() {
        var l = list("a", "b", "c").sendNext()
        l = l.cancel(l.id("a"))
        assertEquals(2, l.total)
        assertEquals(1, l.place)
        l = l.cancelAll()
        assertFalse(l.busy)
        assertEquals(0, l.total)
        assertEquals(0, l.finished)
        assertEquals(l, l.cancel(1))
    }

    @Test
    fun cancelingLeavesWhatFailed() {
        var l = list("a", "b")
        l = l.fail(l.id("a"), UploadProblem.Offline)
        assertEquals(l, l.cancel(l.id("a")))
        l = l.cancelAll()
        assertEquals(listOf("a"), l.items.map { it.name })
        // And dismissing leaves what is on its way.
        val m = list("a")
        assertEquals(m, m.dismiss(m.id("a")))
        assertEquals(m, m.clearFailed())
        assertTrue(l.dismiss(l.id("a")).items.isEmpty())
        assertTrue(l.clearFailed().items.isEmpty())
    }

    @Test
    fun aRetryGoesToTheEndAndCountsOnce() {
        var l = list("a", "b")
        l = l.sendNext().let { it.fail(it.id("a"), UploadProblem.Offline) }.sendNext()
        assertEquals(2, l.place)
        l = l.retry(l.id("a"))
        assertEquals(2, l.total)
        assertEquals(1, l.place)
        assertEquals(listOf("b", "a"), l.items.map { it.name })
        assertTrue(l.items.last().again)
        assertEquals(l, l.retry(l.id("a")))
        l = l.done(l.id("b")).sendNext().let { it.done(it.id("a")) }
        assertEquals(2, l.ended)
        assertEquals(1f, l.fraction)
    }

    @Test
    fun aRetryLaterIsABatchOfItsOwn() {
        var l = list("a", "b", "c")
        l = l.failAll(UploadProblem.TimeLimit)
        assertFalse(l.busy)
        assertEquals(3, l.failedInBatch)
        l = l.retry(l.id("b"))
        assertEquals(1, l.total)
        assertEquals(1, l.place)
        assertEquals(0, l.failedInBatch)
        // Another one joins it.
        l = l.retry(l.id("a"))
        assertEquals(2, l.total)
    }

    @Test
    fun theProgressGoesBySize() {
        var l = UploadList().add(listOf(song("a", 100), song("b", 300)), me).sendNext()
        assertEquals(0f, l.fraction)
        l = l.progress(l.id("a"), 0.5f)
        assertEquals(0.125f, l.fraction)
        l = l.done(l.id("a"))
        assertEquals(0.25f, l.fraction)
        // Late news about a song that isn't being sent changes nothing.
        assertEquals(l, l.progress(l.id("b"), 0.5f))
        l = l.sendNext().let { it.measured(it.id("b"), 100) }
        assertEquals(0.5f, l.fraction)
        assertEquals(0f, UploadList().fraction)
    }

    @Test
    fun theSongBeingSentComesFirst() {
        var l = list("a", "b")
        l = l.fail(l.id("a"), UploadProblem.Offline).retry(l.id("a"))
        l = l.sending(l.id("a"))
        assertEquals(listOf("a", "b"), l.active.map { it.name })
    }

    @Test
    fun anotherAccountLosesEverythingOfTheOneBefore() {
        var l = list("a", "b", "c")
        l = l.fail(l.id("a"), UploadProblem.Offline).sendNext()
        assertEquals(l, l.only(me))
        assertTrue(l.only(other).items.isEmpty())
        assertFalse(l.only(null).busy)
        assertTrue(l.only(Who("me", "a channel")).items.isEmpty())
        l = l.add(listOf(song("d")), other)
        assertEquals(listOf("d"), l.only(other).items.map { it.name })
    }

    @Test
    fun progressIsLetThroughByPercentAndTime() {
        var now = 0L
        val gate = ProgressGate { now }
        assertTrue(gate.passes(0f))
        assertFalse(gate.passes(0.5f))
        now = 500
        assertTrue(gate.passes(0.5f))
        now = 5_000
        assertFalse(gate.passes(0.502f))
        assertTrue(gate.passes(0.51f))
    }
}
