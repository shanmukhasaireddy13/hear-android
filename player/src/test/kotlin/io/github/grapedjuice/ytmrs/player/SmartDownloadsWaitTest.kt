package io.github.grapedjuice.ytmrs.player

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkInfo
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import io.github.grapedjuice.ytmrs.innertube.Track
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowNetworkInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

/** What Smart downloads fetches waits for Wi-Fi with Wi-Fi only off too, and is the listener's once they ask for it. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class SmartDownloadsWaitTest {
    private val context = RuntimeEnvironment.getApplication()
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private lateinit var phone: LinkedPhone
    private val offline get() = phone.services.offline

    @Before
    fun start() {
        network(mobile = true)
        phone = LinkedPhone(context)
        phone.services.playbackPrefs.setWifiOnly(false)
        offline.manager
        until("the downloads to be read") { offline.ready.value }
    }

    @After
    fun stop() = phone.close()

    private fun network(mobile: Boolean) {
        val shadow = shadowOf(connectivity)
        val type = if (mobile) ConnectivityManager.TYPE_MOBILE else ConnectivityManager.TYPE_WIFI
        shadow.setActiveNetworkInfo(ShadowNetworkInfo.newInstance(NetworkInfo.DetailedState.CONNECTED, type, 0, true, NetworkInfo.State.CONNECTED))
        val can = ShadowNetworkCapabilities.newInstance()
        shadowOf(can).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        shadow.setNetworkCapabilities(connectivity.activeNetwork, can)
        for (c in shadow.networkCallbacks.toList()) c.onAvailable(connectivity.activeNetwork!!)
    }

    private fun until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000L
        do {
            phone.pass(50)
            Thread.sleep(5)
            if (done()) return
        } while (System.nanoTime() < end)
        fail("$what never came")
    }

    /** What the download service was last asked to add: the song, and why it is to wait (0: it is not). */
    private fun asked(): Pair<String, Int> {
        var last: Pair<String, Int>? = null
        while (true) {
            val i = shadowOf(context).nextStartedService ?: break
            if (i.action != DownloadService.ACTION_ADD_DOWNLOAD) continue
            @Suppress("DEPRECATION")
            val r = i.getParcelableExtra<DownloadRequest>(DownloadService.KEY_DOWNLOAD_REQUEST)!!
            last = r.id to i.getIntExtra(DownloadService.KEY_STOP_REASON, 0)
            // The service itself does not run here: what it would do with it.
            offline.manager.addDownload(r, last.second)
        }
        return last!!
    }

    /** Does what the download service was asked to remove. */
    private fun serveRemovals() {
        while (true) {
            val i = shadowOf(context).nextStartedService ?: return
            if (i.action == DownloadService.ACTION_REMOVE_DOWNLOAD) offline.manager.removeDownload(i.getStringExtra(DownloadService.KEY_CONTENT_ID)!!)
        }
    }

    private fun state(id: String) = offline.manager.currentDownloads.firstOrNull { it.request.id == id }?.state

    @Test
    fun itWaitsForWifiAndTheListenersOwnDoesNot() {
        offline.download(listOf(Track("smart", "Smart")), auto = true)
        val (id, why) = asked()
        assertEquals("smart", id)
        assertTrue(why != Download.STOP_REASON_NONE)
        offline.download(listOf(Track("own", "Own")))
        assertEquals("own" to Download.STOP_REASON_NONE, asked())
        until("the one to wait") { state("smart") == Download.STATE_STOPPED && state("own") == Download.STATE_QUEUED }

        network(mobile = false)
        until("the one to go on") { state("smart") == Download.STATE_QUEUED }
        network(mobile = true)
        until("it to wait again") { state("smart") == Download.STATE_STOPPED }
        assertEquals(Download.STATE_QUEUED, state("own"))

        // The listener asks for it now: mobile data will do.
        offline.download(listOf(Track("smart", "Smart")))
        assertEquals("smart" to Download.STOP_REASON_NONE, asked())
        assertFalse(offline.index["smart"]!!.auto)
    }

    @Test
    fun oneTakenOffThePhoneIsLeftOutUntilAskedForAgain() {
        phone.services.playbackPrefs.setSmartDownloads(true)
        offline.download(listOf(Track("a", "A"), Track("b", "B")), auto = true)
        offline.remove(listOf("a"))
        until("it to be left out") { offline.leftOut.ids.value == listOf("a") }
        // Stopping what is still to come only puts it off.
        offline.cancel()
        assertEquals(emptyList(), offline.index.entries.value)
        offline.download(listOf(Track("a", "A")))
        until("it to be wanted again") { offline.leftOut.ids.value.isEmpty() }
    }

    /** Nothing says any more that the video is that song once it is gone from the list. */
    @Test
    fun aVideoDroppedForTheListenersSongStaysAway() {
        offline.download(listOf(Track("song", "Song")))
        offline.download(listOf(Track("video", "Video", musicVideo = true), Track("old", "Old")), auto = true)
        offline.index.finish("video", "audio/mp4", 9, null, song = Track("song", "Song"))
        until("the video's song to be known") { offline.index["video"]?.song != null }
        offline.smart(SmartDownloads.Plan(emptyList(), setOf("video", "old")))
        assertEquals(listOf("song"), offline.index.entries.value.map { it.id })
        until("only the video to be left out") { offline.leftOut.ids.value == listOf("video") }
    }

    @Test
    fun aVideoDroppedForItsHiddenSongStaysAway() {
        offline.download(listOf(Track("video", "Video", musicVideo = true), Track("old", "Old")), auto = true)
        offline.index.finish("video", "audio/mp4", 9, null, song = Track("song", "Song"))
        until("the video's song to be known") { offline.index["video"]?.song != null }
        val plays = listOf(Play(Track("video", "Video"), 0, 0, 180_000, 180_000, PlayEnd.Done))
        fun plan() = SmartDownloads.plan(plays, 1, 1, offline.index.entries.value, emptySet(), emptySet()) { it.id == "song" || it.id in offline.leftOut.ids.value }
        offline.smart(plan())
        assertEquals(emptyList(), offline.index.entries.value)
        until("only the video to be left out") { offline.leftOut.ids.value == listOf("video") }
        assertEquals(SmartDownloads.Plan(emptyList(), emptySet()), plan())
    }

    @Test
    fun aSongThatBecameTheListenersIsNotDropped() {
        offline.download(listOf(Track("a", "A"), Track("b", "B")), auto = true)
        val plan = SmartDownloads.Plan(emptyList(), setOf("a", "b"))
        offline.download(listOf(Track("a", "A")))
        offline.smart(plan)
        assertEquals(listOf("a"), offline.index.entries.value.map { it.id })
    }

    @Test
    fun turnedOffTheSongsGoOrStay() {
        offline.download(listOf(Track("own", "Own")))
        offline.download(listOf(Track("a", "A")), auto = true)
        offline.endSmart(keep = false)
        assertEquals(listOf("own"), offline.index.entries.value.map { it.id })
        offline.download(listOf(Track("b", "B")), auto = true)
        offline.index.finish("b", "audio/mp4", 9, null)
        // One more waits for Wi-Fi: kept, it would wait for good.
        offline.download(listOf(Track("waits", "Waits")), auto = true)
        asked()
        until("it to wait") { state("waits") == Download.STATE_STOPPED }
        offline.endSmart(keep = true)
        until("the song to be the listener's") { offline.index["b"]?.auto == false }
        assertEquals(setOf("own", "b"), offline.index.entries.value.mapTo(HashSet()) { it.id })
        serveRemovals()
        until("the one waiting to be gone") { state("waits") == null }
        assertFalse("waits" in offline.states.value)
    }

    /** Android can start the download service by itself, with nothing of the app open. */
    @Test
    fun theManagerAloneHoldsThemBack() {
        network(mobile = false)
        until("Wi-Fi") { !offline.smartHeld.value }
        offline.download(listOf(Track("a", "A")), auto = true)
        asked()
        until("it to be queued") { state("a") == Download.STATE_QUEUED }
        until("the list to be written") { java.io.File(context.filesDir, "downloads/downloads.json").let { it.exists() && "\"auto\"" in it.readText() } }
        phone.close()
        // Its process is over: nothing of it hears of the other network.
        for (c in shadowOf(connectivity).networkCallbacks.toList()) connectivity.unregisterNetworkCallback(c)
        network(mobile = true)
        phone = LinkedPhone(context)
        offline.manager
        until("it to be held back") { state("a") == Download.STATE_STOPPED }
    }
}
