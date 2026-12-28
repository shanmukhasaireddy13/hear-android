package io.github.grapedjuice.ytmrs.player.link

import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.link.LinkCmd
import io.github.grapedjuice.ytmrs.link.LinkIn
import io.github.grapedjuice.ytmrs.link.LinkQueue
import io.github.grapedjuice.ytmrs.link.LinkState
import io.github.grapedjuice.ytmrs.player.Origin
import io.github.grapedjuice.ytmrs.player.SavedItem
import io.github.grapedjuice.ytmrs.player.SavedQueue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val A = "aaaaaaaaaaa"
private const val B = "bbbbbbbbbbb"

class LinkMovesTest {
    private val songs = listOf(Track(A, "One"), Track(B, "Two"))

    /** The phone's player: what was put in it, and whether it can be heard. */
    private class Phone(var queue: SavedQueue?, override var playing: Boolean) : LinkHost {
        override var ready: Boolean = true
        override var sounding: Boolean = playing
        override var failed: Boolean = false
        override var free: Boolean = true
        override var hideExplicit: Boolean = false
        override var positionMs: Long = queue?.positionMs ?: 0L
        override val songId: String? get() = queue?.let { it.items[it.index].track.id }
        val loaded = ArrayList<Pair<SavedQueue, Boolean>>()
        var pauses = 0
        var onLoad: () -> Unit = {}

        /** Where it was started from: null for where it was loaded. */
        val started = ArrayList<Long?>()
        val sought = ArrayList<Long>()
        var onStart: () -> Unit = {}

        /** How far into the song it is loaded. */
        var end: () -> Long = { 0L }

        override fun has(at: Long): Boolean = at in positionMs..end()
        override fun queue(): SavedQueue? = queue
        override fun load(queue: SavedQueue, play: Boolean) {
            this.queue = queue
            positionMs = queue.positionMs
            playing = play
            sounding = false
            loaded += queue to play
            onLoad()
        }

        override fun seek(at: Long) {
            positionMs = at
            sought += at
            onLoad()
        }

        override fun start(at: Long?) {
            playing = true
            if (at != null) positionMs = at
            started += at
            onStart()
        }

        override fun pause() {
            pauses++
            playing = false
            sounding = false
        }
    }

    /** What was sent to the computer, and how it answers. */
    private class Computer(val scope: CoroutineScope, controls: Boolean = false) {
        val sent = ArrayList<String>()
        var clock = 0L
        var onTime: () -> Unit = {}
        var answer: (String, Long) -> LinkIn? = { _, _ -> null }
        val remote: LinkRemote = LinkRemote(scope, { clock }, out = { take(it) }, controls = controls) {}

        private fun take(m: JsonObject) {
            val what = (m["k"] ?: m.getValue("t")).jsonPrimitive.content
            sent += if (what == "seek") "seek ${m.getValue("pos").jsonPrimitive.long}" else if ("moved" in m) "moved" else what
            val n = m["n"]?.jsonPrimitive?.long ?: 0L
            answer(what, n)?.let { a -> scope.launch { remote.hear(a) } }
        }
    }

    private fun saved(at: Int, pos: Long) = SavedQueue(songs.map { SavedItem(it, Origin.Context) }, at, pos)

    private fun linked(made: (Computer) -> LinkMoves = { LinkMoves({ it.clock }, waitMs = 200, startMs = 200) }, block: suspend (Computer, LinkMoves) -> Unit) {
        runBlocking {
            val side = CoroutineScope(coroutineContext + Job())
            try {
                val pc = Computer(side)
                block(pc, made(pc))
            } finally {
                side.cancel()
            }
        }
    }

    /** The same, with the clock going on as [LinkMoves] waits, and no time spent. */
    private fun timed(block: suspend (Computer, LinkMoves) -> Unit) = linked({ pc ->
        LinkMoves({ pc.clock }, waitMs = 200) {
            pc.clock += it
            pc.onTime()
            yield()
        }
    }, block)

    @Test
    fun `the phone plays on until the computer does`() = linked { pc, moves ->
        val phone = Phone(saved(1, 30_000), playing = true)
        var playedThen = false
        pc.answer = { what, n ->
            if (what != "give") null else {
                playedThen = phone.playing
                LinkIn.State(LinkState(track = songs[1], index = 1, count = 2, playing = true, pos = 29_800, cmd = n))
            }
        }
        assertEquals(MoveEnd.Done, moves.toComputer(phone, pc.remote))
        assertTrue(playedThen, "nothing stops before the computer has started")
        assertFalse(phone.playing)
        assertEquals(listOf("give"), pc.sent)
    }

    @Test
    fun `a computer that started late is told to catch up`() = linked { pc, moves ->
        val phone = Phone(saved(1, 30_000), playing = true)
        pc.answer = { what, n ->
            if (what != "give") null else {
                phone.positionMs = 34_000
                LinkIn.State(LinkState(track = songs[1], index = 1, count = 2, playing = true, pos = 30_000, cmd = n))
            }
        }
        assertEquals(MoveEnd.Done, moves.toComputer(phone, pc.remote))
        assertEquals(listOf("give", "seek 34000"), pc.sent)
    }

    @Test
    fun `another song playing there is not the one`() = linked { pc, moves ->
        val phone = Phone(saved(1, 0), playing = true)
        pc.answer = { what, n -> if (what == "give") LinkIn.State(LinkState(track = songs[0], playing = true, cmd = n)) else null }
        assertEquals(MoveEnd.Failed, moves.toComputer(phone, pc.remote))
        assertTrue(phone.playing)
        assertEquals(listOf("give", "pause"), pc.sent, "it may still start: it is told not to")
    }

    @Test
    fun `a refusal leaves the music here`() = linked { pc, moves ->
        val phone = Phone(saved(0, 0), playing = true)
        pc.answer = { _, n -> LinkIn.No(n, "empty") }
        assertEquals(MoveEnd.Failed, moves.toComputer(phone, pc.remote))
        pc.answer = { _, n -> LinkIn.No(n, "jam") }
        assertEquals(MoveEnd.Jam, moves.toComputer(phone, pc.remote))
        assertTrue(phone.playing)
        assertEquals(listOf("give", "give"), pc.sent)
    }

    @Test
    fun `paused here it waits there`() = linked { pc, moves ->
        val phone = Phone(saved(0, 5_000), playing = false)
        pc.answer = { _, n -> LinkIn.State(LinkState(track = songs[0], count = 2, playing = false, pos = 5_000, cmd = n)) }
        assertEquals(MoveEnd.Done, moves.toComputer(phone, pc.remote))
        assertEquals(listOf("give"), pc.sent)
        assertEquals(1, phone.pauses, "a speaker it was cast to lets go of it")
    }

    @Test
    fun `a song that is only on the phone stays`() = linked { pc, moves ->
        val phone = Phone(SavedQueue(listOf(SavedItem(Track("local:1", "Mine"), Origin.Context)), 0, 0), playing = true)
        assertEquals(MoveEnd.Failed, moves.toComputer(phone, pc.remote))
        assertEquals(MoveEnd.Failed, moves.toComputer(Phone(null, false), pc.remote))
        assertTrue(pc.sent.isEmpty())
        assertTrue(phone.playing)
    }

    @Test
    fun `the computer plays on until the phone does`() = linked { pc, moves ->
        val phone = Phone(null, playing = false)
        var sentThen = emptyList<String>()
        pc.answer = { what, n -> if (what == "take") LinkIn.Give(n, LinkQueue(songs, 1, 42_000, playing = true)) else null }
        phone.onStart = {
            pc.scope.launch {
                delay(60)
                sentThen = pc.sent.toList()
                phone.sounding = true
            }
        }
        assertEquals(MoveEnd.Done, moves.toPhone(phone, pc.remote, hideExplicit = false))
        assertEquals(listOf("take"), sentThen, "it isn't paused before the phone is heard")
        assertEquals(listOf("take", "pause"), pc.sent)
        assertEquals(42_000, phone.loaded.single().first.positionMs)
        assertEquals(B, phone.songId)
    }

    /**
     * Moves [B] here from a computer that plays it from 42 s on, with each load of it taking the
     * next of [loads] ms, and [more] of it loaded so many ms after that. [then] is done once the
     * first is through. Returns the phone, and how far it was from the computer as it was heard.
     */
    private suspend fun arrive(
        pc: Computer,
        moves: LinkMoves,
        vararg loads: Long,
        more: (Long) -> Long = { 0 },
        speed: Float = 1f,
        dur: Long = 200_000,
        then: () -> Unit = {},
    ): Pair<Phone, Long> {
        val phone = Phone(null, playing = false)
        val left = ArrayDeque(loads.toList())
        var done = 0L
        var place = 0L
        var off = 0L
        phone.onLoad = {
            phone.ready = false
            place = phone.positionMs
            done = pc.clock + left.removeFirst()
        }
        phone.end = { place + more(pc.clock - done) }
        pc.onTime = {
            if (!phone.ready && pc.clock >= done) {
                phone.ready = true
                if (left.size == loads.size - 1) then()
            }
        }
        phone.onStart = {
            off = phone.positionMs - pc.remote.view.playing!!.positionAt(pc.clock + LinkMoves.JUMP_MS)
            phone.sounding = true
        }
        pc.answer = { what, n -> if (what == "take") LinkIn.Give(n, LinkQueue(songs, 1, 42_000, playing = true)) else null }
        pc.remote.hear(LinkIn.State(LinkState(track = songs[1], index = 1, count = 2, playing = true, pos = 42_000, dur = dur, speed = speed)))
        assertEquals(MoveEnd.Done, moves.toPhone(phone, pc.remote, hideExplicit = false))
        assertEquals(42_000, phone.loaded.single().first.positionMs)
        assertFalse(phone.loaded.single().second, "not a sound before that")
        return phone to off
    }

    @Test
    fun `it goes after the computer inside what is loaded`() = timed { pc, moves ->
        val (phone, off) = arrive(pc, moves, 400, more = { 5_000 })
        assertEquals(listOf<Long?>(42_480), phone.started)
        assertTrue(phone.sought.isEmpty(), "nothing is loaded again")
        assertEquals(0, off)
        assertEquals(400, pc.clock, "nor waited for")
        assertEquals(listOf("take", "pause"), pc.sent)
    }

    @Test
    fun `what is loaded grows to where the computer is`() = timed { pc, moves ->
        val (phone, off) = arrive(pc, moves, 400, more = { it * 10 })
        assertEquals(listOf<Long?>(42_540), phone.started)
        assertTrue(phone.sought.isEmpty())
        assertEquals(0, off)
    }

    @Test
    fun `loaded in no time it starts where it is`() = timed { pc, moves ->
        val (phone, off) = arrive(pc, moves, 60, more = { 5_000 })
        assertEquals(listOf<Long?>(null), phone.started)
        assertEquals(-140L, off)
    }

    @Test
    fun `a place that isn't loaded is met further on`() = timed { pc, moves ->
        val (phone, off) = arrive(pc, moves, 800, 900)
        // At 43.1 s once nothing more came, and 0.8 and a bit to load.
        assertEquals(listOf(44_150L), phone.sought)
        assertEquals(listOf<Long?>(null), phone.started, "going anywhere now would have it load again")
        assertEquals(0, off)
        assertEquals(listOf("take", "pause"), pc.sent)
    }

    @Test
    fun `after a slow load it loads as much further on`() = timed { pc, moves ->
        val (phone, off) = arrive(pc, moves, 4_000, 3_000)
        assertEquals(listOf(50_550L), phone.sought)
        assertEquals(listOf<Long?>(null), phone.started)
        assertEquals(0, off)
    }

    @Test
    fun `it is never waited for in vain`() = timed { pc, moves ->
        val (phone, off) = arrive(pc, moves, 6_000, 6_000, 6_000)
        assertEquals(1, phone.sought.size, "there isn't the time for more")
        assertEquals(listOf<Long?>(null), phone.started, "late, but it plays at once")
        assertTrue(off < 0, "$off")
        assertEquals(listOf("take", "pause"), pc.sent)
    }

    @Test
    fun `it goes after a computer that plays faster`() = timed { pc, moves ->
        val (phone, off) = arrive(pc, moves, 400, more = { 5_000 }, speed = 1.5f)
        assertEquals(listOf<Long?>(42_720), phone.started)
        assertEquals(0, off)
    }

    @Test
    fun `it meets a computer that plays faster`() = timed { pc, moves ->
        val (phone, off) = arrive(pc, moves, 800, 900, speed = 1.5f)
        assertEquals(listOf(45_225L), phone.sought)
        assertEquals(listOf<Long?>(null), phone.started)
        assertTrue(abs(off) <= 30, "$off")
    }

    @Test
    fun `paused there while it loads, it goes on from that place`() = timed { pc, moves ->
        val (phone, off) = arrive(pc, moves, 1_000, then = {
            pc.remote.hear(LinkIn.State(LinkState(track = songs[1], index = 1, count = 2, playing = false, pos = 43_000, dur = 200_000)))
        })
        assertEquals(listOf<Long?>(43_000), phone.started)
        assertEquals(0, off)
    }

    @Test
    fun `with the connection gone it comes in all the same`() = timed { pc, moves ->
        val (phone, off) = arrive(pc, moves, 1_000, more = { 5_000 }, then = { pc.remote.gone() })
        assertEquals(listOf<Long?>(43_080), phone.started)
        assertEquals(0, off)
        assertEquals(listOf("take"), pc.sent, "it is told to stop when it is back")
    }

    @Test
    fun `near its end enough of a song is left to be heard`() = timed { pc, moves ->
        val (phone, _) = arrive(pc, moves, 2_400, more = { 5_000 }, dur = 45_000)
        assertEquals(listOf<Long?>(44_000), phone.started, "the computer is at 44.4 s")
        assertTrue(phone.sought.isEmpty())
    }

    @Test
    fun `at the end of a song there is no place further on`() = timed { pc, moves ->
        val (phone, _) = arrive(pc, moves, 1_400, dur = 45_000)
        assertEquals(listOf<Long?>(null), phone.started)
        assertTrue(phone.sought.isEmpty())
    }

    @Test
    fun `paused there it is paused here`() = linked { pc, moves ->
        val phone = Phone(null, playing = false)
        pc.answer = { what, n -> if (what == "take") LinkIn.Give(n, LinkQueue(songs, 1, 42_000, playing = false)) else null }
        assertEquals(MoveEnd.Done, moves.toPhone(phone, pc.remote, hideExplicit = false))
        assertEquals(42_000, phone.loaded.single().first.positionMs)
        assertTrue(phone.started.isEmpty())
        assertFalse(phone.playing)
        assertEquals(listOf("take"), pc.sent)
    }

    @Test
    fun `a computer that went on to another song says nothing of this one`() = linked { pc, moves ->
        val phone = Phone(null, playing = false)
        phone.onStart = { phone.sounding = true }
        pc.answer = { what, n -> if (what == "take") LinkIn.Give(n, LinkQueue(songs, 0, 199_000, playing = true)) else null }
        pc.remote.hear(LinkIn.State(LinkState(track = songs[1], index = 1, count = 2, playing = true, pos = 500_000, dur = 0)))
        assertEquals(MoveEnd.Done, moves.toPhone(phone, pc.remote, hideExplicit = false))
        assertEquals(listOf<Long?>(null), phone.started)
    }

    @Test
    fun `a phone that can't play it has its own queue back`() = linked { pc, moves ->
        val mine = saved(0, 7_000)
        val phone = Phone(mine, playing = false)
        pc.answer = { what, n -> if (what == "take") LinkIn.Give(n, LinkQueue(songs, 1, 0, playing = true)) else null }
        phone.onStart = { phone.failed = true }
        assertEquals(MoveEnd.Failed, moves.toPhone(phone, pc.remote, hideExplicit = false))
        assertEquals(listOf("take"), pc.sent)
        assertEquals(mine to false, phone.loaded.last())
    }

    @Test
    fun `the next song is not the one that was to move`() = linked { pc, moves ->
        val mine = saved(0, 7_000)
        for (late in listOf(false, true)) {
            val phone = Phone(mine, playing = false)
            pc.sent.clear()
            pc.answer = { what, n -> if (what == "take") LinkIn.Give(n, LinkQueue(songs, 0, 42_000, playing = true)) else null }
            // No address of it works, and the phone goes on as it does with any song.
            phone.onStart = {
                pc.scope.launch {
                    delay(60)
                    phone.queue = saved(1, 0)
                    if (late) delay(60)
                    phone.sounding = true
                }
            }
            assertEquals(MoveEnd.Failed, moves.toPhone(phone, pc.remote, hideExplicit = false))
            assertEquals(listOf("take"), pc.sent, "the computer plays on")
            assertEquals(mine to false, phone.loaded.last())
        }
    }

    @Test
    fun `a song that was refused is loaded further on again`() = timed { pc, moves ->
        val phone = Phone(null, playing = false)
        phone.onLoad = { phone.ready = false }
        pc.onTime = { if (pc.clock >= 1_000 && phone.started.isEmpty()) phone.failed = true }
        phone.onStart = {
            phone.failed = false
            phone.sounding = true
        }
        pc.answer = { what, n -> if (what == "take") LinkIn.Give(n, LinkQueue(songs, 1, 42_000, playing = true)) else null }
        pc.remote.hear(LinkIn.State(LinkState(track = songs[1], index = 1, count = 2, playing = true, pos = 42_000, dur = 200_000)))
        assertEquals(MoveEnd.Done, moves.toPhone(phone, pc.remote, hideExplicit = false))
        // As long as that took, and a bit.
        assertEquals(listOf<Long?>(44_250), phone.started)
    }

    @Test
    fun `a song that fails while it loads is played all the same`() = linked { pc, moves ->
        val phone = Phone(saved(0, 7_000), playing = false)
        phone.ready = false
        phone.onLoad = { phone.failed = true }
        // Its address was refused, and only what plays is looked up anew.
        phone.onStart = {
            phone.failed = false
            pc.scope.launch {
                delay(60)
                phone.sounding = true
            }
        }
        pc.answer = { what, n -> if (what == "take") LinkIn.Give(n, LinkQueue(songs, 1, 42_000, playing = true)) else null }
        assertEquals(MoveEnd.Done, moves.toPhone(phone, pc.remote, hideExplicit = false))
        assertEquals(1, phone.started.size)
        assertEquals(listOf("take", "pause"), pc.sent)
    }

    @Test
    fun `on to a speaker the phone itself makes no sound`() = linked { pc, moves ->
        val phone = Phone(null, playing = false)
        pc.answer = { what, n -> if (what == "take") LinkIn.Give(n, LinkQueue(songs, 1, 0, playing = true)) else null }
        var asked: Boolean? = null
        val end = moves.toPhone(phone, pc.remote, hideExplicit = false) { play ->
            asked = play
            assertEquals(listOf("take"), pc.sent)
            true
        }
        assertEquals(MoveEnd.Done, end)
        assertEquals(true, asked)
        assertFalse(phone.loaded.single().second)
        assertEquals(listOf("take", "pause"), pc.sent)
    }

    @Test
    fun `a speaker that won't play leaves it with the computer`() = linked { pc, moves ->
        val mine = saved(0, 7_000)
        val phone = Phone(mine, playing = false)
        pc.answer = { what, n -> if (what == "take") LinkIn.Give(n, LinkQueue(songs, 1, 0, playing = true)) else null }
        assertEquals(MoveEnd.NoSpeaker, moves.toPhone(phone, pc.remote, hideExplicit = false) { false })
        assertEquals(listOf("take"), pc.sent)
        assertEquals(mine to false, phone.loaded.last())
    }

    @Test
    fun `a connection that goes ends the wait`() = linked { pc, moves ->
        val phone = Phone(null, playing = false)
        pc.answer = { _, _ -> LinkRemote.GONE }
        assertEquals(MoveEnd.Failed, moves.toPhone(phone, pc.remote, hideExplicit = false))
        assertTrue(phone.loaded.isEmpty())
    }

    @Test
    fun `a computer that was gone before it was told to stop is told when it is back`() = linked { pc, moves ->
        val phone = Phone(null, playing = false)
        pc.answer = { what, n -> if (what == "take") LinkIn.Give(n, LinkQueue(songs, 1, 42_000, playing = true)) else null }
        phone.onStart = {
            pc.remote.gone()
            phone.sounding = true
        }
        assertEquals(MoveEnd.Done, moves.toPhone(phone, pc.remote, hideExplicit = false))
        assertEquals(listOf("take"), pc.sent)
        assertTrue(moves.waitsFor(""))
        val back = Computer(pc.scope)
        repeat(2) { moves.heard(back.remote, LinkState(track = songs[1], playing = true)) }
        assertEquals(listOf("pause"), back.sent, "once: from then on it is what someone wants")
        assertFalse(moves.waitsFor(""))
    }

    @Test
    fun `a paused song that moves is said to be here, on the next connection when this one goes`() = linked { old, moves ->
        for (dropped in listOf(false, true)) for (controls in listOf(true, false)) {
            val pc = Computer(old.scope, controls)
            val phone = Phone(null, playing = false)
            pc.answer = { what, n -> if (what == "take") LinkIn.Give(n, LinkQueue(songs, 1, 42_000, playing = false)) else null }
            if (dropped) phone.onLoad = { pc.remote.gone() }
            assertEquals(MoveEnd.Done, moves.toPhone(phone, pc.remote, hideExplicit = false))
            assertFalse(phone.playing)
            assertEquals(if (controls && !dropped) listOf("take", "moved") else listOf("take"), pc.sent)
            assertEquals(controls, moves.waitsFor(""))
            if (!dropped) moves.heard(pc.remote, LinkState(track = songs[1], cmd = 100))
            val back = Computer(old.scope, controls)
            repeat(2) { moves.heard(back.remote, LinkState(track = songs[1])) }
            assertEquals(if (controls && dropped) listOf("moved") else emptyList(), back.sent)
        }
    }

    @Test
    fun `a computer that began as the connection went does not play along`() = linked { pc, moves ->
        val phone = Phone(saved(0, 0), playing = true)
        pc.answer = { what, _ ->
            if (what == "give") pc.remote.gone()
            null
        }
        assertEquals(MoveEnd.Failed, moves.toComputer(phone, pc.remote))
        assertTrue(phone.playing)
        val back = Computer(pc.scope)
        moves.heard(back.remote, LinkState(track = songs[0], loading = true))
        assertEquals(listOf("pause"), back.sent)
    }

    @Test
    fun `a computer that plays something else, or stopped, is left alone`() = linked { pc, moves ->
        val phone = Phone(saved(0, 0), playing = true)
        moves.toComputer(phone, pc.remote)
        assertEquals(listOf("give", "pause"), pc.sent)
        val other = Computer(pc.scope)
        moves.heard(other.remote, LinkState(track = Track("ccccccccccc", "Three"), playing = true))
        moves.heard(other.remote, LinkState(track = songs[0], playing = true))
        assertTrue(other.sent.isEmpty())

        // It said that it heard: nothing is left to tell it.
        moves.toComputer(phone, pc.remote)
        moves.heard(pc.remote, LinkState(track = songs[0], cmd = 100))
        val back = Computer(pc.scope)
        moves.heard(back.remote, LinkState(track = songs[0], playing = true))
        assertTrue(back.sent.isEmpty())
    }

    @Test
    fun `an answer to something else is not the answer`() = linked { pc, moves ->
        pc.remote.ask(LinkCmd.Pause)
        pc.answer = { _, n -> LinkIn.No(n - 1, "bad") }
        assertNull(moves.give(LinkQueue(songs, 0, 0, playing = true), pc.remote))
        assertEquals(listOf("pause", "give"), pc.sent)
    }

    @Test
    fun `picked on the computer the phone takes the music over as when asked here`() = linked { pc, moves ->
        val phone = Phone(saved(0, 1_000), playing = true)
        pc.answer = { what, n -> if (what == "take") LinkIn.Give(n, LinkQueue(songs, 1, 42_000, playing = true)) else null }
        phone.onStart = { phone.sounding = true }
        assertEquals(MoveEnd.Done, moves.come(phone, pc.remote))
        assertEquals(listOf("take", "pause"), pc.sent)
        assertEquals(B, phone.songId)
    }

    @Test
    fun `picked on the computer while it can't the phone says so and nothing changes`() = linked { pc, moves ->
        val phone = Phone(saved(0, 1_000), playing = true)
        phone.free = false
        assertEquals(MoveEnd.Stays, moves.come(phone, pc.remote))
        assertEquals(listOf("stay"), pc.sent)
        assertTrue(phone.playing)
        assertTrue(phone.loaded.isEmpty())
        // It may start, but the song won't: the computer never stopped, and hears that it stays.
        phone.free = true
        pc.sent.clear()
        pc.answer = { what, n -> if (what == "take") LinkIn.Give(n, LinkQueue(songs, 1, 42_000, playing = true)) else null }
        phone.onStart = { phone.failed = true }
        assertEquals(MoveEnd.Failed, moves.come(phone, pc.remote))
        assertEquals(listOf("take", "stay"), pc.sent)
        assertEquals(A, phone.songId)
    }
}
