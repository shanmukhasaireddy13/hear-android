package io.github.grapedjuice.ytmrs.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink

/** What the sound goes through between the decoder and the speaker. */
@OptIn(UnstableApi::class)
internal object AudioChain {
    /**
     * The app's sound processors, in the order the music goes through them, ahead of the
     * player's own silence skipping and speed change. A processor stays in the chain while its
     * effect is off (changing the chain cuts the sound) and passes the music through untouched.
     */
    fun processors(services: YtmServices): Array<AudioProcessor> = arrayOf(
        SoundAudioProcessor(services.soundPrefs.params),
    )

    /** The player's renderers, with [processors] in the audio one. */
    fun renderers(context: Context, services: YtmServices): DefaultRenderersFactory {
        val chain = processors(services)
        return object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
                DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .setAudioProcessors(chain)
                    .build()
        }
    }
}
