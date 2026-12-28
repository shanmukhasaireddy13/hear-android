package io.github.grapedjuice.ytmrs.player

import androidx.media3.common.C
import androidx.media3.common.Timeline
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer

/**
 * The app's effects in a player's audio chain ([SoundChain]), before silence skipping and the
 * speed change. It is always in the chain (so switching an effect on or off needs no
 * reconfiguring, which would cut the sound); with everything off it copies the music through.
 * Each player has its own, and all of them read the same [params].
 */
@UnstableApi
class SoundAudioProcessor(private val params: SoundParams) : BaseAudioProcessor() {
    private var chain: SoundChain? = null
    private var format = AudioProcessor.AudioFormat.NOT_SET

    /** The song whose sound comes in now, and what [SoundParams.levels] was when it was last turned up. */
    private var song: String? = null
    private var levels = 0
    private val period = Timeline.Period()
    private val window = Timeline.Window()

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT && inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        return inputAudioFormat
    }

    /** At the start of every song, and after a seek. The effects go on from song to song, so an album without gaps has none here either. */
    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        val f = inputAudioFormat
        if (f == AudioProcessor.AudioFormat.NOT_SET) return
        val c = chain
        if (c == null || format != f) {
            chain = SoundChain(params, f.sampleRate, f.channelCount, f.encoding == C.ENCODING_PCM_FLOAT)
            format = f
        } else {
            c.jump()
        }
        song = songOf(streamMetadata)
        turnUp(now = c == null)
    }

    /** Which song a stream is of, as the player's list has it. */
    private fun songOf(stream: AudioProcessor.StreamMetadata): String? {
        val timeline = stream.timeline
        val at = stream.periodUid?.let(timeline::getIndexOfPeriod) ?: C.INDEX_UNSET
        if (at == C.INDEX_UNSET) return null
        return timeline.getWindow(timeline.getPeriod(at, period).windowIndex, window).mediaItem.mediaId
    }

    private fun turnUp(now: Boolean) {
        levels = params.levels()
        chain?.turnUp(song?.let(params.raise) ?: 1f, now)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        val c = chain ?: return
        if (params.levels() != levels) turnUp(now = false)
        val out = replaceOutputBuffer(c.room(inputBuffer.remaining()))
        c.process(inputBuffer, out)
        out.flip()
    }

    override fun onQueueEndOfStream() {
        val c = chain ?: return
        val out = replaceOutputBuffer(c.room(0))
        c.drain(out)
        out.flip()
    }

    override fun onReset() {
        chain = null
        format = AudioProcessor.AudioFormat.NOT_SET
    }
}
