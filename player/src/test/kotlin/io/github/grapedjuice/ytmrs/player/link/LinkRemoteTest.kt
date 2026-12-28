package io.github.grapedjuice.ytmrs.player.link

import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.link.LinkCmd
import io.github.grapedjuice.ytmrs.link.LinkIn
import io.github.grapedjuice.ytmrs.link.LinkState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LinkRemoteTest {
    private val songs = listOf("aaaaaaaaaaa", "bbbbbbbbbbb", "ccccccccccc").map { Track(it, it.take(1)) }
    private val sent = ArrayList<JsonObject>()
    private var clock = 0L

    private fun what() = sent.map { (it["k"] ?: it.getValue("t")).jsonPrimitive.content }
    private fun titles(r: LinkRemote) = r.view.queue?.items.orEmpty().joinToString("") { it.second.title }
    private fun state(queue: Long, cmd: Long = 0, pos: Long = 0) =
        LinkIn.State(LinkState(track = songs[0], index = 0, count = 3, playing = true, pos = pos, queue = queue, cmd = cmd))

    private fun queue(version: Long) = LinkIn.Queue(version, songs.mapIndexed { i, t -> i to t })

    private fun remote(block: suspend (LinkRemote) -> Unit) {
        runBlocking {
            val side = CoroutineScope(coroutineContext + Job())
            try {
                block(LinkRemote(side, { clock }, out = { sent += it }) {})
            } finally {
                side.cancel()
            }
        }
    }

    @Test
    fun `the queue is asked for when it is of use, once for each`() = remote { r ->
        r.hear(state(7))
        assertTrue(what().isEmpty())
        r.wantsQueue = true
        r.hear(state(7))
        assertEquals(listOf("queue"), what())
        r.hear(queue(7))
        r.hear(state(7))
        assertEquals(listOf("queue"), what())
        r.hear(state(8))
        assertEquals(listOf("queue", "queue"), what())
        r.wantsQueue = false
        r.hear(state(9))
        assertEquals(2, sent.size)
    }

    @Test
    fun `the computer hears what plays here before it is told that it does`() = remote { plain ->
        plain.moved()
        assertEquals(listOf("pause"), what())
        assertTrue("moved" !in sent.last())
        val order = ArrayList<String>()
        val r = LinkRemote(CoroutineScope(Job()), { clock }, out = { order += it.toString() }, controls = true, here = { order += "state" }) {}
        r.hear(state(7))
        val n = r.moved()
        assertEquals(listOf("state", """{"t":"cmd","n":$n,"k":"pause","moved":true}"""), order)
        assertFalse(r.view.playing!!.state.playing)
    }

    @Test
    fun `a moved song shows at once, a refused one goes back`() = remote { r ->
        r.wantsQueue = true
        r.hear(state(7))
        r.hear(queue(7))
        val n = r.ask(LinkCmd.Move(2, 1, songs[2].id))
        assertEquals("acb", titles(r))
        r.hear(LinkIn.No(n, "moved"))
        assertEquals(listOf("queue", "move", "queue"), what())
        r.hear(queue(7))
        assertEquals("abc", titles(r))
    }

    @Test
    fun `dragging the volume sends some of it, and the end`() = remote { r ->
        r.hear(state(1))
        for (i in 1..9) r.volume(i / 10f)
        delay(300)
        assertEquals(listOf("volume", "volume"), what())
        assertEquals(0.9, sent.last().getValue("value").jsonPrimitive.double)
        assertEquals(0.9f, r.view.playing?.state?.volume)
    }

    @Test
    fun `only a real jump counts as one`() = remote { r ->
        r.hear(state(1, pos = 10_000))
        clock = 5_000
        r.hear(LinkIn.Tick(15_300))
        assertEquals(0, r.view.jumps)
        r.hear(LinkIn.Tick(90_000))
        assertEquals(1, r.view.jumps)
        r.ask(LinkCmd.Seek(20_000))
        assertEquals(2, r.view.jumps)
    }

    @Test
    fun `once the connection is gone nothing is asked or shown`() = remote { r ->
        r.hear(state(1))
        val before = r.view
        r.gone()
        r.ask(LinkCmd.Pause)
        r.volume(0.2f)
        r.hear(state(2))
        assertTrue(sent.isEmpty())
        assertEquals(before, r.view)
        assertEquals("gone", r.answer(10_000, JsonObject(emptyMap())) { (it as? LinkIn.No)?.code })
    }

    @Test
    fun `a computer that is gone stands still`() = remote { r ->
        r.hear(state(1, pos = 10_000))
        val held = checkNotNull(r.view.held(4_000).playing)
        assertEquals(14_000, held.positionAt(4_000))
        assertEquals(14_000, held.positionAt(60_000))
        assertFalse(held.state.playing)
    }
}
