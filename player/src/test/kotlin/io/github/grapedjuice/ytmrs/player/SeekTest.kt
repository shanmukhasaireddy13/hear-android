package io.github.grapedjuice.ytmrs.player

import androidx.media3.common.Player
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SeekTest {
    /** What a player that allows a seek in the song or not, on song 2 of [songs], is asked to do. */
    private fun seeks(seekable: Boolean, songs: Int = 3, positionMs: Long): List<List<Any?>> {
        val asked = ArrayList<List<Any?>>()
        val player = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(Player::class.java)) { _, m, args ->
            when (m.name) {
                "isCommandAvailable" -> args[0] != Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM || seekable
                "getMediaItemCount" -> songs
                "getCurrentMediaItemIndex" -> 2
                "seekTo" -> null.also { asked += args.toList() }
                else -> error(m.name)
            }
        } as Player
        player.seekInSong(positionMs)
        return asked
    }

    @Test
    fun aSongNotLoadedYetStartsWhereItWasPut() {
        assertEquals(listOf(listOf<Any?>(2, 113_000L)), seeks(seekable = false, positionMs = 113_000))
        // A lyrics line before the song's start.
        assertEquals(listOf(listOf<Any?>(2, 0L)), seeks(seekable = false, positionMs = -20))
    }

    @Test
    fun aLoadedSongIsSoughtInPlace() = assertEquals(listOf(listOf<Any?>(113_000L)), seeks(seekable = true, positionMs = 113_000))

    @Test
    fun anEmptyQueueIsLeftAlone() = assertEquals(emptyList(), seeks(seekable = false, songs = 0, positionMs = 5))

    @Test
    fun skippedSilenceIsNoJump() {
        assertTrue(isJump(Player.DISCONTINUITY_REASON_SEEK))
        assertTrue(isJump(Player.DISCONTINUITY_REASON_REMOVE))
        assertFalse(isJump(Player.DISCONTINUITY_REASON_SILENCE_SKIP))
    }
}
