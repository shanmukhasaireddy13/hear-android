package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.Refused
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Playback that stops by itself is told of once, and each time it does. */
class PlaybackStopsTest {
    private val stops = PlaybackStops()

    /** What a screen does with a stop: takes it, and says so. */
    private fun tell(): PlaybackStop? = stops.untold.value?.also(stops::told)

    @Test fun `a screen made again has nothing to tell`() {
        stops.stopped(StopReason.Songs)
        assertEquals(StopReason.Songs, tell()?.reason)
        assertNull(tell())
        assertNull(tell())
    }

    @Test fun `the same song failing again is told again`() {
        stops.stopped(StopReason.Songs)
        val first = assertNotNull(tell())
        // Play tried it again.
        stops.over()
        stops.stopped(StopReason.Songs)
        assertNotSame(first, assertNotNull(tell()))
    }

    @Test fun `a stop that came meanwhile isn't lost`() {
        stops.stopped(StopReason.Songs)
        val first = assertNotNull(stops.untold.value)
        stops.stopped(StopReason.Offline)
        stops.told(first)
        assertEquals(StopReason.Offline, tell()?.reason)
    }

    @Test fun `it waits for a screen, and is no news once it plays again`() {
        stops.stopped(StopReason.Offline)
        assertNotNull(stops.untold.value)
        stops.over()
        assertNull(tell())
    }

    private val bot = Refused("LOGIN_REQUIRED", "Sign in to confirm you\u2019re not a bot")

    private fun reason(online: Boolean = true, refusal: Refused? = null, signedIn: Boolean = false, uploaded: Boolean = false) =
        StopReason.of(online, refusal, signedIn, uploaded)

    @Test fun `a sign-in is offered to whoever is signed out`() {
        assertEquals(StopReason.SignIn, reason(refusal = bot))
        assertEquals(StopReason.SignIn, reason(refusal = Refused("LOGIN_REQUIRED", "Sign in to confirm your age")))
        assertEquals(StopReason.SignIn, reason(refusal = bot, uploaded = true))
        assertEquals(StopReason.NotForAccount, reason(refusal = bot, signedIn = true))
        // Signing in alone would not play it.
        assertEquals(StopReason.Songs, reason(refusal = Refused("UNPLAYABLE", "This video is only available to Music Premium members")))
    }

    @Test fun `the network comes before the kind of song`() {
        assertEquals(StopReason.Offline, reason(online = false, uploaded = true))
        assertEquals(StopReason.Offline, reason(online = false, refusal = bot))
        assertEquals(StopReason.Upload, reason(uploaded = true, signedIn = true))
        assertEquals(StopReason.Songs, reason())
    }

    @Test fun `only the check for bots is about every song`() {
        assertTrue(bot.botCheck)
        assertTrue(Refused("LOGIN_REQUIRED", "Sign in to confirm you're not a bot").botCheck)
        assertFalse(Refused("LOGIN_REQUIRED", "Sign in to confirm your age").botCheck)
        assertFalse(Refused("UNPLAYABLE", "not a bot").botCheck)
    }
}
