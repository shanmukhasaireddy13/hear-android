package io.github.grapedjuice.ytmrs.player.link

import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Delay
import kotlinx.coroutines.InternalCoroutinesApi
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.resume
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val SECOND = 1_000L
private const val MINUTE = 60_000L

/** A clock that only moves when it is told to, and runs what waits on it as it gets there. */
@OptIn(InternalCoroutinesApi::class)
private class Time : CoroutineDispatcher(), Delay {
    var now = 0L
        private set
    private val waits = ArrayList<Pair<Long, CancellableContinuation<Unit>>>()

    override fun dispatch(context: CoroutineContext, block: Runnable) = block.run()

    override fun scheduleResumeAfterDelay(timeMillis: Long, continuation: CancellableContinuation<Unit>) {
        waits += now + timeMillis to continuation
    }

    fun pass(ms: Long) {
        val end = now + ms
        while (true) {
            val next = waits.filter { it.second.isActive && it.first <= end }.minByOrNull { it.first } ?: break
            waits.remove(next)
            now = next.first
            next.second.resume(Unit)
        }
        now = end
    }
}

class CardHoldTest {
    private val time = Time()
    private val told = ArrayList<Boolean>()
    private val hold = CardHold(CoroutineScope(time), { time.now }) { told += it }

    private fun tell(picked: String? = "a", shown: Boolean = true, connected: Boolean = true, playing: Boolean = true) =
        hold.tell(picked, shown, connected, playing)

    @Test
    fun `it holds only while the card is shown`() {
        tell(shown = false)
        assertFalse(hold.holds)
        tell()
        assertTrue(hold.holds)
        tell(shown = false)
        assertFalse(hold.holds)
        assertEquals(listOf(true, false), told)
    }

    @Test
    fun `none picked, or never connected, holds nothing`() {
        tell(picked = null)
        tell(connected = false)
        assertFalse(hold.holds)
        assertTrue(told.isEmpty())
    }

    @Test
    fun `it holds for as long as it plays, and says so once`() {
        tell()
        time.pass(60 * MINUTE)
        tell()
        assertTrue(hold.holds)
        assertEquals(listOf(true), told)
    }

    @Test
    fun `ten minutes after it stopped it lets go by itself`() {
        tell()
        time.pass(30 * MINUTE)
        tell(playing = false)
        time.pass(10 * MINUTE - 1)
        assertTrue(hold.holds)
        time.pass(1)
        assertFalse(hold.holds)
        assertEquals(listOf(true, false), told)
    }

    @Test
    fun `one picked that never plays is let go after ten minutes`() {
        tell(playing = false)
        time.pass(10 * MINUTE - 1)
        assertTrue(hold.holds)
        time.pass(1)
        assertFalse(hold.holds)
    }

    @Test
    fun `told the same again, neither time gets longer`() {
        tell(playing = false)
        time.pass(9 * MINUTE)
        tell(playing = false)
        time.pass(MINUTE)
        assertFalse(hold.holds)
        tell()
        tell(connected = false, playing = false)
        time.pass(50 * SECOND)
        tell(connected = false, playing = false)
        time.pass(10 * SECOND)
        assertFalse(hold.holds)
    }

    @Test
    fun `playing again starts the ten minutes over`() {
        tell(playing = false)
        time.pass(9 * MINUTE)
        tell()
        tell(playing = false)
        time.pass(10 * MINUTE - 1)
        assertTrue(hold.holds)
    }

    @Test
    fun `lost while playing, it counts as playing for the minute`() {
        tell()
        time.pass(30 * MINUTE)
        tell(connected = false, playing = false)
        time.pass(MINUTE - 1)
        assertTrue(hold.holds)
        time.pass(1)
        assertFalse(hold.holds)
        assertEquals(listOf(true, false), told)
    }

    @Test
    fun `back within the minute, it holds on`() {
        tell()
        tell(connected = false, playing = false)
        time.pass(50 * SECOND)
        tell()
        time.pass(10 * MINUTE)
        assertTrue(hold.holds)
        assertEquals(listOf(true), told)
    }

    @Test
    fun `lost while paused, the first time to run out counts`() {
        tell(playing = false)
        time.pass(9 * MINUTE + 30 * SECOND)
        tell(connected = false, playing = false)
        time.pass(30 * SECOND - 1)
        assertTrue(hold.holds)
        time.pass(1)
        assertFalse(hold.holds)
    }

    @Test
    fun `the times run while the card is not shown`() {
        tell(playing = false)
        tell(shown = false, playing = false)
        time.pass(10 * MINUTE)
        tell(playing = false)
        assertFalse(hold.holds)
    }

    @Test
    fun `another computer picked starts both times anew`() {
        tell(playing = false)
        time.pass(9 * MINUTE)
        tell(picked = "b", playing = false)
        time.pass(10 * MINUTE - 1)
        assertTrue(hold.holds)
        // The one before being lost a moment ago is nothing to this one.
        tell(picked = "a", connected = false, playing = false)
        assertFalse(hold.holds)
    }

    @Test
    fun `ending lets go, and nothing comes after`() {
        tell(playing = false)
        hold.end()
        assertFalse(hold.holds)
        hold.end()
        time.pass(20 * MINUTE)
        assertEquals(listOf(true, false), told)
    }
}
