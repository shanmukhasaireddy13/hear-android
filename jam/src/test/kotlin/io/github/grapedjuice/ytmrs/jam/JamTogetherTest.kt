package io.github.grapedjuice.ytmrs.jam

import io.github.grapedjuice.ytmrs.innertube.Track
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A host and a guest, each with its own clocks and a player that takes time to open and to
 * seek, over a relay that stamps and delays. The messages, the clock and the sync decisions
 * are the real ones; the passes around them are as the app runs them.
 */
class JamTogetherTest {
    private val songs = listOf("aaaaaaaaaaa", "bbbbbbbbbbb", "ccccccccccc")

    /** True time, which no phone sees. */
    private var time = 0L

    private class FakePlayer(private val length: Long) {
        enum class State { Idle, Buffering, Ready, Ended }

        /** The songs (by index) whose copy here is another length. */
        val lengths = HashMap<Int, Long>()
        val duration: Long get() = lengths[index] ?: length

        var openMs = 900L
        var seekMs = 300L
        var queue = emptyList<String>()
        var index = 0
        var position = 0L
        var playWhenReady = false
        var state = State.Idle
        private var left = 0L
        /** Bumped when a song starts. */
        var generation = 0L
        val vid: String? get() = queue.getOrNull(index)
        val isPlaying: Boolean get() = state == State.Ready && playWhenReady

        fun buffer(ms: Long) {
            state = State.Buffering
            left = ms
        }

        fun prepare() {
            if (state == State.Idle) buffer(openMs)
        }

        fun seekTo(i: Int, to: Long) {
            val other = i != index
            // A seek does not hurry a song still loading along.
            val loading = if (state == State.Buffering) left else 0
            index = i
            position = to.coerceIn(0, duration)
            if (other) generation++
            if (state != State.Idle) buffer(if (other) openMs else maxOf(loading, seekMs))
        }

        fun advance(ms: Long) {
            if (state == State.Buffering) {
                left -= ms
                if (left <= 0) state = State.Ready
                return
            }
            if (!isPlaying) return
            position += ms
            if (position < duration) return
            if (index < queue.lastIndex) {
                index++
                position = 0
                generation++
            } else {
                position = duration
                state = State.Ended
            }
        }
    }

    private inner class Room(duration: Long = 200_000) {
        private val up = 60L
        private val down = 60L
        private fun serverNow() = time + 5_000_000

        // Each phone has its own monotonic base and its own wall clock.
        private fun hostNow() = time + 40_000
        private fun guestNow() = time + 9_000_000
        private fun guestWall() = time + 1_700_000_003_000

        val host = FakePlayer(duration)
        val guest = FakePlayer(duration)
        private val sender = HostSender()
        val sync = GuestSync()
        private val clock = JamClock()
        private var joined = false
        private var state: JsonObject? = null
        private var tick: JsonObject? = null
        private val wire = ArrayList<Pair<Long, () -> Unit>>()

        /** Messages the guest got. */
        var received = 0
        /** Where the guest was sent to catch up (not songs it opened). */
        val seeks = ArrayList<Long>()

        init {
            host.queue = songs
            host.playWhenReady = true
            host.prepare()
            hostSend()
        }

        // ------------------------------------------------------------ host

        private fun hostSend() {
            val t = Tick(host.vid!!, host.position, host.isPlaying)
            val sig = HostSender.signature(songs, List(songs.size) { null }, host.index, t.vid, t.playing, host.generation)
            when (val d = sender.decide(sig, t, hostNow(), host.state == FakePlayer.State.Buffering)) {
                HostSend.State -> {
                    val rows = songs.map { HostRow(Track(id = it, title = it), null) }
                    relay(JamWire.state(HostSender.roomState(rows, host.index, t)))
                }
                is HostSend.Tick -> relay(JamWire.tick(d.tick))
                HostSend.Nothing -> {}
            }
        }

        fun hostSeek(to: Long) {
            host.seekTo(host.index, to)
            hostSend()
        }

        fun hostPlays(index: Int) {
            host.seekTo(index, 0)
            hostSend()
        }

        fun hostPlaying(on: Boolean) {
            host.playWhenReady = on
            hostSend()
        }

        // ------------------------------------------------------------ relay

        private fun later(ms: Long, what: () -> Unit) {
            wire += (time + ms) to what
        }

        private fun relay(text: String) = later(up) {
            val o: Map<String, JsonElement> = Json.parseToJsonElement(text).jsonObject + ("ts" to JsonPrimitive(serverNow()))
            val stamped = JsonObject(o)
            if (stamped["t"] == JsonPrimitive("state")) {
                state = stamped
                tick = null
            } else {
                tick = stamped
            }
            if (joined) deliver(stamped.toString())
        }

        private fun deliver(text: String) = later(down) { guestGets(text) }

        fun join() {
            joined = true
            val welcome = """{"t":"welcome","you":"g","host":"h","control":false,"queue":true,""" +
                """"members":[{"id":"h","name":"Host"},{"id":"g","name":"Guest"}],""" +
                """"state":$state,"tick":$tick,"now":${serverNow()}}"""
            deliver(welcome)
        }

        // ------------------------------------------------------------ guest

        private fun at(ts: Long) = guestNow() - clock.age(ts, guestWall())

        private fun guestGets(text: String) {
            received++
            when (val m = JamWire.decode(text)!!) {
                is InMsg.Welcome -> {
                    clock.welcome(m.now, guestWall())
                    // A ping's answer.
                    clock.pong(guestWall() - up - down, serverNow() - down, guestWall())
                    val (s, ts, t) = m.replay()
                    s?.let { take(it, at(ts)) }
                    t?.let { sync.last = it to at(m.tickTs); guestSync() }
                }
                is InMsg.State -> take(m.state, at(m.ts))
                is InMsg.TickMsg -> {
                    sync.last = m.tick to at(m.ts)
                    guestSync()
                }
                else -> error("unexpected $m")
            }
        }

        private fun take(s: RoomState, at: Long) {
            val ids = s.queue.map { it.id }
            if (guest.queue != ids) {
                guest.queue = ids
                guest.index = s.index
            }
            sync.last = s.tick to at
            guestSync()
        }

        private fun local() = LocalPlayback(
            guest.vid,
            guest.state == FakePlayer.State.Idle || guest.state == FakePlayer.State.Ended,
            guest.state == FakePlayer.State.Buffering,
            guest.playWhenReady,
            guest.position,
            guest.duration,
        )

        private fun guestSync() {
            val step = sync.step(guestNow(), local()) { guest.queue.indexOf(it).takeIf { i -> i >= 0 } }
            when (step) {
                GuestStep.None -> {}
                is GuestStep.Open -> {
                    guest.seekTo(step.index, step.positionMs)
                    guest.prepare()
                    guest.playWhenReady = true
                }
                is GuestStep.ShowPaused -> {
                    guest.playWhenReady = false
                    guest.seekTo(step.index, step.positionMs)
                }
                is GuestStep.Follow -> {
                    step.play?.let { guest.playWhenReady = it }
                    step.seekTo?.let(::seek)
                }
            }
        }

        private fun seek(to: Long) {
            seeks += to
            guest.seekTo(guest.index, to)
        }

        private fun guestFollow() {
            if (guest.state == FakePlayer.State.Buffering) return
            sync.landed(guestNow(), local().copy(playing = guest.isPlaying))
            if (sync.loadStarted == null) {
                if (sync.waiting) {
                    guestSync()
                } else if (guest.isPlaying) {
                    (sync.check(guestNow(), local()) as? GuestStep.Follow)?.seekTo?.let(::seek)
                }
                return
            }
            if (!guest.isPlaying) return
            sync.started(guestNow())
            guestSync()
        }

        // ------------------------------------------------------------ time

        fun run(ms: Long, each: () -> Unit = {}) {
            repeat((ms / 10).toInt()) {
                time += 10
                val hostWas = host.isPlaying to host.index
                val guestWas = guest.isPlaying
                host.advance(10)
                guest.advance(10)
                val due = wire.filter { it.first <= time }
                wire.removeAll(due.toSet())
                due.forEach { it.second() }
                if (hostWas != host.isPlaying to host.index) hostSend()
                if (!guestWas && guest.isPlaying && joined) guestFollow()
                if (time % JamRules.CHECK_MS == 0L) {
                    hostSend()
                    if (joined) guestFollow()
                }
                each()
            }
        }

        fun offset() = guest.position - host.position

        fun assertInStep() {
            assertEquals(host.vid, guest.vid, "another song at $time")
            assertTrue(guest.isPlaying, "not playing at $time")
            assertTrue(abs(offset()) <= JamRules.MAX_DRIFT_MS, "${offset()} ms from the host at $time")
        }

        /** In step now, and at every moment for [ms] more. */
        fun staysInStep(ms: Long) = run(ms) { assertInStep() }
    }

    /** A guest that joined a minute into the host's song, and has settled. */
    private fun joinedRoom(duration: Long = 200_000): Room {
        val r = Room(duration)
        r.run(1_000)
        r.join()
        r.run(5_000)
        r.assertInStep()
        return r
    }

    @Test
    fun aGuestJoiningMidSongIsInStepWithoutSeeking() {
        val r = Room()
        r.run(60_000)
        r.join()
        r.run(3_000)
        r.staysInStep(40_000)
        assertEquals(0, r.seeks.size)
    }

    @Test
    fun theHostsNextSongIsFollowed() {
        val r = joinedRoom()
        r.hostPlays(1)
        r.run(5_000)
        r.staysInStep(30_000)
        assertEquals(songs[1], r.guest.vid)
        assertTrue(r.seeks.size <= 1, "${r.seeks}")
    }

    @Test
    fun aSeekByTheHostIsCaughtUpOnBeforeTheNextHeartbeat() {
        val r = joinedRoom()
        r.guest.seekMs = 1_000
        r.hostSeek(100_000)
        r.host.buffer(200)
        r.run(14_000)
        r.staysInStep(5_000)
        assertTrue(r.seeks.size <= 4, "${r.seeks}")
        // Seeks have been learned by now: the next one is caught up on with one more.
        val before = r.seeks.size
        r.hostSeek(30_000)
        r.host.buffer(200)
        r.run(5_000)
        r.staysInStep(20_000)
        assertTrue(r.seeks.size - before <= 2, "${r.seeks}")
    }

    @Test
    fun aGuestThatRebufferedCatchesUpWithoutAWordFromTheHost() {
        val r = joinedRoom()
        val got = r.received
        while (r.received == got) r.run(10)
        r.run(500)
        val heard = r.received
        r.guest.buffer(2_000)
        r.run(5_000)
        r.assertInStep()
        assertEquals(heard, r.received)
        assertEquals(1, r.seeks.size, "${r.seeks}")
        r.staysInStep(30_000)
        assertEquals(1, r.seeks.size, "${r.seeks}")
    }

    @Test
    fun slowSeeksAreLearned() {
        val r = Room()
        r.guest.openMs = 1_500
        r.guest.seekMs = 1_500
        r.run(1_000)
        r.join()
        r.run(12_000)
        r.staysInStep(48_000)
        assertTrue(r.seeks.size <= 3, "${r.seeks}")
    }

    @Test
    fun aPauseWhileTheGuestLoadsIsNotLearnedAsLoadTime() {
        val r = joinedRoom()
        r.guest.openMs = 3_000
        r.hostPlays(1)
        // The guest is loading the song when the host pauses.
        r.run(1_500)
        assertEquals(FakePlayer.State.Buffering, r.guest.state)
        r.hostPlaying(false)
        r.run(5_000)
        r.hostPlaying(true)
        r.run(10_000)
        assertTrue(r.sync.loadMs <= 1_200, "${r.sync.loadMs}")
        r.assertInStep()
        // The next song, loading as quickly as songs do here, needs no seek at all. It loads from
        // when it is shown, so it is about 900 ms from being asked to play.
        r.guest.openMs = 1_800
        val before = r.seeks.size
        r.hostPlays(2)
        r.run(3_000)
        r.staysInStep(10_000)
        assertEquals(before, r.seeks.size, "${r.seeks}")
    }

    @Test
    fun aQueueThatGoesOnFirstIsNotTakenBack() {
        val r = joinedRoom()
        // This phone's copy of the song is 3 s shorter than the host's: it goes on first.
        r.guest.lengths[0] = 27_000
        while (r.guest.index == 0) r.run(10)
        // The host has not said a word of the next song yet: nothing is sought for the last one.
        r.run(2_000) { assertEquals(1, r.guest.index, "taken back at $time") }
        assertEquals(0, r.host.index)
        assertEquals(0, r.seeks.size, "${r.seeks}")
        r.hostPlays(1)
        r.run(5_000)
        r.staysInStep(10_000)
    }

    @Test
    fun nearTheSongsEndNothingSeeksPastIt() {
        val r = joinedRoom(duration = 30_000)
        while (r.host.position < 27_000) r.run(10)
        r.guest.buffer(1_500)
        r.run(2_500)
        assertEquals(0, r.seeks.size, "${r.seeks}")
        // The next song lines up again.
        r.run(5_000)
        r.staysInStep(10_000)
        assertEquals(songs[1], r.guest.vid)
        assertTrue(r.seeks.all { it <= 30_000 - JamRules.END_GUARD_MS }, "${r.seeks}")
    }
}
