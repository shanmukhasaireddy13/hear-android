package io.github.grapedjuice.ytmrs.player

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CastEndTest {
    @Test
    fun askedForItPlaysOnAsItDid() {
        assertTrue(CastEnd.ASKED.playsOn(playing = true))
        assertFalse(CastEnd.ASKED.playsOn(playing = false))
    }

    @Test
    fun aSpeakerThatGoesAwayLeavesThePhonePaused() {
        assertFalse(CastEnd.LOST.playsOn(playing = true))
        assertFalse(CastEnd.LOST.playsOn(playing = false))
        // Ready all the same, so Play goes on at once.
        assertTrue(CastEnd.LOST.loads)
    }

    @Test
    fun onlyThePersonAskingMakesThePhonePlay() {
        assertEquals(listOf(CastEnd.ASKED), CastEnd.entries.filter { it.playsOn(playing = true) })
    }

    @Test
    fun onTheWayElsewhereNothingIsLoaded() {
        assertFalse(CastEnd.MOVED.loads)
        assertFalse(CastEnd.SHUT.loads)
    }
}
