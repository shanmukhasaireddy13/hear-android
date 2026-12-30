package io.github.grapedjuice.ytmrs.innertube

import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

// A long playlist comes a page of 100 songs at a time. The answers here are made up, in the
// shapes YouTube Music sends.

class PlaylistPagesTest {
    /** The tokens of the later pages asked for, in order. */
    private val asked = mutableListOf<String>()

    private fun song(i: Int) =
        """{"musicResponsiveListItemRenderer":{"flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Song $i"}]}}}],"playlistItemData":{"playlistSetVideoId":"set$i","videoId":"v$i"}}}"""

    /** A song that can't be played: a row with no video behind it. */
    private val gone = """{"musicResponsiveListItemRenderer":{"flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Gone"}]}}}]}}"""

    private fun loadMore(token: String) = """{"continuationItemRenderer":{"continuationEndpoint":{"continuationCommand":{"token":"$token"}}}}"""

    /** The same, as one of the commands the row runs. */
    private fun loadMoreAmongOthers(token: String) =
        """{"continuationItemRenderer":{"continuationEndpoint":{"commandExecutorCommand":{"commands":[{"playlistVotingRefreshPopupCommand":{}},{"continuationCommand":{"token":"$token","request":"CONTINUATION_REQUEST_TYPE_BROWSE"}}]}}}}"""

    private fun firstPage(rows: List<String>, count: String?): String {
        val subtitle = count?.let { ""","secondSubtitle":{"runs":[{"text":"$it"}]}""" }.orEmpty()
        return """{"contents":{"twoColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[{"musicResponsiveHeaderRenderer":{"title":{"runs":[{"text":"Long"}]}$subtitle}}]}}}}],"secondaryContents":{"sectionListRenderer":{"contents":[{"musicPlaylistShelfRenderer":{"contents":[${rows.joinToString(",")}]}}]}}}}}"""
    }

    private fun laterPage(rows: List<String>) =
        """{"onResponseReceivedActions":[{"appendContinuationItemsAction":{"continuationItems":[${rows.joinToString(",")}]}}]}"""

    /** The service: [first] for the playlist's page, [more] for each token asked for. */
    private fun service(first: String, more: (String) -> String): InnerTube {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val answer = if (req.url.encodedPath == "/") {
                "\"INNERTUBE_CONTEXT_GL\":\"US\",\"VISITOR_DATA\":\"VIS\",\"INNERTUBE_CLIENT_VERSION\":\"1.20260101.00.00\""
            } else {
                val body = InnerTube.json.parseToJsonElement(Buffer().also { req.body!!.writeTo(it) }.readUtf8())
                val token = body["continuation"].str
                if (token == null) {
                    first
                } else {
                    asked += token
                    more(token)
                }
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("").body(answer.toResponseBody("text/plain".toMediaType())).build()
        }.build()
        return InnerTube(client)
    }

    /** A list served as [pages] of rows, each but the last ending in the way to the next. */
    private fun served(pages: List<List<String>>, count: String?, next: (String) -> String = ::loadMore): InnerTube {
        fun rows(i: Int) = if (i == pages.lastIndex) pages[i] else pages[i] + next("page${i + 1}")
        return service(firstPage(rows(0), count)) { laterPage(rows(it.removePrefix("page").toInt())) }
    }

    private fun songs(n: Int) = (0 until n).map { song(it) }.chunked(100)

    private fun ids(range: IntRange) = range.map { "v$it" }

    @Test
    fun aLongPlaylistComesBackWholeAndInOrder() {
        val p = runBlocking { served(songs(1700), "1,700 songs").playlist("PLlong") }
        assertEquals(ids(0..1699), p.tracks.map { it.id })
        assertEquals(1700L, p.count)
        assertNull(p.continuation)
        assertEquals(16, asked.size)
    }

    @Test
    fun aHeaderCountOfTheFirstPageAloneDoesNotEndIt() {
        val p = runBlocking { served(songs(1700), "100 songs").playlist("PLlong") }
        assertEquals(ids(0..1699), p.tracks.map { it.id })
        assertEquals(1700L, p.count)
        // YouTube Music's own lists start with "RD" like a mix, but they end.
        assertEquals(300, runBlocking { served(songs(300), "100 songs").playlist("RDCLAK5uy_x") }.tracks.size)
    }

    @Test
    fun aPlaylistPastFiveThousandSongsComesBackWhole() {
        val p = runBlocking { served(songs(6000), "6,000 songs").playlist("PLhuge") }
        assertEquals(ids(0..5999), p.tracks.map { it.id })
        assertNull(p.continuation)
    }

    @Test
    fun theNextPageIsFoundAmongTheCommandsARowRuns() {
        val p = runBlocking { served(songs(300), "300 songs", ::loadMoreAmongOthers).playlist("PLshared") }
        assertEquals(ids(0..299), p.tracks.map { it.id })
        assertEquals(listOf("page1", "page2"), asked)
    }

    @Test
    fun aPageOfSongsThatCannotBePlayedIsPassedOver() {
        val pages = songs(300).toMutableList()
        pages[1] = List(100) { gone }
        val p = runBlocking { served(pages, "300 songs").playlist("PLgaps") }
        assertEquals(ids(0..99) + ids(200..299), p.tracks.map { it.id })
        assertEquals(300L, p.count)
        assertNull(p.continuation)
    }

    @Test
    fun theListAgainFromTheTopEndsIt() {
        val rows = songs(100).single()
        val api = service(firstPage(rows + loadMore("again0"), null)) { laterPage(rows + loadMore("again${asked.size}")) }
        val p = runBlocking { api.playlist("PLloop") }
        assertEquals(ids(0..99), p.tracks.map { it.id })
        assertNull(p.continuation)
        assertEquals(listOf("again0"), asked)
    }

    @Test
    fun aTokenThatRepeatsEndsIt() {
        // The same one again, after songs that are new.
        val same = service(firstPage(listOf(song(0), loadMore("A")), null)) { laterPage(listOf(song(1), loadMore("A"))) }
        val p = runBlocking { same.playlist("PLsame") }
        assertEquals(ids(0..1), p.tracks.map { it.id })
        assertNull(p.continuation)
        assertEquals(listOf("A"), asked)
        // Two that name each other, over pages with nothing to play.
        asked.clear()
        val round = service(firstPage(listOf(song(0), loadMore("A")), null)) { laterPage(listOf(gone, loadMore(if (it == "A") "B" else "A"))) }
        assertNull(runBlocking { round.playlist("PLround") }.continuation)
        assertEquals(listOf("A", "B"), asked)
    }

    @Test
    fun pagesWithoutEndStopAtTheLimit() {
        val api = service(firstPage(listOf(song(0), loadMore("T0")), null)) { laterPage(listOf(gone, loadMore("T${asked.size}"))) }
        val p = runBlocking { api.playlist("PLendless") }
        assertEquals(InnerTube.MAX_PLAYLIST_PAGES, asked.size)
        // What is left is still there to ask for.
        assertNotNull(p.continuation)
    }

    @Test
    fun anEndlessMixStillStopsAtFiveHundred() {
        val p = runBlocking { served(songs(1000), null).playlist("RDAMVMx") }
        assertEquals(ids(0..499), p.tracks.map { it.id })
    }

    @Test
    fun withoutACountTheFirstPageIsNotTakenForTheWholeList() {
        val api = served(songs(200), null)
        assertNull(runBlocking { api.playlistStart("PLquiet") }.count)
        assertEquals(200L, runBlocking { api.playlist("PLquiet") }.count)
    }
}
