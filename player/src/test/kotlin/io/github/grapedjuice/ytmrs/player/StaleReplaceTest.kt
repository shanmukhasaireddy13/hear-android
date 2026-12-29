package io.github.grapedjuice.ytmrs.player

import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.NoSampleRenderer
import androidx.media3.exoplayer.RenderersFactory
import io.github.grapedjuice.ytmrs.innertube.ApiError
import io.github.grapedjuice.ytmrs.innertube.AudioStream
import io.github.grapedjuice.ytmrs.innertube.ChallengeSolver
import io.github.grapedjuice.ytmrs.innertube.NeedsAccount
import io.github.grapedjuice.ytmrs.innertube.NoStream
import io.github.grapedjuice.ytmrs.innertube.Refused
import io.github.grapedjuice.ytmrs.innertube.Unavailable
import io.github.grapedjuice.ytmrs.innertube.InnerTube
import io.github.grapedjuice.ytmrs.innertube.PlayerClient
import io.github.grapedjuice.ytmrs.innertube.PlayerScript
import io.github.grapedjuice.ytmrs.innertube.Resolved
import io.github.grapedjuice.ytmrs.innertube.Session
import io.github.grapedjuice.ytmrs.innertube.Solved
import io.github.grapedjuice.ytmrs.innertube.Source
import io.github.grapedjuice.ytmrs.innertube.StreamResolver
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.Want
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.After
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.UnknownHostException
import java.nio.ByteBuffer
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The next song was prepared in standard quality for a passing reason ([StaleStreams]): it is
 * put in its own place again, asked for anew and then plays in High. A real player, the real
 * services and resolver, against canned answers.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
@OptIn(UnstableApi::class)
class StaleReplaceTest {
    private val context = RuntimeEnvironment.getApplication()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val file = silence(seconds = 40)

    /** Holds the next song's first answer until the look after the song before it is over. */
    private val held = CountDownLatch(1)

    /** Each request for a song's stream or file: the song, and who asked or which itag. */
    private val asked = CopyOnWriteArrayList<String>()
    private var player: ExoPlayer? = null

    /** The network is gone for the players' requests. */
    @Volatile private var down = false

    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val req = chain.request()
        val (code, body) = answer(req)
        Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(code).message("")
            .body(body.toResponseBody("application/octet-stream".toMediaType())).build()
    }.build()

    private fun text(code: Int, body: String) = code to body.toByteArray()

    private fun answer(req: Request): Pair<Int, ByteArray> = when {
        req.url.toString() == PlayerScript.IFRAME_API -> text(200, "player\\/abcdef12\\/")
        req.url.encodedPath.startsWith("/s/player/") -> text(200, "signatureTimestamp:20000")
        req.url.host == "music.youtube.com" && req.url.encodedPath == "/" ->
            text(200, """"INNERTUBE_CONTEXT_GL":"US","VISITOR_DATA":"VIS","INNERTUBE_CLIENT_VERSION":"1.20260101.00.00"""")
        req.url.encodedPath == "/youtubei/v1/player" -> playerAnswer(req)
        req.url.encodedPath == "/videoplayback" -> {
            asked += "${req.url.queryParameter("song")} file ${req.url.queryParameter("itag")}"
            val (first, last) = req.url.queryParameter("range")!!.split('-').map { it.toInt() }
            200 to file.copyOfRange(first, minOf(last + 1, file.size))
        }
        else -> text(404, "")
    }

    private fun playerAnswer(req: Request): Pair<Int, ByteArray> {
        val body = Buffer().also { req.body!!.writeTo(it) }.readUtf8()
        val song = InnerTube.json.parseToJsonElement(body).toString().substringAfter("\"videoId\":\"").substringBefore('"')
        val web = req.header("User-Agent") == PlayerClient.WEB_UA
        val first = asked.none { it == "$song web" }
        asked += "$song ${if (web) "web" else "plain"}"
        if (down) throw UnknownHostException("no network")
        if (web && song == "b" && first) {
            held.await(30, TimeUnit.SECONDS)
            return text(503, "")
        }
        val itag = if (web) 774 else 251
        return text(
            200,
            """{"playabilityStatus":{"status":"OK"},"streamingData":{"adaptiveFormats":[{"itag":$itag,"mimeType":"audio/webm",
                "contentLength":"${file.size}","approxDurationMs":"40000","url":"https://rr1.googlevideo.com/videoplayback?song=$song&itag=$itag"}]}}""",
        )
    }

    /** The services, with their requests answered here. */
    private fun services(): YtmServices {
        forget()
        val services = YtmServices.get(context)
        until("the saved account is read") { services.accountLoaded.isCompleted }
        val api = InnerTube(http)
        api.account = Session("SAPISID=abc123", visitorData = "VISITOR")
        val solver = object : ChallengeSolver {
            override suspend fun prepared(playerId: String): Int? = null
            override suspend fun prepare(playerId: String, source: String, sts: Int) {}
            override suspend fun solve(playerId: String, n: String?, sig: String?) = Solved(n, sig)
        }
        // The script is there before the first song, which would else give up on it on a slow machine.
        val scripts = PlayerScript(http, solver)
        runBlocking { scripts.current() }
        val resolver = StreamResolver(api, scripts = scripts)
        resolver.premiumByHand = { true }
        resolver.wantNow = { Want.High }
        set(services, "http", http)
        set(services, "api", api)
        set(services, "resolver", resolver)
        return services
    }

    private fun set(of: Any, name: String, value: Any) = of.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(of, value)

    private fun forget() = YtmServices::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)

    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    /** Lets time pass until [done], however slow the machine, or fails saying [what] never came. */
    private fun until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000L
        do {
            pass(50)
            Thread.sleep(5)
            if (done()) return
        } while (System.nanoTime() < end)
        fail("$what never came: $asked, ${player?.playbackState}, ${player?.playerError}, at ${player?.currentPosition} ms")
    }

    /** No played songs are kept: a whole copy of the small file would stand in for the network. */
    private fun YtmServices.keepNoSongs() {
        until("the playing settings") { playingPrefs.loaded.isCompleted }
        playingPrefs.setSongCacheMb(0)
        assertEquals(0, playingPrefs.songCacheMb.value)
    }

    @After
    fun stop() {
        held.countDown()
        player?.release()
        scope.cancel()
        forget()
    }

    private fun ExoPlayer.stream(index: Int): Resolved.File? =
        (getMediaItemAt(index).localConfiguration?.tag as? Looked)?.stream as? Resolved.File

    /** The queue's ids in the order they play. */
    private fun ExoPlayer.playOrder(): List<String> = buildList {
        var i = currentTimeline.getFirstWindowIndex(shuffleModeEnabled)
        while (i >= 0) {
            add(getMediaItemAt(i).mediaId)
            i = currentTimeline.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, shuffleModeEnabled)
        }
    }

    /** A player whose songs find their streams as the app's do, with nothing to hear. */
    private fun exoPlayer(services: YtmServices): ExoPlayer {
        // No audio renderer, so the position goes by the test's clock. The fake audio track takes
        // what it is given as played: on a slow machine the song is at its end at once.
        val silent = object : NoSampleRenderer() {
            override fun getName() = "silent"
            override fun render(positionUs: Long, elapsedRealtimeUs: Long) {}
        }
        // The player calls itself stuck when its position hasn't moved for so long by the test's
        // clock. That clock jumps, and a slow machine's playback thread has not reported one yet.
        val never = Int.MAX_VALUE
        return ExoPlayer.Builder(context, RenderersFactory { _, _, _, _, _ -> arrayOf(silent) })
            .setMediaSourceFactory(ResolvingMediaSource.Factory(services, scope))
            .setStuckPlayingDetectionTimeoutMs(never)
            .setStuckPlayingNotEndingTimeoutMs(never)
            .setStuckBufferingDetectionTimeoutMs(never)
            .setStuckSuppressedDetectionTimeoutMs(never)
            .build()
            .also { player = it }
    }

    @Test
    fun aProvisionalNextSongIsPreparedAgainInItsPlaceAndPlaysInHigh() {
        val services = services()
        val exo = exoPlayer(services)
        val main = Handler(Looper.getMainLooper())
        val swap = SwapPlayer(exo, main)
        swap.setShuffleOrder(QueueShuffleOrder(IntArray(0)))
        val stale = StaleStreams(services, main)
        stale.attach(swap, scope)
        swap.setMediaItems(listOf("a", "b", "c", "d", "e", "f").map { Track(it, "Song $it").toMediaItem() })
        swap.shuffleModeEnabled = true
        // "a" then "b", whatever the shuffle made of the rest.
        swap.setShuffleOrder(QueueShuffleOrder(intArrayOf(0, 1, 5, 2, 4, 3)))
        var moves = 0
        var stalls = 0
        // So slowly that the song does not near its end however long the machine takes.
        swap.setPlaybackSpeed(0.001f)
        swap.prepare()
        swap.play()
        until("the first song") { swap.playbackState == Player.STATE_READY && exo.stream(0) != null }
        exo.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
                if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) moves++
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                stalls++
            }
        })
        val order = exo.playOrder()
        // The next one is found only after the look that follows the first song's start, as
        // where it is asked for near that song's end.
        until("the next song is asked for") { "b web" in asked }
        pass(12_000)
        held.countDown()
        until("its standard stream") { exo.stream(1)?.provisional == true }
        assertEquals(251, exo.stream(1)!!.stream.itag)
        until("its High stream") { exo.stream(1)?.source == Source.WebMusicSignedIn }
        assertEquals(774, exo.stream(1)!!.stream.itag)
        assertEquals(2, asked.count { it == "b web" }, "really asked for again, once")
        assertEquals("b", exo.getMediaItemAt(1).mediaId)
        assertEquals("Song b", exo.getMediaItemAt(1).mediaMetadata.title.toString())
        assertEquals(order, exo.playOrder())
        assertEquals(1, exo.nextMediaItemIndex)
        // The song playing went on as it was.
        assertEquals(0, exo.currentMediaItemIndex)
        assertEquals(0, moves)
        assertEquals(0, stalls)
        assertEquals(1, asked.count { it == "a web" })
        swap.seekToNextMediaItem()
        until("the next song plays") { swap.currentMediaItemIndex == 1 && swap.playbackState == Player.STATE_READY && "b file 774" in asked }
        assertEquals(774, exo.stream(1)!!.stream.itag)
        stale.detach()
    }

    @Test
    fun theNetworkDroppingWhileTheNextSongIsPreparedAgainLeavesItsStream() {
        val services = services()
        services.keepNoSongs()
        val exo = exoPlayer(services)
        val swap = SwapPlayer(exo, Handler(Looper.getMainLooper()))
        val stale = StaleStreams(services, Handler(Looper.getMainLooper()))
        stale.attach(swap, scope)
        swap.setMediaItems(listOf("a", "b").map { Track(it, "Song $it").toMediaItem() })
        swap.setPlaybackSpeed(0.001f)
        swap.prepare()
        swap.play()
        until("the first song") { swap.playbackState == Player.STATE_READY && exo.stream(0) != null }
        until("the next song is asked for") { "b web" in asked }
        pass(12_000)
        held.countDown()
        until("its standard stream") { exo.stream(1)?.provisional == true }
        down = true
        until("it is asked for again") { asked.count { it == "b web" } == 2 }
        until("a stream for it") { exo.stream(1) != null || exo.playerError != null }
        assertEquals(251, exo.stream(1)!!.stream.itag)
        assertEquals(true, exo.stream(1)!!.provisional, "still to be asked for again")
        swap.seekToNextMediaItem()
        until("the next song plays") { swap.currentMediaItemIndex == 1 && swap.playbackState == Player.STATE_READY && "b file 251" in asked }
        stale.detach()
    }

    /** "c" alone, put in its place with a stream of [account]'s handed over, while the network is gone. */
    private fun handedOver(account: String): ExoPlayer {
        val services = services()
        services.keepNoSongs()
        val exo = exoPlayer(services)
        val stream = AudioStream("https://rr1.googlevideo.com/videoplayback?song=c&itag=251", 251, file.size.toLong(), 40_000, null, "audio/webm", "agent")
        val who = Session("SAPISID=$account", visitorData = "VISITOR").who
        val had = Looked(Resolved.File(stream, Source.VisionOs, Want.Play, provisional = true), Want.High, who)
        down = true
        exo.setMediaItem(Track("c", "Song c").toMediaItem().buildUpon().setTag(Replacing(had)).build())
        exo.prepare()
        until("an outcome") { exo.stream(0) != null || exo.playerError != null }
        return exo
    }

    @Test
    fun aHandedOverStreamIsForTheFirstPrepareAlone() {
        val exo = handedOver("abc123")
        assertEquals(251, exo.stream(0)!!.stream.itag)
        // As the player's own recovery does.
        exo.stop()
        exo.prepare()
        until("its failure") { exo.playerError != null }
    }

    @Test
    fun aStreamHandedOverByAnotherAccountIsNotPlayed() {
        val exo = handedOver("def456")
        assertNull(exo.stream(0))
        assertNotNull(exo.playerError)
    }

    @Test
    fun onlyTheNetworksTroubleLeavesTheOldStream() {
        for (e in listOf(UnknownHostException(), IOException("cut"), ApiError(503, ""), ApiError(429, ""))) {
            assertTrue(networkFailed(e), "$e")
        }
        val no = Refused("LOGIN_REQUIRED", "")
        for (e in listOf(no, NeedsAccount(no), NoStream("none"), Unavailable(), ApiError(400, ""), IllegalStateException())) {
            assertFalse(networkFailed(e), "$e")
        }
    }

    private companion object {
        /** [seconds] of silence as Matroska with plain PCM in it (8 kHz, one channel, 16 bits). */
        fun silence(seconds: Int): ByteArray {
            fun element(id: Long, body: ByteArray): ByteArray {
                val out = ByteArrayOutputStream()
                val bytes = ByteBuffer.allocate(8).putLong(id).array().dropWhile { it == 0.toByte() }
                out.write(bytes.toByteArray())
                // The size, always in eight bytes.
                out.write(ByteBuffer.allocate(8).putLong(body.size.toLong() or (1L shl 56)).array())
                out.write(body)
                return out.toByteArray()
            }
            fun number(id: Long, value: Long) = element(id, ByteBuffer.allocate(8).putLong(value).array())
            fun real(id: Long, value: Double) = element(id, ByteBuffer.allocate(8).putDouble(value).array())
            fun string(id: Long, value: String) = element(id, value.toByteArray())
            fun all(vararg parts: ByteArray) = ByteArrayOutputStream().apply { parts.forEach { write(it) } }.toByteArray()

            val header = element(0x1A45DFA3, all(string(0x4282, "matroska"), number(0x4287, 2), number(0x4285, 2)))
            val info = element(0x1549A966, all(number(0x2AD7B1, 1_000_000), real(0x4489, seconds * 1000.0)))
            val audio = element(0xE1, all(real(0xB5, 8000.0), number(0x9F, 1), number(0x6264, 16)))
            val track = element(0xAE, all(number(0xD7, 1), number(0x73C5, 1), number(0x83, 2), string(0x86, "A_PCM/INT/LIT"), audio))
            val clusters = (0 until seconds).map { second ->
                val blocks = (0 until 10).map { i ->
                    val at = i * 100
                    element(0xA3, byteArrayOf(0x81.toByte(), (at shr 8).toByte(), at.toByte(), 0x80.toByte()) + ByteArray(1600))
                }
                element(0x1F43B675, all(number(0xE7, second * 1000L), *blocks.toTypedArray()))
            }
            return all(header, element(0x18538067, all(info, element(0x1654AE6B, track), *clusters.toTypedArray())))
        }
    }
}
