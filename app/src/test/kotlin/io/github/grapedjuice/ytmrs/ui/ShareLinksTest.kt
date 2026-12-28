package io.github.grapedjuice.ytmrs.ui

import org.junit.Test
import org.junit.Assert.assertEquals

class ShareLinksTest {
    @Test
    fun offLinksStayAtMusicYoutube() {
        val url = "https://music.youtube.com/watch?v=abc"
        assertEquals(url, ShareLinks.apply(url, plain = false))
    }

    @Test
    fun onSongsPlaylistsAndArtistsPointAtYoutube() {
        assertEquals("https://www.youtube.com/watch?v=abc", ShareLinks.apply("https://music.youtube.com/watch?v=abc", true))
        assertEquals("https://www.youtube.com/playlist?list=PL1", ShareLinks.apply("https://music.youtube.com/playlist?list=PL1", true))
        assertEquals("https://www.youtube.com/channel/UC1", ShareLinks.apply("https://music.youtube.com/channel/UC1", true))
    }

    @Test
    fun anAlbumPageHasNoYoutubeTwin() {
        val url = "https://music.youtube.com/browse/MPREb_1"
        assertEquals(url, ShareLinks.apply(url, true))
    }
}
