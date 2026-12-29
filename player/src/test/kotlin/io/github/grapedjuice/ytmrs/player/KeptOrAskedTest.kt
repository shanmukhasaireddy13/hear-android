package io.github.grapedjuice.ytmrs.player

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame

class KeptOrAskedTest {
    private var lookedForLesser = 0

    private fun lesser(copy: String?): () -> String? = {
        lookedForLesser++
        copy
    }

    @Test
    fun aCopyThatWillDoMeansNothingIsAsked() = runBlocking {
        val got = keptOrAsked({ "kept" }, lesser("lesser")) { error("asked") }
        assertEquals("kept", got)
        assertEquals(0, lookedForLesser)
    }

    @Test
    fun anAskThatSucceedsIsTheStreamAndNoLesserCopyIsLookedFor() = runBlocking {
        assertEquals("stream", keptOrAsked({ null }, lesser("lesser")) { "stream" })
        assertEquals(0, lookedForLesser)
    }

    @Test
    fun aFailedAskPlaysTheLesserCopy() = runBlocking {
        assertEquals("lesser", keptOrAsked({ null }, lesser("lesser")) { throw IOException("timeout") })
        // Its subclasses as well.
        assertEquals("lesser", keptOrAsked({ null }, lesser("lesser")) { throw ResolveFailed("song", IOException()) })
        assertEquals(2, lookedForLesser)
    }

    @Test
    fun withNoCopyTheSameErrorIsThrown() = runBlocking<Unit> {
        val error = IOException("timeout")
        val thrown = assertFailsWith<IOException> { keptOrAsked<String>({ null }, lesser(null)) { throw error } }
        assertSame(error, thrown)
        assertEquals(1, lookedForLesser)
    }

    @Test
    fun cancellationPassesThrough() = runBlocking<Unit> {
        assertFailsWith<CancellationException> { keptOrAsked<String>({ null }, lesser("lesser")) { throw CancellationException() } }
        assertEquals(0, lookedForLesser)
    }

    @Test
    fun aCancelledAskThatFailsAsTheNetworkWouldPlaysNothing() = runBlocking {
        val asking = CompletableDeferred<Unit>()
        var got: String? = null
        val job = launch {
            got = keptOrAsked({ null }, lesser("lesser")) {
                asking.complete(Unit)
                try {
                    awaitCancellation()
                } catch (_: CancellationException) {
                    // As a request cut short says it.
                    throw IOException("Canceled")
                }
            }
        }
        asking.await()
        job.cancelAndJoin()
        assertNull(got)
        assertEquals(0, lookedForLesser)
    }
}
