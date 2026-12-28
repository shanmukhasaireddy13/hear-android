package io.github.grapedjuice.ytmrs.player.link

import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.link.LinkCaps
import io.github.grapedjuice.ytmrs.link.LinkState
import io.github.grapedjuice.ytmrs.link.LinkView
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LinkAheadTest {
    private fun computer(id: String, song: String?, on: Boolean = true, jam: Boolean = false, caps: Set<String> = setOf(LinkCaps.PLAY)) =
        ComputerState(Computer(id, id, emptyList()), on = on, caps = caps, remote = RemoteView(LinkView(LinkState(track = song?.let { Track(it, it) }, jam = jam), at = 0)))

    private fun song(vararg computers: ComputerState, picked: String? = null) = LinkAhead.song(LinkNow(computers = computers.toList(), picked = picked))?.id

    @Test
    fun `the picked computer's song comes first`() {
        assertEquals("b", song(computer("1", "a"), computer("2", "b"), picked = "2"))
        assertEquals("a", song(computer("1", "a"), computer("2", null), picked = "2"))
        assertEquals("b", song(computer("1", null), computer("2", "b")))
    }

    /** What is done as [there] goes by. At a null the phone uses what was found. */
    private fun follow(vararg there: LinkAhead.There?): List<String> = runBlocking {
        val done = ArrayList<String>()
        var kept = false
        val goes = flow<LinkAhead.There> { for (t in there) if (t != null) emit(t) else kept = false }
        LinkAhead.follow(goes, settledMs = 0, has = { kept }, drop = { kept = false; done += "drop" }) {
            kept = true
            done += it.id
        }
        done
    }

    private fun on(song: String?) = LinkAhead.There(on = true, song = song?.let { Track(it, it) })
    private val away = LinkAhead.There(on = false, song = null)

    @Test
    fun `a song is found once, also with the app away for a while`() {
        assertEquals(listOf("drop", "a"), follow(on("a"), on("a"), on(null), on("a")))
        assertEquals(listOf("drop", "a", "drop", "b"), follow(on("a"), on(null), on("b")))
    }

    @Test
    fun `used here it is found once more when the song is back on the computer`() {
        // It plays here from the second on: nothing to find until it goes back.
        assertEquals(listOf("drop", "a"), follow(on("a"), null, on("a"), on(null)))
        assertEquals(listOf("drop", "a", "drop", "a"), follow(on("a"), null, on(null), on("a"), on("a"), on(null), on("a")))
        assertEquals(listOf("drop", "a", "drop", "a", "drop", "a"), follow(on("a"), null, on(null), on("a"), null, on(null), on("a")))
    }

    @Test
    fun `with no computer connected it is let go of, and found again when one is back`() {
        assertEquals(listOf("drop", "a", "drop"), follow(on("a"), away))
        assertEquals(listOf("drop", "a", "drop"), follow(on("a"), on(null), away))
        assertEquals(listOf("drop", "a", "drop", "drop", "a"), follow(on("a"), away, on("a"), on("a")))
    }

    @Test
    fun `only a song that can move here`() {
        assertNull(song())
        assertNull(song(computer("1", "a", on = false)))
        assertNull(song(computer("1", "a", jam = true)))
        assertNull(song(computer("1", "a", caps = setOf(LinkCaps.REMOTE))))
    }
}
