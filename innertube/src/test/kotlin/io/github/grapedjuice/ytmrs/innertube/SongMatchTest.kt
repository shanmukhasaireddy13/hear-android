package io.github.grapedjuice.ytmrs.innertube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SongMatchTest {
    private fun song(title: String, artists: List<String>, seconds: Int?) = Track("s", title, artists.map { Link(it) }, duration = seconds)

    private fun song(title: String, artist: String, seconds: Int?) = song(title, listOf(artist), seconds)

    private fun video(title: String, artists: List<String>, seconds: Int?) = song(title, artists, seconds).copy(musicVideo = true, video = true)

    private fun video(title: String, artist: String, seconds: Int?) = video(title, listOf(artist), seconds)

    @Test
    fun aMusicVideosTitleLosesItsMarkings() {
        assertEquals("Ghostbusters", SongMatch.songTitle("Ghostbusters (Official HD Video)"))
        assertEquals("Take On Me", SongMatch.songTitle("Take On Me (Official Video) [4K]"))
        assertEquals("Bad Guy", SongMatch.songTitle("Bad Guy | Official Lyric Video"))
        assertEquals("Hothon Se Chhu Lo Tum (From \"Prem Geet\")", SongMatch.songTitle("Hothon Se Chhu Lo Tum (From \"Prem Geet\")"))
        // Nothing left once the markings are off: the title stays.
        assertEquals("Official Video", SongMatch.songTitle("Official Video"))
        assertEquals("Ça Plane Pour Moi", SongMatch.songTitle("Ça Plane Pour Moi (Clip Officiel)"))
    }

    @Test
    fun theSongOfAMusicVideoIsFoundByASureMatchOnly() {
        assertTrue(SongMatch.sameSong(video("Never Gonna Give You Up", "Rick Astley", 214), song("Never Gonna Give You Up", "Rick Astley", 214)))
        assertTrue(SongMatch.sameSong(video("Kisi Nazar Ko Tera Intezar", "Asha Bhosle", 452), song("Kisi Nazar Ko Tera Intezar", listOf("Asha Bhosle", "Bhupinder Singh"), 404)))
        assertTrue(SongMatch.sameSong(video("Ghostbusters (Official HD Video)", "Ray Parker Jr.", 246), song("Ghostbusters", "Ray Parker Jr.", 240)))
        assertTrue(SongMatch.sameSong(video("Together Forever", "Rick Astley", 204), song("Together Forever (2022 Remaster)", "Rick Astley", 206)))
        // Cut down for the video: the song runs longer.
        assertTrue(SongMatch.sameSong(video("Funky Town", "Lipps Inc.", 237), song("Funky Town", "Lipps Inc.", 471)))
        assertTrue(SongMatch.sameSong(video("Michael Sembello - Maniac (From \"Flashdance\") (Official Audio)", "Michael Sembello", 245), song("Maniac", "Michael Sembello", 245)))
        assertTrue(SongMatch.sameSong(video("Kisi Nazar Ko Tera Intezar", "Asha Bhosle", 452), song("Kisi Nazar Ko Tera Intezar", "Asha Bhosle | Bhupinder", 405)))

        val v = video("Take On Me (Official Video)", "a-ha", 244)
        for ((hit, why) in listOf(
            song("Take On Me (Live)", "a-ha", 240) to "a live recording",
            song("Take On Me (Remix)", "a-ha", 244) to "a remix",
            song("Take On Me", "Weezer", 244) to "a cover",
            song("Take On Me (Acoustic Version)", "a-ha", 244) to "an acoustic version",
            song("Take On Me", "a-ha", 500) to "a much longer recording",
            song("Take On Me", "a-ha", 190) to "a much shorter one",
            song("Take On Me", "a-ha", null) to "an unknown length",
            video("Take On Me", "a-ha", 244) to "another music video",
            song("Take", "a-ha", 244) to "a shorter title",
        )) assertFalse("$why isn't the song", SongMatch.sameSong(v, hit))
        assertFalse(SongMatch.sameSong(video("Take On Me | Radio Edit", "a-ha", 225), song("Take On Me", "a-ha", 226)))
        assertFalse(SongMatch.sameSong(video("Take On Me", emptyList(), 244), song("Take On Me", "a-ha", 244)))
        assertFalse(SongMatch.sameSong(video("Daft Punk - Maniac", "Michael Sembello", 245), song("Maniac", "Michael Sembello", 245)))
        assertFalse(SongMatch.sameSong(video("WAP (Clean)", "Cardi B", 187), song("WAP (Explicit)", "Cardi B", 187)))
        assertFalse(SongMatch.sameSong(video("Bad Guy (Remix Official Video)", "Billie Eilish", 207), song("Bad Guy", "Billie Eilish", 195)))
        assertFalse(SongMatch.sameSong(video("Bohemian Rhapsody", "Queen", 355), song("Bohemian Rhapsody", "Queen Tribute Band", 355)))
        assertFalse(SongMatch.sameSong(video("Duet", listOf("Singer A", "Singer B"), 200), song("Duet", listOf("Singer A", "Singer C"), 200)))
        // The same artist page counts, whatever the name says.
        val page = listOf(Link("Ray Parker Jr.", "UCx"))
        assertTrue(SongMatch.sameSong(video("Ghostbusters", "x", 246).copy(artists = page), song("Ghostbusters", "x", 240).copy(artists = listOf(Link("Ray Parker, Jr.", "UCx")))))
    }

    @Test
    fun aRecognizedSongIsFoundByASureMatchOnly() {
        // What Shazam called them, and the song on YouTube Music.
        assertTrue(SongMatch.heardAs("Glue Song", "beabadoobee", song("Glue Song", "beabadoobee", 135)))
        assertTrue(SongMatch.heardAs("Hit #2", "125 Rue Montmartre", song("Hit #2", "125 Rue Montmartre", null)))
        assertTrue(SongMatch.heardAs("This Is What You Came For (feat. Rihanna)", "Calvin Harris", song("This Is What You Came For", listOf("Calvin Harris", "Rihanna"), 222)))
        assertTrue(SongMatch.heardAs("We Found Love", "Rihanna Feat. Calvin Harris", song("We Found Love (feat. Calvin Harris)", "Rihanna", 215)))
        assertTrue(SongMatch.heardAs("The Boxer", "Simon & Garfunkel", song("The Boxer", "Simon & Garfunkel", 308)))
        for ((hit, why) in listOf(
            song("Take On Me (Live)", "a-ha", 240) to "a live recording",
            song("Take On Me", "Weezer", 244) to "a cover",
            song("Take On Me (Acoustic Version)", "a-ha", 244) to "an acoustic version",
            video("Take On Me", "a-ha", 244) to "a music video",
            song("Take", "a-ha", 244) to "a shorter title",
            song("Take On Me", listOf("Weezer", "a-ha"), 244) to "another lead artist's",
            song("Take On Me", emptyList(), 244) to "nobody's",
        )) assertFalse("$why isn't the song", SongMatch.heardAs("Take On Me", "a-ha", hit))
    }

    @Test
    fun searchesForTheTitleWithoutItsMarkings() {
        assertEquals("Maniac Michael Sembello", SongMatch.query(video("Michael Sembello - Maniac (Official Audio)", "Michael Sembello", 245)))
        assertEquals(null, SongMatch.query(video("Maniac", emptyList(), 245)))
    }
}
