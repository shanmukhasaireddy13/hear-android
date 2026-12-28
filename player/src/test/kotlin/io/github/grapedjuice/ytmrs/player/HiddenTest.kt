package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.Track
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HiddenTest {
    private fun track(id: String, vararg artists: Pair<String, String?>) = Track(id, "Song $id", artists.map { Link(it.first, it.second) })

    @Test
    fun hidesASongByItsIdOrByAnyOfItsArtists() {
        val solo = track("a", "Artist" to "UC1")
        val feat = track("b", "Other" to "UC2", "Artist" to "UC1")
        val sameName = track("c", "Artist" to "UC3")
        val noId = track("d", "Artist" to null)
        assertTrue(listOf(solo, feat, sameName, noId).none(Hidden.NONE::hides))
        val h = Hidden.NONE.withArtist(listOf("UC1"), "Artist", true)
        assertTrue(h.hides(solo) && h.hides(feat))
        // Another artist by the same name, or a name with no id, isn't caught.
        assertTrue(!h.hides(sameName) && !h.hides(noId))
        val both = h.withSong(sameName, true)
        assertTrue(both.hides(sameName) && !both.byArtist(sameName))
        assertEquals("Song c", both.titles["c"])
        assertEquals(Hidden.NONE, both.withArtist(listOf("UC1"), "Artist", false).withSong(sameName, false))
    }

    /** A page opened by the official channel's id hides the songs, which link to the music's. */
    @Test
    fun anArtistIsHiddenByEveryIdTheyGoByAsOne() {
        val top = listOf(track("a", "Artist" to "UCmusic", "Guest" to "UCguest"))
        val ids = Hidden.artistIds("UCofficial", "Artist", "UCofficial", top)
        assertEquals(listOf("UCofficial", "UCmusic"), ids)
        val h = Hidden.NONE.withArtist(ids, "Artist", true)
        assertTrue(h.hides(top[0]) && h.artist("UCofficial") && !h.artist("UCguest"))
        assertEquals(1, h.artistList().size)
        // Shown again from a song's menu, which knows one of them.
        assertEquals(Hidden.NONE, h.withArtist(listOf("UCmusic"), "Artist", false))
    }

    /** Hidden from a song's menu first, which knows only the music's id. */
    @Test
    fun hidingAnArtistsOtherIdKeepsThemOneInTheList() {
        var h = Hidden.NONE.withArtist(listOf("UCmusic"), "Artist", true)
        h = h.withArtist(listOf("UCofficial", "UCmusic"), "Artist", true)
        assertTrue(h.artist("UCofficial") && h.artist("UCmusic"))
        assertEquals(listOf(Link("Artist", "UCofficial")), h.artistList())
        // Hidden again by the one that isn't the main, the other still goes with it.
        h = h.withArtist(listOf("UCmusic"), "Artist", true)
        assertEquals(1, h.artistList().size)
        assertEquals(Hidden.NONE, h.withArtist(listOf("UCofficial"), "Artist", false))
    }

    @Test
    fun aListIsAHiddenArtistsOwnWhenItIsByThemOrAllItsSongsAre() {
        val theirs = listOf(track("a", "Artist" to "UC1"), track("b", "Guest" to "UC2", "Artist" to "UC1"))
        val mixed = listOf(theirs[0], track("c", "Guest" to "UC2"))
        val by = listOf(Link("Artist", "UC1"))
        assertFalse(Hidden.NONE.owns(by, theirs))
        var h = Hidden.NONE.withArtist(listOf("UC1"), "Artist", true)
        assertTrue(h.owns(emptyList(), theirs) && !h.owns(emptyList(), mixed) && !h.owns(emptyList(), emptyList()))
        // Their album, though one of its songs names only someone else.
        assertTrue(h.owns(by, mixed))
        // Songs by two hidden artists, none of them on all: nobody's own list.
        h = h.withArtist(listOf("UC3"), "Another", true)
        val both = listOf(theirs[0], track("d", "Another" to "UC3"))
        assertTrue(h.owns(emptyList(), theirs) && !h.owns(emptyList(), both))
    }

    @Test
    fun savedAndReadBackInTheSharedShape() {
        val h = Hidden.NONE.withSong(track("a"), true).withArtist(listOf("UC1", "UC2"), "Artist", true)
        val saved = h.saved()
        assertEquals("[\"a\"]", saved.getValue("hidden_tracks").toString())
        assertEquals("{\"a\":\"Song a\"}", saved.getValue("hidden_song_titles").toString())
        assertEquals("{\"UC1\":[\"Artist\",\"UC1\"],\"UC2\":[\"Artist\",\"UC1\"]}", saved.getValue("hidden_artists").toString())
        assertEquals(h, Hidden.load(saved["hidden_tracks"], saved["hidden_song_titles"], saved["hidden_artists"]))
        // A list from before artists could be hidden, and one that does not read.
        assertEquals(setOf("x"), Hidden.load(Json.parseToJsonElement("[\"x\"]"), null, null).songs)
        assertEquals(Hidden.NONE, Hidden.load(JsonPrimitive("no"), JsonPrimitive(3), Json.parseToJsonElement("{\"UC1\":7}")))
    }

    @Test
    fun aHiddenArtistsSongsPlayFromTheirOwnListButNotOnesAddedAfter() {
        val t = track("a", "Artist" to "UC1")
        val h = Hidden.NONE.withArtist(listOf("UC1"), "Artist", true)
        assertTrue(HiddenStore.skips(h, t, Origin.Context, ownList = false))
        assertFalse(HiddenStore.skips(h, t, Origin.Context, ownList = true))
        assertTrue(HiddenStore.skips(h, t, Origin.User, ownList = true))
        assertTrue(HiddenStore.skips(h, t, Origin.Auto, ownList = true))
        // One hidden itself is skipped there too.
        assertTrue(HiddenStore.skips(h.withSong(t, true), t, Origin.Context, ownList = true))
    }

    @Test
    fun nextAndPreviousStepPastHiddenSongs() {
        val hidden = setOf(1, 2)
        fun next(i: Int) = if (i + 1 < 4) i + 1 else -1
        fun around(i: Int) = (i + 1) % 4
        assertEquals(3, SkipRules.past(0, 4, ::next, hidden::contains))
        assertEquals(0, SkipRules.past(3, 4, { it - 1 }, hidden::contains))
        // Only hidden songs left: nowhere to go.
        assertEquals(-1, SkipRules.past(0, 3, { if (it + 1 < 3) it + 1 else -1 }, hidden::contains))
        // Repeat all comes round to the song playing, and with every song hidden it stops.
        assertEquals(0, SkipRules.past(0, 4, ::around, setOf(1, 2, 3)::contains))
        assertEquals(-1, SkipRules.past(0, 4, ::around) { true })
    }
}
