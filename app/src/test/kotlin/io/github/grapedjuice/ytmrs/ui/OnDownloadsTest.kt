package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.ItemKind
import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Thumb
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.coverUrl
import io.github.grapedjuice.ytmrs.player.Downloaded
import io.github.grapedjuice.ytmrs.player.DownloadedList
import io.github.grapedjuice.ytmrs.player.SavedKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OnDownloadsTest {
    private val lantern = Link("Tin Lantern", "UC1")
    private val ferry = Link("Moss Ferry", "UC2")
    private val harvest = Link("Glass Harvest", "MPRE1")
    private val tide = Link("Low Tide Radio", "MPRE2")
    private val show = Link("Night Shift", "MPSPshow")
    private val cover = Thumb("https://example.com/cover", 120, 120)
    private val other = Thumb("https://example.com/other", 120, 120)

    /** Something of each kind the Library has a tab for. */
    private val full = OnDownloads(
        listOf(
            got(song("a", harvest, listOf(lantern)), 3),
            got(song("up").copy(uploadEntity = "e"), 2),
            got(song("episode", artists = listOf(show)), 1),
        ),
        listOf(listRecord("PL1", "One", "a")),
    )
    private val empty = OnDownloads(emptyList(), emptyList())

    /** The chips that stand for a part of the account: all but Downloaded. */
    private val tabs = (LibChip.entries - LibChip.Downloaded).toSet()

    @Test
    fun onlyACompleteRecordWithEverySongMakesAPageWhole() {
        val downloads = listOf(got(song("a"), 2), got(song("b"), 1))
        fun whole(vararg tracks: String, complete: Boolean) =
            OnDownloads(downloads, listOf(listRecord("PL1", "One", *tracks).copy(complete = complete))).page("PL1")?.whole
        assertEquals(true, whole("a", "b", complete = true))
        assertEquals(false, whole("a", "b", complete = false))
        assertEquals(false, whole("a", "gone", complete = true))
        // A card with all its songs says so; a card alone does not.
        val card = Card("One", "", emptyList(), Target.Playlist("PL1"), round = false)
        assertEquals(true, card.asDownloadedList(listOf(song("a")))?.complete)
        assertEquals(false, card.asDownloadedList()?.complete)
    }

    @Test
    fun aCoverSizeThatFailsFallsBackToTheLargeOne() {
        val thumbs = listOf(Thumb("https://lh3.googleusercontent.com/made-up=w120-h120", 120, 120))
        val large = coverUrl(thumbs, 1200)
        assertEquals(large, coverFallback(thumbs, coverUrl(thumbs, 544)))
        assertNull(coverFallback(thumbs, large))
        assertNull(coverFallback(emptyList(), null))
    }

    @Test
    fun phonePlaylistsOrDownloadedLikesAreNotNothingOnThePlaylistsTab() {
        assertTrue(LibChip.Playlists in shownLibrary(RemoteLibrary(), null, true, false, emptyList(), empty, emptyList()).none)
        assertFalse(LibChip.Playlists in shownLibrary(RemoteLibrary(), null, true, false, emptyList(), empty, emptyList(), phonePlaylists = true).none)
        // Signed out the likes are the phone's.
        val songsOnly = OnDownloads(listOf(got(song("a"), 1)), emptyList())
        assertFalse(LibChip.Playlists in shownLibrary(RemoteLibrary(), null, false, false, listOf(song("a")), songsOnly, emptyList()).none)
        assertTrue(LibChip.Playlists in shownLibrary(RemoteLibrary(), null, false, false, listOf(song("b")), songsOnly, emptyList()).none)
    }

    private val accountCard = Card("From the account", "", emptyList(), Target.Album("MPREr"), round = false)
    private val accountCards: Load<List<Card>> = Load.Ready(listOf(accountCard))
    private val accountSongs: Load<List<Track>> = Load.Ready(listOf(song("r")))
    private val loaded = RemoteLibrary(liked = accountSongs, playlists = accountCards, albums = accountCards, artists = accountCards, podcasts = accountCards)

    private fun shown(
        remote: RemoteLibrary = RemoteLibrary(),
        uploads: Load<List<Track>>? = null,
        signedIn: Boolean = true,
        online: Boolean = false,
        localLiked: List<Track> = emptyList(),
        kept: OnDownloads = full,
        likedIds: List<String> = listOf("a"),
    ) = shownLibrary(remote, uploads, signedIn, online, localLiked, kept, likedIds)

    private fun nothingOn(
        chip: LibChip,
        remote: RemoteLibrary = RemoteLibrary(),
        uploads: Load<List<Track>>? = null,
        signedIn: Boolean = true,
        kept: OnDownloads = empty,
        likedIds: List<String> = emptyList(),
        phonePlaylists: Boolean = false,
    ) = nothingToShow(chip, signedIn, remote, uploads, kept, likedIds, phonePlaylists)

    private fun titlesIn(load: Load<List<Card>>) = (load as? Load.Ready)?.value?.map { it.title }

    private fun idsIn(load: Load<List<Track>>?) = (load as? Load.Ready)?.value?.map { it.id }

    private fun song(id: String, album: Link? = null, artists: List<Link> = emptyList()) = Track(id, id, artists, album)

    private fun got(t: Track, at: Long, listId: String? = null, size: Long = 10) = Downloaded(t, at, listId, size = size)

    private fun albumRecord(id: String, title: String, vararg tracks: String) = DownloadedList(id, SavedKind.Album, title, tracks = tracks.toList())

    private fun listRecord(id: String, title: String, vararg tracks: String) = DownloadedList(id, SavedKind.Playlist, title, tracks = tracks.toList())

    private fun showRecord(id: String, title: String, vararg tracks: String) = DownloadedList(id, SavedKind.Podcast, title, tracks = tracks.toList())

    private fun card(target: Target) = Card("Glass Harvest", "", emptyList(), target, round = false)

    private fun ids(tracks: List<Track>?) = tracks?.map { it.id }

    private fun titles(cards: List<Card>) = cards.map { it.title }

    @Test
    fun olderDownloadsMakeAnAlbumFromTheSongsThemselves() {
        // No record. A list asked for at once: each song a millisecond before the one after it.
        val first = song("a", harvest, listOf(lantern)).copy(thumbs = listOf(cover))
        val songs = listOf(got(song("b", harvest, listOf(lantern)), 999), got(first, 1000))
        val kept = OnDownloads(songs, emptyList())

        val card = kept.albums.single()
        assertEquals("Glass Harvest", card.title)
        assertEquals(Target.Album("MPRE1"), card.target)
        assertEquals(ItemKind.Album, card.kind)
        assertEquals("Tin Lantern", card.detail)
        assertEquals(listOf(lantern), card.links)
        assertEquals(listOf(cover), card.thumbs)
        assertFalse(card.round)

        val page = kept.page("MPRE1")!!
        assertEquals("Glass Harvest", page.title)
        assertEquals(SavedKind.Album, page.kind)
        assertEquals(listOf(lantern), page.by)
        assertEquals(listOf("a", "b"), ids(page.tracks))
        assertTrue(kept.playlists.isEmpty())
    }

    @Test
    fun anAlbumWithOneOfItsSongsShowsThatOne() {
        val record = albumRecord("MPRE1", "Glass Harvest", "a", "b", "c").copy(thumbs = listOf(cover))
        val kept = OnDownloads(listOf(got(song("b", harvest), 1)), listOf(record))
        assertEquals(listOf("Glass Harvest"), titles(kept.albums))
        assertEquals(listOf(cover), kept.albums.single().thumbs)
        assertEquals(listOf("b"), ids(kept.page("MPRE1")?.tracks))
    }

    @Test
    fun anAlbumsRecordHoldsSongsThatDoNotSayTheirAlbum() {
        val kept = OnDownloads(listOf(got(song("a"), 2), got(song("b"), 1)), listOf(albumRecord("MPRE1", "Glass Harvest", "b", "a")))
        assertEquals(listOf("Glass Harvest"), titles(kept.albums))
        assertEquals(listOf("b", "a"), ids(kept.page("MPRE1")?.tracks))
        assertTrue(kept.playlists.isEmpty())
    }

    @Test
    fun theRecordedOrderComesFirstAndTheAlbumsOtherSongsAfterIt() {
        val songs = listOf(got(song("a", harvest), 3), got(song("b", harvest), 2), got(song("c", harvest), 1), got(song("d", harvest), 4))
        val kept = OnDownloads(songs, listOf(albumRecord("MPRE1", "Glass Harvest", "c", "a")))
        assertEquals(listOf("c", "a", "d", "b"), ids(kept.page("MPRE1")?.tracks))
    }

    @Test
    fun anAlbumAndItsPlaylistAreOneCard() {
        val songs = listOf(got(song("a", harvest), 3), got(song("b", harvest), 2), got(song("c", harvest), 1))
        val record = albumRecord("MPRE1", "Glass Harvest", "c", "a")
        // The same album downloaded as its playlist.
        val playlist = listRecord("OLAK5", "Glass Harvest as a list", "a", "b", "c")
        for (records in listOf(listOf(playlist, record), listOf(record, playlist))) {
            val kept = OnDownloads(songs, records)
            assertEquals(listOf("Glass Harvest"), titles(kept.albums))
            assertTrue(kept.playlists.isEmpty())
            assertEquals(listOf("c", "a", "b"), ids(kept.page("MPRE1")?.tracks))
            // A link to the album's playlist still opens.
            assertEquals(listOf("a", "b", "c"), ids(kept.page("VLOLAK5")?.tracks))
        }
    }

    @Test
    fun anAlbumDownloadedOnlyAsItsPlaylistIsAnAlbum() {
        val songs = listOf(got(song("a", harvest), 2), got(song("b", harvest), 1))
        val kept = OnDownloads(songs, listOf(listRecord("OLAK5", "Glass Harvest", "b", "a")))
        assertEquals(listOf(Target.Album("MPRE1")), kept.albums.map { it.target })
        assertTrue(kept.playlists.isEmpty())
        assertEquals(listOf("b", "a"), ids(kept.page("MPRE1")?.tracks))
    }

    @Test
    fun aSongThatNamesNoAlbumDoesNotSplitAnAlbumFromItsPlaylist() {
        val songs = listOf(got(song("a", harvest), 2), got(song("b"), 1))
        val records = listOf(albumRecord("MPRE1", "Glass Harvest", "a", "b"), listRecord("OLAK5", "Glass Harvest", "a", "b"))
        val kept = OnDownloads(songs, records)
        assertEquals(listOf("Glass Harvest"), titles(kept.albums))
        assertTrue(kept.playlists.isEmpty())
        assertEquals(listOf("a", "b"), ids(kept.page("MPRE1")?.tracks))
    }

    @Test
    fun aSongInTwoPlaylistsIsInBoth() {
        val songs = listOf(got(song("a"), 5), got(song("b"), 4))
        val kept = OnDownloads(songs, listOf(listRecord("PL1", "One", "b", "a"), listRecord("PL2", "Two", "a", "gone")))
        assertEquals(setOf("One", "Two"), titles(kept.playlists).toSet())
        assertEquals(listOf("b", "a"), ids(kept.page("PL1")?.tracks))
        assertEquals(listOf("a"), ids(kept.page("PL2")?.tracks))
    }

    @Test
    fun aSongListedTwiceShowsOnce() {
        val songs = listOf(got(song("a"), 2), got(song("b"), 1))
        val kept = OnDownloads(songs, listOf(listRecord("PL1", "One", "a", "b", "a")))
        assertEquals(listOf("a", "b"), ids(kept.page("PL1")?.tracks))
        assertEquals(listOf("a", "b"), ids(kept.liked(listOf("a", "b", "a"))))
    }

    @Test
    fun songsWithoutAlbumOrArtistIdsAreInNoAlbumOrArtist() {
        val songs = listOf(got(song("plain", Link("No id"), listOf(Link("Nobody"))), 2), got(song("bare"), 1))
        val kept = OnDownloads(songs, listOf(listRecord("PL1", "One", "plain", "bare")))
        assertTrue(kept.albums.isEmpty())
        assertTrue(kept.artists.isEmpty())
        // They are still in their playlist.
        assertEquals(listOf("plain", "bare"), ids(kept.page("PL1")?.tracks))
    }

    @Test
    fun unfinishedDownloadsAreNowhere() {
        val half = song("half", harvest, listOf(lantern)).copy(uploadEntity = "e")
        val episode = song("episode", artists = listOf(show))
        val songs = listOf(got(half, 2, "PL9", size = 0), got(episode, 1, size = 0))
        val records = listOf(
            listRecord("PL1", "One", "half"),
            albumRecord("MPRE1", "Glass Harvest", "half"),
            listRecord("OLAK5", "Glass Harvest", "half"),
            showRecord("MPSPshow", "Night Shift", "episode"),
        )
        val kept = OnDownloads(songs, records)
        assertTrue(kept.albums.isEmpty())
        assertTrue(kept.artists.isEmpty())
        assertTrue(kept.playlists.isEmpty())
        assertTrue(kept.podcasts.isEmpty())
        assertTrue(kept.uploads.isEmpty())
        assertTrue(kept.liked(listOf("half", "episode")).isEmpty())
        assertTrue(kept.artistAlbums("UC1").isEmpty())
        assertNull(kept.artist("UC1"))
        for (id in listOf("PL1", "PL9", "MPRE1", "OLAK5", "MPSPshow")) assertNull(id, kept.page(id))
    }

    @Test
    fun aListShowsOnlyItsFinishedSongs() {
        val songs = listOf(got(song("half", harvest), 2, size = 0), got(song("a", harvest), 1))
        val kept = OnDownloads(songs, listOf(listRecord("PL1", "One", "half", "a")))
        assertEquals(listOf("One"), titles(kept.playlists))
        assertEquals(listOf("a"), ids(kept.page("PL1")?.tracks))
        assertEquals(listOf("a"), ids(kept.page("MPRE1")?.tracks))
    }

    @Test
    fun eachNameOnASongIsAnArtist() {
        val kept = OnDownloads(listOf(got(song("duet", artists = listOf(lantern, ferry, Link("Unlinked"))), 1)), emptyList())
        assertEquals(listOf("Tin Lantern", "Moss Ferry"), titles(kept.artists))
        assertEquals(listOf(Target.Artist("UC1"), Target.Artist("UC2")), kept.artists.map { it.target })
        assertTrue(kept.artists.all { it.round && it.kind == ItemKind.Artist })
        assertEquals("Moss Ferry", kept.artist("UC2")?.title)
        assertEquals(listOf("duet"), ids(kept.artist("UC1")?.tracks))
        assertEquals(listOf("duet"), ids(kept.artist("UC2")?.tracks))
    }

    @Test
    fun anArtistHasTheirSongsAndTheAlbumsTheyAreOn() {
        val songs = listOf(
            got(song("a", harvest, listOf(lantern)), 3),
            got(song("b", tide, listOf(ferry)), 2),
            // A guest on one song of the other album.
            got(song("c", tide, listOf(ferry, lantern)), 1),
            got(song("single", artists = listOf(ferry)), 4),
        )
        val kept = OnDownloads(songs, emptyList())
        assertEquals(listOf("a", "c"), ids(kept.artist("UC1")?.tracks))
        assertEquals(listOf("Glass Harvest", "Low Tide Radio"), titles(kept.artistAlbums("UC1")))
        assertEquals(listOf("single", "b", "c"), ids(kept.artist("UC2")?.tracks))
        assertEquals(listOf("Low Tide Radio"), titles(kept.artistAlbums("UC2")))
        assertNull(kept.artist("UC3"))
        assertTrue(kept.artistAlbums("UC3").isEmpty())
    }

    @Test
    fun onlyRecordsMakePlaylists() {
        // Asked for with a list that has no record: no playlist card.
        val kept = OnDownloads(listOf(got(song("a"), 1, "PL9")), emptyList())
        assertTrue(kept.playlists.isEmpty())
    }

    @Test
    fun aPlaylistsCardIsItsRecords() {
        val songs = listOf(got(song("a", harvest).copy(thumbs = listOf(other)), 1))
        val own = listRecord("PL1", "Rainy Window", "a").copy(subtitle = "Sam Example", thumbs = listOf(cover))
        val card = OnDownloads(songs, listOf(own)).playlists.single()
        assertEquals("Rainy Window", card.title)
        assertEquals("Sam Example", card.detail)
        assertEquals(Target.Playlist("PL1"), card.target)
        assertEquals(ItemKind.Playlist, card.kind)
        assertEquals(listOf(cover), card.thumbs)
        // Without a cover of its own: a song's.
        assertEquals(listOf(other), OnDownloads(songs, listOf(listRecord("PL2", "Two", "a"))).playlists.single().thumbs)
    }

    @Test
    fun aPlaylistOfOneAlbumsSongsStaysAPlaylist() {
        val kept = OnDownloads(listOf(got(song("a", harvest), 1)), listOf(listRecord("PL1", "One", "a")))
        assertEquals(listOf("One"), titles(kept.playlists))
        assertEquals(listOf("Glass Harvest"), titles(kept.albums))
    }

    @Test
    fun likedSongsAreNotAPlaylist() {
        val kept = OnDownloads(listOf(got(song("a"), 1)), listOf(listRecord("LM", "Liked Music", "a")))
        assertTrue(kept.playlists.isEmpty())
    }

    @Test
    fun aShowComesFromItsRecordAndItsEpisodes() {
        val songs = listOf(got(song("one"), 3), got(song("two"), 2), got(song("later", show), 1))
        val record = showRecord("MPSPshow", "Night Shift", "two", "one").copy(thumbs = listOf(cover))
        val kept = OnDownloads(songs, listOf(record))
        val card = kept.podcasts.single()
        assertEquals("Night Shift", card.title)
        assertEquals(Target.Playlist("MPSPshow"), card.target)
        assertEquals(ItemKind.Podcast, card.kind)
        assertEquals(listOf(cover), card.thumbs)
        val page = kept.page("MPSPshow")!!
        assertEquals(SavedKind.Podcast, page.kind)
        assertEquals(listOf("two", "one", "later"), ids(page.tracks))
        assertTrue(kept.playlists.isEmpty())
        assertTrue(kept.albums.isEmpty())
    }

    @Test
    fun aShowComesFromEpisodesAlone() {
        // The show is named where the artist or where the album would be.
        val songs = listOf(got(song("one", artists = listOf(show)), 2), got(song("two", show), 1))
        val kept = OnDownloads(songs, emptyList())
        assertEquals(listOf("Night Shift"), titles(kept.podcasts))
        assertEquals(Target.Playlist("MPSPshow"), kept.podcasts.single().target)
        assertEquals("Night Shift", kept.page("MPSPshow")?.title)
        assertEquals(listOf("one", "two"), ids(kept.page("MPSPshow")?.tracks))
        assertTrue(kept.albums.isEmpty())
        assertTrue(kept.artists.isEmpty())
    }

    @Test
    fun uploadsAreTheAccountsOwnSongs() {
        val songs = listOf(got(song("old").copy(uploadEntity = "e1"), 1), got(song("plain"), 2), got(song("new").copy(uploadEntity = "e2"), 3))
        assertEquals(listOf("new", "old"), ids(OnDownloads(songs, emptyList()).uploads))
    }

    @Test
    fun likedSongsOnThePhoneKeepTheOrderTheyWereLikedIn() {
        val songs = listOf(got(song("a"), 3), got(song("b"), 2), got(song("unliked"), 1))
        val kept = OnDownloads(songs, emptyList())
        assertEquals(listOf("b", "a"), ids(kept.liked(listOf("b", "missing", "a"))))
        assertTrue(kept.liked(emptyList()).isEmpty())
    }

    @Test
    fun theLatestDownloadComesFirst() {
        val songs = listOf(
            got(song("a", harvest, listOf(lantern)), 1),
            got(song("b", tide, listOf(ferry)), 5),
            got(song("c", harvest, listOf(lantern)), 9),
        )
        val records = listOf(listRecord("PL1", "Middle", "b"), listRecord("PL2", "Latest", "a", "c"), listRecord("PL3", "Oldest", "a"))
        val kept = OnDownloads(songs, records)
        assertEquals(listOf("Glass Harvest", "Low Tide Radio"), titles(kept.albums))
        assertEquals(listOf("Tin Lantern", "Moss Ferry"), titles(kept.artists))
        assertEquals(listOf("Latest", "Middle", "Oldest"), titles(kept.playlists))
    }

    @Test
    fun aPageIsFoundWithOrWithoutItsPrefix() {
        val songs = listOf(got(song("a"), 3), got(song("c"), 2, "VLPL8"), got(song("b"), 1, "PL9"))
        val kept = OnDownloads(songs, listOf(listRecord("PL1", "One", "a")))
        assertEquals("One", kept.page("PL1")?.title)
        assertEquals("One", kept.page("VLPL1")?.title)
        // Downloaded before there were records: what was asked for with the list.
        assertEquals(listOf("b"), ids(kept.page("PL9")?.tracks))
        assertEquals(listOf("b"), ids(kept.page("VLPL9")?.tracks))
        assertEquals(listOf("c"), ids(kept.page("PL8")?.tracks))
        assertNull(kept.page("PLunknown"))
        assertNull(kept.page("VLPLunknown"))
        assertNull(kept.page("MPREunknown"))
    }

    @Test
    fun whatIsLoadedStays() {
        assertFalse(offlinePart(Load.Ready(1), online = true))
        assertFalse(offlinePart(Load.Ready(1), online = false))
    }

    @Test
    fun withNoNetworkWhatIsNotLoadedShowsTheDownloads() {
        assertTrue(offlinePart(Load.Loading, online = false))
        assertTrue(offlinePart(Load.Failed(R.string.error_offline), online = false))
        assertTrue(offlinePart(Load.Failed(R.string.error_generic), online = false))
        assertTrue(offlinePart(null, online = false))
    }

    @Test
    fun withANetworkOnlyWhatFailedForWantOfOneShowsTheDownloads() {
        assertTrue(offlinePart(Load.Failed(R.string.error_offline), online = true))
        assertFalse(offlinePart(Load.Failed(R.string.error_generic), online = true))
        assertFalse(offlinePart(Load.Loading, online = true))
        assertFalse(offlinePart(null, online = true))
    }

    @Test
    fun anAlbumsCardMakesItsRecord() {
        val card = Card("Glass Harvest", "", listOf(cover), Target.Album("MPRE1"), round = false, kind = ItemKind.Album, detail = "Tin Lantern")
        assertEquals(DownloadedList("MPRE1", SavedKind.Album, "Glass Harvest", "Tin Lantern", listOf(cover)), card.asDownloadedList())
        // With all of its songs known, each once.
        val tracks = listOf(song("a"), song("b"), song("a"))
        assertEquals(listOf("a", "b"), card.asDownloadedList(tracks)?.tracks)
    }

    @Test
    fun aPlaylistsCardMakesItsRecordWithoutThePrefix() {
        assertEquals(listRecord("PL1", "Glass Harvest"), card(Target.Playlist("PL1")).asDownloadedList())
        assertEquals(listRecord("PL1", "Glass Harvest"), card(Target.Playlist("VLPL1")).asDownloadedList())
    }

    @Test
    fun aShowsCardMakesAShowsRecord() {
        assertEquals(showRecord("MPSPshow", "Glass Harvest"), card(Target.Playlist("MPSPshow")).asDownloadedList())
    }

    @Test
    fun otherCardsMakeNoRecord() {
        assertNull(card(Target.Artist("UC1")).asDownloadedList())
        assertNull(card(Target.Song(song("a"))).asDownloadedList())
        // Liked songs has a list of its own.
        assertNull(card(Target.Playlist("LM")).asDownloadedList())
        assertNull(card(Target.Playlist("VLLM")).asDownloadedList(listOf(song("a"))))
    }

    @Test
    fun withNoNetworkEveryTabShowsItsDownloads() {
        val s = shown()
        assertEquals(tabs, s.off)
        assertTrue(s.none.isEmpty())
        assertEquals(listOf("a"), idsIn(s.liked))
        assertEquals(listOf("One"), titlesIn(s.playlists))
        assertEquals(listOf("Glass Harvest"), titlesIn(s.albums))
        assertEquals(listOf("Tin Lantern"), titlesIn(s.artists))
        assertEquals(listOf("Night Shift"), titlesIn(s.podcasts))
        assertEquals(listOf("up"), idsIn(s.uploads))
    }

    @Test
    fun whatFailedForWantOfANetworkShowsTheDownloadsStillOnceThereIsOne() {
        val failed = Load.Failed(R.string.error_offline)
        val remote = RemoteLibrary(liked = failed, playlists = failed, albums = failed, artists = failed, podcasts = failed)
        val s = shown(remote, uploads = failed, online = true)
        assertEquals(tabs, s.off)
        assertTrue(s.none.isEmpty())
        assertEquals(listOf("Glass Harvest"), titlesIn(s.albums))
        assertEquals(listOf("up"), idsIn(s.uploads))
    }

    @Test
    fun withANetworkWhatIsLoadingOrFailedOtherwiseStaysAsItIs() {
        val failed = Load.Failed(R.string.error_generic)
        val remote = RemoteLibrary(liked = failed, albums = failed)
        val s = shown(remote, online = true)
        assertTrue(s.off.isEmpty())
        assertTrue(s.none.isEmpty())
        assertEquals(failed, s.liked)
        assertEquals(failed, s.albums)
        assertEquals(Load.Loading, s.playlists)
        assertEquals(Load.Loading, s.artists)
        assertEquals(Load.Loading, s.podcasts)
        assertNull(s.uploads)
    }

    @Test
    fun aLoadedLibraryStaysWithNoNetwork() {
        val s = shown(loaded, uploads = accountSongs)
        assertTrue(s.off.isEmpty())
        assertTrue(s.none.isEmpty())
        assertEquals(accountSongs, s.liked)
        assertEquals(accountCards, s.playlists)
        assertEquals(accountCards, s.albums)
        assertEquals(accountCards, s.artists)
        assertEquals(accountCards, s.podcasts)
        assertEquals(accountSongs, s.uploads)
    }

    @Test
    fun onlyThePartsThatAreNotLoadedShowTheDownloads() {
        val s = shown(RemoteLibrary(albums = accountCards))
        assertEquals(tabs - LibChip.Albums, s.off)
        assertEquals(accountCards, s.albums)
        assertEquals(listOf("Tin Lantern"), titlesIn(s.artists))
    }

    @Test
    fun withNothingDownloadedEveryTabIsEmptyAndKnownToBe() {
        val s = shown(kept = empty)
        assertEquals(tabs, s.off)
        assertEquals(tabs, s.none)
        assertEquals(emptyList<String>(), idsIn(s.liked))
        assertEquals(emptyList<String>(), titlesIn(s.playlists))
        assertEquals(emptyList<String>(), titlesIn(s.albums))
        assertEquals(emptyList<String>(), idsIn(s.uploads))
    }

    @Test
    fun aTabIsEmptyOnlyForItsOwnKind() {
        val kept = OnDownloads(listOf(got(song("a"), 1)), emptyList())
        // A downloaded song that is liked: Liked songs is listed on the Playlists tab too.
        assertEquals(tabs - LibChip.Songs - LibChip.Playlists, shown(kept = kept).none)
        // Downloads, but none of them liked.
        val s = shown(likedIds = listOf("elsewhere"))
        assertEquals(setOf(LibChip.Songs), s.none)
        assertEquals(emptyList<String>(), idsIn(s.liked))
    }

    @Test
    fun signedOutTheLikesStayThePhonesAndPlaylistsAreTheDownloads() {
        val s = shown(signedIn = false, localLiked = listOf(song("mine")), likedIds = emptyList())
        assertEquals(listOf("mine"), idsIn(s.liked))
        assertFalse(LibChip.Songs in s.off)
        assertFalse(LibChip.Songs in s.none)
        assertTrue(LibChip.Playlists in s.off)
        assertEquals(listOf("One"), titlesIn(s.playlists))
    }

    @Test
    fun signedOutWithANetworkPlaylistsAreNotTheDownloads() {
        val s = shown(signedIn = false, online = true, localLiked = listOf(song("mine")))
        assertFalse(LibChip.Playlists in s.off)
        assertEquals(Load.Loading, s.playlists)
        assertEquals(listOf("mine"), idsIn(s.liked))
    }

    @Test
    fun withNothingLoadedOrDownloadedATabHasNothingToShow() {
        for (chip in tabs) assertTrue(chip.name, nothingOn(chip))
        assertFalse(nothingOn(LibChip.Downloaded))
    }

    @Test
    fun aLoadedTabHasSomethingToShow() {
        for (chip in tabs) assertFalse(chip.name, nothingOn(chip, loaded, uploads = accountSongs))
    }

    @Test
    fun aTabWithDownloadsOfItsKindHasSomethingToShow() {
        for (chip in tabs) assertFalse(chip.name, nothingOn(chip, kept = full, likedIds = listOf("a")))
    }

    @Test
    fun downloadsOfAnotherKindDoNotCount() {
        val kept = OnDownloads(listOf(got(song("a"), 1)), emptyList())
        for (chip in tabs) assertTrue(chip.name, nothingOn(chip, kept = kept))
    }

    @Test
    fun thePlaylistsTabAlsoHasThePhonesPlaylistsAndLikedSongs() {
        assertFalse(nothingOn(LibChip.Playlists, phonePlaylists = true))
        assertFalse(nothingOn(LibChip.Playlists, signedIn = false, phonePlaylists = true))
        assertFalse(nothingOn(LibChip.Playlists, signedIn = false, kept = full))
        val kept = OnDownloads(listOf(got(song("a"), 1)), emptyList())
        assertFalse(nothingOn(LibChip.Playlists, kept = kept, likedIds = listOf("a")))
        // Signed out, the account's likes and lists are not shown.
        assertTrue(nothingOn(LibChip.Playlists, loaded, signedIn = false, kept = kept, likedIds = listOf("a")))
    }

    @Test
    fun signedOutTheSongsTabIsNotLeft() {
        assertFalse(nothingOn(LibChip.Songs, signedIn = false))
    }
}
