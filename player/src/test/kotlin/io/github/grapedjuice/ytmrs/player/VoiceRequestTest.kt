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

    private fun artist(name: String) = VoiceChoice(VoiceFocus.Artist, name)

    private fun albumBy(title: String, artist: String) = VoiceChoice(VoiceFocus.Album, title, listOf(artist))

    @Test
    fun spacesDoNotTellNamesApart() {
        assertTrue(SpokenNames.same("NewJeans", "new jeans"))
        assertTrue(SpokenNames.same("New J\u00e9ans!", "newjeans"))
        assertTrue(SpokenNames.same("AC/DC", "acdc"))
        assertEquals(1.0, SpokenNames.score("new jeans", "NewJeans"))
        assertEquals(1.0, SpokenNames.score("acdc", "AC/DC"))
    }

    @Test
    fun partOfANameIsNotTheName() {
        for ((said, name) in listOf("new" to "NewJeans", "jeans" to "NewJeans", "ye" to "Yes")) {
            assertFalse(SpokenNames.same(name, said), said)
            assertTrue(SpokenNames.score(said, name) < SpokenNames.STRONG, said)
        }
        assertFalse(SpokenNames.same("Go", "go go"))
    }

    @Test
    fun theTitleThenAnArtistWrittenWithoutASpace() {
        val artists = listOf("NewJeans")
        assertTrue(SpokenNames.titleThenArtist("ditto new jeans", "Ditto", artists))
        assertTrue(SpokenNames.titleThenArtist("ditto by new jeans", "Ditto", artists))
        assertFalse(SpokenNames.titleThenArtist("ditto new", "Ditto", artists))
        assertFalse(SpokenNames.titleThenArtist("ditto new jeans now", "Ditto", artists))
        assertFalse(SpokenNames.titleThenArtist("new jeans ditto", "Ditto", artists))
        assertEquals(1, VoiceRequest("ditto new jeans").best(listOf(song("Ditto", "Someone"), song("Ditto", "NewJeans"))))
    }

    @Test
    fun theTopResultBeatsAnotherActWithTheExactName() {
        assertEquals(0, VoiceRequest("new jeans").meant(artist("NewJeans"), emptyList(), listOf(artist("New Jeans"), song("New Jeans", "Someone"), song("New", "Jeans"))))
        assertEquals(0, VoiceRequest("the weekend").meant(artist("The Weeknd"), emptyList(), listOf(artist("The Weekend"))))
    }

    @Test
    fun aTitleSaidWithItsArtistIsThatSongAndNotTheTopArtist() {
        val found = listOf(song("Hurt", "Nine Inch Nails"), song("Hurt", "Johnny Cash"))
        assertEquals(2, VoiceRequest("hurt johnny cash").meant(artist("Johnny Cash"), emptyList(), found))
    }

    @Test
    fun aTopResultThatWasNotAskedForIsNotTaken() {
        val request = VoiceRequest("discovery", VoiceFocus.Album, album = "Discovery")
        assertEquals(1, request.meant(artist("Discovery"), listOf(albumBy("Discovery", "Daft Punk")), listOf(albumBy("Discovery", "Someone"))))
        val theirs = VoiceRequest("discovery", VoiceFocus.Album, album = "Discovery", artist = "Daft Punk")
        val wrong = albumBy("Discovery", "Electric Light Orchestra")
        assertEquals(1, theirs.meant(wrong, emptyList(), listOf(albumBy("Discovery", "Daft Punk"))))
        assertNull(theirs.meant(wrong, emptyList(), emptyList()))
    }

    @Test
    fun aTopResultUnlikeTheWordsLosesOnlyToTheExactName() {
        val request = VoiceRequest("yesterday")
        assertEquals(1, request.meant(artist("Daft Punk"), emptyList(), listOf(song("Yesterday", "The Beatles"))))
        assertEquals(0, request.meant(artist("Daft Punk"), emptyList(), listOf(song("Help", "The Beatles"))))
        assertEquals(0, request.meant(artist("Daft Punk"), emptyList(), emptyList()))
    }

    @Test
    fun withNoTopResultTheChoiceIsAsBefore() {
        val covers = listOf(song("Hurt", "Nine Inch Nails"), song("Hurt", "Johnny Cash"))
        assertEquals(1, VoiceRequest("hurt johnny cash").meant(null, emptyList(), covers))
        // The lists YouTube Music ranked come before the filtered results.
        assertEquals(0, VoiceRequest("hurt").meant(null, covers.take(1), covers.drop(1)))
        // With a kind asked for the first one will do; with only words the caller decides.
        val help = listOf(song("Help", "The Beatles"))
        assertEquals(0, VoiceRequest("yesterday", VoiceFocus.Song).meant(null, emptyList(), help))
        assertNull(VoiceRequest("yesterday").meant(null, emptyList(), help))
        assertNull(VoiceRequest("yesterday", VoiceFocus.Song).meant(null, emptyList(), emptyList()))
    }
}
