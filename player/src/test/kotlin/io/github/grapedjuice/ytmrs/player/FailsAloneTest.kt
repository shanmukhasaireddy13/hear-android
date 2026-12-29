package io.github.grapedjuice.ytmrs.player

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Downloader
import kotlinx.coroutines.runBlocking
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** How a song's download ends when it breaks: as a failure of that song, never of the app. */
@OptIn(UnstableApi::class)
class FailsAloneTest {
    /** A song whose download does what [work] does. */
    private class Song(private val work: (Downloader.ProgressListener?) -> Unit = {}) : Downloader {
        var cancels = 0
        var removes = 0

        override fun download(progressListener: Downloader.ProgressListener?) = work(progressListener)

        override fun cancel() {
            cancels++
        }

        override fun remove() {
            removes++
        }
    }

    /** What the manager gets from [song]: an exception it fails at once, not one it retries. */
    private fun failure(song: Song, listener: Downloader.ProgressListener? = null): Exception {
        val e = assertFailsWith<Exception> { FailsAlone(song).download(listener) }
        assertFalse(e is IOException, "an IOException would be retried")
        return e
    }

    @Test fun `an error while the song is resolved fails the song`() {
        val e = failure(Song { runBlocking<Unit> { throw StackOverflowError("too deep") } })
        assertIs<StackOverflowError>(e.cause)
        assertTrue("StackOverflowError" in e.message.orEmpty(), "the message names it: ${e.message}")
    }

    @Test fun `an error while the file is read fails the song`() {
        val error = OutOfMemoryError("no room")
        val progress = ArrayList<Pair<Long, Long>>()
        val song = Song { listener ->
            listener?.onProgress(100, 40, 40f)
            throw error
        }
        val e = failure(song, Downloader.ProgressListener { length, cached, _ -> progress.add(length to cached) })
        assertSame<Throwable?>(error, e.cause)
        assertTrue("OutOfMemoryError" in e.message.orEmpty(), "the message names it: ${e.message}")
        assertEquals(listOf(100L to 40L), progress)
    }

    @Test fun `a download that is stopped ends as stopped`() {
        val stopped = InterruptedException()
        assertSame(stopped, assertFailsWith<InterruptedException> { FailsAlone(Song { throw stopped }).download(null) })
    }

    @Test fun `a network failure is still one to retry`() {
        val lost = IOException("no network")
        assertSame(lost, assertFailsWith<IOException> { FailsAlone(Song { throw lost }).download(null) })
    }

    @Test fun `cancel and remove reach the song`() {
        val song = Song()
        val alone = FailsAlone(song)
        alone.cancel()
        assertEquals(1 to 0, song.cancels to song.removes)
        alone.remove()
        assertEquals(1 to 1, song.cancels to song.removes)
    }
}
