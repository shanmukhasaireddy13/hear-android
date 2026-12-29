package io.github.grapedjuice.ytmrs.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import io.github.grapedjuice.ytmrs.innertube.InnerTube
import io.github.grapedjuice.ytmrs.innertube.Resolved
import io.github.grapedjuice.ytmrs.innertube.Session
import io.github.grapedjuice.ytmrs.innertube.Source
import io.github.grapedjuice.ytmrs.innertube.StreamResolver
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A network where YouTube serves the first MiB of a song's file (about a minute) and answers
 * every later piece with a 403, fresh address or not.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
@OptIn(UnstableApi::class)
class RefusedPartwayTest {
    private val size = 3 * CUT + 17

    /** Which files are whole, by the mark in their address; the others stop at [CUT]. */
    private var whole = emptySet<String>()
    private var pieces = 0

    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val req = chain.request()
        val (code, body) = answer(req)
        Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(code).message("")
            .body(body.toResponseBody("application/octet-stream".toMediaType())).build()
    }.build()

    private fun answer(req: Request): Pair<Int, ByteArray> = when {
        req.url.host == "music.youtube.com" ->
            200 to """"INNERTUBE_CONTEXT_GL":"US","VISITOR_DATA":"VIS","INNERTUBE_CLIENT_VERSION":"1.20260101.00.00"""".toByteArray()
        req.url.encodedPath == "/youtubei/v1/player" -> {
            val from = if (req.header("Cookie") != null) "account" else req.header("X-YouTube-Client-Name")!!
            200 to playerAnswer(from).toByteArray()
        }
        req.url.encodedPath == "/master.m3u8" ->
            200 to "#EXTM3U\n#EXT-X-MEDIA:URI=\"https://manifest.googlevideo.com/234.m3u8\",TYPE=AUDIO,GROUP-ID=\"234\"\n".toByteArray()
        req.url.encodedPath == "/234.m3u8" ->
            200 to "#EXTM3U\n#EXTINF:5.0,\nhttps://rr1.googlevideo.com/segment\n#EXT-X-ENDLIST\n".toByteArray()
        req.url.encodedPath == "/videoplayback" -> {
            pieces++
            val (first, last) = req.url.queryParameter("range")!!.split('-').map { it.toLong() }
            if (first >= CUT && req.url.queryParameter("from") !in whole) 403 to ByteArray(0) else 200 to ByteArray((last - first + 1).toInt())
        }
        else -> 404 to ByteArray(0)
    }

    private fun playerAnswer(from: String): String {
        val formats = listOf(251 to "audio/webm", 140 to "audio/mp4").joinToString(",") { (itag, mime) ->
            """{"itag":$itag,"mimeType":"$mime","contentLength":"$size","approxDurationMs":"200000",
                "url":"https://rr1.googlevideo.com/videoplayback?from=$from&itag=$itag"}"""
        }
        return """{"playabilityStatus":{"status":"OK"},"streamingData":{
            "hlsManifestUrl":"https://manifest.googlevideo.com/master.m3u8","adaptiveFormats":[$formats]}}"""
    }

    private class Played(val upTo: Long, val sources: List<Source>)

    /**
     * Plays the song as the service does: each stream from where the one before it was refused,
     * until the song ends or is given up. HLS is refused as well.
     */
    private fun play(signedIn: Boolean): Played {
        val api = InnerTube(http)
        // Without a player script the TVs are passed over: visionOS as the account is the first left.
        if (signedIn) api.account = Session("SAPISID=abc123", visitorData = "VISITOR")
        val resolver = StreamResolver(api)
        val songs = FailedSongs()
        val sources = ArrayList<Source>()
        var at = 0L
        while (at < size) {
            check(sources.size < 50) { "it goes round in circles: $sources" }
            val refused = try {
                val found = runBlocking { resolver.resolve("song1") }
                sources += found.source
                if (found is Resolved.File) at = read(resolver, found, at)
                if (at < size) found.source else break
            } catch (_: IOException) {
                null
            }
            if (!songs.again("song1", otherStream = refused != null && resolver.noteRefusal("song1", refused), most = 2)) break
        }
        return Played(at, sources)
    }

    /** Reads [found] on from [from]: where it ended, or was refused. */
    private fun read(resolver: StreamResolver, found: Resolved.File, from: Long): Long {
        val s = found.stream
        val stream = FileStream("song1", found.source, s.url, s.size, s.userAgent) {
            runBlocking { resolver.refresh("song1", found.source, s.size, found.want).url }
        }
        val source = ChunkedDataSource(http, stream)
        val buffer = ByteArray(64 * 1024)
        var at = from
        try {
            source.open(DataSpec.Builder().setUri(ChunkedDataSource.uriFor("song1")).setPosition(from).build())
            while (true) {
                val n = source.read(buffer, 0, buffer.size)
                if (n == C.RESULT_END_OF_INPUT) return at
                at += n
            }
        } catch (e: StreamRefused) {
            assertEquals(found.source, e.source)
            return at
        } finally {
            source.close()
        }
    }

    @Test
    fun aSongRefusedPartwayGoesOnAsTheAccountFromWhereItStopped() {
        whole = setOf("account")
        val played = play(signedIn = true)
        assertEquals(size, played.upTo)
        assertEquals(listOf(Source.VisionOs, Source.VisionOsHls, Source.VisionOsSignedIn), played.sources)
    }

    @Test
    fun aSongEveryStreamRefusesIsGivenUp() {
        val played = play(signedIn = true)
        assertEquals(CUT, played.upTo)
        assertEquals(played.sources.distinct(), played.sources, "no stream is asked for twice")
        // The first MiB in two pieces, then each file's next piece with three addresses.
        assertEquals(2 + 3 * played.sources.count { it != Source.VisionOsHls }, pieces)
    }

    @Test
    fun signedOutItIsGivenUpAfterTheThreeStreamsThereAre() {
        whole = setOf("account")
        val played = play(signedIn = false)
        assertTrue(played.upTo < size)
        assertEquals(listOf(Source.VisionOs, Source.VisionOsHls, Source.IosProducer), played.sources)
    }

    private companion object {
        const val CUT = 1024L * 1024
    }
}
