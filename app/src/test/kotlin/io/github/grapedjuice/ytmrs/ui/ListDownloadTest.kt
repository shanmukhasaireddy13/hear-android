package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.player.DownloadState
import io.github.grapedjuice.ytmrs.player.DownloadStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A list's download button, with songs of Smart downloads among its songs. */
class ListDownloadTest {
    private val states = mapOf("done" to DownloadStatus.Done, "smart" to DownloadStatus.Queued, "own" to DownloadStatus.Queued).mapValues { DownloadState(it.value) }

    private fun of(vararg ids: String, held: Boolean = true) = ListDownload.of(ids.toList(), states, setOf("smart"), held)

    @Test
    fun songsThatWaitForWifiAreNotDownloading() {
        assertTrue(of("done", "smart").onlyHeld)
        assertEquals(1, of("done", "smart").active)
        assertFalse(of("done", "smart", held = false).onlyHeld)
        assertFalse(of("done", "smart", "own").onlyHeld)
        assertEquals(2, of("done", "smart", "own").active)
        assertTrue(of("done").all && of("done").active == 0)
    }

    /** An album with one of them can still be downloaded with one tap. */
    @Test
    fun theRestOfAListCanStillBeDownloaded() {
        assertEquals(0, of("done", "smart", "new").active)
        assertEquals(1, of("done", "smart", "new", held = false).active)
        assertEquals(2, of("smart", "own", "new").active)
    }

    /** On the Downloads page a song that is neither here nor on its way is one that failed. */
    @Test
    fun amongTheDownloadsTheyAlwaysWait() {
        val all = ListDownload.of(listOf("done", "smart", "failed"), states, setOf("smart"), smartHeld = true, asked = true)
        assertTrue(all.onlyHeld)
        assertEquals(1, all.active)
    }
}
