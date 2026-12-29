package io.github.grapedjuice.ytmrs.jam

import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.player.JamSession
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSystemClock
import java.io.DataInputStream
import java.lang.reflect.Proxy
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.time.Duration
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** The app's [JamSession] as a guest, with its real connection, against a relay on this machine. */
@RunWith(RobolectricTestRunner::class)
class JamSessionTest {
    private val vid = "dQw4w9WgXcQ"
    private val relay = Relay()
    private val player = FakePlayer()
    private lateinit var jam: JamSession

    @Before
    fun join() {
        // A phone that has slept: its clock that counts sleep is two hours ahead of the one that
        // does not (System.nanoTime, which Robolectric leaves as it is).
        val ahead = System.nanoTime() / 1_000_000 + 7_200_000 - SystemClock.elapsedRealtime()
        ShadowSystemClock.simulateDeepSleep(Duration.ofMillis(ahead))
        // Not the app's client, which only speaks TLS.
        jam = JamSession(OkHttpClient(), { false }, {}, server = "ws://127.0.0.1:${relay.port}")
        jam.attach(player.player)
        assertTrue(jam.join(JamCodes.new(), "Me"))
        await("the host's song") { player.playWhenReady }
    }

    @After
    fun leave() {
        jam.leave()
        shadowOf(Looper.getMainLooper()).idle()
        relay.close()
    }

    /** Runs what is due on the main thread until [done], for a few seconds at most. */
    private fun await(what: String, done: () -> Boolean) {
        val until = System.nanoTime() + 10_000_000_000
        while (!done()) {
            assertTrue("no $what", System.nanoTime() < until)
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }

    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    @Test
    fun theHostsSongOpensWhereTheHostIs() {
        assertEquals(vid, player.items[player.index].mediaId)
        // The host was at 40 s when it said so, moments ago.
        val at = player.seeks.first()
        assertTrue("opened at $at ms", at in 40_000L..46_000L)
    }

    @Test
    fun aSongThatFallsBehindIsSoughtWithoutAWordFromTheHost() {
        pass(1_000)
        val before = player.seeks.size
        // The player here stands still while the host's moves on.
        pass(5_000)
        assertTrue("seeks: ${player.seeks}", player.seeks.size > before)
    }

    /** Pauses as the system does: headphones out, or another app's audio. */
    private fun systemPause(reason: Int) {
        pass(1_000)
        player.playWhenReady = false
        player.listeners.forEach { it.onPlayWhenReadyChanged(false, reason) }
    }

    /** Nothing was asked of the host, given a moment to arrive at the relay. */
    private fun assertNothingAsked() {
        val until = System.nanoTime() + 500_000_000
        while (System.nanoTime() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertEquals(emptyList<String>(), relay.got.filter { "\"req\"" in it })
    }

    @Test
    fun playAfterTheSystemPausedGoesOnHereAndAsksNothing() {
        systemPause(Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY)
        jam.guestToggle()
        assertTrue("still paused", player.playWhenReady)
        assertNothingAsked()
    }

    @Test
    fun playRefusedStaysHereAndDoesNotPauseTheRoom() {
        systemPause(Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS)
        // The audio is not given back: play() leaves it paused.
        player.refusesPlay = true
        jam.guestToggle()
        jam.guestToggle()
        assertNothingAsked()
    }

    /** As much of a player as following a host asks of one. It loads at once, and stands still. */
    private class FakePlayer {
        val items = ArrayList<MediaItem>()
        var index = 0
        var position = 0L
        var playWhenReady = false
        var refusesPlay = false
        var state = Player.STATE_IDLE
        val seeks = ArrayList<Long>()
        val listeners = ArrayList<Player.Listener>()

        val player = Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) { _, method, args ->
            answer(method.name, args.orEmpty())
        } as Player

        /** A getter's value; null for everything that returns nothing. */
        private fun answer(name: String, args: Array<out Any?>): Any? {
            when (name) {
                "getMediaItemCount" -> return items.size
                "getMediaItemAt" -> return items[args[0] as Int]
                "getCurrentMediaItem" -> return items.getOrNull(index)
                "getPlaybackState" -> return state
                "getPlayWhenReady" -> return playWhenReady
                "isPlaying" -> return playWhenReady && state == Player.STATE_READY
                "getCurrentPosition" -> return position
                "getDuration" -> return C.TIME_UNSET
                "getShuffleModeEnabled" -> return false
                "getRepeatMode" -> return Player.REPEAT_MODE_OFF
                "addListener" -> listeners.add(args[0] as Player.Listener)
                "removeListener" -> listeners.remove(args[0] as Player.Listener)
                "setMediaItems" -> {
                    items.clear()
                    items.addAll((args[0] as List<*>).map { it as MediaItem })
                    index = args[1] as Int
                    position = args[2] as Long
                }
                "seekTo" -> {
                    if (args.size == 2) index = args[0] as Int
                    position = args.last() as Long
                    seeks.add(position)
                }
                "prepare" -> state = Player.STATE_READY
                "play" -> if (!refusesPlay) playWhenReady = true
                "pause" -> playWhenReady = false
                else -> error("not faked: $name")
            }
            return null
        }
    }

    /** A room whose host is 40 s into a song: it welcomes, answers pings, and keeps what it gets. */
    private inner class Relay {
        private val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        val got = CopyOnWriteArrayList<String>()
        @Volatile private var socket: Socket? = null
        private val serving = thread(isDaemon = true) {
            try {
                server.accept().use(::serve)
            } catch (_: java.io.IOException) {
                // Closed.
            }
        }

        private fun serve(s: Socket) {
            socket = s
            val input = DataInputStream(s.getInputStream())
            val head = StringBuilder()
            while (!head.endsWith("\r\n\r\n")) head.append(input.readUnsignedByte().toChar())
            val key = head.lines().first { it.startsWith("Sec-WebSocket-Key:", ignoreCase = true) }.substringAfter(':').trim()
            val accept = Base64.getEncoder().encodeToString(
                MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray()),
            )
            s.getOutputStream().write(
                "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: $accept\r\n\r\n".toByteArray(),
            )
            send(s, welcome())
            while (true) {
                val opcode = input.readUnsignedByte() and 0x0f
                var length = (input.readUnsignedByte() and 0x7f).toLong()
                if (length == 126L) length = input.readUnsignedShort().toLong() else if (length == 127L) length = input.readLong()
                val mask = ByteArray(4).also(input::readFully)
                val data = ByteArray(length.toInt()).also(input::readFully)
                for (i in data.indices) data[i] = (data[i].toInt() xor mask[i % 4].toInt()).toByte()
                if (opcode == 8) return
                val text = String(data)
                got += text
                if (text == JamWire.KEEPALIVE) send(s, JamWire.KEEPALIVE_REPLY)
                if ("\"t\":\"ping\"" in text) {
                    val c = text.substringAfter("\"c\":").substringBefore('}')
                    send(s, """{"t":"pong","c":$c,"s":${System.currentTimeMillis()}}""")
                }
            }
        }

        private fun welcome(): String {
            val now = System.currentTimeMillis()
            val song = Track(id = vid, title = "Song")
            val state = JamWire.state(HostSender.roomState(listOf(HostRow(song, null)), 0, Tick(vid, 40_000, true)))
            return """{"t":"welcome","you":"g","host":"h","control":true,"queue":true,""" +
                """"members":[{"id":"h","name":"Host"},{"id":"g","name":"Me"}],""" +
                """"state":${state.dropLast(1)},"ts":$now},"now":$now}"""
        }

        /** One unmasked text frame. */
        private fun send(s: Socket, text: String) {
            val data = text.toByteArray()
            val head = if (data.size < 126) {
                byteArrayOf(0x81.toByte(), data.size.toByte())
            } else {
                byteArrayOf(0x81.toByte(), 126, (data.size shr 8).toByte(), data.size.toByte())
            }
            s.getOutputStream().apply {
                write(head + data)
                flush()
            }
        }

        fun close() {
            server.close()
            socket?.close()
            serving.join(2_000)
        }
    }
}
