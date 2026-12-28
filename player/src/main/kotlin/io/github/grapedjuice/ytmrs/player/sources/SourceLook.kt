package io.github.grapedjuice.ytmrs.player.sources

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.DiscardingTrackOutput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import io.github.grapedjuice.ytmrs.innertube.sources.SourceFail
import io.github.grapedjuice.ytmrs.innertube.sources.Why
import java.io.EOFException
import java.io.InputStream

/** What a file turns out to be: how long it runs, if it says, and its audio's format. */
internal class Look(val durationMs: Long?, val format: Format)

/**
 * Reads only as much of a file of [size] bytes as says what it is, moving about in it as its kind
 * asks ([open] reads on from a byte). It's how a download is checked before all of it is fetched; a
 * play is checked by the player itself, as it opens the file. Throws [SourceFail] when it isn't audio
 * that one of [extractors] reads. Blocks.
 */
@OptIn(UnstableApi::class)
internal fun look(size: Long, extractors: Array<Extractor>, open: (at: Long) -> InputStream): Look {
    var stream = open(0)
    try {
        // (The end is -1 to both.)
        val reader = DataReader { buffer, offset, length -> stream.read(buffer, offset, length) }
        var input = DefaultExtractorInput(reader, 0, size)
        val extractor = extractors.firstOrNull {
            try {
                it.sniff(input)
            } catch (_: EOFException) {
                false
            } finally {
                input.resetPeekPosition()
            }
        } ?: throw SourceFail(Why.Unusable)
        val found = Findings()
        extractor.init(found)
        val jump = PositionHolder()
        var jumps = 0
        var read = 0L
        while (!found.enough) {
            val from = input.position
            when (extractor.read(input, jump)) {
                Extractor.RESULT_END_OF_INPUT -> break
                Extractor.RESULT_SEEK -> {
                    if (++jumps > MAX_JUMPS) throw SourceFail(Why.Unusable)
                    stream.close()
                    stream = open(jump.position)
                    input = DefaultExtractorInput(reader, jump.position, size)
                }
                else -> read += input.position - from
            }
            if (read > MAX_READ) throw SourceFail(Why.Unusable)
        }
        return Look(found.durationMs, found.format ?: throw SourceFail(Why.Unusable))
    } finally {
        stream.close()
    }
}

/** More than any file has to be read, or jumped about in, to say what it is. */
private const val MAX_READ = 16L * 1024 * 1024
private const val MAX_JUMPS = 100

/** Notes what an extractor finds, and drops the audio. */
@OptIn(UnstableApi::class)
private class Findings : ExtractorOutput {
    var format: Format? = null
        private set
    var durationMs: Long? = null
        private set
    private var tracksKnown = false
    private var lengthKnown = false

    val enough: Boolean get() = tracksKnown && lengthKnown && format != null

    override fun track(id: Int, type: Int): TrackOutput = if (type == C.TRACK_TYPE_AUDIO) Audio() else DiscardingTrackOutput()

    override fun endTracks() {
        tracksKnown = true
    }

    override fun seekMap(seekMap: SeekMap) {
        durationMs = seekMap.durationUs.takeIf { it != C.TIME_UNSET && it > 0 }?.let { it / 1000 }
        lengthKnown = true
    }

    private inner class Audio : TrackOutput by DiscardingTrackOutput() {
        override fun format(format: Format) {
            if (this@Findings.format == null) this@Findings.format = format
        }
    }
}
