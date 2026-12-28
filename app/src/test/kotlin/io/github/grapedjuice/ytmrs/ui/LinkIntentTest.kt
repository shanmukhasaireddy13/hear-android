package io.github.grapedjuice.ytmrs.ui

import android.content.Intent
import io.github.grapedjuice.ytmrs.player.elsewhere.ElsewhereLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkIntentTest {
    @Test
    fun aNewIntentIsActedOn() {
        assertTrue(AppLinks.fresh(restored = false, flags = 0))
        assertTrue(AppLinks.fresh(restored = false, flags = Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    @Test
    fun jamLinksAreReadInAText() {
        for (text in listOf(
            "aeri://jam/ABC234",
            "join me: https://aerimusic.app/jam/?c=abc234.",
        )) {
            assertEquals(text, AppLink.Jam("ABC234"), AppLinks.parse(text))
        }
    }

    @Test
    fun linksToOtherServicesAreReadInAText() {
        assertEquals(AppLink.Elsewhere(ElsewhereLink.Shazam("5933917")), AppLinks.parse("I used Shazam to discover a song by someone. https://www.shazam.com/track/5933917/a-song"))
        assertEquals(
            AppLink.Elsewhere(ElsewhereLink.Short("https://vm.tiktok.com/ZMabc123/")),
            AppLinks.parse("Look at this!\nhttps://vm.tiktok.com/ZMabc123/ more words"),
        )
        // YouTube's own still opens as itself.
        assertTrue(AppLinks.parse("https://music.youtube.com/watch?v=dQw4w9WgXcQ") is AppLink.Yt)
        assertNull(AppLinks.parse("songs by someone at open.example.com/track/1"))
    }

    @Test
    fun anActivityMadeAgainDoesNotReplayItsLink() {
        assertFalse(AppLinks.fresh(restored = true, flags = 0))
        assertFalse(AppLinks.fresh(restored = true, flags = Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    @Test
    fun reopeningFromRecentsDoesNotReplayTheLink() {
        val flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY
        assertFalse(AppLinks.fresh(restored = false, flags = flags))
        assertFalse(AppLinks.fresh(restored = true, flags = flags))
    }
}
