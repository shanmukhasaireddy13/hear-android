package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.innertube.InnerTube
import io.github.grapedjuice.ytmrs.innertube.Track
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** Play and Shuffle on a made-up playlist of 1,700 songs that comes 100 to a page. */
class WholePlayTest {
    private val songs = List(1700) { Track("s$it", "Song $it") }

    /** The pages after the first that were asked for, in order. */
    private val asked = mutableListOf<Int>()

    /** How many times more each page fails. */
    private val failing = HashMap<Int, Int>()

    /** Holds the pages back until it is completed. */
    private var gate: CompletableDeferred<Unit>? = null

    /** The player's queue and the number of its list. */
    private val queue = mutableListOf<Track>()
    private var started = 0
    private var lists = 0

    private var toasts = 0

    /** Holds the first page back, when the list loads again from the top. */
    private var firstGate: CompletableDeferred<Unit>? = null

    private fun playAll(tracks: List<Track>) {
        started++
        lists++
        queue.clear()
        queue.addAll(tracks)
    }

    private fun addRest(number: Int, rest: List<Track>): Boolean {
        if (number != started) return false
        queue.addAll(rest)
        return true
    }

    /** The playlist with its first page loaded, as its page has it before being scrolled. */
    private suspend fun CoroutineScope.opened(): PagedSource<Unit, Track> {
        val src = PagedSource<Unit, Track>(
            this,
            first = {
                firstGate?.await()
                Paged(Unit, songs.take(100), "1")
            },
            next = { token ->
                gate?.await()
                val page = token.toInt()
                asked += page
                val left = failing[page] ?: 0
                if (left > 0) {
                    failing[page] = left - 1
                    throw IOException()
                }
                songs.subList(page * 100, (page + 1) * 100) to (if (page == 16) null else "${page + 1}")
            },
        )
        assertEquals(100, items(src).size)
        return src
    }

    private suspend fun items(src: PagedSource<Unit, Track>): List<Track> = (src.state.first { it !is Load.Loading } as Load.Ready).value.items

    private fun wholePlay(src: PagedSource<Unit, Track>) =
        WholePlay({ src.loadAll() }, started = { started }, addRest = ::addRest, now = { null }, failed = { toasts++ })

    private suspend fun until(done: () -> Boolean) = withTimeout(10_000) { while (!done()) delay(1) }

    @Test
    fun shuffleTakesEverySong() = runBlocking {
        val play = wholePlay(opened())
        play.whenAll(this) { playAll(it.shuffled()) }
        assertTrue(play.waiting)
        until { !play.waiting }
        assertEquals(1700, queue.size)
        assertEquals(songs.map { it.id }.toSet(), queue.map { it.id }.toSet())
        assertEquals((1..16).toList(), asked)
        assertEquals(0, toasts)
    }

    @Test
    fun aPageThatFailsOnceIsAskedAgain() = runBlocking {
        failing[3] = 1
        val play = wholePlay(opened())
        play.whenAll(this) { playAll(it.shuffled()) }
        until { !play.waiting }
        assertEquals(1700, queue.size)
        assertEquals(2, asked.count { it == 3 })
        assertEquals(0, toasts)
    }

    @Test
    fun aPageThatKeepsFailingLeavesWhatDidLoad() = runBlocking {
        failing[3] = 100
        val play = wholePlay(opened())
        play.whenAll(this) { playAll(it.shuffled()) }
        until { !play.waiting }
        assertEquals(songs.take(300).map { it.id }.toSet(), queue.map { it.id }.toSet())
        assertEquals(300, queue.size)
        assertEquals(2, asked.count { it == 3 })
        assertEquals(1, toasts)
    }

    @Test
    fun aSecondPressStartsNoSecondLoad() = runBlocking {
        gate = CompletableDeferred()
        val play = wholePlay(opened())
        play.whenAll(this) { playAll(it.shuffled()) }
        play.whenAll(this) { playAll(it.shuffled()) }
        gate?.complete(Unit)
        until { !play.waiting }
        assertEquals(1, lists)
        assertEquals(1700, queue.size)
        assertEquals((1..16).toList(), asked)
    }

    @Test
    fun playStartsAtOnceAndGetsTheRest() = runBlocking {
        gate = CompletableDeferred()
        val src = opened()
        val play = wholePlay(src)
        val loaded = items(src)
        val have = loaded.mapTo(HashSet()) { it.id }
        play.startThenRest(this, { playAll(loaded) }) { all -> all.filter { it.id !in have } }
        assertEquals(100, queue.size)
        assertFalse(play.waiting)
        gate?.complete(Unit)
        until { queue.size == 1700 }
        assertEquals(songs, queue)
    }

    @Test
    fun whatStartedMeanwhileIsNotTakenOver() = runBlocking {
        gate = CompletableDeferred()
        val src = opened()
        val play = wholePlay(src)
        play.whenAll(this) { playAll(it.shuffled()) }
        playAll(songs.takeLast(2))
        gate?.complete(Unit)
        until { !play.waiting }
        assertEquals(songs.takeLast(2), queue)
    }

    @Test
    fun leavingThePageEndsTheWait() = runBlocking {
        gate = CompletableDeferred()
        val src = opened()
        val play = wholePlay(src)
        play.whenAll(this) { playAll(it.shuffled()) }
        // Let it get as far as waiting for the page.
        until { (src.state.value as Load.Ready).value.busy }
        play.cancel()
        assertFalse(play.waiting)
        gate?.complete(Unit)
        until { !(src.state.value as Load.Ready).value.busy }
        assertEquals(0, started)
    }

    @Test
    fun playGetsWhatDidLoadAndSaysSo() = runBlocking {
        failing[3] = 100
        val src = opened()
        val play = wholePlay(src)
        val loaded = items(src)
        coroutineScope { play.startThenRest(this, { playAll(loaded) }) { all -> all.drop(loaded.size) } }
        assertEquals(songs.take(300), queue)
        assertEquals(1, toasts)
    }

    @Test
    fun aFailedPageIsNotSaidOverAnotherList() = runBlocking {
        failing[3] = 100
        gate = CompletableDeferred()
        val src = opened()
        val play = wholePlay(src)
        val loaded = items(src)
        coroutineScope {
            play.startThenRest(this, { playAll(loaded) }) { all -> all.drop(loaded.size) }
            playAll(songs.takeLast(2))
            gate?.complete(Unit)
        }
        assertEquals(songs.takeLast(2), queue)
        assertEquals(0, toasts)
    }

    @Test
    fun loadingAllWaitsForAReload() = runBlocking {
        val src = opened()
        firstGate = CompletableDeferred()
        src.load()
        val all = async { src.loadAll() }
        yield()
        assertFalse(all.isCompleted)
        firstGate?.complete(Unit)
        assertEquals(songs, all.await().items)
    }

    @Test
    fun pagesWithNothingToPlayAndNoEndStopAtTheLimit() = runBlocking {
        var later = 0
        fun loadMore(token: String) = """{"continuationItemRenderer":{"continuationEndpoint":{"continuationCommand":{"token":"$token"}}}}"""
        val song = """{"musicResponsiveListItemRenderer":{"flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Song"}]}}}],"playlistItemData":{"videoId":"a"}}}"""
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val body = req.body?.let { b -> Buffer().also(b::writeTo).readUtf8() }.orEmpty()
            val answer = when {
                req.url.encodedPath == "/" -> "\"INNERTUBE_CONTEXT_GL\":\"US\",\"VISITOR_DATA\":\"VIS\",\"INNERTUBE_CLIENT_VERSION\":\"1.20260101.00.00\""
                "\"continuation\"" in body -> """{"onResponseReceivedActions":[{"appendContinuationItemsAction":{"continuationItems":[${loadMore("T${++later}")}]}}]}"""
                else -> """{"contents":{"twoColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[{"musicResponsiveHeaderRenderer":{"title":{"runs":[{"text":"Long"}]}}}]}}}}],"secondaryContents":{"sectionListRenderer":{"contents":[{"musicPlaylistShelfRenderer":{"contents":[$song,${loadMore("T0")}]}}]}}}}}"""
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("").body(answer.toResponseBody("text/plain".toMediaType())).build()
        }.build()
        val all = withTimeout(30_000) { PageData(InnerTube(client), this@runBlocking).playlist("PLendless").loadAll() }
        assertTrue(all.complete)
        assertEquals(listOf("a"), all.items.map { it.id })
        assertEquals(InnerTube.MAX_PLAYLIST_PAGES, later)
    }

    @Test
    fun aSongTakenOutStaysOut() = runBlocking {
        val src = opened()
        src.update { it.copy(items = it.items.drop(1)) }
        val all = src.loadAll()
        assertTrue(all.complete)
        assertEquals(songs.drop(1), all.items)
    }
}
