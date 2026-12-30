package io.github.grapedjuice.ytmrs.innertube

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import java.io.IOException
import java.util.Collections
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val UPLOAD_ARTIST = "FEmusic_library_privately_owned_artist_detaila_po_CJD2uP34k9CPgQESBWthZWRl"
private const val UPLOAD_ALBUM = "FEmusic_library_privately_owned_release_detailb_po_CJD2uP34k9CPgQESEHN0YXJkdXN0IGluIGJsdWU"

private fun parse(s: String): JsonElement = InnerTube.json.parseToJsonElement(s)

private fun opens(id: String, type: String) =
    """{"browseEndpoint":{"browseId":"$id","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"$type"}}}}"""

private fun watch(id: String, type: String = "MUSIC_VIDEO_TYPE_ATV") =
    """{"watchEndpoint":{"videoId":"$id","watchEndpointMusicSupportedConfigs":{"watchEndpointMusicConfig":{"musicVideoType":"$type"}}}}"""

private fun run(text: String, nav: String? = null) =
    if (nav == null) """{"text":"$text"}""" else """{"text":"$text","navigationEndpoint":$nav}"""

private val DOT = run(" • ")

private fun col(vararg runs: String) = """{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[${runs.joinToString(",")}]}}}"""

/** A row that opens a page. */
private fun pageRow(title: String, id: String, type: String, vararg detail: String) =
    """{"musicResponsiveListItemRenderer":{"navigationEndpoint":${opens(id, type)},"flexColumns":[${col(run(title))},${col(*detail)}]}}"""

/** A row that plays. */
private fun songRow(id: String, title: String, vararg detail: String) =
    """{"musicResponsiveListItemRenderer":{"playlistItemData":{"videoId":"$id"},"flexColumns":[${col(run(title, watch(id)))},${col(*detail)}]}}"""

private fun section(item: String) = """{"itemSectionRenderer":{"contents":[$item]}}"""

private fun tabbed(vararg sections: String) =
    """{"contents":{"tabbedSearchResultsRenderer":{"tabs":[{"tabRenderer":{"selected":true,"content":{"sectionListRenderer":{"contents":[${sections.joinToString(",")}]}}}}]}}}"""

private fun shelf(vararg rows: String) = """{"musicShelfRenderer":{"contents":[${rows.joinToString(",")}]}}"""

private fun card(title: String, subtitle: String, onTap: String? = null, titleNav: String? = null) =
    """{"musicCardShelfRenderer":{"title":{"runs":[${run(title, titleNav)}]},"subtitle":{"runs":[$subtitle]}${if (onTap == null) "" else ""","onTap":$onTap"""}}}"""

class SearchTest {
    private val podcastsBefore = Podcasts.shown

    @AfterTest
    fun restore() {
        Podcasts.shown = podcastsBefore
    }

    private val floydArtist = run("Pink Floyd", opens("UCfloyd", "MUSIC_PAGE_TYPE_ARTIST"))

    @Test
    fun pastSearchesComeWithTheirRemoveToken() {
        val past = """{"historySuggestionRenderer":{"suggestion":{"runs":[{"text":"lo","bold":true},{"text":"fi beats"}]},
            "serviceEndpoint":{"feedbackEndpoint":{"feedbackToken":"tok"}}}}"""
        val other = """{"searchSuggestionRenderer":{"suggestion":{"runs":[{"text":"lo"},{"text":"ve songs"}]}}}"""
        val old = parse("""{"contents":[{"searchSuggestionsSectionRenderer":{"contents":[$past,$other]}},{"searchSuggestionsSectionRenderer":{"contents":[]}}]}""")
        val new = parse("""{"contents":[{"sectionListRenderer":{"contents":[{"musicShelfRenderer":{"contents":[$past,$other]}}]}}]}""")
        val expected = listOf(Suggestion("lofi beats", "tok"), Suggestion("love songs"))
        assertEquals(expected, Parse.suggestions(old))
        assertEquals(expected, Parse.suggestions(new))
    }

    @Test
    fun suggestionsInTheNewLayoutOfferWhatTheyMean() {
        val term = """{"searchSuggestionRenderer":{"suggestion":{"runs":[{"text":"daft punk"}]}}}"""
        val artist = pageRow("Daft Punk", "UCdaft", "MUSIC_PAGE_TYPE_ARTIST", run("65.2M monthly audience"))
        val album = pageRow("Discovery", "MPREb_discovery", "MUSIC_PAGE_TYPE_ALBUM", run("Album"), DOT, run("2001"))
        val song = songRow("JhulBGMA7G4", "One More Time", run("Song"), DOT, run("Daft Punk", opens("UCdaft", "MUSIC_PAGE_TYPE_ARTIST")))
        val v = parse("""{"contents":[{"sectionListRenderer":{"contents":[{"musicShelfRenderer":{"contents":[$term,$artist,$song,$album]}}]}}]}""")
        assertEquals(listOf(Suggestion("daft punk")), Parse.suggestions(v))
        val hits = Parse.suggestedHits(v)
        assertEquals(listOf("Daft Punk", "One More Time", "Discovery"), hits.map { it.title })
        assertEquals("Daft Punk", (hits[1].target as Target.Song).track.artistLine)
    }

    @Test
    fun aSearchLeadsWithItsSpellingAndTopResult() {
        fun answer(card: String) = parse(
            tabbed(
                section("""{"showingResultsForRenderer":{"correctedQuery":{"runs":[{"text":"dark side of the "},{"text":"moon","italics":true}]}}}"""),
                card,
                section("""{"musicResponsiveListItemRenderer":{}}"""),
            ),
        )
        // An album opens.
        val lead = Parse.lead(
            answer(card("The Dark Side of the Moon", "${run("Album")},$DOT,$floydArtist,$DOT,${run("1973")}", titleNav = opens("MPREb_dsotm", "MUSIC_PAGE_TYPE_ALBUM"))),
        )
        assertEquals(Spelling.ShowingFor("dark side of the moon"), lead.spelling)
        val top = lead.top!!
        assertEquals("The Dark Side of the Moon", top.title)
        assertEquals("Pink Floyd • 1973", top.detail)
        assertEquals(ItemKind.Album, top.kind)
        assertEquals(Target.Album("MPREb_dsotm"), top.target)
        assertEquals(listOf(Link("Pink Floyd", "UCfloyd")), top.links)
        // A song plays; its artists and length are in its subtitle.
        val song = Parse.lead(answer(card("Money", "${run("Song")},$DOT,$floydArtist,$DOT,${run("6:23")}", titleNav = watch("vid")))).top!!
        val t = (song.target as Target.Song).track
        assertEquals("vid", t.id)
        assertEquals(383, t.duration)
        assertEquals("Pink Floyd", t.artistLine)
        assertFalse(t.video)
        assertEquals(ItemKind.Song, song.kind)
        assertEquals("Pink Floyd • 6:23", song.detail)
        // An answer with neither says nothing.
        val none = Parse.lead(parse(tabbed(shelf())))
        assertNull(none.top)
        assertNull(none.spelling)
    }

    @Test
    fun theTopResultOpensFromItsCardWhenItsTitleHasNoLink() {
        val top = Parse.lead(
            parse(tabbed(card("Pink Floyd", "${run("Artist")},$DOT,${run("40M monthly audience")}", onTap = opens("UCfloyd", "MUSIC_PAGE_TYPE_ARTIST")))),
        ).top!!
        assertTrue(top.round)
        assertEquals(Target.Artist("UCfloyd"), top.target)
        assertEquals(ItemKind.Artist, top.kind)
        assertEquals("40M monthly audience", top.detail)
    }

    @Test
    fun theTopResultsLineLosesTheKindWordInAnyLanguage() {
        fun top(subtitle: String) = Parse.lead(parse(tabbed(card("X", subtitle, onTap = opens("MPREb_x", "MUSIC_PAGE_TYPE_ALBUM"))))).top!!
        assertEquals("", top(run("アルバム")).detail)
        assertEquals("Pink Floyd • 1973", top("${run("アルバム")},$DOT,$floydArtist,$DOT,${run("1973")}").detail)
        // A linked name first is no kind word.
        assertEquals("Pink Floyd • 1973", top("$floydArtist,$DOT,${run("1973")}").detail)
        // A single is still told by its word.
        assertEquals(ItemKind.Single, top("${run("Single")},$DOT,${run("2023")}").kind)
    }

    @Test
    fun aSearchAnswerShelvesItsArtistsAlbumsAndPlaylists() {
        fun row(title: String, kind: String, id: String, type: String) = section(pageRow(title, id, type, run(kind), DOT, run("more")))
        val lead = Parse.lead(
            parse(
                tabbed(
                    section(songRow("vid", "Song", run("Song"))),
                    row("GNX", "Album", "MPREb_gnx", "MUSIC_PAGE_TYPE_ALBUM"),
                    row("SZA", "Artist", "UCsza", "MUSIC_PAGE_TYPE_ARTIST"),
                    row("Fan", "Profile", "UCfan", "MUSIC_PAGE_TYPE_USER_CHANNEL"),
                    row("luther", "Single", "MPREb_luther", "MUSIC_PAGE_TYPE_ALBUM"),
                    row("A Book", "Audiobook", "MPREb_book", "MUSIC_PAGE_TYPE_AUDIOBOOK"),
                    row("Presenting", "Playlist", "VLRDCLAK", "MUSIC_PAGE_TYPE_PLAYLIST"),
                    row("A Show", "Podcast", "MPSPPL1", "MUSIC_PAGE_TYPE_PODCAST_SHOW_DETAIL_PAGE"),
                    row("J. Cole", "Artist", "UCcole", "MUSIC_PAGE_TYPE_ARTIST"),
                ),
            ),
        )
        assertEquals(listOf("SZA", "J. Cole"), lead.artists.map { it.title })
        assertEquals(listOf("GNX", "luther", "A Book"), lead.albums.map { it.title })
        assertEquals(listOf("Presenting"), lead.playlists.map { it.title })
        assertEquals(Target.Playlist("RDCLAK"), lead.playlists[0].target)
        assertEquals(Target.Album("MPREb_book"), lead.albums[2].target)
        assertNull(lead.top)
    }

    @Test
    fun aRealAnswerToNewJeans() {
        val v = parse(SearchTest::class.java.getResource("/fixtures/search_lead.json")!!.readText())
        val lead = Parse.lead(v, podcasts = false)
        val top = lead.top!!
        assertEquals("NewJeans", top.title)
        assertEquals(Target.Artist("UCxOqS3cYg4FaHbobICo7nFQ"), top.target)
        assertTrue(top.round)
        assertEquals(ItemKind.Artist, top.kind)
        assertEquals("69M monthly audience", top.detail)
        assertNull(lead.spelling)
        assertTrue(lead.artists.isEmpty())
        assertEquals(listOf("MPREb_HX4JPKKRWzI", "MPREb_ZSQy8dYfKsv", "MPREb_BMEbDUpt7mI"), lead.albums.map { (it.target as Target.Album).id })
        assertEquals(listOf(ItemKind.Ep, ItemKind.Single, ItemKind.Album), lead.albums.map { it.kind })
        assertEquals(
            listOf(
                "RDCLAK5uy_mEWBeziQVuUMly1swT96vfGMzDmF6M1XM",
                "PLexamplelisteners0000000000000001",
                "PLexample0002",
                "PLexample0003",
                "RDCLAK5uy_miD17xJM-5x1_5HaIJj44QMdIa0jJAp0E",
                "RDCLAK5uy_kK9A4jidvadHw-EFO4CndFMNE0QRmLLRs",
            ),
            lead.playlists.map { (it.target as Target.Playlist).id },
        )
        // Shows have no shelf, shown or not.
        assertEquals(lead.playlists, Parse.lead(v, podcasts = true).playlists)
    }

    @Test
    fun withPodcastsOffAShowOrEpisodeIsNoTopResult() {
        val show = card("Radiolab", run("Podcast"), onTap = opens("MPSPPL1", "MUSIC_PAGE_TYPE_PODCAST_SHOW_DETAIL_PAGE"))
        val episode = card(
            "The Buried Bodies Case",
            "${run("Episode")},$DOT,${run("Radiolab", opens("MPSPPL1", "MUSIC_PAGE_TYPE_PODCAST_SHOW_DETAIL_PAGE"))}",
            titleNav = watch("ep", "MUSIC_VIDEO_TYPE_PODCAST_EPISODE"),
        )
        Podcasts.shown = false
        assertNull(Parse.lead(parse(tabbed(show))).top)
        assertNull(Parse.lead(parse(tabbed(episode))).top)
        Podcasts.shown = true
        assertEquals(ItemKind.Podcast, Parse.lead(parse(tabbed(show))).top?.kind)
        val top = Parse.lead(parse(tabbed(episode))).top!!
        assertEquals(ItemKind.Episode, top.kind)
        assertEquals("Radiolab", (top.target as Target.Song).track.artistLine)
        assertEquals("Radiolab", top.detail)
    }

    @Test
    fun anEpisodeOnTopKeepsItsDate() {
        val show = run("Radiolab", opens("MPSPPL1", "MUSIC_PAGE_TYPE_PODCAST_SHOW_DETAIL_PAGE"))
        fun detail(vararg line: String) =
            Parse.lead(parse(tabbed(card("X", line.joinToString(","), titleNav = watch("ep", "MUSIC_VIDEO_TYPE_PODCAST_EPISODE")))), podcasts = true).top!!.detail
        assertEquals("Aug 19 • Radiolab", detail(run("Aug 19"), DOT, show))
        assertEquals("Aug 19 • Radiolab", detail(run("Episode"), DOT, run("Aug 19"), DOT, show))
        assertEquals("8月19日 • Radiolab", detail(run("8月19日"), DOT, show))
        assertEquals("Radiolab", detail(run("エピソード"), DOT, show))
    }

    @Test
    fun aNameIsToldWhateverItsSpacesAndPunctuation() {
        fun artist(name: String) = Card(name, "", emptyList(), Target.Artist("UC"), round = true)
        val song = Track("vid", "Other")
        fun top(query: String, name: String) =
            SearchResults(query, listOf(song), emptyList(), listOf(artist(name)), emptyList(), emptyList()).top?.title
        assertEquals("NewJeans", top("new jeans", "NewJeans"))
        assertEquals("AC/DC", top("acdc", "AC/DC"))
        assertEquals("!!!", top(" !!! ", "!!!"))
        assertEquals("Other", top("!!", "!!!"))
        assertEquals("Other", top("new", "NewJeans"))
    }

    @Test
    fun aTopResultOrListenersPlaylistsAloneAreResults() {
        val empty = SearchResults("q", emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        val card = Card("X", "", emptyList(), Target.Playlist("PL"), round = false)
        assertTrue(empty.isEmpty)
        assertFalse(empty.copy(lead = card).isEmpty)
        assertFalse(empty.copy(community = listOf(card)).isEmpty)
        assertEquals(card, empty.copy(lead = card).top)
    }

    private fun uploadsSearch(): String {
        val artist = """{"musicResponsiveListItemRenderer":{"flexColumns":[${col(run("Kaede"))},{"musicResponsiveListItemFlexColumnRenderer":{"text":{}}}],
            "navigationEndpoint":${opens(UPLOAD_ARTIST, "MUSIC_PAGE_TYPE_ARTIST")}}}"""
        val by = run("Kaede", opens(UPLOAD_ARTIST, "MUSIC_PAGE_TYPE_UNKNOWN"))
        val album = pageRow("Stardust in Blue", UPLOAD_ALBUM, "MUSIC_PAGE_TYPE_ALBUM", run("Album"), DOT, by)
        val delete = """{"menuNavigationItemRenderer":{"navigationEndpoint":{"confirmDialogEndpoint":{"content":{"confirmDialogRenderer":{"confirmButton":{"buttonRenderer":{"command":{"musicDeletePrivatelyOwnedEntityCommand":{"entityId":"ENT"}}}}}}}}}}"""
        val song = """{"musicResponsiveListItemRenderer":{"playlistItemData":{"videoId":"pQlgsq6hpWE"},"menu":{"menuRenderer":{"items":[$delete]}},
            "flexColumns":[${col(run("Farewell", watch("pQlgsq6hpWE", "MUSIC_VIDEO_TYPE_PRIVATELY_OWNED_TRACK")))},
            ${col(by, DOT, run("Stardust in Blue", opens(UPLOAD_ALBUM, "MUSIC_PAGE_TYPE_ALBUM")))}]}}"""
        return """{"contents":{"tabbedSearchResultsRenderer":{"tabs":[
            {"tabRenderer":{"title":"YT Music","selected":false}},
            {"tabRenderer":{"title":"Uploads","selected":true,"content":{"sectionListRenderer":{"contents":[${shelf(artist, album, song)}]}}}}]}}}"""
    }

    @Test
    fun anUploadsSearchFindsYourSongsAlbumsAndArtists() {
        val r = Parse.scoped(parse(uploadsSearch()), "kaede", SearchScope.Uploads)
        assertEquals(SearchScope.Uploads, r.scope)
        assertNull(r.lead)
        assertNull(r.spelling)
        assertEquals(listOf(Target.Artist(UPLOAD_ARTIST)), r.artists.map { it.target })
        assertEquals(ItemKind.Artist, r.artists[0].kind)
        assertEquals(listOf(Target.Album(UPLOAD_ALBUM)), r.albums.map { it.target })
        // The album's artist leads to their uploads page, whatever its page type.
        assertEquals(listOf(Link("Kaede", UPLOAD_ARTIST)), r.albums[0].links)
        // Library › Uploads' own tabs aren't pages to open.
        assertNull(Parse.target(parse("""{"browseEndpoint":{"browseId":"FEmusic_library_privately_owned_releases"}}""")))
        val t = r.songs.single()
        assertEquals("ENT", t.uploadEntity)
        assertEquals(listOf(Link("Kaede", UPLOAD_ARTIST)), t.artists)
        assertEquals(Link("Stardust in Blue", UPLOAD_ALBUM), t.album)
        assertTrue(r.videos.isEmpty())
    }

    @Test
    fun aLibrarySearchOpensItsArtistsAndAlbums() {
        val artist = pageRow("Kaede", "MPLAUCkaede", "MUSIC_PAGE_TYPE_LIBRARY_ARTIST", run("3.8K subscribers"))
        val album = pageRow("Stardust in Blue", "MPREb_54", "MUSIC_PAGE_TYPE_ALBUM", run("Album"), DOT, run("2020"))
        val list = pageRow("Mine", "VLPLmine", "MUSIC_PAGE_TYPE_PLAYLIST", run("You"))
        val show = pageRow("A Show", "MPSPPL1", "MUSIC_PAGE_TYPE_PODCAST_SHOW_DETAIL_PAGE", run("Podcast"))
        val song = songRow("G0BLtNsvMP8", "When We Were Young", run("Kaede"))
        val video = """{"musicResponsiveListItemRenderer":{"playlistItemData":{"videoId":"vid"},"flexColumns":[${col(run("Live", watch("vid", "MUSIC_VIDEO_TYPE_UGC")))},${col(run("Kaede"))}]}}"""
        val episode = """{"musicResponsiveListItemRenderer":{"playlistItemData":{"videoId":"ep"},"flexColumns":[${col(run("Talk", watch("ep", "MUSIC_VIDEO_TYPE_PODCAST_EPISODE")))},
            ${col(run("Radiolab", opens("MPSPPL1", "MUSIC_PAGE_TYPE_PODCAST_SHOW_DETAIL_PAGE")))}]}}"""
        val v = parse(tabbed(shelf(artist), shelf(album, list, show), shelf(song, video, episode)))
        Podcasts.shown = true
        val r = Parse.scoped(v, "kaede", SearchScope.Library)
        assertEquals(listOf(Target.Artist("UCkaede")), r.artists.map { it.target })
        assertEquals(listOf(Target.Album("MPREb_54")), r.albums.map { it.target })
        assertEquals(listOf(Target.Playlist("PLmine")), r.playlists.map { it.target })
        assertEquals(listOf(Target.Playlist("MPSPPL1")), r.podcasts.map { it.target })
        assertEquals(listOf("G0BLtNsvMP8"), r.songs.map { it.id })
        assertEquals(listOf("vid"), r.videos.map { it.id })
        assertEquals(listOf("ep"), r.episodes.map { it.id })
        Podcasts.shown = false
        val off = Parse.scoped(v, "kaede", SearchScope.Library)
        assertTrue(off.podcasts.isEmpty())
        assertTrue(off.episodes.isEmpty())
    }

    @Test
    fun aSearchWithoutAPickedTabFindsNothing() {
        val v = parse("""{"contents":{"tabbedSearchResultsRenderer":{"tabs":[{"tabRenderer":{"title":"Library"}}]}}}""")
        assertTrue(Parse.scoped(v, "q", SearchScope.Library).isEmpty)
    }

    /** Answers each request with what [answer] says for its path and body: a status and a text. */
    private class FakeHttp(val answer: (String, JsonElement) -> Pair<Int, String>) {
        val sent: MutableList<Pair<Request, JsonElement>> = Collections.synchronizedList(mutableListOf())
        val client: OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val (code, text) = if (req.url.encodedPath == "/") {
                200 to """"INNERTUBE_CONTEXT_GL":"US","VISITOR_DATA":"VIS","INNERTUBE_CLIENT_VERSION":"1.20260101.00.00""""
            } else {
                val body = InnerTube.json.parseToJsonElement(Buffer().also { req.body!!.writeTo(it) }.readUtf8())
                sent += req to body
                answer(req.url.encodedPath, body)
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(code).message("").body(text.toResponseBody("text/plain".toMediaType())).build()
        }.build()
    }

    /** Which search a request is: its filter, or null for the unfiltered one. */
    private fun filterOf(body: JsonElement) = InnerTube.Filter.entries.firstOrNull { it.params == body["params"].str }

    private val songs = tabbed(shelf(songRow("s1", "A Song", run("Someone"))))

    private fun found(filter: InnerTube.Filter?): String = when (filter) {
        InnerTube.Filter.Songs -> songs
        InnerTube.Filter.Albums -> tabbed(shelf(pageRow("Filtered Album", "MPREb_f", "MUSIC_PAGE_TYPE_ALBUM", run("Album"))))
        InnerTube.Filter.Playlists -> tabbed(shelf(pageRow("Filtered List", "VLPLf", "MUSIC_PAGE_TYPE_PLAYLIST", run("You"))))
        InnerTube.Filter.Community -> tabbed(
            shelf(
                pageRow("Theirs", "VLPLc", "MUSIC_PAGE_TYPE_PLAYLIST", run("Them")),
                pageRow("Not A List", "UCx", "MUSIC_PAGE_TYPE_ARTIST", run("Artist")),
            ),
        )
        else -> "{}"
    }

    @Test
    fun onlyTheSongsMustArrive() = runBlocking {
        Podcasts.shown = true
        val http = FakeHttp { _, body -> if (filterOf(body) == InnerTube.Filter.Songs) 200 to songs else 404 to "{}" }
        val r = InnerTube(http.client).search("q")
        assertEquals(listOf("s1"), r.songs.map { it.id })
        assertNull(r.lead)
        // Not the same as an answer without a Top result.
        assertFalse(r.answered)
        assertTrue(r.albums.isEmpty() && r.videos.isEmpty() && r.community.isEmpty() && r.podcasts.isEmpty() && r.episodes.isEmpty())
        assertEquals(9, http.sent.size)
    }

    @Test
    fun aSearchWithoutItsSongsFails() {
        val http = FakeHttp { _, body -> if (filterOf(body) == InnerTube.Filter.Songs) 404 to "{}" else 200 to found(filterOf(body)) }
        assertFailsWith<ApiError> { runBlocking { InnerTube(http.client).search("q") } }
    }

    @Test
    fun withoutTheSearchsOwnAnswerTheShelvesAreTheFilteredOnes() = runBlocking {
        val instead = section("""{"showingResultsForRenderer":{"correctedQuery":{"runs":[{"text":"meant"}]}}}""")
        val http = FakeHttp { _, body ->
            when (val filter = filterOf(body)) {
                null -> 404 to "{}"
                InnerTube.Filter.Songs -> 200 to tabbed(instead, shelf(songRow("s1", "A Song", run("Someone"))))
                else -> 200 to found(filter)
            }
        }
        val r = InnerTube(http.client).search("q")
        assertEquals(Spelling.ShowingFor("meant"), r.spelling)
        assertEquals(listOf("Filtered Album"), r.albums.map { it.title })
        assertEquals(listOf("Filtered List"), r.playlists.map { it.title })
        // Only playlists.
        assertEquals(listOf("Theirs"), r.community.map { it.title })
    }

    @Test
    fun rankedShelvesTakeTheFilteredOnesPlaceAndListenersPlaylistsGo() = runBlocking {
        val ranked = tabbed(
            card("NewJeans", run("Artist"), onTap = opens("UCnj", "MUSIC_PAGE_TYPE_ARTIST")),
            section(pageRow("Ranked List", "VLPLr", "MUSIC_PAGE_TYPE_PLAYLIST", run("You"))),
        )
        val http = FakeHttp { _, body -> 200 to (filterOf(body)?.let { found(it) } ?: ranked) }
        val r = InnerTube(http.client).search("new jeans")
        assertEquals(Target.Artist("UCnj"), r.top?.target)
        assertTrue(r.answered)
        assertEquals(listOf("Ranked List"), r.playlists.map { it.title })
        assertTrue(r.community.isEmpty())
        // None ranked: the search of that kind.
        assertEquals(listOf("Filtered Album"), r.albums.map { it.title })
        val asked = http.sent.first { filterOf(it.second) == null }.second
        assertEquals("new jeans", asked["query"].str)
        assertNull(asked["params"])
    }

    @Test
    fun aCancelledSearchStaysCancelled() = runBlocking {
        val api = InnerTube(FakeHttp { _, _ -> 200 to "{}" }.client)
        var wentOn = false
        // Nothing after it waits for anything, so only the cancellation itself can stop it there.
        val asking = launch(start = CoroutineStart.UNDISPATCHED) {
            api.otherwise(Unit) { awaitCancellation() }
            wentOn = true
        }
        asking.cancelAndJoin()
        assertFalse(wentOn)
        // A failure is what the fallback is for.
        assertEquals("none", api.otherwise("none") { throw IOException() })
    }

    @Test
    fun aSearchOfYourOwnMusicGoesAsTheAccount() = runBlocking {
        val http = FakeHttp { _, _ -> 200 to "{}" }
        val api = InnerTube(http.client)
        assertFailsWith<NotSignedIn> { api.searchIn("kaede", SearchScope.Library) }
        assertTrue(http.sent.isEmpty())
        api.account = Session("SAPISID=abc123", visitorData = "V")
        assertEquals(SearchScope.Library, api.searchIn("kaede", SearchScope.Library).scope)
        assertEquals(SearchScope.Uploads, api.searchIn("kaede", SearchScope.Uploads).scope)
        assertEquals(listOf("/youtubei/v1/search", "/youtubei/v1/search"), http.sent.map { it.first.url.encodedPath })
        assertEquals(listOf("kaede", "kaede"), http.sent.map { it.second["query"].str })
        assertEquals(listOf("agIYBA%3D%3D", "agIYAw%3D%3D"), http.sent.map { it.second["params"].str })
        assertTrue(http.sent.all { it.first.header("Authorization") != null })
    }

    @Test
    fun aPastSearchIsRemovedByItsToken() = runBlocking {
        var processed = true
        val http = FakeHttp { _, _ -> 200 to """{"feedbackResponses":[{"isProcessed":$processed}]}""" }
        val api = InnerTube(http.client).also { it.account = Session("SAPISID=abc123", visitorData = "V") }
        api.forgetSearch("tok")
        val (req, body) = http.sent.single()
        assertEquals("/youtubei/v1/feedback", req.url.encodedPath)
        assertEquals("tok", body["feedbackTokens"][0].str)
        processed = false
        assertFailsWith<IOException> { api.forgetSearch("tok") }
        Unit
    }
}
