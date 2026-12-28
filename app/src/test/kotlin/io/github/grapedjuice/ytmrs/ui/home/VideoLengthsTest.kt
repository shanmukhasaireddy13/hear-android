package io.github.grapedjuice.ytmrs.ui.home

import io.github.grapedjuice.ytmrs.innertube.Track
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException

class VideoLengthsTest {
    private val asked = ArrayList<List<String>>()

    @Test
    fun eachVideoIsAskedAboutOnce() = runBlocking<Unit> {
        val lengths = VideoLengths { ids ->
            asked.add(ids)
            ids.map { Track(it, it, duration = if (it == "live") null else 228) }
        }
        lengths.load(listOf("a", "live"))
        lengths.load(listOf("a", "live", "b"))
        lengths.load(listOf("b"))
        assertEquals(listOf(listOf("a", "live"), listOf("b")), asked)
        assertEquals(mapOf("a" to 228, "b" to 228), lengths.known.value)
    }

    @Test
    fun aRequestThatFailsLeavesThePicturesAsTheyAre() = runBlocking<Unit> {
        val lengths = VideoLengths { throw IOException() }
        lengths.load(listOf("a"))
        assertEquals(emptyMap<String, Int>(), lengths.known.value)
    }

    @Test
    fun aRowScrolledAwayTooSoonIsAskedAboutAgain() = runBlocking<Unit> {
        val never = CompletableDeferred<List<Track>>()
        var first = true
        val lengths = VideoLengths { ids ->
            asked.add(ids)
            if (first) {
                first = false
                never.await()
            } else {
                ids.map { Track(it, it, duration = 5) }
            }
        }
        val job = launch { lengths.load(listOf("a")) }
        yield()
        job.cancelAndJoin()
        lengths.load(listOf("a"))
        assertEquals(listOf(listOf("a"), listOf("a")), asked)
        assertEquals(mapOf("a" to 5), lengths.known.value)
    }
}
