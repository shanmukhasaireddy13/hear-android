package io.github.grapedjuice.ytmrs.link

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The room there is for what is kept the same: a kind with more of its own, and deletions that take none. */
class LinkLedgerTest {
    private var clock = 1_000_000_000_000L

    @Test
    fun `a kind with more of its own has room of its own`() {
        val l = LinkLedger()
        val many = (0 until 25_000).associate { "p:$it:dQw4w9WgXcQ" to "v$it" }
        assertEquals(many.size, l.look("plays", many, clock, deletions = false).size)
        // More than the usual lot still has room of its own.
        assertEquals(listOf("p:new:dQw4w9WgXcQ"), l.wanted("plays", mapOf("p:new:dQw4w9WgXcQ" to 1L), clock, deletions = false, settle = false, limit = ROOMY))
        assertTrue(l.takes("plays", "p:new:dQw4w9WgXcQ", 1, clock, gone = false, deletions = false, limit = ROOMY))
        // What is held is counted as it is marked, without going over them all again.
        assertTrue(l.takes("plays", "p:other:dQw4w9WgXcQ", 1, clock, gone = false, deletions = false, limit = 25_001L))
        l.put("plays", "p:new:dQw4w9WgXcQ", "v", 1, clock)
        assertFalse(l.takes("plays", "p:other:dQw4w9WgXcQ", 1, clock, gone = false, deletions = false, limit = 25_001L))
        // Another kind is full at the usual lot.
        l.look("hidden", many, clock, deletions = true)
        assertTrue(l.wanted("hidden", mapOf("s:dQw4w9WgXcQ" to 1L), clock, deletions = true, settle = false).isEmpty())
    }

    @Test
    fun `what was deleted takes no room from what came since`() {
        val l = LinkLedger()
        val many = (0..LinkLedger.MAX_ITEMS).associate { "p:$it:dQw4w9WgXcQ" to "v$it" }
        assertEquals(many.size, l.look("plays", many, clock, deletions = false).size)
        // All of it gone here (the history was cleared): nothing is said of it, and what was there stays there.
        assertEquals(many.size, l.look("plays", emptyMap(), clock + 1, deletions = false).size)
        val theirs = many.keys.associateWith { 1L }
        assertTrue(l.wanted("plays", theirs, clock + 2, deletions = false, settle = false).isEmpty())
        // What was played since still comes in, rather than the lot that was gone taking its room.
        assertEquals(listOf("p:new:dQw4w9WgXcQ"), l.wanted("plays", mapOf("p:new:dQw4w9WgXcQ" to 1L), clock + 2, deletions = false, settle = false))
    }

    @Test
    fun `the first mark after a start counts once`() {
        fun LinkLedger.room(limit: Long) = takes("plays", "new", 1, clock, gone = false, deletions = false, limit = limit)
        fun holds(l: LinkLedger, n: Long) {
            assertTrue(l.room(n + 1))
            assertFalse(l.room(n))
        }
        val fresh = LinkLedger()
        fresh.put("plays", "a", "v", 1, clock)
        holds(fresh, 1)
        val saved = LinkLedger().apply { look("plays", mapOf("a" to "A", "b" to "B", "c" to "C"), clock, deletions = false) }.save(without = emptySet())
        val added = LinkLedger(saved)
        added.put("plays", "d", "v", 1, clock)
        holds(added, 4)
        val deleted = LinkLedger(saved)
        deleted.put("plays", "a", null, 1, clock)
        holds(deleted, 2)
    }

    private companion object {
        /** A kind's own room, more than the usual lot. */
        const val ROOMY = 40_000L
    }
}
