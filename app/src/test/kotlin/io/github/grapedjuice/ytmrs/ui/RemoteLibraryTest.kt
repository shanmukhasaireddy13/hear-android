package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Track
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteLibraryTest {
    private val parts = listOf("liked", "playlists", "albums", "artists", "history")

    /** The five loads finish in [order]; at the end every part must be loaded. */
    private fun finishIn(order: List<String>) = runBlocking {
        val gates = parts.associateWith { CompletableDeferred<Unit>() }
        val lib = MutableStateFlow(RemoteLibrary())
        val job = launch {
            loadRemoteParts(
                lib,
                liked = { gates.getValue("liked").await(); Load.Ready(emptyList<Track>()) },
                playlists = { gates.getValue("playlists").await(); Load.Ready(emptyList<Card>()) },
                albums = { gates.getValue("albums").await(); Load.Ready(emptyList<Card>()) },
                artists = { gates.getValue("artists").await(); Load.Ready(emptyList<Card>()) },
                history = { gates.getValue("history").await(); Load.Ready(emptyList()) },
            )
        }
        // Every load starts and waits before any finishes, as network loads do.
        yield()
        for (p in order) {
            gates.getValue(p).complete(Unit)
            yield()
            yield()
        }
        job.join()
        val l = lib.value
        assertTrue("liked after $order", l.liked is Load.Ready)
        assertTrue("playlists after $order", l.playlists is Load.Ready)
        assertTrue("albums after $order", l.albums is Load.Ready)
        assertTrue("artists after $order", l.artists is Load.Ready)
        assertTrue("history after $order", l.history is Load.Ready)
    }

    @Test
    fun aLoadThatFinishesLastDoesNotUndoTheOthers() {
        finishIn(parts)
        finishIn(parts.reversed())
        finishIn(listOf("playlists", "history", "liked", "artists", "albums"))
        finishIn(listOf("albums", "artists", "playlists", "liked", "history"))
    }

    @Test
    fun aRetryAsksOnlyForWhatIsNotThere() = runBlocking {
        val card = Card("Kept", "", emptyList(), Target.Album("MPRE1"), round = false)
        val failed = Load.Failed(1)
        val lib = MutableStateFlow(RemoteLibrary(liked = failed, playlists = Load.Ready(listOf(card)), albums = failed).retrying())
        assertEquals(Load.Ready(listOf(card)), lib.value.playlists)
        assertEquals(Load.Loading, lib.value.albums)
        val asked = mutableListOf<String>()
        loadRemoteParts(
            lib,
            liked = { asked += "liked"; failed },
            playlists = { asked += "playlists"; failed },
            albums = { asked += "albums"; Load.Ready(emptyList()) },
            artists = { asked += "artists"; Load.Ready(emptyList()) },
            history = { asked += "history"; Load.Ready(emptyList()) },
        )
        assertEquals(listOf("liked", "albums", "artists", "history"), asked)
        assertEquals(Load.Ready(listOf(card)), lib.value.playlists)
        assertTrue(lib.value.failed)
    }
}
