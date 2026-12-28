package io.github.grapedjuice.ytmrs.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Whether the next song is tried once YouTube has taken the phone for a bot. */
class BotCheckTest {
    private val either = listOf(false, true)

    @Test fun `signed out with nothing else to play from it stays on the song`() {
        for (jam in either) assertFalse(BotCheck.goesOn(signedIn = false, onPhone = false, source = false, jam = jam))
    }

    @Test fun `a next song on the phone is played`() {
        for (source in either) for (jam in either) assertTrue(BotCheck.goesOn(signedIn = false, onPhone = true, source = source, jam = jam))
    }

    @Test fun `a source that may have the next song is asked, but not in a jam`() {
        for (jam in either) assertEquals(!jam, BotCheck.goesOn(signedIn = false, onPhone = false, source = true, jam = jam))
    }

    @Test fun `signed in the next song may play`() {
        for (onPhone in either) for (source in either) for (jam in either) assertTrue(BotCheck.goesOn(signedIn = true, onPhone, source, jam))
    }
}
