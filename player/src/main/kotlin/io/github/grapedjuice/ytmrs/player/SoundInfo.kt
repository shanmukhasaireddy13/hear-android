package io.github.grapedjuice.ytmrs.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import io.github.grapedjuice.ytmrs.innertube.Resolved
import kotlinx.coroutines.CoroutineScope

/** Where the audio of a song comes from. */
sealed interface SoundOrigin {
    /** YouTube Music's stream; [premium]: the one a Premium account gets. */
    data class YouTube(val premium: Boolean) : SoundOrigin
    data object Downloaded : SoundOrigin

    /** One of the user's own sources, by the name it gave itself. */
    data class Source(val name: String) : SoundOrigin
}

/** What is known of a song's audio before its file is opened: what the file itself doesn't say. */
internal class SoundStart(
    val origin: SoundOrigin,
    /** Average bitrate, by the file's size and length. */
    val kbps: Int?,
    /** The audio provider's file that it is, if it is one. */
    val external: Resolved.External? = null,
) {
    companion object {
        /** The stream formats only Premium has: Opus and AAC at 256 kbps. */
        private val PREMIUM = setOf(774, 141)

        fun of(d: Downloaded): SoundStart {
            // A video kept as its song is that file: the video's length says nothing of it.
            val seconds = (d.song ?: d.track).duration ?: 0
            return SoundStart(SoundOrigin.Downloaded, kbps(d.size, seconds * 1000L))
        }

        /** [name]: what the source [r] is from calls itself. */
        fun of(r: Resolved, seconds: Int?, name: (Resolved.External) -> String?): SoundStart = when (r) {
            is Resolved.File -> SoundStart(SoundOrigin.YouTube(r.stream.itag in PREMIUM), kbps(r.stream.size, r.stream.durationMs))
            is Resolved.Hls -> SoundStart(SoundOrigin.YouTube(premium = false), null)
            is Resolved.External -> SoundStart(SoundOrigin.Source(name(r).orEmpty()), kbps(r.size ?: 0, (seconds ?: 0) * 1000L), r)
        }

        /** The average bitrate of [bytes] over [ms], or null when either isn't known. */
        fun kbps(bytes: Long, ms: Long): Int? = if (bytes <= 0 || ms <= 0) null else ((bytes * 8 + ms / 2) / ms).toInt().takeIf { it > 0 }
    }
}

/** What the playing song's audio is, by its opened file: only what is known, nothing guessed. */
data class SoundInfo(
    val videoId: String,
    val origin: SoundOrigin,
    /** The codec's usual name, the same in every language. */
    val codec: String?,
    /** Bits a sample, for a codec that keeps every sample. */
    val bitDepth: Int?,
    /** Average bitrate, for one that doesn't. */
    val kbps: Int?,
    /** Hz. */
    val sampleRate: Int?,
) {
    /** 48000 as "48", 44100 as "44.1". */
    val khz: String? get() = sampleRate?.let { r -> if (r % 1000 == 0) "${r / 1000}" else (r / 1000.0).toString() }

    companion object {
        private val NAMES = mapOf(
            "audio/opus" to "Opus", "audio/mp4a-latm" to "AAC", "audio/mpeg" to "MP3", "audio/flac" to "FLAC", "audio/alac" to "ALAC", "audio/raw" to "WAV", "audio/vorbis" to "Vorbis",
        )
        private val LOSSLESS = setOf("FLAC", "ALAC", "WAV")

        internal fun of(videoId: String, start: SoundStart, mime: String?, bits: Int?, sampleRate: Int?): SoundInfo {
            val codec = NAMES[mime]
            val lossless = codec in LOSSLESS
            return SoundInfo(videoId, start.origin, codec, bits.takeIf { lossless }, start.kbps.takeIf { !lossless }, sampleRate?.takeIf { it > 0 })
        }
    }
}

/** Says what the playing song's audio is ([YtmServices.sound]), once its file is open. */
@OptIn(UnstableApi::class)
internal class SoundInfoPart(private val services: YtmServices) : PlaybackPart, Player.Listener {
    private lateinit var player: SwapPlayer

    override fun attach(player: SwapPlayer, scope: CoroutineScope) {
        this.player = player
        player.addListener(this)
    }

    override fun detach() = player.removeListener(this)

    override fun onTracksChanged(tracks: Tracks) {
        val id = player.currentMediaItem?.mediaId
        services.setSound(if (id == null) null else soundOf(id, services.sounds[id], tracks))
    }

    internal companion object {
        /** What the audio of [videoId] is by the [tracks] of its open file, or null when there is none open. */
        fun soundOf(videoId: String, start: SoundStart?, tracks: Tracks): SoundInfo? {
            val format = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }?.getTrackFormat(0)
            return if (start == null || format == null) null else SoundInfo.of(videoId, start, format.sampleMimeType, bits(format), format.sampleRate)
        }

        private fun bits(f: Format): Int? = when (f.pcmEncoding) {
            C.ENCODING_PCM_8BIT -> 8
            C.ENCODING_PCM_16BIT, C.ENCODING_PCM_16BIT_BIG_ENDIAN -> 16
            C.ENCODING_PCM_24BIT, C.ENCODING_PCM_24BIT_BIG_ENDIAN -> 24
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_32BIT_BIG_ENDIAN -> 32
            // ALAC says it in its own header, and nowhere else.
            else -> if (f.sampleMimeType == MimeTypes.AUDIO_ALAC) f.initializationData.firstOrNull()?.getOrNull(5)?.toInt() else null
        }
    }
}
