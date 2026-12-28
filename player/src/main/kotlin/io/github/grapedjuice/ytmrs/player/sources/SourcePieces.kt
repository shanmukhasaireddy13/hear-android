package io.github.grapedjuice.ytmrs.player.sources

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.StreamKey
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.dash.manifest.DashManifest
import androidx.media3.exoplayer.dash.manifest.DashManifestParser
import androidx.media3.exoplayer.dash.manifest.Representation
import androidx.media3.exoplayer.dash.manifest.SegmentBase.SegmentTimelineElement
import io.github.grapedjuice.ytmrs.innertube.sources.SourceFail
import io.github.grapedjuice.ytmrs.innertube.sources.Why
import java.io.IOException

/**
 * Reads the DASH manifest a source gave for a song: FLAC in pieces of MP4. All of it is a server's
 * word, so anything but the whole of one song, unencrypted and listed ahead, is refused, and the
 * song then plays from elsewhere. Where its pieces may be is up to the client they are fetched with.
 */
@OptIn(UnstableApi::class)
internal object SourcePieces {
    /** The most pieces a song may have: over two hours of them at 2 s each. */
    const val MOST = 4096

    /** The manifest [text], read [at] an address, with its best FLAC alone left in it. Throws [SourceFail]. */
    fun read(text: String, at: String): DashManifest {
        if ("ContentProtection" in text || "<!DOCTYPE" in text) throw SourceFail(Why.Unusable)
        val all = try {
            Parser().parse(Uri.parse(at), text.byteInputStream())
        } catch (_: IOException) {
            throw SourceFail(Why.Unusable)
        } catch (_: RuntimeException) {
            // Numbers and dates that aren't, and too many pieces.
            throw SourceFail(Why.Unusable)
        }
        if (all.dynamic || all.periodCount != 1) throw SourceFail(Why.Unusable)
        // (Not known is a negative number.)
        val length = all.getPeriodDurationUs(0)
        if (length <= 0) throw SourceFail(Why.Unusable)
        val best = all.getPeriod(0).adaptationSets
            .flatMapIndexed { a, set -> set.representations.mapIndexed { r, it -> it to StreamKey(0, a, r) } }
            .filter { (it, _) -> flac(it) && (it.index?.getSegmentCount(length) ?: 0) in 1..MOST }
            .maxWithOrNull(compareBy<Pair<Representation, StreamKey>>({ it.first.format.bitrate }, { it.first.format.sampleRate }))
            ?: throw SourceFail(Why.Unusable)
        return all.copy(listOf(best.second))
    }

    private fun flac(it: Representation): Boolean =
        it.format.sampleMimeType == MimeTypes.AUDIO_FLAC && it.format.containerMimeType == MimeTypes.AUDIO_MP4 && it.format.drmInitData == null

    /** Counts the pieces as they are laid out: a few letters can ask for billions of them. */
    private class Parser : DashManifestParser() {
        private var pieces = 0

        override fun buildSegmentTimelineElement(startTime: Long, duration: Long): SegmentTimelineElement {
            // Several qualities may each list their own.
            check(++pieces <= MOST * 8)
            return super.buildSegmentTimelineElement(startTime, duration)
        }
    }
}
