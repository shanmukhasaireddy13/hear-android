package io.github.grapedjuice.ytmrs.player.link

import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.link.LinkCmd
import io.github.grapedjuice.ytmrs.link.LinkIn
import io.github.grapedjuice.ytmrs.link.LinkQueue
import io.github.grapedjuice.ytmrs.link.LinkState
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LinkAnswersTest {
    private val songs = listOf("aaaaaaaaaaa", "bbbbbbbbbbb", "ccccccccccc").map { Track(it, it.take(1)) }
    private var clock = 0L
    private val sent = ArrayList<JsonObject>()

    /** The phone's player. */
    private inner class Phone : LinkControls {
        override var up = true
        override var jam = false
        var plays = LinkState(songs[0], 0, 3, playing = true, dur = 200_000, queue = 7)
        var code: String? = null
        val did = ArrayList<Any>()
        override fun follow(changed: (() -> Unit)?) {}
        override fun state() = plays
        override fun songs(from: Int, most: Int) = songs.drop(from).take(most)
        override fun run(cmd: LinkCmd): String? = code.also { if (it == null) did += cmd }
        override fun play(queue: LinkQueue): String? = code.also { if (it == null) did += queue }
        override fun hand(): LinkQueue? = plays.track?.let { LinkQueue(songs, 0, plays.pos, plays.playing) }
        override fun pause() {
            did += "pause"
            plays = plays.copy(playing = false)
        }
    }

    private var phone: Phone? = Phone()
    private val p get() = phone!!

    private val place = object : LinkPlace {
        override var there = false
        override var elsewhere = false
        override var moving = false
        var watched = false
        override fun toHere() {
            there = false
            elsewhere = false
        }

        override fun toThere() {
            there = true
            elsewhere = false
        }

        override fun watched(on: Boolean) {
            watched = on
        }
    }

    private val a = LinkAnswers({ clock }, { phone }, place, rest = { yield() }) { sent += it }

    private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content
    private fun types() = sent.map { it.text("t") }
    private fun cmd(n: Long, c: LinkCmd) = a.hear(LinkIn.Cmd(n, c))

    /** What was sent since the last time, each with its code or number. */
    private fun said(): List<String> = sent.map { m ->
        when (val t = m.text("t")) {
            "no" -> "no ${m.text("n")} ${m.text("code")}"
            "ok" -> "ok ${m.text("n")}"
            "state" -> "state ${m.text("cmd")}" + if (m["track"] == JsonNull) " nothing" else ""
            else -> t
        }
    }.also { sent.clear() }

    private fun told() = a.look().let { said() }

    @Test
    fun `what plays is said once, and again when it is something else`() {
        assertEquals(listOf("state 0"), told())
        for (i in 1..50) {
            clock += 1000
            p.plays = p.plays.copy(pos = clock + i % 3 * 300)
            assertEquals(emptyList(), told(), "the computer counts by itself")
        }
        p.plays = p.plays.copy(pos = 100_000)
        assertEquals(listOf("state 0"), told(), "a jump")
        for (change in listOf<(LinkState) -> LinkState>(
            { it.copy(liked = true) }, { it.copy(volume = 0.3f) }, { it.copy(shuffle = true) }, { it.copy(queue = 8) }, { it.copy(index = 1, track = songs[1]) },
            { it.copy(playing = false, loading = true) }, { it.copy(loading = false) }, { it.copy(jam = true) }, { it.copy(speed = 1.5f) },
        )) {
            p.plays = change(p.plays)
            assertEquals(listOf("state 0"), told())
            assertEquals(emptyList(), told())
        }
        phone = null
        assertEquals(listOf("state 0 nothing"), told())
        assertEquals(emptyList(), told())
    }

    @Test
    fun `a faster song is counted by its speed`() {
        p.plays = p.plays.copy(speed = 2f)
        told()
        clock = 10_000
        p.plays = p.plays.copy(pos = 20_000)
        assertEquals(emptyList(), told())
        p.plays = p.plays.copy(pos = 10_000)
        assertEquals(listOf("state 0"), told())
    }

    @Test
    fun `each command is done and answered by its number, and is in the state after it`() {
        told()
        cmd(1, LinkCmd.Next)
        cmd(2, LinkCmd.Volume(0.5f))
        assertEquals(listOf<Any>(LinkCmd.Next, LinkCmd.Volume(0.5f)), p.did)
        assertEquals(listOf("ok 1", "ok 2", "state 2"), told())
        p.code = "moved"
        cmd(3, LinkCmd.Remove(1, songs[1].id))
        a.hear(LinkIn.Bad(4))
        assertEquals(listOf("no 3 moved", "no 4 bad", "state 4"), told())
        phone = null
        cmd(5, LinkCmd.Play)
        assertEquals(listOf("no 5 away", "state 5 nothing"), told())
    }

    @Test
    fun `a pause is shown once the music has faded, and not waited for without end`() {
        told()
        cmd(1, LinkCmd.Pause)
        assertEquals(listOf("ok 1"), told())
        clock += 200
        p.plays = p.plays.copy(playing = false)
        assertEquals(listOf("state 1"), told())
        cmd(2, LinkCmd.Play)
        assertEquals(listOf("ok 2"), told())
        clock += 400
        assertEquals(listOf("state 2"), told())
    }

    @Test
    fun `nothing is said or done here while the phone controls the computer`() {
        told()
        place.there = true
        p.plays = p.plays.copy(playing = false)
        cmd(1, LinkCmd.Play)
        a.hear(LinkIn.Take(2))
        assertEquals(listOf("no 1 away", "no 2 away"), told())
        assertTrue(p.did.isEmpty())
        place.there = false
        assertEquals(listOf("state 2"), told(), "said again: it may not hold for the computer any more")
        place.elsewhere = true
        cmd(3, LinkCmd.Next)
        assertEquals(listOf("no 3 away", "state 3 nothing"), told())
    }

    @Test
    fun `wanted here, the phone is the place again`() {
        place.there = true
        a.hear(LinkIn.Watch(true))
        assertTrue(!place.there && place.watched)
        assertEquals(listOf("state 0"), told())
        a.hear(LinkIn.Watch(false))
        assertTrue(!place.watched)
    }

    @Test
    fun `a queue to play here ends controlling the computer first`() {
        val q = LinkQueue(songs, 1, 0, true)
        place.there = true
        a.hear(LinkIn.Play(1, q))
        assertEquals(listOf<Any>(q), p.did)
        assertTrue(!place.there)
        assertEquals(listOf("ok 1", "state 1"), told())
        place.there = true
        p.code = "empty"
        a.hear(LinkIn.Play(2, q))
        assertTrue(place.there, "nothing came of it")
        p.code = null
        place.moving = true
        a.hear(LinkIn.Play(3, q))
        assertEquals(listOf("no 2 empty", "no 3 away"), told())
    }

    @Test
    fun `taken by the computer, it plays on here until it has moved`() {
        told()
        a.hear(LinkIn.Take(1))
        assertEquals("1", sent.single().text("re"))
        assertTrue(p.did.isEmpty())
        assertEquals(listOf("give", "state 1"), told())
        cmd(2, LinkCmd.Moved)
        assertEquals(listOf<Any>("pause"), p.did)
        assertTrue(place.there)
        assertEquals(listOf("ok 2"), told())
        // And back, by the phone's own doing.
        place.moving = true
        assertEquals(emptyList(), told())
        place.toHere()
        p.plays = p.plays.copy(playing = true)
        a.arrived()
        assertEquals(listOf("state 2"), told(), "before the move is over")
        place.moving = false
        assertEquals(listOf("state 2"), told())
    }

    @Test
    fun `a plain pause changes no place`() {
        cmd(1, LinkCmd.Pause)
        assertTrue(!place.there)
        assertEquals(listOf<Any>(LinkCmd.Pause), p.did)
    }

    @Test
    fun `it has moved, with the phone's player gone too`() {
        phone = null
        cmd(1, LinkCmd.Moved)
        assertTrue(place.there)
        assertEquals(listOf("ok 1"), told())
    }

    @Test
    fun `a jam's music is not moved`() {
        told()
        p.jam = true
        a.hear(LinkIn.Take(1))
        a.hear(LinkIn.Play(2, LinkQueue(songs, 0, 0, true)))
        cmd(3, LinkCmd.Moved)
        assertTrue(p.did.isEmpty() && !place.there)
        assertEquals(listOf("no 1 jam", "no 2 jam", "no 3 jam", "state 3"), told())
        p.jam = false
        p.plays = LinkState()
        a.hear(LinkIn.Take(4))
        assertEquals(listOf("no 4 empty", "state 4 nothing"), told())
    }

    @Test
    fun `ticks are for one that shows it, while it plays`() {
        told()
        clock = 10_000
        p.plays = p.plays.copy(pos = 10_400)
        a.tick()
        assertEquals(10_400, sent.single().getValue("pos").jsonPrimitive.long)
        assertEquals(listOf("tick"), said())
        p.plays = p.plays.copy(playing = false)
        a.tick()
        place.there = true
        p.plays = p.plays.copy(playing = true)
        a.tick()
        assertEquals(emptyList(), said())
    }

    /** With [LinkAnswers.run] going, until [done]. */
    private fun running(done: suspend () -> Unit) = runBlocking {
        val job: Job = launch { a.run() }
        withTimeout(5_000) { done() }
        job.cancelAndJoin()
    }

    @Test
    fun `the queue is told once however often it is asked for`() = running {
        while (sent.isEmpty()) yield()
        repeat(20) { a.hear(LinkIn.AskQueue) }
        while ("queue" !in types()) yield()
        repeat(200) { yield() }
        assertEquals(1, types().count { it == "queue" })
        val q = sent.first { it.text("t") == "queue" }
        assertEquals("7", q.text("queue"))
        assertEquals("0", q.text("first"))
        assertEquals(3, (q["items"] as JsonArray).size)
    }

    @Test
    fun `a queue asked for on the way is told once the music is here`() = running {
        place.moving = true
        a.hear(LinkIn.AskQueue)
        repeat(200) { yield() }
        assertEquals(emptyList(), types())
        place.moving = false
        a.changed()
        while ("queue" !in types()) yield()
        assertEquals(listOf("state", "queue"), types())
    }

    @Test
    fun `it ticks only while it is watched`() = running {
        while (sent.isEmpty()) yield()
        repeat(200) { yield() }
        assertEquals(listOf("state"), types())
        a.hear(LinkIn.Watch(true))
        while ("tick" !in types()) yield()
        a.hear(LinkIn.Watch(false))
        repeat(20) { yield() }
        val n = sent.size
        repeat(200) { yield() }
        assertEquals(n, sent.size)
    }
}
