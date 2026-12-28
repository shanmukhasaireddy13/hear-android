package io.github.grapedjuice.ytmrs.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.ParserException
import androidx.media3.common.StreamKey
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.HttpUtil
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.flac.FlacExtractor
import androidx.media3.extractor.mkv.MatroskaExtractor
import androidx.media3.extractor.mp3.Mp3Extractor
import androidx.media3.extractor.mp4.FragmentedMp4Extractor
import androidx.media3.extractor.mp4.Mp4Extractor
import androidx.media3.extractor.ogg.OggExtractor
import androidx.media3.extractor.text.SubtitleParser
import androidx.media3.extractor.ts.AdtsExtractor
import androidx.media3.extractor.wav.WavExtractor
import io.github.grapedjuice.ytmrs.innertube.Resolved
import io.github.grapedjuice.ytmrs.innertube.Track
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException

/**
 * An [AudioProvider]'s [audio] of [track] is no good: it would not open, broke off, or was not
 * the song. Neither the network's doing nor YouTube's: the song goes on from elsewhere.
 */
internal class ExternalFailed(val track: Track, val audio: Resolved.External, cause: Throwable) :
    SongIOException(track.id, "${audio.provider}'s audio of ${track.id} failed", cause)

/**
 * One song's audio from an [AudioProvider] as it is read, shared by every read of it: an
 * address that expired, or stopped working, is swapped for a fresh one for all of them.
 */
@OptIn(UnstableApi::class)
internal class ExternalStream(
    val track: Track,
    first: Resolved.External,
    /** Null when it was removed since: what was found plays on, but gets no fresh address. */
    private val provider: AudioProvider?,
    private val clock: () -> Long = System::currentTimeMillis,
    private val pause: (Long) -> Unit = Thread::sleep,
) {
    @Volatile var audio: Resolved.External = first
        private set

    /** Bytes in the whole file, once known: a fresh address has to lead to the same file. */
    private var size: Long? = first.size
    private var refreshes = 0

    /** Pieces that broke off since one was last read whole. */
    private var broken = 0

    /** Set for good once it is no use: every read fails with it from then on. */
    @Volatile var failure: ExternalFailed? = null
        private set

    /** What to fetch now, never past its expiry. */
    @Synchronized
    fun current(): Resolved.External {
        failure?.let { throw it }
        if (audio.expired(clock())) swap(IOException("the address expired"))
        return audio
    }

    /** A fresh address after [seen] failed with [cause], [MAX_REFRESHES] times at most. */
    @Synchronized
    private fun refresh(seen: Resolved.External, cause: IOException) {
        failure?.let { throw it }
        if (audio !== seen) return
        if (refreshes >= MAX_REFRESHES) throw fail(cause)
        refreshes++
        swap(cause)
    }

    private fun swap(cause: IOException) {
        val old = audio
        val fresh = try {
            runBlocking { provider?.refresh(track, old) }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw InterruptedIOException("interrupted")
        } catch (e: Exception) {
            throw fail(e)
        }
        if (fresh == null || fresh.key != old.key || !AudioProviders.usable(fresh, clock())) throw fail(cause)
        audio = fresh
    }

    private fun fail(cause: Throwable): ExternalFailed = ExternalFailed(track, audio, cause).also { failure = it }

    /** The file can't be used, whatever address it is read from. */
    @Synchronized
    fun useless(cause: Throwable): ExternalFailed = failure ?: fail(cause)

    /** What [audio] is fetched with, [usual] unless its provider has a client of its own. */
    fun client(audio: Resolved.External, usual: OkHttpClient): OkHttpClient = provider?.client(audio) ?: usual

    /** The file opened now is [bytes] long: another length than before is another file. */
    @Synchronized
    fun opened(bytes: Long) {
        val known = size
        if (known != null && known != bytes) throw fail(IOException("the file changed size"))
        size = bytes
    }

    /** Asks the provider whether the file, now opened, is the song; false makes every read fail. */
    fun accepted(durationMs: Long?, format: Format?): Boolean {
        if (failure != null) return false
        if (provider?.accepts(track, audio, durationMs, format) != false) return true
        fail(IOException("not the song"))
        return false
    }

    /**
     * Runs [read], again when it fails: first with the address as it is (a dropped connection),
     * unless the server turned it down, then with a fresh one. Throws [ExternalFailed] when
     * that is no use either.
     */
    fun <T> keepTrying(read: () -> T): T {
        var tries = 0
        while (true) {
            failure?.let { throw it }
            val seen = audio
            try {
                return read()
            } catch (e: ExternalFailed) {
                throw e
            } catch (e: IOException) {
                if (interrupted(e) || DataSourceException.isCausedByPositionOutOfRange(e)) throw e
                if (tries++ == 0 && !turnedDown(e)) {
                    try {
                        pause(RETRY_MS)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        throw InterruptedIOException("interrupted")
                    }
                } else {
                    refresh(seen, e)
                }
            }
        }
    }

    /**
     * Runs [read], which reads a piece of a [DASH][Resolved.External.Kind.Dash] one. The player itself
     * asks again for a piece that fails; once [MAX_BREAKS] in a row have, the song goes on from elsewhere.
     */
    fun <T> piece(read: () -> T): T {
        failure?.let { throw it }
        try {
            return read()
        } catch (e: IOException) {
            if (interrupted(e) || DataSourceException.isCausedByPositionOutOfRange(e)) throw e
            throw broke(e)
        }
    }

    @Synchronized
    private fun broke(cause: IOException): IOException = failure ?: if (++broken >= MAX_BREAKS) fail(cause) else cause

    /** A piece was read to its end. */
    @Synchronized
    fun wholePiece() {
        broken = 0
    }

    companion object {
        const val MAX_REFRESHES = 2
        const val MAX_BREAKS = 3
        const val RETRY_MS = 500L

        /** The server answered, and said no: the same address would get the same answer. */
        private fun turnedDown(e: IOException): Boolean = (e as? HttpDataSource.InvalidResponseCodeException)?.responseCode in 400..499

        /** The read was called off (the player moved on), not a failure. A timeout is one. */
        private fun interrupted(e: IOException): Boolean = Thread.currentThread().isInterrupted || generateSequence(e as Throwable) { it.cause }.take(10).any {
            it is InterruptedException || (it is InterruptedIOException && it !is SocketTimeoutException && it.message != "timeout")
        }
    }
}

/** Reads an [ExternalStream]: one request from where it starts, and another from where it was when that one fails. */
@OptIn(UnstableApi::class)
internal class ExternalDataSource(private val http: OkHttpClient, private val stream: ExternalStream) : BaseDataSource(true) {
    private var uri: Uri? = null
    private var position = 0L

    /** Where the read ends (exclusive), or [C.LENGTH_UNSET] while the file has not said how long it is. */
    private var end = UNSET
    private var source: DataSource? = null
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        position = dataSpec.position
        end = if (dataSpec.length == UNSET) UNSET else position + dataSpec.length
        stream.keepTrying { source ?: connect() }
        opened = true
        transferStarted(dataSpec)
        return if (end == UNSET) UNSET else end - position
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (end != UNSET && position >= end) return C.RESULT_END_OF_INPUT
        val n = stream.keepTrying {
            try {
                val got = (source ?: connect()).read(buffer, offset, length)
                if (got == C.RESULT_END_OF_INPUT && end != UNSET) throw IOException("short read at $position of ${stream.track.id}")
                got
            } catch (e: IOException) {
                disconnect()
                throw e
            }
        }
        if (n == C.RESULT_END_OF_INPUT) return n
        position += n
        bytesTransferred(n)
        return n
    }

    /** A request for the rest of the read, from [position]. */
    private fun connect(): DataSource {
        val audio = stream.current()
        val s = OkHttpDataSource.Factory(stream.client(audio, http)).setDefaultRequestProperties(audio.headers).createDataSource()
        source = s
        try {
            val length = s.open(DataSpec.Builder().setUri(audio.url).setPosition(position).setLength(if (end == UNSET) UNSET else end - position).build())
            val whole = HttpUtil.getDocumentSize(s.responseHeaders["Content-Range"]?.firstOrNull())
            if (whole != UNSET) stream.opened(whole) else if (end == UNSET && length != UNSET) stream.opened(position + length)
            if (end == UNSET && length != UNSET) end = position + length
        } catch (e: IOException) {
            disconnect()
            throw e
        }
        return s
    }

    private fun disconnect() {
        try {
            source?.close()
        } catch (_: IOException) {
        }
        source = null
    }

    /** The song's own address, not the one it is fetched from. */
    override fun getUri(): Uri? = uri

    override fun close() {
        disconnect()
        uri = null
        if (opened) {
            opened = false
            transferEnded()
        }
    }

    class Factory(private val http: OkHttpClient, private val stream: ExternalStream) : DataSource.Factory {
        override fun createDataSource(): DataSource = ExternalDataSource(http, stream)
    }

    companion object {
        private const val UNSET = C.LENGTH_UNSET.toLong()

        /** What files that are not YouTube's may be, told apart by what is in them. The loosest guesses go last. */
        val EXTRACTORS = ExtractorsFactory {
            val subtitles = SubtitleParser.Factory.UNSUPPORTED
            arrayOf<Extractor>(
                FlacExtractor(), WavExtractor(), OggExtractor(), MatroskaExtractor(subtitles), FragmentedMp4Extractor(subtitles), Mp4Extractor(subtitles),
                Mp3Extractor(Mp3Extractor.FLAG_ENABLE_CONSTANT_BITRATE_SEEKING), AdtsExtractor(AdtsExtractor.FLAG_ENABLE_CONSTANT_BITRATE_SEEKING),
            )
        }
    }
}

/** Reads the pieces of an [ExternalStream] that comes as a DASH manifest's: each from an address of its own, with the provider's client. */
@OptIn(UnstableApi::class)
internal class PieceDataSource(private val http: OkHttpClient, private val stream: ExternalStream) : BaseDataSource(true) {
    private var uri: Uri? = null
    private var source: DataSource? = null
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        val length = stream.piece {
            val s = OkHttpDataSource.Factory(stream.client(stream.audio, http)).setDefaultRequestProperties(stream.audio.headers).createDataSource()
            source = s
            s.open(dataSpec)
        }
        opened = true
        transferStarted(dataSpec)
        return length
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val s = source ?: return C.RESULT_END_OF_INPUT
        val n = stream.piece { s.read(buffer, offset, length) }
        if (n == C.RESULT_END_OF_INPUT) stream.wholePiece() else bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        try {
            source?.close()
        } catch (_: IOException) {
        }
        source = null
        uri = null
        if (opened) {
            opened = false
            transferEnded()
        }
    }

    class Factory(private val http: OkHttpClient, private val stream: ExternalStream) : DataSource.Factory {
        override fun createDataSource(): DataSource = PieceDataSource(http, stream)
    }
}

/**
 * [inner], which the player is only told is ready to play once [stream]'s provider accepts the
 * opened file ([AudioProvider.accepts]); refused, the song fails before any of it is heard.
 */
@OptIn(UnstableApi::class, ExperimentalApi::class)
internal class CheckedPeriod(
    val inner: MediaPeriod,
    private val stream: ExternalStream,
    private val durationMs: () -> Long?,
) : MediaPeriod by inner, MediaPeriod.Callback {
    private var callback: MediaPeriod.Callback? = null

    override fun prepare(callback: MediaPeriod.Callback, positionUs: Long) {
        this.callback = callback
        inner.prepare(this, positionUs)
    }

    override fun onPrepared(mediaPeriod: MediaPeriod) {
        val tracks = inner.trackGroups
        val format = if (tracks.length > 0) tracks[0].getFormat(0) else null
        if (stream.accepted(durationMs(), format)) callback?.onPrepared(this)
    }

    override fun maybeThrowPrepareError() {
        stream.failure?.let { throw it }
        try {
            inner.maybeThrowPrepareError()
        } catch (e: ParserException) {
            // It was read, and isn't audio.
            throw stream.useless(e)
        }
    }

    override fun onContinueLoadingRequested(source: MediaPeriod) {
        callback?.onContinueLoadingRequested(this)
    }

    // The interface's own defaults, which `by` does not hand on.
    override fun getStreamKeys(trackSelections: List<ExoTrackSelection>): List<StreamKey> = inner.getStreamKeys(trackSelections)
    override fun setUsesStreamPrerollFlags() = inner.setUsesStreamPrerollFlags()
    override fun setEndPositionUs(endPositionUs: Long): Long = inner.setEndPositionUs(endPositionUs)
}
