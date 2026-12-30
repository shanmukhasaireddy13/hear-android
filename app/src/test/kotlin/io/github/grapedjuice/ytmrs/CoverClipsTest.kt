package io.github.grapedjuice.ytmrs

import io.github.grapedjuice.ytmrs.innertube.CoverSong
import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.ui.Look
import io.github.grapedjuice.ytmrs.ui.Motion
import io.github.grapedjuice.ytmrs.ui.ShownClip
import io.github.grapedjuice.ytmrs.ui.clipRules
import io.github.grapedjuice.ytmrs.ui.clipSong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class CoverClipsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val song = MutableStateFlow<ClipSong?>(null)
    private val rules = MutableStateFlow(ClipRules(allowed = true, wifiOnly = true))
    private val open = MutableStateFlow(true)
    private val side = MutableStateFlow(500)
    private val network = MutableStateFlow(0)
    private var metered = false

    // What was asked for, in order.
    private val looked = ArrayList<String>()
    private val found = ArrayList<CoverSong>()
    private val sides = ArrayList<Int>()
    private val albums = ArrayList<String>()

    /** Everything that was shown, however short: null for the cover as it is. */
    private val seen = ArrayList<ShownClip?>()

    // What the answers are.
    private var keeps: (CoverSong) -> File? = { null }
    private var finds: suspend (CoverSong) -> String? = { it.id }
    private var loads: suspend (String) -> File? = { file(it) }
    private var albumOf: suspend (String) -> String? = { "Album" }

    private fun file(id: String) = File(tmp.root, "$id.mp4").apply { writeText(id) }

    private fun track(id: String, album: String? = "Album") = Track(id, "Song $id", listOf(Link("Sam Example", "UCx"), Link("Alex", "UCy")), album?.let { Link(it) })

    private fun play(id: String, album: String? = "Album") = play(track(id, album))

    private fun play(track: Track) {
        song.value = ClipSong(track, "cover ${track.id}")
    }

    private fun clips(settleMs: Long = 1) = CoverClips(
        kept = { s, side -> looked += s.id; sides += side; keeps(s) },
        find = { s -> found += s; finds(s) },
        load = { url, side -> sides += side; loads(url) },
        album = { id -> albums += id; albumOf(id) },
        metered = { metered },
        folder = { tmp.root },
        settleMs = settleMs,
    )

    private fun following(settleMs: Long = 1, block: suspend CoroutineScope.(CoverClips) -> Unit) {
        runBlocking {
            val clips = clips(settleMs)
            val seeing = launch(Dispatchers.Unconfined) { clips.shown.collect { seen += it } }
            val job = launch { clips.follow(song, rules, open, side, network) }
            try {
                block(clips)
            } finally {
                job.cancel()
                seeing.cancel()
            }
        }
    }

    private suspend fun until(what: () -> Boolean) = withTimeout(10_000) { while (!what()) delay(2) }

    /** Long enough for something that shouldn't happen to have happened. */
    private suspend fun aWhile() = delay(100)

    private fun nobodyAsked() {
        assertEquals(emptyList<String>(), looked)
        assertEquals(emptyList<CoverSong>(), found)
        assertEquals(emptyList<String>(), albums)
    }

    private val foundOnce: Boolean get() = found.size == 1

    @Test
    fun `the clip of the song that plays is shown for its cover`() = following { clips ->
        play("a")
        until { clips.shown.value != null }
        assertEquals(ShownClip("cover a", File(tmp.root, "a.mp4")), clips.shown.value)
        assertEquals(listOf(CoverSong("a", "Song a", "Sam Example", "Album")), found)
    }

    @Test
    fun `another address for the same cover doesn't look again`() = following { clips ->
        play("a")
        until { clips.shown.value != null }
        song.value = ClipSong(track("a"), "other")
        until { clips.shown.value?.artwork == "other" }
        assertTrue(foundOnce)
    }

    @Test
    fun `switched off, nobody is asked`() = following {
        rules.value = ClipRules(allowed = false, wifiOnly = false)
        play("a")
        aWhile()
        nobodyAsked()
    }

    @Test
    fun `with Now Playing closed, nobody is asked`() = following {
        open.value = false
        play("a")
        aWhile()
        nobodyAsked()
    }

    @Test
    fun `it waits for the cover's size, and asks for no more than looks sharper`() = following { clips ->
        side.value = 0
        play("a")
        aWhile()
        nobodyAsked()
        side.value = 1_300
        until { clips.shown.value != null }
        assertEquals(listOf(768, 768), sides)
    }

    @Test
    fun `a smaller cover gets a smaller clip`() = following { clips ->
        play("a")
        until { clips.shown.value != null }
        assertEquals(listOf(500, 500), sides)
    }

    @Test
    fun `on mobile data nothing is downloaded, and it comes with Wi-Fi`() = following { clips ->
        metered = true
        play("a", album = null)
        until { looked.size == 1 }
        aWhile()
        assertEquals(emptyList<CoverSong>(), found)
        assertEquals(emptyList<String>(), albums)
        metered = false
        network.value++
        until { clips.shown.value != null }
    }

    @Test
    fun `on mobile data a clip on the phone still shows`() = following { clips ->
        metered = true
        keeps = { file("kept") }
        play("a")
        until { clips.shown.value != null }
        assertEquals("kept.mp4", clips.shown.value?.file?.name)
        assertEquals(emptyList<CoverSong>(), found)
    }

    @Test
    fun `mobile data is used when it may be`() = following { clips ->
        metered = true
        rules.value = ClipRules(allowed = true, wifiOnly = false)
        play("a")
        until { clips.shown.value != null }
    }

    @Test
    fun `a Wi-Fi that becomes metered on the way downloads nothing`() = following { clips ->
        finds = {
            metered = true
            it.id
        }
        play("a")
        until { foundOnce }
        aWhile()
        assertNull(clips.shown.value)
        // Only the phone's own clips were looked through.
        assertEquals(listOf(500), sides)
    }

    @Test
    fun `what failed is tried again when a network comes`() = following { clips ->
        finds = { if (foundOnce) throw IOException("offline") else it.id }
        play("a")
        until { foundOnce }
        aWhile()
        assertNull(clips.shown.value)
        network.value++
        until { clips.shown.value != null }
        assertEquals(2, found.size)
    }

    @Test
    fun `skipping through songs only asks for the last one`() = following(settleMs = 400) { clips ->
        for (id in listOf("a", "b", "c")) {
            play(id)
            delay(5)
        }
        until { clips.shown.value != null }
        assertEquals(listOf("c"), looked)
        assertEquals(listOf("c"), found.map { it.id })
    }

    @Test
    fun `a clip that comes too late isn't shown for the next song`() = following { clips ->
        val late = CompletableDeferred<Unit>()
        loads = { url ->
            if (url == "a") withContext(NonCancellable) { late.await() }
            file(url)
        }
        play("a")
        until { foundOnce }
        play("b")
        aWhile()
        late.complete(Unit)
        until { clips.shown.value != null }
        assertEquals(listOf("cover b"), seen.mapNotNull { it?.artwork })
    }

    @Test
    fun `the next song takes the clip away`() = following { clips ->
        finds = { if (it.id == "a") "a" else null }
        play("a")
        until { clips.shown.value != null }
        play("b")
        until { clips.shown.value == null }
    }

    @Test
    fun `the clip goes on through the songs of an album`() = following { clips ->
        song.value = ClipSong(track("a", album = null), "cover")
        until { clips.shown.value != null }
        val clip = clips.shown.value
        for (id in listOf("b", "c")) {
            song.value = ClipSong(track(id), "cover")
            aWhile()
        }
        assertEquals(listOf(null, clip), seen)
        assertEquals(listOf("a"), looked)
        assertTrue(foundOnce)
    }

    @Test
    fun `an album of the same name with another cover or artist is looked for`() = following { clips ->
        song.value = ClipSong(track("a"), "cover")
        until { clips.shown.value?.file?.name == "a.mp4" }
        song.value = ClipSong(track("b"), "other")
        until { clips.shown.value?.file?.name == "b.mp4" }
        song.value = ClipSong(track("c").copy(artists = listOf(Link("Alex"))), "other")
        until { clips.shown.value?.file?.name == "c.mp4" }
        assertEquals(listOf("a", "b", "c"), found.map { it.id })
    }

    @Test
    fun `songs without a cover address don't share a clip`() = following { clips ->
        for (id in listOf("a", "b")) {
            song.value = ClipSong(track(id), null)
            until { clips.shown.value?.file?.name == "$id.mp4" }
        }
        assertEquals(listOf("a", "b"), found.map { it.id })
    }

    @Test
    fun `a cleared clip is looked for again with the album's next song`() = following { clips ->
        song.value = ClipSong(track("a"), "cover")
        until { clips.shown.value != null }
        clips.clear()
        song.value = ClipSong(track("b"), "cover")
        until { clips.shown.value?.file?.name == "b.mp4" }
        assertEquals(listOf("a", "b"), found.map { it.id })
    }

    @Test
    fun `between two songs, the queue and the player being of different ones is passed over`() = runBlocking {
        val queue = MutableStateFlow<Track?>(null)
        val player = MutableStateFlow<Pair<String?, String?>>(null to null)
        val got = ArrayList<ClipSong?>()
        val job = launch { clipSong(queue, player).collect { got += it } }
        until { got.size == 1 }
        player.value = "a" to "cover"
        aWhile()
        queue.value = track("a")
        until { got.size == 2 }
        player.value = "b" to "cover"
        aWhile()
        queue.value = track("b")
        until { got.size == 3 }
        job.cancel()
        assertEquals(listOf(null, ClipSong(track("a"), "cover"), ClipSong(track("b"), "cover")), got)
    }

    @Test
    fun `an album that is missing is asked for first, once a song`() = following { clips ->
        for (id in listOf("a", "b", "a")) {
            play(id, album = null)
            until { clips.shown.value?.artwork == "cover $id" }
        }
        assertEquals(listOf("a", "b"), albums)
        assertEquals(listOf("Album", "Album", "Album"), found.map { it.album })
    }

    @Test
    fun `an album without a name counts as missing`() = following { clips ->
        play("a", album = " ")
        until { clips.shown.value != null }
        assertEquals(listOf("a"), albums)
    }

    @Test
    fun `an album that comes too late isn't used`() = following { clips ->
        val late = CompletableDeferred<Unit>()
        albumOf = {
            withContext(NonCancellable) { late.await() }
            "Album"
        }
        play("a", album = null)
        until { albums.size == 1 }
        play("b")
        aWhile()
        late.complete(Unit)
        until { clips.shown.value != null }
        assertEquals(listOf("b"), found.map { it.id })
    }

    @Test
    fun `a song on no album has no clip, and isn't asked about again`() = following { clips ->
        albumOf = { null }
        play("a", album = null)
        until { albums.size == 1 }
        aWhile()
        network.value++
        until { looked.size == 2 }
        aWhile()
        assertEquals(listOf("a"), albums)
        assertEquals(emptyList<CoverSong>(), found)
        assertNull(clips.shown.value)
    }

    @Test
    fun `an album that did not load is asked for again`() = following { clips ->
        albumOf = { if (albums.size == 1) throw IOException("offline") else "Album" }
        play("a", album = null)
        until { albums.size == 1 }
        aWhile()
        network.value++
        until { clips.shown.value != null }
        assertEquals(listOf("a", "a"), albums)
    }

    @Test
    fun `uploads, episodes, videos and songs without a name ask nobody`() = following {
        val none = listOf(
            track("upload").copy(uploadEntity = "e"),
            track("episode").copy(artists = listOf(Link("A show", "MPSPx"))),
            track("untitled").copy(title = " "),
            track("nobody").copy(artists = emptyList()),
            track("blank").copy(artists = listOf(Link(""), Link("Alex"))),
            track("video", album = null).copy(video = true),
        )
        for (t in none) {
            assertNull(t.id, clipFor(t))
            play(t)
            delay(30)
        }
        aWhile()
        nobodyAsked()
    }

    @Test
    fun `closing Now Playing keeps the clip for when it opens again`() = following { clips ->
        play("a")
        until { clips.shown.value != null }
        for (now in listOf(false, true)) {
            open.value = now
            aWhile()
            assertEquals("cover a", clips.shown.value?.artwork)
        }
        assertEquals(listOf("a"), looked)
        assertTrue(foundOnce)
        assertEquals(listOf(null, clips.shown.value), seen)
    }

    @Test
    fun `a clip that was cleared is looked for again`() = following { clips ->
        play("a")
        until { clips.shown.value != null }
        open.value = false
        aWhile()
        clips.clear()
        assertEquals("cover a", clips.shown.value?.artwork)
        open.value = true
        until { found.size == 2 && clips.shown.value != null }
        assertTrue(clips.shown.value!!.file.isFile)
    }

    @Test
    fun `switching it off takes the clip away`() = following { clips ->
        play("a")
        until { clips.shown.value != null }
        rules.value = rules.value.copy(allowed = false)
        until { clips.shown.value == null }
    }

    @Test
    fun `the clips are counted and cleared`() = runBlocking {
        val clips = clips()
        File(tmp.root, "index.json").writeText("12345")
        val folder = tmp.newFolder("clips")
        File(folder, "a.mp4").writeText("123")
        assertEquals(8L, clips.bytes())
        clips.clear()
        assertEquals(0L, clips.bytes())
        // Whoever keeps clips there goes on with the same folders.
        assertEquals(listOf(folder), tmp.root.listFiles()!!.toList())
        assertEquals(0, folder.list()!!.size)
    }

    @Test
    fun `covers move only where they may`() {
        val on = Look(animatedCovers = true, clipsOnWifi = true)
        assertEquals(ClipRules(allowed = true, wifiOnly = true), clipRules(on, Motion()))
        assertFalse(clipRules(on.copy(clipsOnWifi = false), Motion()).wifiOnly)
        assertFalse(clipRules(null, Motion()).allowed)
        assertFalse(clipRules(on.copy(animatedCovers = false), Motion()).allowed)
        assertFalse(clipRules(on.copy(hideCovers = true), Motion()).allowed)
        assertFalse(clipRules(on, Motion(dm = 0f)).allowed)
        assertFalse(clipRules(on, Motion(saver = true)).allowed)
    }
}
