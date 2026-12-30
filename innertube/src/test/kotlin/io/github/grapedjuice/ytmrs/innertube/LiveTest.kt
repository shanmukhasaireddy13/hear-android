package io.github.grapedjuice.ytmrs.innertube

import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.junit.Assume.assumeTrue
import org.junit.Before
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Smoke tests against the real service. Skipped unless run with
 * `gradlew :innertube:test -Dytm.live=true`, so the default test run stays offline.
 */
class LiveTest {
    private val api = InnerTube()

    @Before
    fun onlyWhenAsked() = assumeTrue(System.getProperty("ytm.live") == "true")

    @Test
    fun homeHasShelvesWithCovers() = runBlocking {
        val home = api.home()
        assertTrue(home.shelves.isNotEmpty(), "no shelves")
        val covers = home.shelves.flatMap { s ->
            when (val k = s.kind) {
                is ShelfKind.Cards -> k.cards.map { it.thumbs }
                is ShelfKind.Songs -> k.tracks.map { it.thumbs }
            }
        }
        assertTrue(covers.all { it.isNotEmpty() }, "an item without a cover")
    }

    @Test
    fun searchSuggestAndRadio() = runBlocking {
        val results = api.search("daft punk")
        assertTrue(results.songs.isNotEmpty() && results.artists.isNotEmpty(), "no songs or artists")
        assertEquals("Daft Punk", results.top?.title)
        val (suggestions, _) = api.searchSuggestions("daft pu")
        assertTrue(suggestions.isNotEmpty(), "no suggestions")
        val radio = api.radio(results.songs.first().id)
        assertTrue(radio.size >= 10, "radio has ${radio.size} songs")
    }

    @Test
    fun aNameTypedWithOtherSpacesLeadsWithTheArtist() = runBlocking {
        val results = api.search("new jeans")
        println("top: ${results.top?.title} (${results.top?.kind}, ${results.top?.target})")
        println("songs: ${results.songs.take(5).map { "${it.title} - ${it.artistLine}" }}")
        println("artists: ${results.artists.take(5).map { it.title }}")
        println("albums: ${results.albums.take(5).map { "${it.title} - ${it.detail}" }}")
        assertEquals("NewJeans", results.top?.title)
        assertEquals(Target.Artist("UCxOqS3cYg4FaHbobICo7nFQ"), results.top?.target)
    }

    @Test
    fun aSongPlaysInRangedChunks() = runBlocking {
        // "Harder, Better, Faster, Stronger".
        val resolved = StreamResolver(api).resolve("JhulBGMA7G4")
        val stream = (resolved as Resolved.File).stream
        assertTrue(stream.size > 1_000_000)
        // Past the first megabyte, as the player asks for it.
        val from = 1_200_000L
        val to = from + 256 * 1024 - 1
        val req = Request.Builder().url("${stream.url}&range=$from-$to").header("User-Agent", stream.userAgent).build()
        api.http.newCall(req).execute().use { r ->
            assertEquals(200, r.code)
            assertEquals(to - from + 1, r.body.bytes().size.toLong())
        }
    }

    @Test
    fun albumPlaylistAndArtistPages(): Unit = runBlocking {
        val albumCard = api.searchCardPage("after hours the weeknd", InnerTube.Filter.Albums).cards.first { it.target is Target.Album }
        val album = api.album((albumCard.target as Target.Album).id)
        assertEquals("After Hours", album.title)
        assertTrue(album.tracks.size >= 10 && album.playlistId != null && album.tracks.all { it.duration != null })

        val artistId = "UClYV6hHlupm_S_ObS1W-DYw"
        val artist = api.artist(artistId)
        assertEquals("The Weeknd", artist.name)
        assertTrue(artist.bannerUrl != null && artist.topSongs.isNotEmpty() && artist.radio != null && artist.shuffle != null)
        val albums = artist.shelf(ArtistShelfKind.Albums)!!
        val releases = api.artistReleases(albums.more!!, Link(artist.name, artistId))
        assertTrue(releases.cards.isNotEmpty())

        // A playlist with more than one page loads whole.
        val pl = api.searchCardPage("100 greatest songs of all time", InnerTube.Filter.Playlists).cards
            .map { it.target }.filterIsInstance<Target.Playlist>().first()
        val first = api.playlistStart(pl.id)
        val all = api.playlist(pl.id)
        assertTrue(all.tracks.size >= first.tracks.size && all.tracks.isNotEmpty())
    }

    @Test
    fun upNextLyricsAndRelated(): Unit = runBlocking {
        val next = api.next("JhulBGMA7G4")
        assertEquals("JhulBGMA7G4", next.tracks.first().id)
        assertTrue(next.lyricsId != null && next.relatedId != null && next.autoplay != null)
        val auto = api.next("JhulBGMA7G4", next.autoplay!!.playlistId, next.autoplay!!.params)
        assertTrue(auto.tracks.size >= 10 && auto.continuation != null)
        assertTrue(api.nextMore(auto.continuation!!).tracks.isNotEmpty())
        assertTrue(api.browse(next.relatedId!!).shelves.isNotEmpty())

        val yt = api.youtubeLyrics("JhulBGMA7G4", next.lyricsId)!!
        assertTrue(yt.usable && yt.source != null)
        val set = LyricsClient(api).fetch(next.tracks.first())
        assertTrue(set.best != null, "no lyrics from any source")
        println("lyrics sources: ${set.sources.map { it.provider }}")
    }

    @Test
    fun browsePagesAndFilteredSearch(): Unit = runBlocking {
        val groups = api.moods()
        assertTrue(groups.size >= 2)
        val page = api.mood(groups[0].moods[0].params)
        assertTrue(page.shelves.isNotEmpty())
        val charts = api.charts()
        assertTrue(charts.playlists.isNotEmpty() || charts.artists.isNotEmpty())
        assertTrue(api.charts("DE").artists.isNotEmpty())
        assertTrue(api.newReleases().isNotEmpty())

        val songs = api.searchTracks("daft punk", InnerTube.Filter.Songs)
        assertTrue(songs.tracks.isNotEmpty() && songs.continuation != null)
        assertTrue(api.searchMore(songs.continuation!!).tracks.isNotEmpty())
        val artists = api.searchCardPage("daft punk", InnerTube.Filter.Artists)
        assertTrue(artists.cards.first().kind == ItemKind.Artist)
        val albums = api.searchCardPage("daft punk", InnerTube.Filter.Albums)
        albums.continuation?.let { assertTrue(api.searchCardsMore(it).cards.isNotEmpty()) }
    }
}
