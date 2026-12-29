package io.github.grapedjuice.ytmrs.player

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.scheduler.Requirements
import io.github.grapedjuice.ytmrs.innertube.Resolved
import io.github.grapedjuice.ytmrs.innertube.Track
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.fail

/** Songs that break as they download, through the app's own download manager, one at a time. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class OfflineDownloadsTest {
    private val context = RuntimeEnvironment.getApplication()
    private lateinit var phone: LinkedPhone
    private lateinit var manager: DownloadManager
    private val offline get() = phone.services.offline

    /** Has every song: the file [has] gives, fetched with [http]. Asked on the download threads. */
    private class Provider(private val http: OkHttpClient? = null, private val has: () -> Resolved.External) : AudioProvider {
        override val id = PROVIDER
        val asked = CopyOnWriteArrayList<String>()

        override suspend fun find(request: AudioRequest): Resolved.External? {
            asked += request.track.id
            return has()
        }

        override fun client(audio: Resolved.External): OkHttpClient? = http
    }

    @Before
    fun start() {
        phone = LinkedPhone(context)
        runBlocking {
            // Read now, neither can change what the test sets further down.
            offline.index.loaded()
            phone.services.playbackPrefs.loaded.await()
        }
        // The Wi-Fi only setting is handed on while there is no manager for it to hold back.
        phone.idle()
        manager = offline.manager
        manager.requirements = Requirements(0)
        manager.maxParallelDownloads = 1
        manager.resumeDownloads()
    }

    @After
    fun stop() {
        try {
            if (::manager.isInitialized) manager.release()
        } finally {
            if (::phone.isInitialized) {
                try {
                    phone.services.audio.remove(PROVIDER)
                } finally {
                    phone.close()
                }
            }
        }
    }

    /** Asks for the song as [Offline.download] does, without its service. */
    private fun download(id: String) {
        offline.index.add(Track(id, "Song $id"), null, System.currentTimeMillis())
        manager.addDownload(
            DownloadRequest.Builder(id, ChunkedDataSource.uriFor(id))
                .setCustomCacheKey(id)
                .setData(Offline.requestData(DownloadFormat.Aac, Quality.Standard).toByteArray())
                .build(),
        )
    }

    /** Waits until all of [ids] are [status], however slow the machine, or fails saying what they are. */
    private fun until(status: DownloadStatus, vararg ids: String) {
        val end = System.nanoTime() + 10_000_000_000L
        do {
            phone.pass(50)
            Thread.sleep(5)
            if (ids.all { offline.states.value[it]?.status == status }) return
        } while (System.nanoTime() < end)
        fail("not all $status: ${offline.states.value}")
    }

    @Test
    fun `a song that breaks fails alone, and the next ones are still tried`() {
        val provider = Provider { throw NoSuchMethodError("not on this phone") }
        phone.services.audio.add(provider)
        val songs = listOf("aaaaaaaaaaa", "bbbbbbbbbbb", "ccccccccccc")
        songs.forEach(::download)
        until(DownloadStatus.Failed, *songs.toTypedArray())
        assertEquals(songs, provider.asked.toList())
    }

    @Test
    fun `a song that broke partway is kept whole when asked for again`() {
        val requests = AtomicInteger()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val body = if (requests.incrementAndGet() == 1) Breaks().buffer() else file()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("")
                // The reader takes the length from the header.
                .header("Content-Length", "$SIZE")
                .body(body.asResponseBody("application/octet-stream".toMediaType(), SIZE)).build()
        }.build()
        val provider = Provider(http) { Resolved.External(PROVIDER, "file", "https://example.com/song") }
        phone.services.audio.add(provider)
        val song = "aaaaaaaaaaa"
        download(song)
        until(DownloadStatus.Failed, song)
        download(song)
        until(DownloadStatus.Done, song)
        assertNotNull(offline.playable(song))
        assertTrue(offline.cache.isCached(song, 0, SIZE))
        assertEquals(2, requests.get())
        assertEquals(listOf(song, song), provider.asked.toList())
    }

    /** The file as far as its middle, where reading it breaks. */
    private class Breaks : ForwardingSource(file()) {
        private var left = SIZE / 2

        override fun read(sink: Buffer, byteCount: Long): Long {
            if (left == 0L) throw StackOverflowError("too deep")
            return super.read(sink, minOf(byteCount, left)).also { left -= it }
        }
    }

    private companion object {
        const val PROVIDER = "test"
        const val SIZE = 100_000L

        fun file(): Buffer = Buffer().write(ByteArray(SIZE.toInt()))
    }
}
