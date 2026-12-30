package io.github.grapedjuice.ytmrs.player

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class KeptAnswersTest {
    private var time = 0L
    private var asked = 0
    private val kept = KeptAnswers<String>(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), most = 2) { time }

    private suspend fun ask(key: String, forMs: Long = 100) = kept.get(key, forMs) { "$key${++asked}" }

    @Test
    fun anAnswerIsKeptForAWhile() = runBlocking {
        assertEquals("a1", ask("a"))
        time = 99
        assertEquals("a1", ask("a"))
        time = 100
        assertEquals("a2", ask("a"))
    }

    @Test
    fun theLeastRecentlyWantedGoesFirst() = runBlocking {
        ask("a")
        ask("b")
        ask("a")
        ask("c")
        assertEquals("a1", ask("a"))
        assertEquals("b4", ask("b"))
    }

    @Test
    fun aFailureIsNotKept() = runBlocking {
        assertFailsWith<IOException> { kept.get("a", 100) { throw IOException("offline") } }
        assertEquals("a1", ask("a"))
    }

    @Test
    fun oneNotWorthKeepingIsAskedForAgain() = runBlocking {
        suspend fun worth(key: String) = kept.get(key, 100, keep = { it != "a1" }) { "$key${++asked}" }
        assertEquals("a1", worth("a"))
        assertEquals("a2", worth("a"))
        assertEquals("a2", worth("a"))
    }

    @Test
    fun forgottenItIsAskedForAgain() = runBlocking {
        ask("a")
        ask("b")
        kept.forget("a")
        assertEquals("a3", ask("a"))
        assertEquals("b2", ask("b"))
        kept.forget()
        assertEquals("b4", ask("b"))
    }

    @Test
    fun wantedTwiceAtOnceItIsAskedForOnce() = runBlocking {
        val go = CompletableDeferred<Unit>()
        suspend fun slow() = kept.get("a", 100) {
            asked++
            go.await()
            "a"
        }
        val first = async(Dispatchers.Unconfined) { slow() }
        val second = async(Dispatchers.Unconfined) { slow() }
        go.complete(Unit)
        assertEquals(listOf("a", "a"), listOf(first.await(), second.await()))
        assertEquals(1, asked)
    }
}
