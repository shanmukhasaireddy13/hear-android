package io.github.grapedjuice.ytmrs.innertube

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The same cases the desktop app's link parser is tested with. */
class YtLinksTest {
    private fun song(id: String, list: String? = null, start: Int? = null) = YtLink.Song(id, list, start)

    @Test
    fun songsAndVideos() {
        for (url in listOf(
            "https://music.youtube.com/watch?v=lYBUbBu4W08",
            "https://music.youtube.com/watch?si=abc&v=lYBUbBu4W08&feature=share#x",
            "http://www.youtube.com/watch?v=lYBUbBu4W08&t=",
            "HTTPS://M.YouTube.com/watch?v=lYBUbBu4W08",
            "youtu.be/lYBUbBu4W08?si=abc",
            "https://www.youtube.com/shorts/lYBUbBu4W08",
            "https://youtube.com/live/lYBUbBu4W08?feature=share",
            "  <https://youtu.be/lYBUbBu4W08>\n",
            "listen to this: https://youtu.be/lYBUbBu4W08, it's good",
        )) {
            assertEquals(song("lYBUbBu4W08"), YtLinks.parse(url), url)
        }
    }

    @Test
    fun aSongKeepsThePlaylistItsLinkNamesButNotARadio() {
        assertEquals(song("lYBUbBu4W08", "PLabc_-1"), YtLinks.parse("https://music.youtube.com/watch?v=lYBUbBu4W08&list=PLabc_-1"))
        assertEquals(song("lYBUbBu4W08", "OLAK5uy_abc"), YtLinks.parse("https://youtu.be/lYBUbBu4W08?list=OLAK5uy_abc"))
        for (list in listOf("RDAMVMlYBUbBu4W08", "RDMM", "LM", "PL%2F..", "")) {
            assertEquals(song("lYBUbBu4W08"), YtLinks.parse("https://music.youtube.com/watch?v=lYBUbBu4W08&list=$list"), list)
        }
    }

    @Test
    fun aSongStartsWhereItsLinkSays() {
        fun at(url: String): Int? = (YtLinks.parse(url) as? YtLink.Song ?: error("$url: ${YtLinks.parse(url)}")).start
        assertEquals(90, at("https://youtu.be/lYBUbBu4W08?t=90"))
        assertEquals(90, at("https://youtu.be/lYBUbBu4W08?si=abc&t=90s"))
        assertEquals(90, at("https://music.youtube.com/watch?v=lYBUbBu4W08&t=1m30s"))
        assertEquals(3723, at("https://www.youtube.com/watch?v=lYBUbBu4W08&t=1h2m3s&list=PLabc"))
        assertEquals(5, at("https://www.youtube.com/shorts/lYBUbBu4W08?t=5"))
        for (t in listOf("", "0", "0s", "abc", "1x", "1s1m", "m", "-5", "99999999999")) {
            assertNull(at("https://youtu.be/lYBUbBu4W08?t=$t"), t)
        }
    }

    @Test
    fun pages() {
        fun page(t: Target) = YtLink.Page(t)
        assertEquals(page(Target.Playlist("PLabc")), YtLinks.parse("https://music.youtube.com/playlist?list=PLabc&si=x"))
        assertEquals(page(Target.Playlist("PLabc")), YtLinks.parse("https://music.youtube.com/playlist?list=VLPLabc"))
        assertEquals(page(Target.Playlist("PLabc")), YtLinks.parse("https://www.youtube.com/watch?list=PLabc"))
        assertEquals(page(Target.Playlist("PLabc")), YtLinks.parse("https://music.youtube.com/browse/VLPLabc"))
        assertEquals(page(Target.Album("MPREb_abc")), YtLinks.parse("https://music.youtube.com/browse/MPREb_abc"))
        assertEquals(page(Target.Artist("UCabc")), YtLinks.parse("https://music.youtube.com/channel/UCabc"))
    }

    @Test
    fun addressesToResolve() {
        assertEquals(YtLink.Resolve("https://music.youtube.com/@RickAstleyYT"), YtLinks.parse("https://www.youtube.com/@RickAstleyYT/videos"))
        assertEquals(
            YtLink.Resolve("https://music.youtube.com/playlist?list=OLAK5uy_abc"),
            YtLinks.parse("https://music.youtube.com/playlist?list=OLAK5uy_abc"),
        )
    }

    @Test
    fun aLinkAmongWhatWasPasted() {
        assertEquals(song("lYBUbBu4W08"), YtLinks.parse("some words see youtu.be/lYBUbBu4W08"))
        assertEquals(song("lYBUbBu4W08"), YtLinks.parse("listen to this: https://youtu.be/lYBUbBu4W08!"))
    }

    @Test
    fun anythingElseIsASearch() {
        for (text in listOf(
            "",
            "never gonna give you up",
            "youtube.com",
            "https://music.youtube.com/",
            "https://music.youtube.com/watch?v=tooshort",
            "https://music.youtube.com/watch?v=lYBUbBu4W0%2F",
            "https://music.youtube.com/browse/FEmusic_home",
            "https://music.youtube.com/channel/UC../x",
            "https://music.youtube.com/@",
            "https://youtube.com.evil.example/watch?v=lYBUbBu4W08",
            "https://evil.example/music.youtube.com/watch?v=lYBUbBu4W08",
            "https://user@evil.example/watch?v=lYBUbBu4W08",
            "ftp://music.youtube.com/watch?v=lYBUbBu4W08",
            "file:///music.youtube.com/watch?v=lYBUbBu4W08",
        )) {
            assertNull(YtLinks.parse(text), text)
        }
    }
}
