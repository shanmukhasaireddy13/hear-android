package io.github.grapedjuice.ytmrs.player

import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import io.github.grapedjuice.ytmrs.innertube.Source
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException

/**
 * One resolved audio file of a song, shared by every read of it: a 403 swaps in a fresh
 * URL for all of them.
 */
class FileStream(
    val videoId: String,
    val source: Source,
    /** Empty for a file kept from before, until a piece of it has to be fetched after all. */
    @Volatile var url: String,
    val size: Long,
    val userAgent: String,
    /** Gets a fresh URL for the same file (same size), on a 403. */
    private val refreshUrl: () -> String,
) {
    private var refreshes = 0

    /**
     * A fresh URL, at most [MAX_REFRESHES] times per song; a 403 after that means the
     * stream is refused. A refresh that fails for another reason (offline, the file
     * changed size, a bad answer) is an ordinary error, not a refusal.
     */
    @Synchronized
    fun refresh(seen: String) {
        if (url != seen) return
        if (refreshes >= MAX_REFRESHES) throw StreamRefused(videoId, source)
        url = try {
            refreshUrl().also { refreshes++ }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw InterruptedIOException("interrupted")
        } catch (e: InterruptedIOException) {
            throw e
        } catch (e: Exception) {
            throw SongIOException(videoId, "could not refresh the stream of $videoId", e)
        }
    }

    companion object {
        const val MAX_REFRESHES = 2
    }
}

/** An error while reading one song's stream; [videoId] names the song it belongs to. */
open class SongIOException(val videoId: String, message: String, cause: Throwable? = null) : IOException(message, cause)

/** HTTP 403 for a file even with fresh URLs: the stream is refused on this network. */
class StreamRefused(videoId: String, val source: Source, cause: Throwable? = null) :
    SongIOException(videoId, "the stream of $videoId was refused", cause)

/** The song's stream could not be found (the player API failed or refused it). */
class ResolveFailed(videoId: String, cause: Throwable) :
    SongIOException(videoId, "could not resolve the stream of $videoId", cause)

/** The byte ranges a [ChunkedDataSource] reads; plain math, kept apart so it can be tested. */
object Ranges {
    /**
     * Where a read of a [size]-byte file that starts at [position] ends (exclusive), for a
     * requested [length] or [C.LENGTH_UNSET]; null when [position] is past the end.
     */
    fun end(position: Long, length: Long, size: Long): Long? {
        if (position < 0 || position > size) return null
        return if (length == C.LENGTH_UNSET.toLong()) size else minOf(size, position + length)
    }

    /** The last byte (inclusive) of the request that starts at [position], for a read ending at [end]. */
    fun chunkLast(position: Long, end: Long, chunk: Long = ChunkedDataSource.CHUNK): Long = minOf(end, position + chunk) - 1
}

/**
 * Reads a googlevideo file as a series of `&range=a-b` requests, the way the web player
 * fetches it: unranged requests to these URLs get throttled or cut off. Only a User-Agent
 * header is sent (the one of the client that gave the URL).
 */
@OptIn(UnstableApi::class)
class ChunkedDataSource(private val http: OkHttpClient, private val stream: FileStream) : BaseDataSource(true) {
    private var uri: Uri? = null
    private var position = 0L
    private var end = 0L
    private var chunkEnd = 0L
    private var response: Response? = null
    private var body: InputStream? = null
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        end = Ranges.end(dataSpec.position, dataSpec.length, stream.size)
            ?: throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        position = dataSpec.position
        chunkEnd = position
        opened = true
        transferStarted(dataSpec)
        return end - position
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (position >= end) return C.RESULT_END_OF_INPUT
        var attempt = 0
        while (true) {
            try {
                if (body == null || position >= chunkEnd) openChunk()
                val want = minOf(length.toLong(), chunkEnd - position).toInt()
                val n = body!!.read(buffer, offset, want)
                if (n < 0) throw IOException("short read at $position of ${stream.videoId}")
                position += n
                bytesTransferred(n)
                return n
            } catch (e: StreamRefused) {
                throw e
            } catch (e: InterruptedIOException) {
                throw e
            } catch (e: IOException) {
                closeChunk()
                attempt++
                if (attempt >= ATTEMPTS) throw e as? SongIOException ?: SongIOException(stream.videoId, "reading ${stream.videoId} failed", e)
                pause(400L * attempt * attempt)
            }
        }
    }

    /** The next piece from [position]: a GET of `url&range=a-b`, refreshing the URL on a 403. */
    private fun openChunk() {
        closeChunk()
        val last = Ranges.chunkLast(position, end)
        while (true) {
            val url = stream.url
            if (url.isEmpty()) {
                stream.refresh(url)
                continue
            }
            val req = Request.Builder()
                .url("$url&range=$position-$last")
                .header("User-Agent", stream.userAgent)
                // The bytes as stored: no transparent decompression to throw the counts off.
                .header("Accept-Encoding", "identity")
                .build()
            val resp = http.newCall(req).execute()
            // Only the id, the range and the status: never the URL.
            if (BuildConfig.DEBUG) Log.d(TAG, "${stream.videoId} (${stream.source}) range $position-$last: HTTP ${resp.code}")
            if (resp.code == 403) {
                resp.close()
                stream.refresh(url)
                continue
            }
            if (!resp.isSuccessful) {
                resp.close()
                throw IOException("HTTP ${resp.code} for ${stream.videoId} at $position")
            }
            val expected = last - position + 1
            val length = resp.body.contentLength()
            if (length >= 0 && length != expected) {
                resp.close()
                throw IOException("asked for $expected bytes, got $length")
            }
            response = resp
            body = resp.body.byteStream()
            chunkEnd = last + 1
            return
        }
    }

    private fun closeChunk() {
        try {
            response?.close()
        } catch (_: Exception) {
        }
        response = null
        body = null
    }

    private fun pause(ms: Long) {
        try {
            Thread.sleep(ms)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw InterruptedIOException("interrupted")
        }
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        closeChunk()
        uri = null
        if (opened) {
            opened = false
            transferEnded()
        }
    }

    class Factory(private val http: OkHttpClient, private val stream: FileStream) : DataSource.Factory {
        override fun createDataSource(): DataSource = ChunkedDataSource(http, stream)
    }

    companion object {
        private const val TAG = "YtmStream"

        /** Bytes per request. */
        const val CHUNK = 512L * 1024

        /** Tries per piece, with 0.4 s, 1.6 s, 3.6 s... between them. */
        const val ATTEMPTS = 6

        fun uriFor(videoId: String): Uri = "ytm://$videoId".toUri()
    }
}
