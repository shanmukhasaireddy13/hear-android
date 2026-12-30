package io.github.grapedjuice.ytmrs.innertube

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import java.util.Collections
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun json(s: String): JsonElement = InnerTube.json.parseToJsonElement(s)

private fun JsonElement?.actions(): List<JsonElement> = this["actions"].items

/** Editing the account's playlists, saving to the library, links and credits: request bodies and parsers. */
class PlaylistEditTest {
    // ------------------------------------------------------------------ request bodies

    @Test
    fun addAsksWithTheChosenDedupeOption() {
        val body = PlaylistEdit.addBody("VLPLabc", listOf("a", "b"), Dedupe.Check)
        assertEquals("PLabc", body["playlistId"].str)
        val actions = body.actions()
        assertEquals(2, actions.size)
        assertEquals("ACTION_ADD_VIDEO", actions[0]["action"].str)
        assertEquals("a", actions[0]["addedVideoId"].str)
        assertEquals("DEDUPE_OPTION_CHECK", actions[0]["dedupeOption"].str)
        // "Add anyway" is the option that skips the check, not the songs.
        assertEquals("DEDUPE_OPTION_SKIP", PlaylistEdit.addBody("PLabc", listOf("a"), Dedupe.Add).actions()[0]["dedupeOption"].str)
        assertEquals("DEDUPE_OPTION_DROP_DUPLICATE", PlaylistEdit.addBody("PLabc", listOf("a"), Dedupe.Drop).actions()[0]["dedupeOption"].str)
    }

    @Test
    fun aRefusedAddThatOffersToAddAnywayIsTheDuplicatesQuestion() {
        val refused = json("""{"status":"STATUS_FAILED","actions":[{"addToToastAction":{"item":{"notificationActionRenderer":{"actionButton":{"buttonRenderer":{"serviceEndpoint":{"playlistEditEndpoint":{"actions":[{"action":"ACTION_ADD_VIDEO","addedVideoId":"a","dedupeOption":"DEDUPE_OPTION_SKIP"}]}}}}}}}}]}""")
        assertTrue(PlaylistEdit.asksAboutDuplicates(refused))
        assertFalse(PlaylistEdit.asksAboutDuplicates(json("""{"status":"STATUS_SUCCEEDED","playlistEditResults":[]}""")))
        // A refusal for another reason offers nothing to add anyway.
        assertFalse(PlaylistEdit.asksAboutDuplicates(json("""{"status":"STATUS_FAILED"}""")))
    }

    @Test
    fun aCoverIsSetByTheUploadedPictureAndTakenOffWithoutOne() {
        assertEquals(
            json("""{"playlistId":"PLabc","actions":[{"action":"ACTION_SET_CUSTOM_THUMBNAIL","addedCustomThumbnail":{"imageKey":{"type":"PLAYLIST_IMAGE_TYPE_CUSTOM_THUMBNAIL","name":"studio_square_thumbnail"},"playlistScottyEncryptedBlobId":"blob"}}]}"""),
            PlaylistEdit.coverBody("VLPLabc", "blob"),
        )
        assertEquals(
            json("""{"playlistId":"PLabc","actions":[{"action":"ACTION_REMOVE_CUSTOM_THUMBNAIL","deletedCustomThumbnail":{"type":"PLAYLIST_IMAGE_TYPE_CUSTOM_THUMBNAIL","name":"studio_square_thumbnail"}}]}"""),
            PlaylistEdit.coverBody("PLabc", null),
        )
    }

    @Test
    fun editSetsTheNameAndDescriptionAndOnlyAskedForPrivacy() {
        val plain = PlaylistEdit.editBody("PLabc", "Road trip", "Songs for the car", null).actions()
        assertEquals(listOf("ACTION_SET_PLAYLIST_NAME", "ACTION_SET_PLAYLIST_DESCRIPTION"), plain.map { it["action"].str })
        assertEquals("Road trip", plain[0]["playlistName"].str)
        assertEquals("Songs for the car", plain[1]["playlistDescription"].str)
        val shared = PlaylistEdit.editBody("PLabc", "Road trip", "", Privacy.Unlisted).actions()
        assertEquals("ACTION_SET_PLAYLIST_PRIVACY", shared[2]["action"].str)
        assertEquals("UNLISTED", shared[2]["playlistPrivacy"].str)
        assertEquals(listOf("PUBLIC", "UNLISTED", "PRIVATE"), Privacy.entries.map { it.wire })
    }

    @Test
    fun removeNamesTheEntryOrTheSongWhenThereIsNoEntryId() {
        val a = PlaylistEdit.removeBody("PLabc", listOf("v1" to "set1", "v2" to "")).actions()
        assertEquals("ACTION_REMOVE_VIDEO", a[0]["action"].str)
        assertEquals("set1", a[0]["setVideoId"].str)
        assertEquals("ACTION_REMOVE_VIDEO_BY_VIDEO_ID", a[1]["action"].str)
        assertEquals("v2", a[1]["removedVideoId"].str)
        assertNull(a[1]["setVideoId"])
    }

    @Test
    fun moveGoesBeforeTheNextEntryOrToTheEnd() {
        val before = PlaylistEdit.moveBody("PLabc", "set1", "set2").actions().single()
        assertEquals("ACTION_MOVE_VIDEO_BEFORE", before["action"].str)
        assertEquals("set1", before["setVideoId"].str)
        assertEquals("set2", before["movedSetVideoIdSuccessor"].str)
        assertNull(PlaylistEdit.moveBody("PLabc", "set1", null).actions().single()["movedSetVideoIdSuccessor"])
    }

    @Test
    fun deleteIsConfirmedByTheAnswerNamingThePlaylist() {
        assertEquals("PLabc", PlaylistEdit.deleteBody("VLPLabc")["playlistId"].str)
        val ok = json("""{"command":{"commandExecutorCommand":{"commands":[{"handlePlaylistDeletionCommand":{"playlistId":"PLabc"}}]}}}""")
        assertTrue(PlaylistEdit.deleted(ok, "PLabc"))
        assertFalse(PlaylistEdit.deleted(ok, "PLother"))
        assertFalse(PlaylistEdit.deleted(json("""{}"""), "PLabc"))
    }

    @Test
    fun savingToTheLibraryNamesThePlaylist() {
        assertEquals("OLAK5uy_x", PlaylistEdit.saveBody("OLAK5uy_x")["target"]["playlistId"].str)
        // A podcast show's page id is "MPSP" and its playlist's id.
        assertEquals("PLshow", PlaylistEdit.saveBody("MPSPPLshow")["target"]["playlistId"].str)
    }

    // ------------------------------------------------------------------ parsers

    private fun playlistPage(editable: Boolean): JsonElement {
        val header = """"musicResponsiveHeaderRenderer":{"title":{"runs":[{"text":"Mine"}]},"secondSubtitle":{"runs":[{"text":"2 songs"}]}}"""
        val wrapped = if (editable) """"musicEditablePlaylistDetailHeaderRenderer":{"header":{$header}}""" else header
        val row = { v: String, set: String ->
            """{"musicResponsiveListItemRenderer":{"flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Song $v","navigationEndpoint":{"watchEndpoint":{"videoId":"$v"}}}]}}},{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Artist"}]}}}],"fixedColumns":[{"musicResponsiveListItemFixedColumnRenderer":{"text":{"runs":[{"text":"3:00"}]}}}],"playlistItemData":{"videoId":"$v","playlistSetVideoId":"$set"}}}"""
        }
        return json(
            """{"contents":{"twoColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[{$wrapped}]}}}}],
            "secondaryContents":{"sectionListRenderer":{"contents":[{"musicPlaylistShelfRenderer":{"contents":[${row("v1", "S1")},${row("v2", "S2")}]}}]}}}}}""",
        )
    }

    @Test
    fun anOwnPlaylistHasTheEditableHeaderAndKeepsEachRowsEntryId() {
        val mine = PageParse.playlist(playlistPage(editable = true), "VLPLmine")!!
        assertTrue(mine.owned)
        assertEquals("Mine", mine.title)
        assertEquals(listOf("S1", "S2"), mine.tracks.map { it.setVideoId })
        assertFalse(PageParse.playlist(playlistPage(editable = false), "PLother")!!.owned)
    }

    @Test
    fun creditsAreRolesWithOneNamePerLine() {
        val v = json(
            """{"x":{"dismissableDialogRenderer":{"sections":[
            {"dismissableDialogContentSectionRenderer":{"title":{"runs":[{"text":"Performed by"}]},"subtitle":{"runs":[{"text":"Rick Astley"}]}}},
            {"dismissableDialogContentSectionRenderer":{"title":{"runs":[{"text":"Written by"}]},"subtitle":{"runs":[{"text":"Mike Stock\n Matt Aitken\n\nPete Waterman"}]}}},
            {"dismissableDialogContentSectionRenderer":{"title":{"runs":[{"text":"Empty"}]},"subtitle":{"runs":[{"text":" "}]}}}]}}}""",
        )
        val credits = CreditsParse.parse(v)
        assertEquals(listOf(Credit("Performed by", listOf("Rick Astley")), Credit("Written by", listOf("Mike Stock", "Matt Aitken", "Pete Waterman"))), credits)
        assertEquals("MPTCabc", CreditsParse.browseId("abc"))
        assertTrue(CreditsParse.parse(json("""{}""")).isEmpty())
    }

    // ------------------------------------------------------------------ through the client

    private class FakeHttp(val answer: (Request) -> Pair<Int, String>) {
        val requests = Collections.synchronizedList(mutableListOf<Request>())
        val client: OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            requests += req
            val (code, body) = answer(req)
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(code).message("")
                .body(body.toResponseBody("text/plain".toMediaType())).build()
        }.build()
    }

    private val page = """"INNERTUBE_CONTEXT_GL":"US","VISITOR_DATA":"VIS","INNERTUBE_CLIENT_VERSION":"1.20260101.00.00""""

    private fun Request.isPage() = url.host == "music.youtube.com" && url.encodedPath == "/"

    private fun Request.bodyText(): String = Buffer().also { body!!.writeTo(it) }.readUtf8()

    private fun signedIn(answer: (Request) -> Pair<Int, String>): Pair<InnerTube, FakeHttp> {
        val http = FakeHttp { req -> if (req.isPage()) 200 to page else answer(req) }
        val api = InnerTube(http.client)
        api.account = Session("SAPISID=abc123", visitorData = "V")
        return api to http
    }

    @Test
    fun anAddThatFindsDuplicatesAddsNothingAndSaysSo() = runBlocking {
        val refused = """{"status":"STATUS_FAILED","actions":[{"x":{"dedupeOption":"DEDUPE_OPTION_SKIP"}}]}"""
        val (api, http) = signedIn { 200 to refused }
        assertEquals(AddResult.HasDuplicates, api.addToPlaylist("VLPLabc", listOf("a"), Dedupe.Check))
        val req = http.requests.single { it.url.encodedPath == "/youtubei/v1/browse/edit_playlist" }
        assertTrue(req.bodyText().contains("DEDUPE_OPTION_CHECK"))
        assertTrue(req.header("Authorization")!!.startsWith("SAPISIDHASH"))
    }

    @Test
    fun anAddThatSucceedsIsAdded() = runBlocking {
        val (api, _) = signedIn { 200 to """{"status":"STATUS_SUCCEEDED"}""" }
        assertEquals(AddResult.Added, api.addToPlaylist("PLabc", listOf("a"), Dedupe.Check))
    }

    private fun FakeHttp.sent(endpoint: String) = requests.count { it.url.encodedPath == "/youtubei/v1/$endpoint" }

    @Test
    fun aNewPlaylistIsAskedForOnceWhenItIsNotKnownWhetherItWasMade() {
        val (late, slow) = signedIn { throw java.net.SocketTimeoutException() }
        assertFailsWith<java.io.IOException> { runBlocking { late.createPlaylist("Mine", listOf("a")) } }
        assertEquals(1, slow.sent("playlist/create"))
        assertTrue(slow.requests.last().body!!.isOneShot())
        val (broken, failing) = signedIn { 500 to "" }
        assertFailsWith<ApiError> { runBlocking { broken.createPlaylist("Mine") } }
        assertEquals(1, failing.sent("playlist/create"))
    }

    @Test
    fun aNewPlaylistThatWasTurnedDownIsAskedForAgain() = runBlocking {
        var turns = 0
        val (api, http) = signedIn { if (turns++ == 0) 403 to "" else 200 to """{"playlistId":"PLnew"}""" }
        assertEquals("PLnew", api.createPlaylist("Mine"))
        assertEquals(2, http.sent("playlist/create"))
    }

    @Test
    fun songsAreAddedAgainAfterATimeoutOnlyWhereThatAddsNoneTwice() {
        for (how in listOf(Dedupe.Check, Dedupe.Add)) {
            val (api, http) = signedIn { throw java.net.SocketTimeoutException() }
            assertFailsWith<java.io.IOException> { runBlocking { api.addToPlaylist("PLabc", listOf("a"), how) } }
            assertEquals(1, http.sent("browse/edit_playlist"))
        }
        var turns = 0
        val (api, http) = signedIn { if (turns++ == 0) throw java.net.SocketTimeoutException() else 200 to """{"status":"STATUS_SUCCEEDED"}""" }
        assertEquals(AddResult.Added, runBlocking { api.addToPlaylist("PLabc", listOf("a"), Dedupe.Drop) })
        assertEquals(2, http.sent("browse/edit_playlist"))
    }

    @Test
    fun aRejectedChangeThrowsSoTheScreenCanPutItBack() {
        val (api, _) = signedIn { 200 to """{"status":"STATUS_FAILED"}""" }
        assertFailsWith<java.io.IOException> { runBlocking { api.removeFromPlaylist("PLabc", listOf("v" to "s")) } }
        assertFailsWith<java.io.IOException> { runBlocking { api.moveInPlaylist("PLabc", "s", null) } }
        assertFailsWith<java.io.IOException> { runBlocking { api.editPlaylist("PLabc", "New", "", null) } }
    }

    @Test
    fun aMoveAndADeleteMustBeConfirmed() {
        // Taken as a success by the generic check, but a move or a delete is only done when it says so.
        val (api, _) = signedIn { 200 to """{"responseContext":{}}""" }
        assertFailsWith<java.io.IOException> { runBlocking { api.moveInPlaylist("PLabc", "s", "t") } }
        assertFailsWith<java.io.IOException> { runBlocking { api.deletePlaylist("PLabc") } }
    }

    @Test
    fun deletingAndSavingGoToTheirEndpoints() = runBlocking {
        val (api, http) = signedIn { req ->
            if (req.url.encodedPath.endsWith("playlist/delete")) {
                200 to """{"command":{"commandExecutorCommand":{"commands":[{"handlePlaylistDeletionCommand":{"playlistId":"PLabc"}}]}}}"""
            } else {
                200 to """{"status":"STATUS_SUCCEEDED"}"""
            }
        }
        api.deletePlaylist("VLPLabc")
        api.saveToLibrary("OLAK5uy_x", true)
        api.saveToLibrary("OLAK5uy_x", false)
        val paths = http.requests.map { it.url.encodedPath }.filter { it.startsWith("/youtubei/v1/") }
        assertEquals(listOf("/youtubei/v1/playlist/delete", "/youtubei/v1/like/like", "/youtubei/v1/like/removelike"), paths)
        assertTrue(http.requests.last { it.url.encodedPath.endsWith("removelike") }.bodyText().contains("""{"playlistId":"OLAK5uy_x"}"""))
    }

    @Test
    fun anAddressIsResolvedToItsPage() = runBlocking {
        val http = FakeHttp { req ->
            when {
                req.isPage() -> 200 to page
                req.url.encodedPath.endsWith("navigation/resolve_url") -> 200 to """{"endpoint":{"browseEndpoint":{"browseId":"UCartist1"}}}"""
                else -> 404 to ""
            }
        }
        val api = InnerTube(http.client)
        assertEquals(Target.Artist("UCartist1"), api.resolveUrl("https://music.youtube.com/@Someone"))
        assertTrue(http.requests.single { it.url.encodedPath.endsWith("resolve_url") }.bodyText().contains("https://music.youtube.com/@Someone"))
    }
}
