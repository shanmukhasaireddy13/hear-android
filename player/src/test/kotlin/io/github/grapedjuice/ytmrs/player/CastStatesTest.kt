package io.github.grapedjuice.ytmrs.player

import androidx.media3.common.Player
import io.github.grapedjuice.ytmrs.cast.RemotePhase
import org.junit.Test
import kotlin.test.assertEquals

class CastStatesTest {
    @Test
    fun `each phase of a cast is one of the player's states`() {
        assertEquals(Player.STATE_IDLE, CastStates.playbackState(RemotePhase.IDLE))
        assertEquals(Player.STATE_BUFFERING, CastStates.playbackState(RemotePhase.BUFFERING))
        assertEquals(Player.STATE_READY, CastStates.playbackState(RemotePhase.READY))
        assertEquals(Player.STATE_ENDED, CastStates.playbackState(RemotePhase.ENDED))
    }
}
