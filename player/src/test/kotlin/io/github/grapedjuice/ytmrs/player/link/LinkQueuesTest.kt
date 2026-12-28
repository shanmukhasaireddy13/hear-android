package io.github.grapedjuice.ytmrs.player.link

import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.link.LinkQueue
import io.github.grapedjuice.ytmrs.link.LinkRepeat
import io.github.grapedjuice.ytmrs.player.Origin
import io.github.grapedjuice.ytmrs.player.PlaySource
import io.github.grapedjuice.ytmrs.player.SavedItem
import io.github.grapedjuice.ytmrs.player.SavedQueue
import io.github.grapedjuice.ytmrs.player.SourceKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LinkQueuesTest {
    private fun song(id: String, explicit: Boolean = false) = Track(id = id, title = id.uppercase(), explicit = explicit)
    private fun saved(ids: String, index: Int, order: List<Int>? = null) = SavedQueue(
        ids.map { SavedItem(song(it.toString()), Origin.Context) }, index, 61_000, shuffle = order != null, repeatMode = 2,
        source = PlaySource(SourceKind.Playlist, "Mine", "PL1"), order = order,
    )

    private fun ids(q: LinkQueue) = q.items.joinToString("") { it.id }

    @Test
    fun `a list goes across as it is`() {
        val q = LinkQueues.toComputer(saved("abcd", 1), playing = true)
        assertEquals("abcd", ids(q))
        assertEquals(1, q.index)
        assertEquals(61_000, q.pos)
        assertEquals(LinkRepeat.All, q.repeat)
        assertEquals("Mine", q.title)
        assertNull(q.order)
    }

    @Test
    fun `a shuffled one goes in the order it plays, and comes back the same`() {
        val mine = saved("abcd", 0, order = listOf(2, 0, 3, 1))
        val q = LinkQueues.toComputer(mine, playing = false)
        assertEquals("cadb", ids(q))
        assertEquals(1, q.index)
        assertEquals(listOf("a", "b", "c", "d"), q.order)

        val back = assertNotNull(LinkQueues.toPhone(q, hideExplicit = false))
        assertEquals(mine.items, back.items)
        assertEquals(mine.index, back.index)
        assertEquals(mine.order, back.order)
        assertTrue(back.shuffle)
        assertEquals(mine.repeatMode, back.repeatMode)
    }

    @Test
    fun `a song queued twice keeps both places`() {
        val back = assertNotNull(LinkQueues.toPhone(LinkQueue(listOf(song("b"), song("a"), song("a")), 2, 0, true, order = listOf("a", "b", "a")), false))
        assertEquals(listOf("a", "b", "a"), back.items.map { it.track.id })
        assertEquals(listOf("b", "a", "a"), back.order.orEmpty().map { back.items[it].track.id })
        assertEquals(2, back.order.orEmpty().indexOf(back.index))
    }

    @Test
    fun `an order that names other songs still brings every song`() {
        val back = assertNotNull(LinkQueues.toPhone(LinkQueue(listOf(song("a"), song("b"), song("c")), 0, 0, true, order = listOf("x", "c")), false))
        assertEquals(setOf("a", "b", "c"), back.items.map { it.track.id }.toSet())
        assertEquals(listOf("a", "b", "c"), back.order.orEmpty().map { back.items[it].track.id })
    }

    @Test
    fun `explicit songs stay behind when they are hidden`() {
        val q = LinkQueue(listOf(song("a", explicit = true), song("b"), song("c", explicit = true), song("d")), 1, 5, true)
        val back = assertNotNull(LinkQueues.toPhone(q, hideExplicit = true))
        assertEquals(listOf("b", "d"), back.items.map { it.track.id })
        assertEquals(0, back.index)
        assertFalse(back.shuffle)
        assertNull(LinkQueues.toPhone(q.copy(index = 0), hideExplicit = true))
        assertNull(LinkQueues.toPhone(LinkQueue(emptyList(), 0, 0, true), hideExplicit = false))
    }
}
