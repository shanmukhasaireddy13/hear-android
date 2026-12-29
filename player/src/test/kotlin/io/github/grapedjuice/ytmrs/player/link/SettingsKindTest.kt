package io.github.grapedjuice.ytmrs.player.link

import android.os.Looper
import io.github.grapedjuice.ytmrs.link.LinkCaps
import io.github.grapedjuice.ytmrs.link.LinkIn
import io.github.grapedjuice.ytmrs.link.LinkLedger
import io.github.grapedjuice.ytmrs.link.LinkSync
import io.github.grapedjuice.ytmrs.link.LinkWire
import io.github.grapedjuice.ytmrs.link.SyncItem
import io.github.grapedjuice.ytmrs.link.Taken
import io.github.grapedjuice.ytmrs.player.Between
import io.github.grapedjuice.ytmrs.player.ListPrefs
import io.github.grapedjuice.ytmrs.player.PlaybackPrefs
import io.github.grapedjuice.ytmrs.player.PlayingPrefs
import io.github.grapedjuice.ytmrs.player.QueueSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class SettingsKindTest {
    private val app = RuntimeEnvironment.getApplication()
    private val playback = PlaybackPrefs(app)
    private val playing = PlayingPrefs(app)
    private val queue = QueueSettings(app)
    private val lists = ListPrefs(app)
    private val kind = SettingsKind(playback, playing, queue, lists)

    /** Runs [block] off the main thread, as syncing does, while this one goes on as the main thread. */
    private fun <T> syncing(block: suspend () -> T): T {
        val job = CoroutineScope(Dispatchers.Default).async { block() }
        while (!job.isCompleted) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(1)
        }
        return runBlocking { job.await() }
    }

    private suspend fun take(id: String, value: String) = kind.take(id, JsonPrimitive(value), first = false)

    @Test
    fun `each setting comes back as it was sent, under the computer's name for it`() = syncing {
        val names = listOf(
            "autoplay", "crossfade", "crossfade_secs", "crossfade_skips", "gapless", "hide_explicit", "pause_fade", "play_songs",
            "ratings_dim_disliked", "ratings_skip_disliked", "shuffle_unplayed_albums", "skip_silence", "sponsorblock",
        )
        assertEquals(names, kind.items().keys.sorted())
        // Each on its own, so that one that changes another's setting shows.
        for (id in names) for (value in if (id == "crossfade_secs") listOf("12", "1") else listOf("1", "0", "1")) {
            val before = kind.items()
            assertEquals(id, Taken.Yes, take(id, value))
            assertEquals(before + (id to value), kind.items())
        }
        assertTrue(playing.skipParts.value && lists.dimDisliked.on.value && playback.skipOnDislike.value)
        assertTrue(kind.keep(1))
    }

    @Test
    fun `what is no value of a setting changes nothing`() = syncing {
        val before = kind.items()
        for ((id, value) in listOf("gapless" to "yes", "crossfade" to "", "crossfade_secs" to "13", "crossfade_secs" to "0", "volume" to "1")) {
            assertEquals(id, Taken.Unusable, take(id, value))
        }
        assertEquals(Taken.Unusable, kind.take("gapless", null, first = false))
        assertEquals(before, kind.items())
    }

    @Test
    fun `a fade without an overlap is no crossfade to the computer, and stays`() = syncing {
        playing.loaded.await()
        playing.setBetween(Between.Fade)
        assertEquals("0", kind.items()["crossfade"])
        take("crossfade", "0")
        assertEquals(Between.Fade, playing.between.value)
        take("crossfade", "1")
        assertEquals(Between.Crossfade, playing.between.value)
        take("crossfade", "0")
        assertEquals(Between.Off, playing.between.value)
    }

    @Test
    fun `the computer's settings stand at first, and another computer hears of a change through this phone`() = syncing {
        val sync = LinkSync(LinkLedger(), listOf(kind), System::currentTimeMillis) {}
        val toHome = ArrayList<JsonObject>()
        val toWork = ArrayList<JsonObject>()
        val home = LinkSync.Peer(setOf(LinkCaps.SETTINGS)) { toHome += it }
        val work = LinkSync.Peer(setOf(LinkCaps.SETTINGS)) { toWork += it }
        val before = kind.items()
        sync.join(home)
        sync.hear(home, LinkIn.Items(LinkCaps.SETTINGS, before.mapValues { 0L }))
        assertEquals(before.keys, toHome.mapNotNull { LinkWire.read(it) as? LinkIn.Get }.flatMap { it.ids }.toSet())
        sync.hear(home, LinkIn.Put(LinkCaps.SETTINGS, listOf(SyncItem("gapless", 0, JsonPrimitive("0")))))
        assertFalse(playing.gapless.value)
        // The phone leaves, changes nothing, and meets the other one.
        sync.leave(home)
        toHome.clear()
        sync.join(work)
        val told = toWork.mapNotNull { LinkWire.read(it) as? LinkIn.Items }.single().times
        assertTrue("$told", told.getValue("gapless") > 0 && told.getValue("skip_silence") == 0L)
        // And one from there gets home.
        sync.hear(work, LinkIn.Put(LinkCaps.SETTINGS, listOf(SyncItem("skip_silence", System.currentTimeMillis(), JsonPrimitive("1")))))
        assertTrue(playback.skipSilence.value)
        sync.leave(work)
        sync.join(home)
        assertTrue(toHome.mapNotNull { LinkWire.read(it) as? LinkIn.Items }.single().times.getValue("skip_silence") > 0)
        // Someone else's kind is none of a computer that doesn't share it.
        val old = ArrayList<JsonObject>()
        sync.join(LinkSync.Peer(setOf(LinkCaps.SOUND)) { old += it })
        assertTrue(old.isEmpty())
    }
}
