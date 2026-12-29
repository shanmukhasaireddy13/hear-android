package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.AudioStream
import io.github.grapedjuice.ytmrs.innertube.Resolved
import io.github.grapedjuice.ytmrs.innertube.Source
import io.github.grapedjuice.ytmrs.innertube.Want
import io.github.grapedjuice.ytmrs.innertube.Who
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class StaleStreamsTest {
    private val stream = AudioStream("https://example.com/a", 251, 1, 1, null, "audio/webm", "agent")
    private val me = Who("me", null)
    private val high = Looked(Resolved.File(stream, Source.WebMusicSignedIn, Want.High), Want.High, me)
    private val standard = Looked(Resolved.File(stream, Source.VisionOs), Want.Play, me)
    private val early = Looked(Resolved.File(stream, Source.VisionOs, Want.Play, provisional = true), Want.High, me)
    private val now = 100_000L

    private fun stale(
        vararg found: Looked?,
        current: Int = 0,
        next: Int = 1,
        leftMs: Long = 60_000,
        replaced: Map<String, Replaced> = emptyMap(),
        who: Who? = me,
    ) = look(*found, current = current, next = next, leftMs = leftMs, replaced = replaced, who = who).places

    private fun look(
        vararg found: Looked?,
        current: Int = 0,
        next: Int = 1,
        leftMs: Long = 60_000,
        replaced: Map<String, Replaced> = emptyMap(),
        who: Who? = me,
    ) = staleStreams(found.mapIndexed { i, f -> Prepared("$i", f) }, Want.High, who, current, next, leftMs, replaced, now)

    @Test
    fun whatNoLongerFitsIsPreparedAgainTheNextOneFirst() {
        assertEquals(listOf(2, 1, 3), stale(high, standard, early, standard, high, current = 0, next = 2))
    }

    @Test
    fun whatFitsOrWasNeverAskedOfYouTubeStays() {
        assertEquals(emptyList(), stale(null, high, null, high))
    }

    @Test
    fun neverTheCurrentOne() {
        assertEquals(listOf(0), stale(standard, standard, current = 1, next = -1))
    }

    @Test
    fun notTheNextOneNearTheEndOfTheSong() {
        assertEquals(listOf(2), stale(high, standard, standard, leftMs = NEXT_KEPT_MS - 1))
        assertEquals(listOf(1, 2), stale(high, standard, standard, leftMs = NEXT_KEPT_MS))
    }

    @Test
    fun notTheSameOneTwiceInAShortWhile() {
        assertEquals(listOf(2), stale(high, standard, standard, replaced = mapOf("1" to Replaced(now - REPLACE_GAP_MS + 1, 1))))
        assertEquals(listOf(1), stale(high, standard, replaced = mapOf("1" to Replaced(now - REPLACE_GAP_MS, 1))))
    }

    @Test
    fun whatIsOnlyHeldBackIsLookedAtAgainWhenTheFirstGapEnds() {
        val replaced = mapOf("1" to Replaced(now - 1_000, 2), "2" to Replaced(now - 1_000, 1))
        assertEquals(REPLACE_GAP_MS - 1_000, look(high, standard, standard, replaced = replaced).againIn)
        assertNull(look(high, standard, standard).againIn)
        // Not for one that fits, nor for one that is left as it is anyway.
        assertNull(look(high, high, high, replaced = replaced).againIn)
        assertNull(look(high, standard, leftMs = NEXT_KEPT_MS - 1, replaced = replaced).againIn)
    }

    @Test
    fun noLookIsAskedForAfterSoManyTimes() {
        assertNull(look(high, standard, replaced = mapOf("1" to Replaced(now, REPLACE_LOOKS))).againIn)
        assertEquals(8 * REPLACE_GAP_MS, look(high, standard, replaced = mapOf("1" to Replaced(now, REPLACE_LOOKS - 1))).againIn)
    }

    @Test
    fun theGapGrowsEachTimeUpToALimit() {
        assertEquals(
            listOf(1, 2, 4, 8, 12, 12).map { it * REPLACE_GAP_MS },
            listOf(1, 2, 3, 4, 5, 100).map { Replaced(0, it).heldUntil },
        )
    }

    @Test
    fun anotherAccountsStreamIsStale() {
        assertEquals(listOf(1), stale(high, high, who = Who("other", null)))
    }
}
