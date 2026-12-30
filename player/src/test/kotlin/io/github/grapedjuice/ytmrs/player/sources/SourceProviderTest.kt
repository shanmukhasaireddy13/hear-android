package io.github.grapedjuice.ytmrs.player.sources

import android.os.Build
import androidx.media3.common.ParserException
import androidx.media3.extractor.wav.WavExtractor
import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.Resolved
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.defaultHttpClient
import io.github.grapedjuice.ytmrs.innertube.sources.SourceClient
import io.github.grapedjuice.ytmrs.innertube.sources.SourceFinder
import io.github.grapedjuice.ytmrs.innertube.sources.SourceTimes
import io.github.grapedjuice.ytmrs.innertube.sources.UserSource
import io.github.grapedjuice.ytmrs.player.AudioProviders
import io.github.grapedjuice.ytmrs.player.AudioRequest
import io.github.grapedjuice.ytmrs.player.Quality
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import java.io.IOException
import java.lang.reflect.Field
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A WAV of [seconds] of silence, at so low a rate that it stays small. */
private fun wav(seconds: Int): ByteArray {
    val rate = 1000
    val data = rate * seconds
    return ByteBuffer.allocate(44 + data).order(ByteOrder.LITTLE_ENDIAN)
        .put("RIFF".toByteArray()).putInt(36 + data).put("WAVE".toByteArray())
        .put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate).putShort(1).putShort(8)
        .put("data".toByteArray()).putInt(data)
        .array()
}

/**
 * Media3's file readers look at the build's fingerprint, and Android's stand-in for tests has null
 * there, which they can't take. It is a constant to Java, so only this way gets at it.
 */
private fun nameTheBuild() {
    val unsafe = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)!!
    val field = Build::class.java.getField("FINGERPRINT")
    val base = unsafe.javaClass.getMethod("staticFieldBase", Field::class.java).invoke(unsafe, field)
    val at = unsafe.javaClass.getMethod("staticFieldOffset", Field::class.java).invoke(unsafe, field)
    unsafe.javaClass.getMethod("putObject", Any::class.java, Long::class.javaPrimitiveType, Any::class.java).invoke(unsafe, base, at, "none")
}

/** A source on this computer that has one song of 447 seconds, as [file], which it serves in parts. */
private class AddOn(@Volatile var file: ByteArray = wav(447)) : AutoCloseable {
    private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    val address = "127.0.0.1:${server.localPort}"

    /** The paths asked for. */
    val asked = CopyOnWriteArrayList<String>()

    /** The qualities the addresses of files were asked for in. */
    val qualities = CopyOnWriteArrayList<String>()

    /** What the file is answered with instead, one after another: a status and headers. */
    val instead = CopyOnWriteArrayList<Pair<Int, String>>()

    /** The song's id here: another one is another file. */
    @Volatile var track = "7"

    /** How long a search takes, in ms. */
    @Volatile var slow = 0L

    private val accepting: Thread

    init {
        accepting = Thread {
            while (true) {
                val conn = try {
                    server.accept()
                } catch (_: IOException) {
                    return@Thread
                }
                Thread {
                    try {
                        conn.use { answer(it) }
                    } catch (_: IOException) {
                    }
                }.apply { isDaemon = true }.start()
            }
        }.apply {
            isDaemon = true
            start()
        }
    }

    private fun answer(conn: Socket) {
        val head = StringBuilder()
        val from = conn.getInputStream()
        while (!head.endsWith("\r\n\r\n")) head.append(from.read().also { if (it < 0) return }.toChar())
        val path = head.split(' ')[1].substringBefore('?')
        asked += path
        when {
            path.endsWith("/manifest.json") -> say(conn, 200, """{"id":"mine","name":"Mine","version":"1","resources":["search","stream"],"settings":[{"key":"quality","default":"high","options":["high","low"]}],"allowDownloads":true}""".toByteArray())
            path.endsWith("/search") -> {
                Thread.sleep(slow)
                say(conn, 200, """{"tracks":[{"id":"$track","title":"Blue Monday","artist":"New Order","duration":447}]}""".toByteArray())
            }
            "/stream/" in path -> qualities.add(head.split(' ')[1].substringAfter("quality=")).also { say(conn, 200, """{"url":"http://$address/file/s3cret","codec":"wav","container":"wav"}""".toByteArray()) }
            else -> {
                instead.removeFirstOrNull()?.let { (code, headers) -> return say(conn, code, ByteArray(0), headers) }
                val (a, b) = Regex("(?i)range: bytes=(\\d+)-(\\d*)").find(head)!!.destructured
                val until = minOf(b.toIntOrNull() ?: Int.MAX_VALUE, file.size - 1)
                say(conn, 206, file.copyOfRange(a.toInt(), until + 1), "Content-Range: bytes $a-$until/${file.size}\r\n")
            }
        }
    }

    private fun say(conn: Socket, code: Int, body: ByteArray, headers: String = "") = conn.getOutputStream().run {
        write("HTTP/1.1 $code Said\r\n${headers}Content-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
        write(body)
        flush()
    }

    fun source(name: String) = UserSource("http://$address/t0ken", name, name.lowercase(), enabled = true, allowDownloads = true)
    fun files() = asked.count { it.startsWith("/file/") }

    override fun close() {
        server.close()
        // The port can still take a connection until the thread in accept() has left.
        accepting.join()
    }
}

class SourceProviderTest {
    init {
        nameTheBuild()
    }

    private val song = Track("a1", "Blue Monday", listOf(Link("New Order")), duration = 447)
    private val good = AddOn()
    private val other = AddOn()
    private var list = listOf(good.source("Good"), other.source("Other"))
    private var downloads = true
    private var allowed = true
    private val said = CopyOnWriteArrayList<String>()

    @Volatile private var ahead = 0L
    private fun now() = System.nanoTime() / 1_000_000 + ahead

    private val provider = run {
        val finder = SourceFinder(SourceClient(defaultHttpClient(), "9.9", SourceTimes(rest = 50), now = ::now)) { said += it }
        SourceProvider(finder, { list }, { downloads }, { allowed }, decodes = { it == "audio/raw" }, extractors = { arrayOf(WavExtractor()) }, now = ::now) { said += it }
    }

    @AfterTest fun close() {
        good.close()
        other.close()
        // Whatever happened, a source's host is all of it that was logged: a key can be in its name as well as in its address.
        assertTrue(said.none { good.address in it || other.address in it || "t0ken" in it || "s3cret" in it || "Good" in it || "Other" in it }, said.toString())
    }

    private fun <T> quickly(block: suspend () -> T): T = runBlocking { withTimeout(20_000) { block() } }

    private fun play(track: Track = song, at: Long = 0) = quickly { provider.find(AudioRequest(track, AudioRequest.Purpose.Play, Quality.Standard, at)) }
    private fun save(track: Track = song) = quickly { provider.find(AudioRequest(track, AudioRequest.Purpose.Download, Quality.Standard)) }

    @Test fun aSongPlaysFromTheFirstSourceThatHasIt() {
        val audio = assertNotNull(play())
        assertEquals("http://${good.address}/file/s3cret", audio.url)
        assertEquals(447_044L, audio.size)
        assertTrue(AudioProviders.usable(audio, System.currentTimeMillis()))
        assertEquals("Good", provider.nameOf(audio))
        // Its key is kept and logged, and gives nothing away.
        assertFalse("127.0.0.1" in audio.key || "t0ken" in audio.key || "s3cret" in audio.key)
        // Asked again, as when it's prepared once more, nothing is fetched.
        val before = good.asked.size
        assertEquals(audio, play())
        assertEquals(before, good.asked.size)
        assertTrue(other.asked.isEmpty())
        // It's read with a client that may reach the home network, as its source is there.
        val read = provider.client(audio).newCall(Request.Builder().url(audio.url).header("Range", "bytes=0-3").build()).execute().use { it.body.string() }
        assertEquals("RIFF", read)
    }

    @Test fun aSourceWhoseFileIsNoUseIsPassedOver() {
        good.instead += 404 to ""
        assertEquals("Other", provider.nameOf(assertNotNull(play())))
        assertEquals(1, good.files())
        // Not asked for the song for a minute, wherever it's found then.
        provider.failed(song, assertNotNull(play()), IOException("broken"))
        assertNull(play())
        assertEquals(1, good.files())
        ahead += 61_000
        assertEquals("Good", provider.nameOf(assertNotNull(play())))
    }

    @Test fun aFileThatIsntTheSongIsntPlayed() {
        val audio = assertNotNull(play())
        assertTrue(provider.accepts(song, audio, 447_000, null))
        assertFalse(provider.accepts(song, audio, 30_000, null))
        provider.failed(song, audio, IOException("not the song"))
        assertEquals("Other", provider.nameOf(assertNotNull(play())))
        // For ten minutes, and not for the one a server's error counts.
        ahead += 61_000
        provider.failed(song, assertNotNull(play()), ParserException.createForMalformedContainer("not audio", null))
        assertNull(play())
        ahead += 10 * 60_000
        assertNotNull(play())
        // One that doesn't say how long it runs isn't taken either.
        assertFalse(provider.accepts(song, audio, null, null))
    }

    /** A speaker is sent the file as it is: no player on the phone would notice that it's something else. */
    @Test fun aSpeakersFileIsCheckedBeforeItIsGiven() {
        fun cast() = quickly { provider.find(AudioRequest(song, AudioRequest.Purpose.Cast, Quality.Standard)) }
        assertEquals("Good", provider.nameOf(assertNotNull(cast())))
        ahead += 11 * 60_000
        good.file = wav(30)
        assertNull(cast())
        assertEquals("Other", provider.nameOf(assertNotNull(cast())))
    }

    @Test fun somePlaysAreYouTubes() {
        assertNull(play(at = 60_000), "picked up partway")
        assertNull(play(song.copy(video = true)))
        assertNull(play(song.copy(artists = emptyList())))
        allowed = false
        assertNull(play(), "on mobile data")
        provider.prefetch(song)
        allowed = true
        list = list.map { it.copy(enabled = false) }
        assertNull(play())
        assertTrue(good.asked.isEmpty() && other.asked.isEmpty())
    }

    /** What tells whether the next song is worth a try while YouTube turns every song down. */
    @Test fun itSaysWhetherASourceMayHaveASong() {
        assertTrue(provider.mayHave(song))
        assertFalse(provider.mayHave(song.copy(video = true)))
        allowed = false
        assertFalse(provider.mayHave(song), "on mobile data")
        allowed = true
        val on = list
        list = on.map { it.copy(enabled = false) }
        assertFalse(provider.mayHave(song), "all switched off")
        list = on.take(1)
        assertTrue(provider.mayHave(song))
        // Passed over for that song, and still there for another.
        provider.failed(song, assertNotNull(play()), ParserException.createForMalformedContainer("not audio", null))
        assertFalse(provider.mayHave(song))
        assertTrue(provider.mayHave(song.copy(id = "a2")))
        // Out of reach: for no song, for a minute.
        good.close()
        assertNull(play(song.copy(id = "a3", title = "True Faith")))
        assertFalse(provider.mayHave(song.copy(id = "a2")))
        ahead += 61_000
        assertTrue(provider.mayHave(song.copy(id = "a2")))
        assertTrue(good.asked.isNotEmpty() && other.asked.isEmpty())
    }

    @Test fun aLookupGoesOnWithoutThePlayThatAskedForIt() = runBlocking<Unit> {
        good.slow = 500
        // The next song's is begun early, and shared with its play.
        provider.prefetch(song)
        provider.prefetch(song)
        assertNull(withTimeoutOrNull(100) { provider.find(AudioRequest(song, AudioRequest.Purpose.Play, Quality.Standard)) })
        // (Long enough for a busy computer.)
        delay(3000)
        val before = good.asked.size
        assertNotNull(play())
        assertEquals(before, good.asked.size)
        assertEquals(1, good.asked.count { it.endsWith("/search") })
    }

    @Test fun aNewListIsAskedAfresh() {
        val old = assertNotNull(play())
        list = listOf(other.source("Other"))
        provider.changed()
        assertEquals("Other", provider.nameOf(assertNotNull(play())))
        // What plays already plays on.
        assertEquals("Good", provider.nameOf(old))
        assertNotNull(provider.client(old))
    }

    @Test fun aFreshAddressIsForTheSameFile() {
        val audio = assertNotNull(play())
        val again = assertNotNull(quickly { provider.refresh(song, audio) })
        assertEquals(audio.key, again.key)
        assertEquals(2, good.asked.count { it.endsWith("/search") })
        good.track = "8"
        assertNull(quickly { provider.refresh(song, audio) })
        assertTrue(other.asked.isEmpty())
        assertNull(quickly { provider.refresh(song, Resolved.External("sources", "unknown", "https://example.com/a")) })
    }

    @Test fun aSongGoesOnInTheQualityItBeganIn() {
        val audio = assertNotNull(play())
        list = list.map { it.copy(quality = "low") }
        provider.changed()
        // Its address ran out while it plays: a file in the new quality would be another one.
        assertNotNull(quickly { provider.refresh(song, audio) })
        // The next time it starts, it is in the new one.
        assertNotNull(play())
        assertEquals(listOf("high", "high", "low"), good.qualities.toList())
    }

    @Test fun downloadsComeFromSourcesWhenTheyMay() {
        downloads = false
        assertNull(save())
        downloads = true
        assertNull(save(song.copy(duration = null)), "its length has to be known")
        list = list.map { it.copy(allowDownloads = false) }
        assertNull(save())
        assertTrue(good.asked.isEmpty())
        list = listOf(good.source("Good"))
        val audio = assertNotNull(save())
        assertEquals(447_044L, audio.size)
        provider.saved(song, audio)
    }

    @Test fun aDownloadIsHeldToTheSong() {
        AddOn(wav(200)).use { wrong ->
            list = listOf(wrong.source("Wrong"), good.source("Good"))
            assertEquals("Good", provider.nameOf(assertNotNull(save())))
            // The wrong one isn't asked again for a while.
            val before = wrong.asked.size
            assertNotNull(save())
            assertEquals(before, wrong.asked.size)
        }
    }

    @Test fun aDownloadAsksOnceMoreBeforeItGoesOn() {
        good.instead += 503 to ""
        assertEquals("Good", provider.nameOf(assertNotNull(save())))
    }

    @Test fun aDownloadThatBreaksOffIsAskedForOnceMoreThenElsewhere() {
        fun next(name: String?, error: Throwable) {
            val audio = save()
            assertEquals(name, audio?.let(provider::nameOf))
            if (audio != null) provider.failed(song, audio, error)
        }
        val short = IOException("the file came out short")
        next("Good", short)
        next("Good", short)
        next("Other", short)
        // One that's no audio at all isn't asked for twice.
        next("Other", ParserException.createForMalformedContainer("not audio", null))
        next(null, short)
    }

    @Test fun aHeaderSaysWhatAFileIs() {
        val file = wav(447)
        val seen = look(file.size.toLong(), arrayOf(WavExtractor())) { at -> file.inputStream().apply { skip(at) } }
        assertEquals(447_000L, seen.durationMs)
        assertEquals("audio/raw", seen.format.sampleMimeType)
        assertEquals(1000, seen.format.sampleRate)
    }
}
