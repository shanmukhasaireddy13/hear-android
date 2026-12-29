package io.github.grapedjuice.ytmrs.player

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.BaseMediaSource
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.SinglePeriodTimeline
import androidx.media3.exoplayer.upstream.Allocator
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import io.github.grapedjuice.ytmrs.innertube.AudioStream
import io.github.grapedjuice.ytmrs.innertube.InnerTube
import io.github.grapedjuice.ytmrs.innertube.Resolved
import io.github.grapedjuice.ytmrs.innertube.Session
import io.github.grapedjuice.ytmrs.innertube.Source
import io.github.grapedjuice.ytmrs.innertube.StreamResolver
import io.github.grapedjuice.ytmrs.innertube.Want
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * When [StaleStreams] looks at the queue again. A real player that is never prepared, with items
 * that say what was found for them, on the test's clock.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
@OptIn(UnstableApi::class)
class StaleLookTest {
    private val context = RuntimeEnvironment.getApplication()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private var player: ExoPlayer? = null

    /** The id of each item a source was made for: once when queued, once each time it is put in its place again. */
    private val made = CopyOnWriteArrayList<String>()

    /** How long the songs say they are. */
    private var durationMs = C.TIME_UNSET

    private class Unread(private val item: MediaItem, private val durationMs: Long) : BaseMediaSource() {
        // As the real source does, it takes the stream handed over off the item, and here finds the same one again.
        override fun getMediaItem(): MediaItem =
            (item.localConfiguration?.tag as? Replacing)?.let { item.buildUpon().setTag(it.had).build() } ?: item
        override fun isSingleWindow() = durationMs == C.TIME_UNSET
        override fun getInitialTimeline(): Timeline? = if (durationMs == C.TIME_UNSET) {
            null
        } else {
            SinglePeriodTimeline(durationMs * 1000, true, false, false, null, item)
        }
        override fun prepareSourceInternal(mediaTransferListener: TransferListener?) = Unit
        override fun maybeThrowSourceInfoRefreshError() = Unit
        override fun createPeriod(id: MediaSource.MediaPeriodId, allocator: Allocator, startPositionUs: Long): MediaPeriod =
            throw UnsupportedOperationException()
        override fun releasePeriod(mediaPeriod: MediaPeriod) = Unit
        override fun releaseSourceInternal() = Unit
    }

    private val sources = object : MediaSource.Factory {
        override fun setDrmSessionManagerProvider(drmSessionManagerProvider: DrmSessionManagerProvider) = this
        override fun setLoadErrorHandlingPolicy(loadErrorHandlingPolicy: LoadErrorHandlingPolicy) = this
        override fun getSupportedTypes() = intArrayOf(C.CONTENT_TYPE_OTHER)
        override fun createMediaSource(mediaItem: MediaItem): MediaSource {
            made += mediaItem.mediaId
            return Unread(mediaItem, durationMs)
        }
    }

    private fun set(of: Any, name: String, value: Any) = of.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(of, value)

    private fun forget() = YtmServices::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)

    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private val session = Session("SAPISID=abc123", visitorData = "VISITOR")

    private fun services(): YtmServices {
        forget()
        val services = YtmServices.get(context)
        // Nothing of the start may come in during the test.
        val end = System.nanoTime() + 20_000_000_000L
        while (!(services.accountLoaded.isCompleted && services.playbackPrefs.loaded.isCompleted)) {
            assertTrue(System.nanoTime() < end, "the services never came up")
            pass(50)
            Thread.sleep(5)
        }
        val api = InnerTube()
        api.account = session
        val resolver = StreamResolver(api)
        resolver.wantNow = { Want.High }
        set(services, "api", api)
        set(services, "resolver", resolver)
        return services
    }

    @Suppress("UNCHECKED_CAST")
    private fun online(services: YtmServices): MutableStateFlow<Boolean> =
        YtmServices::class.java.getDeclaredField("_online").apply { isAccessible = true }.get(services) as MutableStateFlow<Boolean>

    private fun item(id: String, provisional: Boolean): MediaItem {
        val stream = AudioStream("https://example.com/$id", 251, 1, 1, null, "audio/webm", "agent")
        val found = Resolved.File(stream, Source.VisionOs, Want.Play, provisional = provisional)
        return MediaItem.Builder().setMediaId(id).setUri("https://example.com/$id").setTag(Looked(found, Want.High, session.who)).build()
    }

    /** "a" playing, then "b", which is standard for a passing reason however often it is asked for. */
    private fun attach(services: YtmServices, provisional: Boolean = true, on: CoroutineScope = scope): StaleStreams {
        val main = Handler(Looper.getMainLooper())
        val exo = ExoPlayer.Builder(context).setMediaSourceFactory(sources).build()
        player = exo
        val swap = SwapPlayer(exo, main)
        val stale = StaleStreams(services, main)
        stale.attach(swap, on)
        swap.setMediaItems(listOf(item("a", provisional = false), item("b", provisional)))
        return stale
    }

    private fun again() = made.count { it == "b" } - 1

    /** Runs what is dispatched to it only when told to, on a thread that is not the main one. */
    private class OffMain : CoroutineDispatcher() {
        private val queued = ConcurrentLinkedQueue<Runnable>()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            queued += block
        }

        fun run() = thread { while (true) (queued.poll() ?: break).run() }.join()
    }

    /** As the player tells it when an item has been prepared. */
    private fun StaleStreams.prepared() = onTimelineChanged(Timeline.EMPTY, Player.TIMELINE_CHANGE_REASON_SOURCE_UPDATE)

    @After
    fun stop() {
        player?.release()
        scope.cancel()
        forget()
    }

    @Test
    fun anItemHeldBackByTheGapIsLookedAtAgainWhenItEnds() {
        val stale = attach(services())
        pass(0)
        assertEquals(1, again())
        stale.prepared()
        // The look after it was prepared is too soon.
        pass(9_000)
        assertEquals(1, again())
        pass(2_000)
        assertEquals(2, again())
        // And twice as long the next time.
        stale.prepared()
        pass(17_000)
        assertEquals(2, again())
        pass(3_000)
        assertEquals(3, again())
        // Not after it was let go.
        stale.prepared()
        pass(6_000)
        stale.detach()
        pass(10 * 60_000)
        assertEquals(3, again())
    }

    @Test
    fun theNetworkBeingBackMakesALook() {
        val services = services()
        val online = online(services)
        online.value = false
        attach(services)
        pass(60_000)
        assertEquals(0, again())
        online.value = true
        pass(0)
        assertEquals(1, again())
        assertEquals(1, made.count { it == "a" })
        // Just prepared again, it waits out the shortest gap however often the network flips.
        repeat(3) {
            online.value = false
            online.value = true
            pass(3_000)
        }
        assertEquals(1, again())
        pass(1_500)
        assertEquals(2, again())
    }

    @Test
    @Suppress("UNCHECKED_CAST")
    fun theNetworkBeingBackTouchesTheCountsOnTheMainThreadAlone() {
        val services = services()
        val online = online(services)
        val other = OffMain()
        val stale = attach(services, on = CoroutineScope(scope.coroutineContext + other))
        other.run()
        pass(0)
        // Once more, at the end of the gap, so that there is a count to start over.
        stale.prepared()
        pass(11_000)
        val counts = StaleStreams::class.java.getDeclaredField("replaced").apply { isAccessible = true }.get(stale) as Map<String, Replaced>
        assertEquals(1, counts.getValue("b").times)
        online.value = false
        other.run()
        online.value = true
        other.run()
        assertEquals(1, counts.getValue("b").times)
        pass(0)
        assertEquals(0, counts.getValue("b").times)
        stale.detach()
    }

    @Test
    fun aSongThatHadItsTurnStartsOver() {
        attach(services())
        pass(0)
        assertEquals(1, again())
        val exo = player!!
        exo.seekTo(1, 0)
        pass(0)
        exo.seekTo(0, 0)
        pass(0)
        assertEquals(2, again())
    }

    @Test
    fun afterFiveTimesInARowNoLookIsMadeForItAlone() {
        val stale = attach(services())
        pass(0)
        // Each gap over, the look it was held for.
        for (gap in listOf(10_000L, 20_000L, 40_000L, 80_000L)) {
            stale.prepared()
            pass(gap + 1_000)
        }
        assertEquals(5, again())
        stale.prepared()
        pass(10 * 60_000)
        assertEquals(5, again())
        // A look made for another reason still does it.
        stale.prepared()
        pass(5_000)
        assertEquals(6, again())
        stale.detach()
    }

    @Test
    fun aChangeOfQualityOrAccountStartsOver() {
        val services = services()
        val stale = attach(services)
        pass(0)
        stale.prepared()
        pass(11_000)
        // Prepared again twice, at 10 s now, and held for twice as long.
        assertEquals(2, again())
        // A change starts the count over: only the shortest gap stays, to 20 s.
        services.resolver.wantNow = { Want.Play }
        stale.prepared()
        pass(5_000)
        assertEquals(2, again())
        pass(4_500)
        assertEquals(3, again())
        stale.prepared()
        pass(11_000)
        // And at 30 s, held until 50 s but for the change of account.
        assertEquals(4, again())
        services.api.account = Session("SAPISID=def456", visitorData = "VISITOR")
        stale.prepared()
        pass(5_000)
        assertEquals(4, again())
        pass(4_500)
        assertEquals(5, again())
        stale.detach()
    }

    @Test
    fun aCopyThatFitsDoesNotStartTheCountOfOneThatDoesNotOver() {
        val stale = attach(services())
        player!!.addMediaItem(item("b", provisional = false))
        pass(0)
        fun redone() = made.count { it == "b" } - 2
        assertEquals(1, redone())
        stale.prepared()
        pass(11_000)
        assertEquals(2, redone())
        // Held for twice as long now.
        stale.prepared()
        pass(11_000)
        assertEquals(2, redone())
        stale.detach()
    }

    @Test
    fun nearACrossfadeNothingIsPreparedAgainUntilTheSongChanges() {
        val services = services()
        val end = System.nanoTime() + 20_000_000_000L
        // Read first, or the reading would put Off back.
        while (!services.playingPrefs.loaded.isCompleted) {
            assertTrue(System.nanoTime() < end, "the playing settings never came")
            pass(50)
            Thread.sleep(5)
        }
        services.playingPrefs.setBetween(Between.Crossfade)
        durationMs = 40_000
        val stale = attach(services, provisional = false)
        pass(0)
        val exo = player!!
        // 25 s left of the song.
        exo.seekTo(0, 15_000)
        pass(0)
        exo.addMediaItem(item("c", provisional = false))
        exo.replaceMediaItem(2, item("c", provisional = true))
        fun redone() = made.count { it == "c" } - 2
        stale.prepared()
        pass(5_000)
        assertEquals(0, redone())
        exo.seekTo(1, 0)
        pass(0)
        assertEquals(1, redone())
        stale.detach()
    }

    @Test
    fun aPreparedSongsFirstLookAsksAboutPremiumAnew() {
        val services = services()
        val requests = AtomicInteger()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            requests.incrementAndGet()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(404).message("")
                .body("".toResponseBody()).build()
        }.build()
        val api = InnerTube(http)
        api.account = session
        // The check's memory goes by the same clock as the look.
        val resolver = StreamResolver(api, clock = { SystemClock.elapsedRealtime() })
        resolver.wantNow = { Want.High }
        set(services, "api", api)
        set(services, "resolver", resolver)
        fun premium() = runBlocking(Dispatchers.IO) { resolver.isPremium(session) }

        val stale = attach(services, provisional = false)
        pass(0)
        // "b" is prepared while the check fails, so it is standard.
        assertFalse(premium())
        val asked = requests.get()
        player!!.replaceMediaItem(1, item("b", provisional = true))
        stale.prepared()
        val before = again()
        var waited = 0
        while (again() == before) {
            assertTrue(waited < 60_000, "never looked at")
            pass(100)
            waited += 100
        }
        assertFalse(premium())
        assertTrue(requests.get() > asked, "the failure was still remembered")
        stale.detach()
    }
}
