package io.github.grapedjuice.ytmrs.player

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals

/** A release asked for while something still loads for the player. */
class ReleaseHoldTest {
    private var closed = 0

    @Test
    fun withNoHoldItReleasesAtOnce() {
        ReleaseHold({ closed++ }).release()
        assertEquals(1, closed)
    }

    @Test
    fun aReleaseWaitsForTheLastHold() = runBlocking {
        val hold = ReleaseHold({ closed++ })
        val first = CompletableDeferred<Unit>()
        val second = CompletableDeferred<Unit>()
        val one = launch { hold.holding { first.await() } }
        val two = launch { hold.holding { second.await() } }
        yield()
        hold.release()
        first.complete(Unit)
        one.join()
        assertEquals(0, closed)
        second.complete(Unit)
        two.join()
        assertEquals(1, closed)
    }

    @Test
    fun comingBackInBetweenKeepsIt() = runBlocking {
        val hold = ReleaseHold({ closed++ })
        hold.holding {
            hold.release()
            hold.keep()
        }
        assertEquals(0, closed)
    }

    @Test
    fun aHoldThatFailsStillReleases() = runBlocking {
        val hold = ReleaseHold({ closed++ })
        runCatching {
            hold.holding<Unit> {
                hold.release()
                error("no page")
            }
        }
        assertEquals(1, closed)
    }

    @Test
    fun aStuckLoadDoesNotHoldForGood() = runBlocking {
        val hold = ReleaseHold({ closed++ }, limitMs = 20)
        val stuck = CompletableDeferred<Unit>()
        val load = launch { hold.holding { stuck.await() } }
        yield()
        hold.release()
        withTimeout(10_000) { while (closed == 0) delay(1) }
        assertEquals(true, load.isActive)
        stuck.complete(Unit)
        load.join()
        assertEquals(1, closed)
    }
}
