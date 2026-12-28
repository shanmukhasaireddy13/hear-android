package io.github.grapedjuice.ytmrs.player

import android.os.Handler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Settings › Playback › Gapless playback: off, there is a short pause between songs. A fade
 * between them leaves no place for one.
 */
internal class GapPart(private val services: YtmServices, private val main: Handler) : PlaybackPart {
    override fun attach(player: SwapPlayer, scope: CoroutineScope) {
        val prefs = services.playingPrefs
        scope.launch {
            combine(prefs.gapless, prefs.between, services.jam.state) { gapless, between, jam -> gap(gapless, between, jam.active) }
                .collect { main.post { player.gapMs = it } }
        }
    }

    override fun detach() {}

    internal companion object {
        /** As long as the pause on a CD, more or less: heard as one, over before it is missed. */
        const val GAP_MS = 700L

        /** The pause between songs. None in a jam, where everyone is to hear the same moment. */
        fun gap(gapless: Boolean, between: Between, jam: Boolean): Long = if (gapless || between != Between.Off || jam) 0 else GAP_MS
    }
}
