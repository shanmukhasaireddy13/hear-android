package io.github.grapedjuice.ytmrs.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What starts by itself when the network comes back, and above all what doesn't. */
class NetworkWaitTest {
    private var changes = 0
    private val wait = NetworkWait { changes++ }

    @Test fun `music that played goes on, once`() {
        wait.failed(playing = true)
        assertTrue(wait.on)
        assertTrue(wait.back(asked = false))
        assertFalse(wait.on)
        assertFalse(wait.back(asked = false), "the next network finds nothing to start")
    }

    @Test fun `a song that failed while paused stays paused`() {
        wait.failed(playing = false)
        assertFalse(wait.on)
        assertFalse(wait.back(asked = false))
    }

    @Test fun `asked for since, it starts`() {
        wait.failed(playing = false)
        assertTrue(wait.back(asked = true))
        // Play tried the song again, and that failed too.
        wait.failed(playing = false)
        wait.failed(playing = true)
        assertTrue(wait.back(asked = false))
    }

    @Test fun `paused while it waited, it stays paused`() {
        wait.failed(playing = true)
        wait.over()
        assertFalse(wait.back(asked = false))
    }

    @Test fun `another queue put there paused is not started for the one before`() {
        wait.failed(playing = true)
        wait.failed(playing = false)
        assertFalse(wait.back(asked = false))
    }

    @Test fun `the app hears of it each time`() {
        wait.failed(playing = true)
        assertEquals(1, changes)
        wait.back(asked = false)
        assertEquals(2, changes)
        wait.back(asked = false)
        assertEquals(3, changes, "a song stuck loading is not held up any more either")
    }
}
