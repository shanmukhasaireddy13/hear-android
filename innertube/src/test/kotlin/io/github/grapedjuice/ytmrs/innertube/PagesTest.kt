package io.github.grapedjuice.ytmrs.innertube

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Real answers (trimmed by CaptureTest) in src/test/resources/fixtures, and small inline
// ones trimmed from the same service, the ones the desktop app's parser tests use.

private fun fixture(name: String): JsonElement =
    InnerTube.json.parseToJsonElement(PagesTest::class.java.getResource("/fixtures/$name.json")!!.readText())

private fun json(s: String): JsonElement = InnerTube.json.parseToJsonElement(s)

private const val ALBUM_ROW_JSON = """{"musicResponsiveListItemRenderer":{"flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Alone Again","navigationEndpoint":{"watchEndpoint":{"videoId":"JH398xAYpZA","playlistId":"OLAK5uy_l4UqNJCpAF3kNaV37LHdRc_A07MmVdiSU"}}}]}}},{"musicResponsiveListItemFlexColumnRenderer":{"text":{}}},{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"54M plays"}]}}}],"fixedColumns":[{"musicResponsiveListItemFixedColumnRenderer":{"text":{"runs":[{"text":"4:11"}]}}}],"playlistItemData":{"videoId":"JH398xAYpZA"},"index":{"runs":[{"text":"1"}]}}}"""
private const val PLAYLIST_ROW_JSON = """{"musicResponsiveListItemRenderer":{"flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Universe...","navigationEndpoint":{"watchEndpoint":{"videoId":"F9apex1lPEw"}}}]}}},{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"R3HAB"},{"text":" & "},{"text":"Jason Stephenson"}]}}}],"fixedColumns":[{"musicResponsiveListItemFixedColumnRenderer":{"text":{"runs":[{"text":"1:52"}]}}}],"playlistItemData":{"videoId":"F9apex1lPEw"}}}"""

private const val ARTIST_ROW = """{"musicResponsiveListItemRenderer":{"flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"The Weeknd"}]}}},{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Artist"},{"text":" • "},{"text":"239M monthly audience"}]}}}],"navigationEndpoint":{"browseEndpoint":{"browseId":"UClYV6hHlupm_S_ObS1W-DYw","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_ARTIST"}}}}}}"""

class PagesTest {
    // ------------------------------------------------------------------ kinds, not words

    @Test
    fun searchRowsSayWhatTheyAreWithoutOurWords() {
        val artist = Parse.listCard(json(ARTIST_ROW)["musicResponsiveListItemRenderer"])!!
        assertEquals(ItemKind.Artist, artist.kind)
        assertEquals("239M monthly audience", artist.detail)
        val playlist = Parse.listCard(
            json(
                """{"musicResponsiveListItemRenderer":{"flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Mix"}]}}},{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"YouTube Music"},{"text":" • "},{"text":"84 songs"}]}}}],"navigationEndpoint":{"browseEndpoint":{"browseId":"VLRDCLAK5uy_x","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_PLAYLIST"}}}}}}""",
            )["musicResponsiveListItemRenderer"],
        )!!
        assertEquals(ItemKind.Playlist, playlist.kind)
        assertEquals("YouTube Music • 84 songs", playlist.detail)
        // The old subtitle keeps its English word for callers that still read it.
        @Suppress("DEPRECATION")
        assertEquals("Playlist • YouTube Music • 84 songs", playlist.subtitle)
    }

    @Test
    fun anAlbumCardIsASingleByItsFirstWord() {
        fun card(sub: String) = Parse.twoRow(
            json(
                """{"title":{"runs":[{"text":"X"}]},"subtitle":{"runs":[{"text":"$sub"}]},"navigationEndpoint":{"browseEndpoint":{"browseId":"MPREb_x","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_ALBUM"}}}}}""",
            ),
        )!!
        assertEquals(ItemKind.Single, card("Single • 2024").kind)
        assertEquals(ItemKind.Ep, card("EP • 2024").kind)
        assertEquals(ItemKind.Album, card("Album • 2024").kind)
        assertEquals(ItemKind.Album, card("2024").kind)
    }

    // ------------------------------------------------------------------ album

    @Test
    fun albumHeaderFromTheDesktopFixture() {
        val v = json(
            """{"contents":{"twoColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[{"musicResponsiveHeaderRenderer":{
            "title":{"runs":[{"text":"After Hours"}]},"subtitle":{"runs":[{"text":"Album"},{"text":" • "},{"text":"2020"}]},
            "straplineTextOne":{"runs":[{"text":"The Weeknd","navigationEndpoint":{"browseEndpoint":{"browseId":"UCw"}}}]},
            "buttons":[{"musicPlayButtonRenderer":{"playNavigationEndpoint":{"watchPlaylistEndpoint":{"playlistId":"OLAK5uy_x"}}}},
            {"menuRenderer":{"items":[{"menuNavigationItemRenderer":{"navigationEndpoint":{"watchPlaylistEndpoint":{"playlistId":"RDAMPLOLAK5uy_x"}}}}]}}]}}]}}}}],
            "secondaryContents":{"sectionListRenderer":{"contents":[{"musicShelfRenderer":{"contents":[$ALBUM_ROW_JSON]}}]}}}}}""",
        )
        val a = PageParse.album(v, "MPREb_x")!!
        assertEquals("After Hours", a.title)
        assertEquals(ItemKind.Album, a.kind)
        assertEquals(2020, a.year)
        assertEquals(listOf(Link("The Weeknd", "UCw")), a.artists)
        assertEquals("OLAK5uy_x", a.playlistId)
        assertEquals("RDAMPLOLAK5uy_x", a.mix?.playlistId)
        // The row has no artists or album of its own: the header's fill them in.
        val t = a.tracks.single()
        assertEquals(1, t.trackNr)
        assertEquals("The Weeknd", t.artists[0].name)
        assertEquals(Link("After Hours", "MPREb_x"), t.album)
        assertEquals(251, a.durationSec)
    }

    @Test
    fun aRealAlbumPage() {
        val a = PageParse.album(fixture("album"), "MPREb_7ltM34kr0mH")!!
        assertEquals("After Hours", a.title)
        assertEquals(ItemKind.Album, a.kind)
        assertEquals(2020, a.year)
        assertEquals("The Weeknd", a.artists.single().name)
        assertEquals("UClYV6hHlupm_S_ObS1W-DYw", a.artists.single().id)
        assertTrue(a.thumbs.isNotEmpty())
        assertTrue(a.artistThumbs.isNotEmpty())
        assertTrue(a.description!!.startsWith("After Hours is the fourth studio album"))
        assertTrue(a.playlistId!!.startsWith("OLAK5uy_"))
        assertNotNull(a.shuffle?.params)
        assertTrue(a.mix!!.playlistId!!.startsWith("RDAMPL"))
        assertTrue(a.trackCount >= 3)
        assertEquals(1, a.tracks[0].trackNr)
        assertTrue(a.tracks.all { it.duration != null && it.artists.isNotEmpty() && it.album?.id == "MPREb_7ltM34kr0mH" })
        assertTrue(a.tracks[0].explicit)
        assertEquals(a.tracks.sumOf { it.duration!! }, a.durationSec)
        // "Other versions" and the like are shelves with cards.
        assertTrue(a.more.isNotEmpty())
        assertTrue(a.more.all { it.kind is ShelfKind.Cards })
    }

    @Test
    fun albumFirstSongNumberedZeroShowsAsOne() {
        // Some albums ("Lover") send "0" as the first song's number, then 2, 3...
        val text = PagesTest::class.java.getResource("/fixtures/album.json")!!.readText()
        val one = "\"index\":{\"runs\":[{\"text\":\"1\"}]}"
        assertTrue(one in text)
        val zero = InnerTube.json.parseToJsonElement(text.replaceFirst(one, one.replace("\"1\"", "\"0\"")))
        val a = PageParse.album(zero, "MPREb_7ltM34kr0mH")!!
        assertEquals(listOf(1, 2), a.tracks.take(2).map { it.trackNr })
    }

    // ------------------------------------------------------------------ playlist

    @Test
    fun onlyRadiosAreEndlessMixes() {
        assertTrue(isEndlessMix("RDAMVMJ7p4bzqLvCw"))
        assertTrue(isEndlessMix("RDTMAK5uy_kset8DisdE7LSD4TNjEVvrKRTmG7a56sY"))
        // YouTube Music's own playlists, albums and user playlists have an end.
        assertTrue(!isEndlessMix("RDCLAK5uy_nZiG9ehz_MQoWQxY5yElsLHCcG0tv9PRg"))
        assertTrue(!isEndlessMix("OLAK5uy_l4UqNJCpAF3kNaV37LHdRc_A07MmVdiSU"))
        assertTrue(!isEndlessMix("PLx0sYbCqOb8TBPRdmBHs5Iftvv9TPboYG"))
    }

    @Test
    fun playlistHeaderOwnerCountAndNextPage() {
        val v = json(
            """{"contents":{"twoColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[{"musicResponsiveHeaderRenderer":{
            "title":{"runs":[{"text":"Official Videos"}]},
            "secondSubtitle":{"runs":[{"text":"22M views"},{"text":" • "},{"text":"1,046 tracks"}]},
            "facepile":{"avatarStackViewModel":{"text":{"content":"The Weeknd"},"rendererContext":{"commandContext":{"onTap":{"innertubeCommand":{"browseEndpoint":{"browseId":"UC0"}}}}}}}}}]}}}}],
            "secondaryContents":{"sectionListRenderer":{"contents":[{"musicPlaylistShelfRenderer":{"contents":[$PLAYLIST_ROW_JSON,
            {"continuationItemRenderer":{"continuationEndpoint":{"continuationCommand":{"token":"NEXT"}}}}]}}]}}}}}""",
        )
        val p = PageParse.playlist(v, "VLPLx")!!
        assertEquals("PLx", p.id)
        assertEquals(1046L, p.count)
        assertEquals(listOf(Link("The Weeknd", "UC0")), p.owners)
        assertEquals(1, p.tracks.size)
        assertEquals("NEXT", p.continuation)
        // Unlinked artists stay.
        assertEquals(listOf("R3HAB", "Jason Stephenson"), p.tracks[0].artists.map { it.name })
    }

    @Test
    fun aPlaylistCreatedAMomentAgoIsEmptyNotMissing() {
        val v = json(
            """{"contents":{"twoColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[{"musicResponsiveHeaderRenderer":{"title":{"runs":[{"text":"New"}]}}}]}}}}],
            "secondaryContents":{"sectionListRenderer":{"contents":[{"musicPlaylistShelfRenderer":{}}]}}}}}""",
        )
        val p = PageParse.playlist(v, "PLnew")!!
        assertTrue(p.tracks.isEmpty())
        assertNull(p.continuation)
        assertNull(PageParse.playlist(json("""{"contents":{}}"""), "x"))
    }

    @Test
    fun songCountsInManyLanguages() {
        fun c(vararg runs: String) = PageParse.songCount(json("""{"runs":[${runs.joinToString(",") { """{"text":"$it"}""" }}]}"""))
        assertEquals(1046L, c("22M views", " • ", "1,046 tracks"))
        assertEquals(84L, c("84 songs", " • ", "4 hours, 35 minutes"))
        // Another language: by position, three parts have the count in the middle.
        assertEquals(125L, c("عدد الأغاني: 125"))
        assertEquals(1046L, c("1.046 Titel"))
        assertEquals(39L, c("2,1 Mio. Aufrufe", " • ", "39 Titel", " • ", "2 Stunden"))
        // Thousands grouped by a comma, or by a space that doesn't break.
        assertEquals(1700L, c("1,700 songs"))
        assertEquals(1700L, c("1\u00a0700 titres"))
        assertEquals(1700L, c("1\u202f700 titres"))
    }

    @Test
    fun aRealPlaylistAndItsNextPage() {
        val p = PageParse.playlist(fixture("playlist_big"), "VLRDCLAK5uy_nZiG9ehz_MQoWQxY5yElsLHCcG0tv9PRg")!!
        assertEquals("RDCLAK5uy_nZiG9ehz_MQoWQxY5yElsLHCcG0tv9PRg", p.id)
        assertTrue(p.title.isNotEmpty())
        assertEquals(120L, p.count)
        assertTrue(p.tracks.size >= 3 && p.tracks.all { it.duration != null })
        assertEquals(p.tracks.sumOf { it.duration!! }, p.durationSec)
        assertNotNull(p.continuation)
        assertTrue(p.description == null || p.description!!.isNotEmpty())
        assertTrue(p.owners.isNotEmpty())
        val more = PageParse.playlistMore(fixture("playlist_more"))
        assertTrue(more.tracks.size >= 3)
        // The same two shapes a continuation comes in.
        val shelf = PageParse.playlistMore(
            json("""{"continuationContents":{"musicPlaylistShelfContinuation":{"contents":[$PLAYLIST_ROW_JSON],"continuations":[{"nextContinuationData":{"continuation":"P3"}}]}}}"""),
        )
        assertEquals(1, shelf.tracks.size)
        assertEquals("P3", shelf.continuation)
        val items = PageParse.playlistMore(
            json("""{"onResponseReceivedActions":[{"appendContinuationItemsAction":{"continuationItems":[$PLAYLIST_ROW_JSON,{"continuationItemRenderer":{"continuationEndpoint":{"continuationCommand":{"token":"P4"}}}}]}}]}"""),
        )
        assertEquals("P4", items.continuation)
    }

    @Test
    fun aSongAddedTwiceKeepsBothEntries() {
        // The same video twice in one playlist: one video id, two playlist entry ids.
        fun row(set: String) = PLAYLIST_ROW_JSON.replace("""playlistItemData":{"videoId":"F9apex1lPEw"}""", """playlistItemData":{"playlistSetVideoId":"$set","videoId":"F9apex1lPEw"}""")
        val page = PageParse.playlistMore(
            json("""{"continuationContents":{"musicPlaylistShelfContinuation":{"contents":[${row("AAA1")},${row("BBB2")}]}}}"""),
        )
        assertEquals(listOf("F9apex1lPEw", "F9apex1lPEw"), page.tracks.map { it.id })
        assertEquals(listOf("AAA1", "BBB2"), page.tracks.map { it.setVideoId })
        // A row outside a playlist has none.
        assertNull(Parse.listItem(json(PLAYLIST_ROW_JSON)["musicResponsiveListItemRenderer"])!!.setVideoId)
        // The recorded playlist's rows all carry theirs, each different.
        val real = PageParse.playlist(fixture("playlist"), "VLx")!!.tracks
        assertTrue(real.isNotEmpty() && real.all { it.setVideoId != null })
        assertEquals(real.size, real.map { it.setVideoId }.toSet().size)
        // Kept when a song is saved on the phone.
        val t = page.tracks[1]
        assertEquals("BBB2", TrackJson.decode(TrackJson.encode(t))!!.setVideoId)
    }

    // ------------------------------------------------------------------ artist

    @Test
    fun aRealArtistPage() {
        val a = PageParse.artist(fixture("artist"), "UClYV6hHlupm_S_ObS1W-DYw")!!
        assertEquals("The Weeknd", a.name)
        // The header image: every size, the widest as the full-bleed one.
        assertTrue(a.banner.size >= 2)
        assertEquals(1500, a.banner.last().width)
        assertEquals(a.banner.last().url, a.bannerUrl)
        assertTrue(a.description!!.startsWith("The Weeknd is a multi-platinum"))
        assertEquals(40_400_000L, a.subscribers)
        assertEquals("40.4M", a.subscribersText)
        assertNotNull(a.monthlyAudience)
        // The About section: its view count, under the description.
        assertEquals("38,933,506,696 views", a.views)
        assertEquals("UC0WP5P-ufpRfjbNrmOWwLBQ", a.channelId)
        assertTrue(a.shuffle!!.playlistId!!.startsWith("RDAO"))
        assertTrue(a.radio!!.playlistId!!.startsWith("RDEM"))
        assertEquals("wAEB", a.radio!!.params)
        assertTrue(a.topSongs.size >= 3)
        assertTrue(a.topSongsMore!!.browseId.startsWith("VLOLAK5uy_"))
        assertEquals(a.topSongsMore!!.browseId.removePrefix("VL"), a.play?.playlistId)
        val kinds = a.shelves.map { it.kind }
        assertEquals(
            listOf(ArtistShelfKind.Albums, ArtistShelfKind.Singles, ArtistShelfKind.Videos),
            kinds.take(3),
        )
        assertTrue(ArtistShelfKind.Playlists in kinds && ArtistShelfKind.Artists in kinds)
        val albums = a.shelf(ArtistShelfKind.Albums)!!
        assertTrue(albums.more!!.browseId.startsWith("MPAD"))
        assertEquals("MUSIC_PAGE_TYPE_ARTIST_DISCOGRAPHY", albums.more!!.pageType)
        assertTrue(albums.cards.all { it.target is Target.Album && it.links.isNotEmpty() })
        assertTrue(a.shelf(ArtistShelfKind.Singles)!!.more!!.params != albums.more!!.params)
        assertTrue(a.shelf(ArtistShelfKind.Artists)!!.cards.all { it.round })
        assertTrue(a.shelf(ArtistShelfKind.Videos)!!.cards.all { it.kind == ItemKind.Video })
    }

    @Test
    fun releasesShelvesArePagedAsAGrid() {
        fun card(id: String) =
            """{"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"$id"}]},"navigationEndpoint":{"browseEndpoint":{"browseId":"$id","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_ALBUM"}}}}}}"""
        fun sections(inner: String) =
            json("""{"contents":{"singleColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[$inner]}}}}]}}}""")
        val first = PageParse.releases(
            sections("""{"gridRenderer":{"items":[${card("MPREbSECOND")},${card("MPREbSECOND")}],"continuations":[{"nextContinuationData":{"continuation":"PAGE2"}}]}}"""),
            Link("Artist", "UCa"),
        )
        // Each album once, the artist filled in.
        assertEquals(listOf("MPREbSECOND"), first.cards.map { (it.target as Target.Album).id })
        assertEquals("UCa", first.cards[0].links[0].id)
        assertEquals("PAGE2", first.continuation)
        // A grid continuation, and the items appended in place.
        val grid = PageParse.releases(json("""{"continuationContents":{"gridContinuation":{"items":[${card("MPREbTHIRD")}]}}}"""), null)
        assertEquals(1, grid.cards.size)
        assertNull(grid.continuation)
        val appended = PageParse.releases(
            json("""{"onResponseReceivedActions":[{"appendContinuationItemsAction":{"continuationItems":[${card("MPREbFOUR")},{"continuationItemRenderer":{"continuationEndpoint":{"continuationCommand":{"token":"PAGE5"}}}}]}}]}"""),
            null,
        )
        assertEquals("PAGE5", appended.continuation)
        // No grid: the carousels it falls back to.
        val carousel = PageParse.releases(sections("""{"musicCarouselShelfRenderer":{"contents":[${card("MPREbC")}]}}"""), null)
        assertEquals(1, carousel.cards.size)
    }

    @Test
    fun aRealReleasesPage() {
        val page = PageParse.releases(fixture("artist_releases"), null)
        assertTrue(page.cards.size >= 3 && page.cards.all { it.target is Target.Album })
    }

    @Test
    fun releaseParamsTellAlbumsFromSingles() {
        val artist = PageParse.artist(fixture("artist"), "x")!!
        assertEquals(ArtistShelfKind.Albums, artist.shelves[0].kind)
        assertEquals(ArtistShelfKind.Singles, artist.shelves[1].kind)
    }

    private fun sections(inner: String, header: String = "{}") =
        """{"header":$header,"contents":{"singleColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[$inner]}}}}]}}}"""

    @Test
    fun theArtistsSongsFromYourLibraryAreAShelfOfTheirOwn() {
        fun song(id: String) = """{"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"Song $id"}]},"navigationEndpoint":{"watchEndpoint":{"videoId":"$id"}}}}"""
        fun shelf(title: String, cards: String) =
            """{"musicCarouselShelfRenderer":{"header":{"musicCarouselShelfBasicHeaderRenderer":{"title":{"runs":[$title]}}},"contents":[$cards]}}"""
        // An album saved there comes among the songs: first, it doesn't make the shelf one of their releases.
        val album = """{"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"Record"}]},"navigationEndpoint":{"browseEndpoint":{"browseId":"MPREb_1","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_ALBUM"}}}}}}"""
        // Known by where its title leads, whatever the language.
        val mine = """{"text":"Aus deiner Mediathek","navigationEndpoint":{"browseEndpoint":{"browseId":"MPLAUCa","params":"ggMCCAI%3D"}}}"""
        val header = """{"musicImmersiveHeaderRenderer":{"title":{"runs":[{"text":"Ann"}]}}}"""
        val a = PageParse.artist(json(sections("${shelf("""{"text":"Videos"}""", song("v"))},${shelf(mine, "$album,${song("a")},${song("b")}")}", header)), "UCa")!!
        assertEquals(listOf(ArtistShelfKind.Videos, ArtistShelfKind.Library), a.shelves.map { it.kind })
        val shelf = a.shelf(ArtistShelfKind.Library)!!
        assertEquals("Aus deiner Mediathek", shelf.title)
        assertEquals(Target.Album("MPREb_1"), shelf.cards.first().target)
        assertEquals(listOf("a", "b"), shelf.cards.drop(1).map { (it.target as Target.Song).track.id })
        assertEquals("MPLAUCa", shelf.more?.browseId)
        // Signed out there is none.
        assertNull(PageParse.artist(fixture("artist"), "x")!!.shelf(ArtistShelfKind.Library))
    }

    @Test
    fun allOfAnArtistsSongsInTheLibraryAreReadAsAPlaylist() {
        fun row(id: String) =
            """{"musicResponsiveListItemRenderer":{"flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Song $id","navigationEndpoint":{"watchEndpoint":{"videoId":"$id"}}}]}}}],"fixedColumns":[{"musicResponsiveListItemFixedColumnRenderer":{"text":{"runs":[{"text":"3:45"}]}}}]}}"""
        val shuffle = """{"musicResponsiveListItemRenderer":{"flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Shuffle all"}]}}}],"navigationEndpoint":{"watchPlaylistEndpoint":{"playlistId":"MLCT"}}}}"""
        val next = """"continuations":[{"nextContinuationData":{"continuation":"PAGE2"}}]"""
        val header = """{"musicHeaderRenderer":{"title":{"runs":[{"text":"Ann"}]}}}"""
        val asked = mutableListOf<JsonElement>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val answer = if (req.url.encodedPath == "/") {
                "\"INNERTUBE_CONTEXT_GL\":\"US\",\"VISITOR_DATA\":\"VIS\",\"INNERTUBE_CLIENT_VERSION\":\"1.20260101.00.00\""
            } else {
                val body = json(Buffer().also { req.body!!.writeTo(it) }.readUtf8())
                asked += body
                if (body["continuation"].str == "PAGE2") """{"continuationContents":{"musicShelfContinuation":{"contents":[${row("c")}]}}}"""
                else sections("""{"musicShelfRenderer":{"contents":[$shuffle,${row("a")},${row("b")}],$next}}""", header)
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("").body(answer.toResponseBody("text/plain".toMediaType())).build()
        }.build()
        val api = InnerTube(client)
        // Only an account has a library.
        assertFailsWith<NotSignedIn> { runBlocking { api.playlist("MPLAUCa") } }
        assertTrue(asked.isEmpty())
        api.account = Session("SAPISID=abc123", visitorData = "V")
        val first = runBlocking { api.playlistStart("MPLAUCa") }
        // How many there are isn't known from the first page: taken for all of them, it would cut the list short.
        assertNull(first.count)
        val p = runBlocking { api.playlist("MPLAUCa") }
        // Asked for by its own id, not as a "VL" playlist.
        assertEquals("MPLAUCa", asked[0]["browseId"].str)
        assertEquals("MPLAUCa", p.id)
        assertEquals("Ann", p.title)
        assertEquals(listOf(Link("Ann", "UCa")), p.owners)
        assertEquals(listOf("a", "b", "c"), p.tracks.map { it.id })
        assertEquals(3L, p.count)
        assertEquals(675, p.durationSec)
        assertTrue(!p.owned)
        // None there: an empty list. No page at all is an error.
        assertEquals(0L, PageParse.libraryArtist(json(sections("", header)), "MPLAUCa")?.count)
        assertNull(PageParse.libraryArtist(json("{}"), "MPLAUCa"))
    }

    // ------------------------------------------------------------------ up next

    @Test
    fun aSongsPageHasItsQueueAutoplayAndTabs() {
        val n = PageParse.upNext(fixture("next"))
        assertEquals("JhulBGMA7G4", n.tracks[0].id)
        assertEquals(0, n.selected)
        assertEquals("Daft Punk", n.tracks[0].artists[0].name)
        assertEquals(227, n.tracks[0].duration)
        assertTrue(n.lyricsId!!.startsWith("MPLY"))
        assertTrue(n.relatedId!!.startsWith("MPTR"))
        // The song alone: what plays next is its autoplay radio.
        assertEquals("RDAMVMJhulBGMA7G4", n.autoplay?.playlistId)
        assertTrue(n.autoplay!!.params!!.isNotEmpty())
        assertNull(n.continuation)
        assertEquals(false, n.radio)
    }

    @Test
    fun aRadioContinuesPageAfterPage() {
        val n = PageParse.upNext(fixture("next_radio"))
        assertTrue(n.radio)
        assertEquals("RDAMVMJhulBGMA7G4", n.playlistId)
        assertTrue(n.tracks.size >= 3)
        assertNotNull(n.continuation)
        val more = PageParse.upNextMore(fixture("next_more"))
        assertTrue(more.tracks.size >= 3)
        assertNotNull(more.continuation)
    }

    @Test
    fun anAlbumsQueueIsItsOwnSongs() {
        val n = PageParse.upNext(fixture("next_album"))
        assertTrue(n.playlistId!!.startsWith("OLAK5uy_"))
        assertEquals(false, n.radio)
        assertTrue(n.tracks.size >= 3)
        assertNull(n.continuation)
    }

    // ------------------------------------------------------------------ lyrics tab

    @Test
    fun theLyricsTabIsPlainTextWithItsSource() {
        val (text, source) = PageParse.lyricsTab(fixture("lyrics"))!!
        assertTrue(text.startsWith("Steam rice, rinse rice\nPeel rice, chills figs"))
        assertTrue('\r' !in text)
        assertEquals("Source: LyricFind", source)
        assertNull(PageParse.lyricsTab(json("""{"contents":{"sectionListRenderer":{"contents":[]}}}""")))
    }

    // ------------------------------------------------------------------ browse pages

    @Test
    fun moodsAndGenresAreReadWithTheirCategories() {
        val button = { name: String, params: String ->
            """{"musicNavigationButtonRenderer":{"buttonText":{"runs":[{"text":"$name"}]},"solid":{"leftStripeColor":4288988671},"clickCommand":{"browseEndpoint":{"browseId":"FEmusic_moods_and_genres_category","params":"$params"}}}}"""
        }
        fun grid(title: String, vararg items: String) =
            """{"gridRenderer":{"header":{"gridHeaderRenderer":{"title":{"runs":[{"text":"$title"}]}}},"items":[${items.joinToString(",")}]}}"""
        val v = json(
            """{"contents":{"singleColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[
            ${grid("Moods & moments", button("Chill", "p1"), button("Focus", "p2"))},${grid("Genres", button("Rock", "p3"))},${grid("Empty")}]}}}}]}}}""",
        )
        val groups = PageParse.moods(v)
        assertEquals(listOf("Moods & moments", "Genres"), groups.map { it.title })
        assertEquals(Mood("Focus", "p2", 0xFFA4C5FFL), groups[0].moods[1])
        val page = PageParse.browsePage(
            json(
                """{"header":{"musicHeaderRenderer":{"title":{"runs":[{"text":"Chill"}]}}},"contents":{"singleColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[
                {"musicCarouselShelfRenderer":{"header":{"musicCarouselShelfBasicHeaderRenderer":{"title":{"runs":[{"text":"Coffee shop blends"}]}}},
                "contents":[{"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"Mellow"}]},"navigationEndpoint":{"browseEndpoint":{"browseId":"VLRDCLAK5uy_x","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_PLAYLIST"}}}}}}]}}]}}}}]}}}""",
            ),
        )
        assertEquals("Chill", page.title)
        assertEquals("Coffee shop blends", page.shelves.single().title)
    }

    @Test
    fun realMoodsAndAMoodPage() {
        val groups = PageParse.moods(fixture("moods"))
        assertEquals(2, groups.size)
        assertTrue(groups.all { g -> g.moods.size >= 3 && g.moods.all { it.params.isNotEmpty() && it.color > 0xFF000000L } })
        val page = PageParse.browsePage(fixture("mood"))
        assertEquals("Chill", page.title)
        assertTrue(page.shelves.size >= 3)
        assertTrue(page.shelves.all { it.title.isNotEmpty() && it.kind is ShelfKind.Cards })
        // A shelf's title links to its own category page.
        assertTrue(page.shelves.all { it.more?.params != null })
    }

    @Test
    fun chartsSortTheirShelves() {
        val song = """{"musicResponsiveListItemRenderer":{"flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Hit","navigationEndpoint":{"watchEndpoint":{"videoId":"vid1"}}}]}}},{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Someone"}]}}}],"playlistItemData":{"videoId":"vid1"}}}"""
        val v = json(
            """{"contents":{"singleColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[
            {"musicCarouselShelfRenderer":{"contents":[$song,$ARTIST_ROW,
            {"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"Top 100"}]},"navigationEndpoint":{"watchPlaylistEndpoint":{"playlistId":"PLtop"}}}}]}}]}}}}]}}}""",
        )
        val c = PageParse.charts(v)
        assertEquals(listOf("vid1"), c.top.map { it.id })
        assertEquals(listOf(Target.Artist("UClYV6hHlupm_S_ObS1W-DYw")), c.artists.map { it.target })
        assertEquals(listOf(Target.Playlist("PLtop")), c.playlists.map { it.target })
    }

    @Test
    fun realCharts() {
        val c = PageParse.charts(fixture("charts"))
        assertTrue(c.playlists.isNotEmpty() && c.playlists.all { it.kind == ItemKind.Playlist })
        assertTrue(c.artists.isNotEmpty() && c.artists.all { it.round })
        assertTrue(c.albums.isNotEmpty() && c.albums.all { it.target is Target.Album })
        // Another country's page has no songs shelf: no songs, not a failure.
        assertTrue(PageParse.charts(fixture("charts_de")).artists.isNotEmpty())
    }

    @Test
    fun realNewReleases() {
        val page = PageParse.gridPage(fixture("new_releases"))
        assertTrue(page.cards.size >= 3 && page.cards.all { it.target is Target.Album })
    }

    // ------------------------------------------------------------------ search filters

    @Test
    fun filteredSearchPagesCarryTheirCardsAndToken() {
        val artists = Parse.cardRows(fixture("search_artists"))
        assertTrue(artists.isNotEmpty() && artists.all { it.kind == ItemKind.Artist && it.round })
        assertEquals("The Weeknd", artists[0].title)
        val albums = Parse.cardRows(fixture("search_albums"))
        assertTrue(albums.isNotEmpty() && albums.all { it.target is Target.Album && it.kind in setOf(ItemKind.Album, ItemKind.Single, ItemKind.Ep) })
        val playlists = Parse.cardRows(fixture("search_playlists"))
        assertTrue(playlists.isNotEmpty() && playlists.all { it.kind == ItemKind.Playlist })
        val videos = Parse.trackPage(fixture("search_videos"))
        assertTrue(videos.tracks.isNotEmpty() && videos.tracks.all { it.video })
        val songs = Parse.trackPage(fixture("search_songs"))
        assertTrue(songs.tracks.size >= 3 && songs.tracks.none { it.video })
        val more = Parse.trackPage(fixture("search_songs_more"))
        assertTrue(more.tracks.isNotEmpty())
    }

    @Test
    fun theRadioStopsAtItsPageCap() {
        assertEquals(5, InnerTube.MAX_RADIO_PAGES)
    }

    @Test
    fun aPlaylistPageKeepsOnlySongsNotShownYet() {
        val seen = HashSet<String>()
        val first = listOf(Track("a", "A"), Track("b", "B"))
        assertEquals(first, PlaylistPaging.fresh(first, seen))
        // The next page starts over from the top and then brings one new song.
        val again = listOf(Track("a", "A"), Track("b", "B"), Track("c", "C"))
        assertEquals(listOf(Track("c", "C")), PlaylistPaging.fresh(again, seen))
        // A page with nothing new is empty, which ends the paging.
        assertTrue(PlaylistPaging.fresh(again, seen).isEmpty())
        assertEquals(setOf("a", "b", "c"), seen)
    }

    @Test
    fun aSongTwiceOnOnePageShowsOnce() {
        val seen = HashSet<String>()
        assertEquals(listOf("a", "b"), PlaylistPaging.fresh(listOf(Track("a", "A"), Track("b", "B"), Track("a", "A")), seen).map { it.id })
    }

    @Test
    fun aSongAddedTwiceOnPurposeShowsTwice() {
        val seen = HashSet<String>()
        val page = listOf(Track("a", "A", setVideoId = "s1"), Track("b", "B", setVideoId = "s2"), Track("a", "A", setVideoId = "s3"))
        assertEquals(listOf("s1", "s2", "s3"), PlaylistPaging.fresh(page, seen).map { it.setVideoId })
        // The same rows again (a page from the top) still add nothing.
        assertTrue(PlaylistPaging.fresh(page, seen).isEmpty())
    }
}
