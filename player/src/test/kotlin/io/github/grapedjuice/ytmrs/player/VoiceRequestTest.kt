package io.github.grapedjuice.ytmrs.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VoiceRequestTest {
    private fun song(title: String, vararg artists: String, album: String = "") = VoiceChoice(VoiceFocus.Song, title, artists.toList(), album)

    @Test
    fun accentsCaseAndPunctuationAreNotHeard() {
        assertEquals(listOf("beyonce"), SpokenNames.words("Beyonc\u00e9"))
        assertEquals(listOf("dont", "stop", "me", "now"), SpokenNames.words("Don\u2019t Stop Me Now!"))
        assertEquals(listOf("ac", "dc"), SpokenNames.words("AC/DC"))
        assertTrue(SpokenNames.same("Sigur R\u00f3s", "sigur ros"))
        // Other scripts keep their words.
        assertEquals(1.0, SpokenNames.score("\u591c\u306b\u99c6\u3051\u308b", "\u591c\u306b\u99c6\u3051\u308b"))
    }

    @Test
    fun aMisspeltNameStillMatches() {
        assertTrue(SpokenNames.score("bohemian rapsody", "Bohemian Rhapsody") >= SpokenNames.STRONG)
        assertTrue(SpokenNames.score("bohemian rhapsody", "Yesterday") < SpokenNames.STRONG)
        assertEquals(0.0, SpokenNames.score("", "Yesterday"))
        // A short word is in too many titles to go by.
        assertEquals(0.0, SpokenNames.score("go", "Go Your Own Way"))
    }

    @Test
    fun bracketsMayBeLeftUnsaid() {
        assertTrue(SpokenNames.score("hey jude", "Hey Jude (Remastered 2015)", brackets = true) > SpokenNames.score("hey jude", "Hey Jude (Remastered 2015)"))
    }

    @Test
    fun theTitleWithItsArtistPicksThatArtistsSong() {
        val covers = listOf(song("Hurt", "Nine Inch Nails"), song("Hurt", "Johnny Cash"), song("Hurting", "Someone"))
        assertEquals(1, VoiceRequest("hurt johnny cash").best(covers))
        assertEquals(1, VoiceRequest("hurt by johnny cash").best(covers))
        assertEquals(1, VoiceRequest("hurt johnny cash", VoiceFocus.Song, title = "Hurt", artist = "Johnny Cash").best(covers))
        // No artist said: the first, as the search ranked them.
        assertEquals(0, VoiceRequest("hurt").best(covers))
    }

    @Test
    fun theArtistNamedHasToBeTheRightOne() {
        val request = VoiceRequest("hurt johnny cash", VoiceFocus.Song, title = "Hurt", artist = "Johnny Cash")
        assertNull(request.best(listOf(song("Hurt", "Nine Inch Nails"))))
    }

    @Test
    fun theKindAskedForIsTheKindPlayed() {
        val both = listOf(song("Discovery", "Someone"), VoiceChoice(VoiceFocus.Album, "Discovery", listOf("Daft Punk")), VoiceChoice(VoiceFocus.Artist, "Discovery"))
        assertEquals(1, VoiceRequest("discovery", VoiceFocus.Album, album = "Discovery").best(both))
        assertEquals(2, VoiceRequest("discovery", VoiceFocus.Artist, artist = "Discovery").best(both))
        assertNull(VoiceRequest("discovery", VoiceFocus.Playlist, playlist = "Discovery").best(both))
    }

    @Test
    fun anArtistsNameAloneIsTheArtist() {
        val found = listOf(song("Daft Punk Is Playing at My House", "LCD Soundsystem"), song("One More Time", "Daft Punk"), VoiceChoice(VoiceFocus.Artist, "Daft Punk"))
        assertEquals(2, VoiceRequest("daft punk").best(found))
    }

    @Test
    fun aListOfOnesOwnIsNamedWithoutTheWordsAroundIt() {
        assertEquals("road trip", VoiceRequest("my Road Trip playlist").listName)
        assertEquals("liked songs", VoiceRequest("my liked songs").listName)
        assertEquals("downloads", VoiceRequest("the downloads").listName)
        // A list can be called just that.
        assertEquals("playlist", VoiceRequest("playlist").listName)
        assertEquals("my", VoiceRequest("my").listName)
        assertEquals("", VoiceRequest("").listName)
    }

    @Test
    fun whatIsSearchedForHasTheArtistToo() {
        assertEquals("Hurt Johnny Cash", VoiceRequest("play hurt", VoiceFocus.Song, title = "Hurt", artist = "Johnny Cash").query)
        assertEquals("Johnny Cash", VoiceRequest("johnny cash", VoiceFocus.Artist, artist = "Johnny Cash").query)
        // The assistant knew the kind but not the name: the words stand in.
        assertEquals("road trip", VoiceRequest("road trip", VoiceFocus.Playlist).query)
        assertTrue(VoiceRequest("").anything)
        assertFalse(VoiceRequest("road trip").anything)
    }
}
