package io.github.grapedjuice.ytmrs.ui.np

import org.junit.Assert.assertEquals
import org.junit.Test

class ActionsRowTest {
    private fun runs(sleep: Boolean = false, jam: Boolean = false, ownSound: Boolean = false, empty: Boolean = false, away: Boolean = false) =
        running(sleep, jam, ownSound, empty, away)

    @Test
    fun theRowHasLyricsUpNextAndPlayOn() {
        assertEquals(listOf(lyricsAction, upNextAction, outputAction), rowActions)
    }

    @Test
    fun theMenuHasTheRest() {
        assertEquals(listOf(sleepAction, jamAction, soundAction, commentsAction), menuActions)
    }

    @Test
    fun noDotWhileNothingIsOn() {
        assertEquals(emptyList<Running>(), runs())
    }

    @Test
    fun theDotStandsForWhatTheMenuHides() {
        assertEquals(listOf(Running.Sleep), runs(sleep = true))
        assertEquals(listOf(Running.Jam), runs(jam = true))
        assertEquals(listOf(Running.Sound), runs(ownSound = true))
        assertEquals(listOf(Running.Jam, Running.Sound), runs(jam = true, ownSound = true))
    }

    /** As if every letter were as wide as the text is large. */
    private fun size(room: Float, words: List<String>, names: List<String> = emptyList()) = labelSize(words, names) { text, size -> text.length * size <= room }

    @Test
    fun theRowsLabelsShrinkTogether() {
        assertEquals(11.5f, size(115f, listOf("Lyrics", "Up next", "This phone")), 0f)
        assertEquals(9f, size(92f, listOf("Lyrics", "Up next", "This phone")), 0f)
    }

    @Test
    fun aLongDeviceNameIsCutBeforeTheOthersGetSmall() {
        assertEquals(10f, size(100f, listOf("Lyrics", "Up next"), listOf("Headphones")), 0f)
        assertEquals(11.5f, size(100f, listOf("Lyrics", "Up next"), listOf("Somebody's headphones")), 0f)
    }

    /** With nothing playing the menu doesn't open; a computer's player has no sleep timer, jam or sound in it. */
    @Test
    fun noDotForWhatTheMenuDoesNotHave() {
        assertEquals(emptyList<Running>(), runs(sleep = true, jam = true, ownSound = true, empty = true))
        assertEquals(emptyList<Running>(), runs(sleep = true, jam = true, ownSound = true, away = true))
    }
}
