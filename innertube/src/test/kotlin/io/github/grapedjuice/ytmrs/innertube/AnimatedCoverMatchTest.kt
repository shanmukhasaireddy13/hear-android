package io.github.grapedjuice.ytmrs.innertube

import okio.Buffer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The pure halves of finding a clip: is it the same song on the same album, and what its playlists say. */
class AnimatedCoverMatchTest {
    @Test
    fun titlesAndArtistsMatchAcrossScriptsAndCredits() {
        assertTrue(CoverMatch.sameTitle("Espresso", "espresso"))
        assertTrue(CoverMatch.sameTitle("Bohemian Rhapsody (Remastered 2011)", "Bohemian Rhapsody"))
        assertTrue(CoverMatch.sameTitle("Café", "Cafe"))
        assertTrue(CoverMatch.sameTitle("Stairway to Heaven - Remaster", "Stairway to Heaven"))
        assertFalse(CoverMatch.sameTitle("Love Is Lonely", "Love"))
        // Non-Latin titles keep their letters, so they can't come out empty and match anything.
        assertTrue(CoverMatch.sameTitle("Звезда", "звезда"))
        assertFalse(CoverMatch.sameTitle("Звезда", "Ночь"))
        assertEquals("Die With A Smile", CoverMatch.cleanTitle("Die With A Smile (feat. Bruno Mars)"))
        assertTrue(CoverMatch.sameArtists(CoverMatch.splitArtists("ROSÉ"), "ROSÉ & Bruno Mars"))
        assertTrue(CoverMatch.sameArtists(CoverMatch.splitArtists("Lady Gaga"), "Lady Gaga, Bruno Mars"))
        assertFalse(CoverMatch.sameArtists(CoverMatch.splitArtists("Bruno"), "Bruno Mars"))
        assertFalse(CoverMatch.sameArtists(emptyList(), "Anyone"))
    }

    @Test
    fun namesAreReducedToTheirLettersAndDigits() {
        assertEquals("a b c", CoverMatch.normalize("  A.b//C! "))
        assertEquals("", CoverMatch.normalize("!?"))
        // Letters outside the first 65536 are letters too.
        assertEquals("\uD801\uDC28", CoverMatch.normalize("\uD801\uDC00"))
        // Every kind of mark goes, spacing ones too.
        assertEquals("क", CoverMatch.normalize("कि"))
        assertEquals("i", CoverMatch.normalize("\u0130"))
        assertEquals(listOf("a", "b", "c", "d"), CoverMatch.splitArtists("A, B & C feat. D"))
        assertEquals(listOf("a", "b", "max xi"), CoverMatch.splitArtists("A x B with Max Xi"))
        assertEquals("(Intro)", CoverMatch.cleanTitle("(Intro)"))
        // Only plain digits make a year or an album's id.
        assertFalse(CoverMatch.sameAlbum("Hits ٢٠١١", "Hits"))
        assertNull(CoverMatch.albumId("https://music.apple.com/us/album/hits/١٢٣"))
    }

    @Test
    fun aClipIsOnlyTakenFromTheSameAlbum() {
        // Master of Puppets has no clip; a live "Master of Puppets" on ...And Justice for All's
        // box set (same title once "(Live …)" is gone, same artist) led to that album's.
        assertFalse(CoverMatch.sameAlbum("...And Justice for All (Deluxe Box Set)", "Master of Puppets"))
        assertFalse(CoverMatch.sameAlbum("...And Justice For All", "Master Of Puppets (Remastered)"))
        assertTrue(CoverMatch.sameAlbum("Master of Puppets (Remastered)", "Master of Puppets"))
        assertTrue(CoverMatch.sameAlbum("Master Of Puppets (Deluxe Box Set)", "master of puppets"))
        assertTrue(CoverMatch.sameAlbum("Master of Puppets Deluxe Box Set", "Master of Puppets"))
        assertTrue(CoverMatch.sameAlbum("Hybrid Theory (20th Anniversary Edition)", "Hybrid Theory"))
        assertTrue(CoverMatch.sameAlbum("Hybrid Theory 20th Anniversary Edition", "Hybrid Theory"))
        assertTrue(CoverMatch.sameAlbum("Rumours - 2004 Remaster", "Rumours"))
        assertTrue(CoverMatch.sameAlbum("Future Nostalgia Deluxe", "Future Nostalgia"))
        assertTrue(CoverMatch.sameAlbum("A Night At The Opera [2011 Remaster]", "A Night at the Opera"))
        assertTrue(CoverMatch.sameAlbum("Not Like Us - Single", "Not Like Us"))
        assertTrue(CoverMatch.sameAlbum("Not Like Us – Single", "Not Like Us"))
        assertTrue(CoverMatch.sameAlbum("Abbey Road (Remastered 2019)", "Abbey Road (2009 Remaster)"))
        // A re-recording is another album, and so is a live one.
        assertFalse(CoverMatch.sameAlbum("Fearless (Taylor’s Version)", "Fearless"))
        assertFalse(CoverMatch.sameAlbum("Fearless (Taylor's Version) [Deluxe]", "Fearless (Platinum Edition)"))
        assertTrue(CoverMatch.sameAlbum("Fearless (Taylor's Version)", "Fearless (Taylor’s Version)"))
        assertFalse(CoverMatch.sameAlbum("S&M (Live)", "S&M"))
        assertTrue(CoverMatch.sameAlbum("Café Bleu", "Cafe Bleu"))
        // A name that is all edition words or a year is still a name.
        assertTrue(CoverMatch.sameAlbum("1989", "1989 (Deluxe Edition)"))
        assertTrue(CoverMatch.sameAlbum("1989 Deluxe", "1989"))
        assertFalse(CoverMatch.sameAlbum("1989", "21"))
        assertFalse(CoverMatch.sameAlbum("Awesome Mix Vol. 1", "Awesome Mix Vol. 2"))
        assertFalse(CoverMatch.sameAlbum("", ""))
    }

    @Test
    fun aSingleTakesItsAlbumsClipOnlyForTheSameTake() {
        val love = "Love Story (Taylor’s Version)"
        assertTrue(CoverMatch.ownAlbum("Fearless (Taylor's Version)", "Love Story (Taylor's Version)", love, love))
        // The album named after the song (a title track) is no single to the live take.
        assertFalse(
            CoverMatch.ownAlbum(
                "...And Justice for All (Remastered Deluxe Box Set)", "Master of Puppets (Live at the Troubadour)", "Master of Puppets", "Master of Puppets",
            ),
        )
        // Not a single: only its own album.
        assertFalse(CoverMatch.ownAlbum("Fearless (Taylor's Version)", "Love Story (Taylor's Version)", "Fearless", "Love Story (Taylor's Version)"))
        assertTrue(CoverMatch.ownAlbum("Lover", "Cruel Summer", "Lover", "Cruel Summer"))
    }

    @Test
    fun aSingleIsKnownByTheEndOfItsName() {
        val singles = listOf("Not Like Us - Single", "Not Like Us – Single", "Not Like Us \u2014 SINGLE", "Four Songs - EP", "Four Songs \u2212 ep")
        for (yes in singles) assertTrue(CoverMatch.isSingle(yes), yes)
        for (no in listOf("Master of Puppets", "Single", "The Single", "Songs - Single Edition", "Step - Deep", "")) assertFalse(CoverMatch.isSingle(no), no)
    }

    @Test
    fun whatIsSearchedForNamesTheAlbumOnce() {
        assertEquals("Dua Lipa Levitating Future Nostalgia", CoverMatch.term("Dua Lipa", "Levitating", "Future Nostalgia"))
        assertEquals("Kendrick Lamar Not Like Us", CoverMatch.term("Kendrick Lamar", "Not Like Us", "not like us"))
    }

    @Test
    fun theSquareClipGoesBeforeTheTallOne() {
        fun motion(s: String) = CoverMatch.motion(InnerTube.json.parseToJsonElement(s))
        assertEquals("sq", motion("""{"motionDetailTall":{"video":"tall"},"motionDetailSquare":{"video":"sq"}}"""))
        assertEquals("tall", motion("""{"motionDetailTall":{"hlsUrl":"tall"},"motionDetailSquare":{"video":""}}"""))
        assertNull(motion("{}"))
        assertNull(CoverMatch.motion(null))
    }

    @Test
    fun theRenditionIsTheSmallestH264ThatFillsTheCover() {
        val v = CoverPlaylist.renditions(
            """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=900000,CODECS="hvc1.2.4.L123.B0",RESOLUTION=1080x1080
            hevc.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=4000000,CODECS="avc1.640028",RESOLUTION=1080x1080
            h1080.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=1500000,CODECS="avc1.64001f",RESOLUTION=720x720
            h720.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=600000,CODECS="avc1.64001e",RESOLUTION=480x480
            h480.m3u8
            """.trimIndent(),
        )
        assertEquals(4, v.size)
        assertFalse(v[0].h264)
        assertEquals("h720.m3u8", CoverPlaylist.pick(v, 600)?.uri)
        assertEquals("h480.m3u8", CoverPlaylist.pick(v, 400)?.uri)
        // Apple has several bitrates of one size: the best of them.
        val ladder = CoverPlaylist.renditions(
            "#EXT-X-STREAM-INF:BANDWIDTH=937000,CODECS=\"avc1.640020\",RESOLUTION=486x486\nlo.m3u8\n" +
                "#EXT-X-STREAM-INF:BANDWIDTH=1819000,CODECS=\"avc1.640020\",RESOLUTION=486x486\nhi.m3u8\n",
        )
        assertEquals("hi.m3u8", CoverPlaylist.pick(ladder, 470)?.uri)
        // Bigger than any: the biggest H.264, not the HEVC.
        assertEquals("h1080.m3u8", CoverPlaylist.pick(v, 2000)?.uri)
        assertNull(CoverPlaylist.pick(v.take(1), 600))
    }

    @Test
    fun aMediaPlaylistGivesItsInitAndSegments() {
        val p = "#EXTM3U\n#EXT-X-VERSION:7\n#EXT-X-MAP:URI=\"init.mp4\"\n#EXTINF:4.0,\nseg0.m4s\n#EXTINF:4.0,\nseg1.m4s\n#EXT-X-ENDLIST\n"
        assertEquals(CoverPlaylist.Media("init.mp4", listOf("seg0.m4s", "seg1.m4s")), CoverPlaylist.media(p))
        assertNull(CoverPlaylist.media("#EXTM3U\n#EXTINF:4.0,\nseg0.ts\n"))
        // Byte ranges of one file: the file once.
        val ranged = "#EXTM3U\n#EXT-X-MAP:URI=\"clip.mp4\",BYTERANGE=\"900@0\"\n#EXT-X-BYTERANGE:5000@900\n#EXTINF:4.0,\nclip.mp4\n" +
            "#EXT-X-BYTERANGE:5000@5900\n#EXTINF:4.0,\nclip.mp4\n"
        assertEquals(CoverPlaylist.Media("clip.mp4", listOf("clip.mp4")), CoverPlaylist.media(ranged))
        assertEquals("1", CoverPlaylist.attr("BANDWIDTH=1,AVERAGE-BANDWIDTH=2", "BANDWIDTH"))
        assertNull(CoverPlaylist.attr("AVERAGE-BANDWIDTH=2", "BANDWIDTH"))
        assertEquals("1739079974", CoverMatch.albumId("https://music.apple.com/us/album/espresso/1739079974?i=1739079976"))
        assertNull(CoverMatch.albumId("https://music.apple.com/us/song/espresso/1739079976"))
    }

    @Test
    fun theHeadOfAFileEndsWithItsMoov() {
        val file = byteArrayOf(0, 0, 0, 12) + "ftyp".toByteArray() + byteArrayOf(1, 2, 3, 4) +
            byteArrayOf(0, 0, 0, 9) + "moov".toByteArray() + byteArrayOf(5) + byteArrayOf(0, 0, 0, 8) + "moof".toByteArray()
        fun head(bytes: ByteArray): Long {
            val from = Buffer().write(bytes)
            return CoverPlaylist.copyHead(from) { n -> minOf(n, from.size).also { from.skip(it) } }
        }
        assertEquals(21L, head(file))
        assertEquals(12L, head(file.copyOf(12)))
        // A box longer than the file, a few bytes more, and no box at all: the whole of it.
        assertEquals(20L, head(file.copyOf(20)))
        assertEquals(15L, head(file.copyOf(15)))
        assertEquals(20L, head(ByteArray(20)))
    }
}
