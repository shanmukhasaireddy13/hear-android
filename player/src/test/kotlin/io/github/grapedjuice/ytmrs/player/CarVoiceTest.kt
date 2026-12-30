package io.github.grapedjuice.ytmrs.player

import android.os.Looper
import io.github.grapedjuice.ytmrs.innertube.InnerTube
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What a request by voice plays, with made-up answers in YouTube Music's place. The main thread's clock only moves when it is told to. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class CarVoiceTest {
    private val context = RuntimeEnvironment.getApplication()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** What each search answers, by its filter; null is the unfiltered one. One that is not here fails. */
    private val searches = HashMap<InnerTube.Filter?, String>()

    /** The pages that open, by their id. */
    private val pages = HashMap<String, String>()

    /** The searches made, by their filter. */
    private val asked: MutableList<InnerTube.Filter?> = Collections.synchronizedList(mutableListOf())

    /** Holds up the unfiltered search until it is let go. */
    @Volatile private var hold: CountDownLatch? = null

    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val text = if (request.url.encodedPath == "/") {
            """"INNERTUBE_CONTEXT_GL":"US","VISITOR_DATA":"VIS","INNERTUBE_CLIENT_VERSION":"1.20260101.00.00""""
        } else {
            val body = InnerTube.json.parseToJsonElement(Buffer().also { request.body!!.writeTo(it) }.readUtf8()).jsonObject
            val page = body["browseId"]?.jsonPrimitive?.content
            if (page != null) {
                pages[page]
            } else {
                val params = body["params"]?.jsonPrimitive?.content
                val filter = InnerTube.Filter.entries.firstOrNull { it.params == params }
                asked += filter
                if (filter == null) hold?.await(30, TimeUnit.SECONDS)
                searches[filter]
            }
        }
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(if (text == null) 404 else 200).message("")
            .body((text ?: "{}").toResponseBody("text/plain".toMediaType())).build()
    }.build()

    private lateinit var library: CarLibrary
    private lateinit var voice: CarVoice

    private fun forget() = YtmServices::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)

    /** Lets the main thread run until [done], with its clock moving on by [step] each time. */
    private fun until(what: String, step: Long = 50, done: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000L
        while (!done()) {
            assertTrue(System.nanoTime() < end, "$what never came")
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(step))
            Thread.sleep(5)
        }
    }

    @Before
    fun start() {
        forget()
        val services = YtmServices.get(context)
        services.javaClass.getDeclaredField("api").apply { isAccessible = true }.set(services, InnerTube(http))
        @Suppress("UNCHECKED_CAST")
        (services.javaClass.getDeclaredField("_online").apply { isAccessible = true }.get(services) as MutableStateFlow<Boolean>).value = true
        library = CarLibrary(context, services, scope)
        voice = CarVoice(context, services, library)
        val ready = scope.async { library.settled() }
        until("the settings") { ready.isCompleted }
    }

    @After
    fun stop() {
        hold?.countDown()
        scope.cancel()
        forget()
    }

    private fun find(r: VoiceRequest) = scope.async { voice.find(r) }

    private fun played(r: VoiceRequest): List<String>? {
        val answer = find(r)
        until("an answer") { answer.isCompleted }
        @Suppress("OPT_IN_USAGE")
        return answer.getCompleted()?.tracks?.map { it.id }
    }

    // ------------------------------------------------------------------ made-up answers

    private fun opens(id: String, type: String) =
        """{"browseEndpoint":{"browseId":"$id","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_$type"}}}}"""

    private fun col(text: String, nav: String = "null") = """{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"$text","navigationEndpoint":$nav}]}}}"""

    private fun row(title: String, id: String, type: String) =
        """{"musicResponsiveListItemRenderer":{"navigationEndpoint":${opens(id, type)},"flexColumns":[${col(title)},${col("Someone")}]}}"""

    private fun song(id: String, title: String) =
        """{"musicResponsiveListItemRenderer":{"playlistItemData":{"videoId":"$id"},"flexColumns":[${col(title, """{"watchEndpoint":{"videoId":"$id"}}""")},${col("Someone")}]}}"""

    private fun shelf(vararg rows: String) = """{"musicShelfRenderer":{"contents":[${rows.joinToString(",")}]}}"""

    private fun top(title: String, id: String, type: String) = """{"musicCardShelfRenderer":{"title":{"runs":[{"text":"$title"}]},"subtitle":{"runs":[]},"onTap":${opens(id, type)}}}"""

    private fun answer(vararg sections: String) =
        """{"contents":{"tabbedSearchResultsRenderer":{"tabs":[{"tabRenderer":{"selected":true,"content":{"sectionListRenderer":{"contents":[${sections.joinToString(",")}]}}}}]}}}"""

    private fun ranked(row: String) = """{"itemSectionRenderer":{"contents":[$row]}}"""

    private fun artistPage(name: String, vararg songs: String) = """{"header":{"musicImmersiveHeaderRenderer":{"title":{"runs":[{"text":"$name"}]}}},
        "contents":{"singleColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[${shelf(*songs)}]}}}}]}}}"""

    private fun playlistPage(name: String, vararg songs: String) = """{"contents":{"twoColumnBrowseResultsRenderer":{
        "tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[{"musicResponsiveHeaderRenderer":{"title":{"runs":[{"text":"$name"}]}}}]}}}}],
        "secondaryContents":{"sectionListRenderer":{"contents":[{"musicPlaylistShelfRenderer":{"contents":[${songs.joinToString(",")}]}}]}}}}}"""

    // ------------------------------------------------------------------ the Top result

    @Test
    fun theTopResultIsPlayed() {
        searches[null] = answer(top("NewJeans", "UCtop", "ARTIST"))
        searches[InnerTube.Filter.Artists] = answer(shelf(row("New Jeans", "UCother", "ARTIST")))
        pages["UCtop"] = artistPage("NewJeans", song("s1", "Ditto"))
        assertEquals(listOf("s1"), played(VoiceRequest("new jeans", VoiceFocus.Artist, artist = "new jeans")))
    }

    @Test
    fun oneThatDoesNotOpenIsNotTriedAgainFromTheLists() {
        // Listed first everywhere, and its page is not there.
        val gone = row("NewJeans", "UCtop", "ARTIST")
        searches[null] = answer(top("NewJeans", "UCtop", "ARTIST"), ranked(gone))
        searches[InnerTube.Filter.Artists] = answer(shelf(gone, row("New Jeans", "UCother", "ARTIST")))
        searches[InnerTube.Filter.Songs] = answer(shelf(song("s1", "Something Else")))
        pages["UCother"] = artistPage("New Jeans", song("s2", "Denim"))
        assertEquals(listOf("s2"), played(VoiceRequest("new jeans", VoiceFocus.Artist, artist = "new jeans")))
    }

    @Test
    fun norWhenItWasNotSaidWhatKindItIs() {
        val gone = row("NewJeans", "UCtop", "ARTIST")
        searches[null] = answer(top("NewJeans", "UCtop", "ARTIST"), ranked(gone), ranked(row("New Jeans", "UCother", "ARTIST")))
        searches[InnerTube.Filter.Songs] = answer(shelf(song("s1", "Something Else")))
        pages["UCother"] = artistPage("New Jeans", song("s2", "Denim"))
        assertEquals(listOf("s2"), played(VoiceRequest("new jeans")))
    }

    // ------------------------------------------------------------------ waiting for it

    @Test
    fun withASongFoundItsOwnAnswerIsWaitedForTwoSecondsMore() {
        hold = CountDownLatch(1)
        searches[InnerTube.Filter.Songs] = answer(shelf(song("s1", "Ditto")))
        val answer = find(VoiceRequest("ditto", VoiceFocus.Song, title = "ditto"))
        until("the searches", step = 0) { asked.size == 2 }
        // Long enough for the songs to be here, on a clock that stands still, and then nearly the two seconds.
        repeat(60) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1_900))
        assertFalse(answer.isCompleted, "It didn't wait")
        until("the song") { answer.isCompleted }
        @Suppress("OPT_IN_USAGE")
        assertEquals(listOf("s1"), answer.getCompleted()?.tracks?.map { it.id })
        // The Top result was still not here.
        assertEquals(1L, hold!!.count)
    }

    @Test
    fun withNothingFoundItIsWaitedForLonger() {
        hold = CountDownLatch(1)
        searches[null] = answer(top("NewJeans", "UCtop", "ARTIST"))
        searches[InnerTube.Filter.Artists] = answer(shelf())
        pages["UCtop"] = artistPage("NewJeans", song("s1", "Ditto"))
        val answer = find(VoiceRequest("new jeans", VoiceFocus.Artist, artist = "new jeans"))
        until("the searches", step = 0) { asked.size == 2 }
        repeat(60) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            Thread.sleep(5)
        }
        assertFalse(answer.isCompleted, "It didn't wait")
        hold!!.countDown()
        until("the artist") { answer.isCompleted }
        @Suppress("OPT_IN_USAGE")
        assertEquals(listOf("s1"), answer.getCompleted()?.tracks?.map { it.id })
    }

    // ------------------------------------------------------------------ playlists

    private val roadTrip = VoiceRequest("road trip", VoiceFocus.Playlist, playlist = "road trip")

    @Test
    fun aPlaylistMayBeAListenersWhenNoneIsRanked() {
        searches[null] = answer()
        searches[InnerTube.Filter.Playlists] = answer(shelf(row("Morning Coffee", "VLPLown", "PLAYLIST")))
        searches[InnerTube.Filter.Community] = answer(shelf(row("Road Trip", "UCsomeone", "ARTIST"), row("Road Trip", "VLPLtheirs", "PLAYLIST")))
        pages["VLPLtheirs"] = playlistPage("Road Trip", song("s1", "Long Way"))
        assertEquals(listOf("s1"), played(roadTrip))
    }

    @Test
    fun rankedPlaylistsAreEnough() {
        searches[null] = answer(ranked(row("Road Trip", "VLPLranked", "PLAYLIST")))
        searches[InnerTube.Filter.Playlists] = answer(shelf())
        pages["VLPLranked"] = playlistPage("Road Trip", song("s1", "Long Way"))
        assertEquals(listOf("s1"), played(roadTrip))
        assertFalse(InnerTube.Filter.Community in asked)
    }

    // ------------------------------------------------------------------ what the car keeps

    private fun searchOnce() = scope.async { library.search("new jeans") }.let { r ->
        until("the results") { r.isCompleted }
        @Suppress("OPT_IN_USAGE")
        r.getCompleted()
    }

    @Test
    fun aSearchIsKeptOnlyWithItsOwnAnswer() {
        searches[InnerTube.Filter.Songs] = answer(shelf(song("s1", "Ditto")))
        assertNull(searchOnce().lead)
        searches[null] = answer(top("NewJeans", "UCtop", "ARTIST"))
        // Asked for again, and kept from then on.
        assertEquals("NewJeans", searchOnce().lead?.title)
        val before = asked.size
        assertEquals("NewJeans", searchOnce().lead?.title)
        assertEquals(before, asked.size)
    }
}
