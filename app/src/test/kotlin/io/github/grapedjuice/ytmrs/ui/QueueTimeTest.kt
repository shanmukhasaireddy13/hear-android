package io.github.grapedjuice.ytmrs.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QueueTimeTest {
    @Test
    fun whatIsLeftOfTheSongAndTheSongsAfterIt() {
        assertEquals(60_000L + 200_000 + 180_000, timeLeftMs(60_000, listOf(200_000, 180_000)))
        assertEquals(60_000L, timeLeftMs(60_000, emptyList()))
        // Past its end for a moment, as a new song starts.
        assertEquals(0L, timeLeftMs(-400, emptyList()))
    }

    @Test
    fun aSongWithNoLengthCountsAsTheOthers() {
        assertEquals(600_000L, timeLeftMs(0, listOf(100_000, null, 300_000)))
        assertEquals(400_000L, timeLeftMs(0, listOf(200_000, null)))
    }

    @Test
    fun mostLengthsMissingSaysNothing() {
        assertNull(timeLeftMs(30_000, listOf(null)))
        assertNull(timeLeftMs(30_000, listOf(200_000, null, null)))
    }

    @Test
    fun minutesAreWholeAndNeverNone() {
        assertEquals(1, wholeMinutes(0))
        assertEquals(1, wholeMinutes(89_000))
        assertEquals(2, wholeMinutes(90_000))
        assertEquals(48, wholeMinutes(48 * 60_000L))
    }

    @Test
    fun opensWithTheLastTwoPlayedSongsInView() {
        // Rows: the heading, the played songs, "Now playing", the song.
        assertEquals(0, opensAt(0))
        assertEquals(0, opensAt(1))
        assertEquals(0, opensAt(2))
        assertEquals(2, opensAt(3))
        assertEquals(99, opensAt(100))
    }
}
