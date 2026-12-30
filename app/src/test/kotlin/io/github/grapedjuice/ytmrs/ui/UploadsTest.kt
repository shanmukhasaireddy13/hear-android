package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.innertube.UploadProblem
import io.github.grapedjuice.ytmrs.player.PickedSong
import io.github.grapedjuice.ytmrs.player.UploadList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UploadsTest {
    @Test
    fun everyProblemHasItsOwnWords() {
        val words = UploadProblem.entries.map { uploadWords(it) }
        assertEquals(words.size, words.toSet().size)
    }

    @Test
    fun onlyWhatCanEndBetterIsTriedAgain() {
        val again = setOf(UploadProblem.Offline, UploadProblem.Refused, UploadProblem.Unreadable, UploadProblem.TimeLimit, UploadProblem.SignedOut)
        assertEquals(again, UploadProblem.entries.filter { canRetry(it) }.toSet())
    }

    @Test
    fun countsUploadedSongsAsTheyArrive() {
        var a = Arrivals().uploaded(3, setOf("a", "b"))
        assertEquals(3, a.waiting)
        a = a.listed(setOf("a", "b"))
        assertEquals(3, a.waiting)
        a = a.listed(setOf("a", "b", "c"))
        assertEquals(2, a.waiting)
        // The same one doesn't count twice.
        a = a.listed(setOf("a", "b", "c"))
        assertEquals(2, a.waiting)
        a = a.listed(setOf("a", "b", "c", "d", "e"))
        assertEquals(Arrivals(), a)
    }

    @Test
    fun moreUploadsMeanwhileAreNeitherLostNorCountedTwice() {
        var a = Arrivals().uploaded(1, setOf("a"))
        a = a.uploaded(2, setOf("a"))
        assertEquals(3, a.waiting)
        a = a.listed(setOf("a", "b"))
        // The list has the first one by now.
        a = a.uploaded(1, setOf("a", "b"))
        assertEquals(3, a.waiting)
        a = a.listed(setOf("a", "b", "c"))
        assertEquals(2, a.waiting)
    }

    @Test
    fun aDeletedSongIsNotNewWhenItComesBack() {
        var a = Arrivals().uploaded(2, setOf("a", "b"))
        a = a.listed(setOf("b"))
        a = a.listed(setOf("a", "b"))
        assertEquals(2, a.waiting)
    }

    @Test
    fun whatNeverArrivesStaysUntilItIsDismissed() {
        val a = Arrivals().uploaded(1, setOf("a")).listed(setOf("a"))
        assertEquals(1, a.followed().lastLook().waiting)
        assertEquals(Arrivals(), a.followed().lastLook().hide().lastLook())
    }

    @Test
    fun aNoteThatWasPutAwayIsStillWaitedFor() {
        var a = Arrivals().uploaded(2, setOf("a")).followed()
        assertEquals(2, a.shown)
        a = a.hide()
        assertEquals(0, a.shown)
        assertEquals(2, a.waiting)
        a = a.listed(setOf("a", "b"))
        assertEquals(0, a.shown)
        assertEquals(1, a.waiting)
        assertEquals(Arrivals(), a.listed(setOf("a", "b", "c")))
    }

    @Test
    fun laterUploadsBringTheNoteBackForThemselves() {
        var a = Arrivals().uploaded(2, setOf("a")).followed().hide().uploaded(3, setOf("a"))
        assertEquals(3, a.shown)
        assertEquals(5, a.waiting)
        // Those from before come first.
        a = a.listed(setOf("a", "b"))
        assertEquals(3, a.shown)
        a = a.listed(setOf("a", "b", "c", "d"))
        assertEquals(2, a.shown)
        assertEquals(2, a.waiting)
        // What was put away and never came doesn't hold up the later ones.
        val b = Arrivals().uploaded(1, setOf("a")).followed().hide()
        assertEquals(Arrivals(), b.lastLook())
        assertEquals(2, b.uploaded(2, setOf("a")).followed().lastLook().waiting)
    }

    @Test
    fun aBatchThatRunsDuringTheLastLookIsKept() {
        // The list wasn't loaded: what the first batch left is given up, but not with the second one in it.
        val a = Arrivals().uploaded(1, null).followed().listed(setOf("a")).uploaded(2, setOf("a"))
        assertTrue(a.fresh)
        assertEquals(3, a.lastLook().waiting)
        assertFalse(a.followed().fresh)
        assertEquals(1, a.followed().listed(setOf("a", "b", "c")).waiting)
    }

    @Test
    fun withoutAListBeforeItStopsAfterTheLastLook() {
        var a = Arrivals().uploaded(2, null).followed()
        a = a.listed(setOf("a", "b", "c"))
        assertEquals(2, a.waiting)
        assertEquals(1, a.listed(setOf("a", "b", "c", "d")).waiting)
        assertEquals(Arrivals(), a.lastLook())
        // An empty list is one too.
        assertEquals(1, Arrivals().uploaded(1, emptySet()).followed().lastLook().waiting)
    }

    @Test
    fun nothingUploadedChangesNothing() {
        assertEquals(Arrivals(), Arrivals().listed(setOf("a")))
        assertEquals(Arrivals(), Arrivals().lastLook())
    }

    private fun failed(vararg names: String) = UploadList().add(names.map { PickedSong(it, it, 1, UploadProblem.WrongType) }, null)

    @Test
    fun countsTheRowsAboveTheSongs() {
        assertEquals(0, UploadRows(UploadList(), Arrivals()).size)
        assertEquals(1, UploadRows(failed("a"), Arrivals()).size)
        // Two or more have a heading.
        assertEquals(3, UploadRows(failed("a", "b"), Arrivals()).size)
        val arrivals = Arrivals().uploaded(1, emptySet())
        assertEquals(4, UploadRows(failed("a", "b"), arrivals).size)
        val busy = UploadRows(failed("a", "b").add(listOf(PickedSong("c", "c", 1, null)), null), arrivals)
        assertTrue(busy.busy)
        // What is yet to show up is told once nothing is on its way.
        assertEquals(0, busy.arriving)
        assertEquals(4, busy.size)
        assertFalse(UploadRows(UploadList(), arrivals).busy)
        // Put away, it takes no row.
        assertEquals(0, UploadRows(UploadList(), arrivals.hide()).size)
        // Songs being deleted have a card of their own.
        assertEquals(5, UploadRows(failed("a", "b"), arrivals, Deletion(2)).size)
    }

    @Test
    fun theRowsStayTheSameWhileOnlyTheProgressMoves() {
        val list = UploadList().add(listOf(PickedSong("a", "a", 100, null)), null).let { it.sending(it.next()!!.id) }
        val moved = list.progress(list.items.single().id, 0.5f)
        assertEquals(UploadRows(list, Arrivals()), UploadRows(moved, Arrivals()))
    }
}
