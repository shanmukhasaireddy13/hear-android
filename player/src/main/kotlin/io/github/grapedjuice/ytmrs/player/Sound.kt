package io.github.grapedjuice.ytmrs.player

import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import io.github.grapedjuice.ytmrs.innertube.show
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** How songs sound, from the settings: each song's normalized volume, skipped silence, speed and pitch, and the reverb. */
@OptIn(UnstableApi::class)
internal class Sound(private val services: YtmServices, private val main: Handler, private val fader: PauseFader) : PlaybackPart, Player.Listener {
    private lateinit var player: SwapPlayer

    override fun attach(player: SwapPlayer, scope: CoroutineScope) {
        this.player = player
        player.addListener(this)
        services.outputs.follow()
        // Not in a jam, like the speed below: skipping ahead would leave the others behind.
        scope.launch {
            combine(services.playbackPrefs.skipSilence, services.jam.state) { on, jam -> Tempo.skipSilence(on, jam.active) }
                .collect { on -> main.post { player.skipSilenceEnabled = on } }
        }
        // Down is the player's volume; up is the sound chain's, where the limiter is behind it.
        val chain = services.soundPrefs.params
        chain.raise = { id -> services.playbackPrefs.normalization.value.raise(services.loudness[id]) }
        scope.launch {
            services.playbackPrefs.normalization.collect {
                chain.levelsChanged()
                main.post { applyGain(player) }
            }
        }
        // Speed and pitch, back to normal while in a jam: everyone hears the same moment of the song.
        scope.launch {
            val prefs = services.playbackPrefs
            combine(prefs.tempoOn, prefs.speed, prefs.keepPitch, prefs.transpose, services.jam.state) { on, speed, keep, transpose, jam ->
                Tempo.params(on, jam.active, speed, keep, transpose)
            }.collect { t ->
                main.post {
                    // Set again it changes nothing; asked, the player could be answering for a speaker elsewhere.
                    player.playbackParameters = PlaybackParameters(t.speed, t.pitch)
                }
            }
        }
        // The reverb is part of "Speed and effects", and like the speed it waits for a jam to end.
        scope.launch {
            val sound = services.soundPrefs
            combine(services.playbackPrefs.tempoOn, sound.reverb, sound.room, services.jam.state) { on, amount, room, jam ->
                (if (on && !jam.active) amount else 0) to room
            }.collect { (amount, room) -> sound.params.reverb.set(amount, room) }
        }
        // Called on the playback thread as a song resolves: read the player on its own thread.
        services.onLoudness = { id ->
            chain.levelsChanged()
            main.post { if (player.currentMediaItem?.mediaId == id) applyGain(player) }
        }
    }

    override fun detach() {
        services.outputs.unfollow()
        services.soundMemory.play(null)
        services.onLoudness = null
        player.removeListener(this)
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        val track = mediaItem?.toTrack()
        // In a jam the speed is everyone's: a show does not take it for its own there.
        services.soundMemory.play(track?.soundKey, track?.show?.name.takeUnless { services.jam.active })
        if (mediaItem != null) applyGain(player)
    }

    // A music video that plays as its song has another id from here on.
    override fun onTimelineChanged(timeline: Timeline, reason: Int) {
        if (reason == Player.TIMELINE_CHANGE_REASON_SOURCE_UPDATE) applyGain(player)
    }

    /** The song's volume for normalization, from its loudness once its stream is known. */
    private fun applyGain(player: SwapPlayer) {
        val id = player.currentMediaItem?.mediaId ?: return
        fader.setBase(services.playbackPrefs.normalization.value.gain(services.loudness[id]))
    }
}
