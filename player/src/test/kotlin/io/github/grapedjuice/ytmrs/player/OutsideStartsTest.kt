package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.Track
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Play pressed, and songs asked for, outside the app while it shows a computer. */
class OutsideStartsTest {
    /** What played, and where. */
    private val played = mutableListOf<String>()
    private var changes = 0

    private inner class Computer : PlaysInstead {
        override var picked = true

        /** Whether it could be reached, once that is known. */
        val answers = CompletableDeferred<Boolean>()

        override suspend fun reach(): Boolean = answers.await().also { if (!it) picked = false }
        override fun goOn(): Boolean = played.add("computer")
        override fun next() {
            played += "computer next"
        }

        override fun previous() {
            played += "computer previous"
        }

        override fun play(found: CarFound) {
            played += "computer ${found.tracks[found.index].id}"
        }
    }

    private fun picked(block: suspend (Computer, OutsideStarts) -> Unit) {
        runBlocking {
            val side = CoroutineScope(coroutineContext + Job())
            try {
                val computer = Computer()
                block(computer, OutsideStarts(computer, side, holdMs = 50) { changes++ })
            } finally {
                side.cancel()
            }
        }
    }

    /** Lets everything that can go on do so. */
    private suspend fun settle() = repeat(10) { yield() }

    private fun OutsideStarts.press(): Boolean = play { played += "phone" }

    @Test
    fun `with no computer picked the phone plays`() = picked { computer, starts ->
        computer.picked = false
        assertFalse(starts.press())
        assertFalse(starts.reach())
        assertFalse(starts.holds)
        assertEquals(0, changes)
    }

    @Test
    fun `Play is the computer's, and starts once`() = picked { computer, starts ->
        assertTrue(starts.press())
        settle()
        assertTrue(starts.press(), "pressed again as nothing seems to happen")
        settle()
        assertEquals(emptyList(), played, "nothing plays anywhere before it is known where")
        computer.answers.complete(true)
        settle()
        assertEquals(listOf("computer"), played)
        assertTrue(starts.press())
        settle()
        assertEquals(listOf("computer", "computer"), played)
    }

    @Test
    fun `out of reach it plays on the phone, which is picked by then`() = picked { computer, starts ->
        assertTrue(starts.press())
        settle()
        computer.answers.complete(false)
        settle()
        assertEquals(listOf("phone"), played)
        assertFalse(starts.press(), "from now on Play is the phone's own")
    }

    @Test
    fun `Next and Previous are the computer's too, each time once it is there`() = picked { computer, starts ->
        computer.answers.complete(true)
        repeat(2) {
            assertTrue(starts.next { played += "phone next" })
            settle()
        }
        assertTrue(starts.previous { played += "phone previous" })
        settle()
        assertEquals(listOf("computer next", "computer next", "computer previous"), played)
    }

    @Test
    fun `what was pressed while it connects comes in that order`() = picked { computer, starts ->
        starts.press()
        settle()
        starts.next { played += "phone next" }
        starts.next { played += "phone next" }
        settle()
        assertEquals(emptyList(), played)
        computer.answers.complete(true)
        settle()
        assertEquals(listOf("computer", "computer next"), played)
    }

    @Test
    fun `out of reach Next is the phone's, and starts nothing`() = picked { computer, starts ->
        starts.next { played += "phone next" }
        settle()
        computer.answers.complete(false)
        settle()
        assertEquals(listOf("phone next"), played)
        assertFalse(starts.next { played += "phone next" })
    }

    @Test
    fun `paused before it started it stays silent`() = picked { computer, starts ->
        starts.press()
        settle()
        starts.pause()
        computer.answers.complete(false)
        settle()
        assertEquals(emptyList(), played)
    }

    @Test
    fun `a song asked for takes the place of a Play still on its way`() = picked { computer, starts ->
        starts.press()
        settle()
        starts.play(CarFound(listOf(Track("aaaaaaaaaaa", "One"), Track("bbbbbbbbbbb", "Two")), index = 1))
        computer.answers.complete(true)
        settle()
        assertEquals(listOf("computer bbbbbbbbbbb"), played)
    }

    @Test
    fun `each start within that moment is told of`() = picked { computer, starts ->
        computer.answers.complete(true)
        starts.press()
        settle()
        starts.press()
        settle()
        assertTrue(starts.holds)
        assertEquals(2, changes)
    }

    @Test
    fun `the service stays up for a moment`() = picked { computer, starts ->
        computer.answers.complete(true)
        starts.press()
        settle()
        assertTrue(starts.holds)
        assertEquals(1, changes)
        delay(200)
        assertFalse(starts.holds)
        assertEquals(2, changes)
    }
}
