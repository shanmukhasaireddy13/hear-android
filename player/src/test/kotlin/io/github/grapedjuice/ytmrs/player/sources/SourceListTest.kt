package io.github.grapedjuice.ytmrs.player.sources

import io.github.grapedjuice.ytmrs.innertube.TrackJson
import io.github.grapedjuice.ytmrs.innertube.scrobble.Credentials
import io.github.grapedjuice.ytmrs.innertube.scrobble.Stored
import io.github.grapedjuice.ytmrs.innertube.sources.UserSource
import io.github.grapedjuice.ytmrs.player.JsonFile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SourceListTest {
    @get:Rule val tmp = TemporaryFolder()

    /** Secrets in memory. [unreadable] reads fail before one works, and nothing is saved while [full]. */
    private class Vault(@Volatile var unreadable: Int = 0, @Volatile var full: Boolean = false) : Credentials {
        val kept = ConcurrentHashMap<String, ByteArray>()

        override fun get(name: String): Stored<ByteArray> {
            if (unreadable > 0) return Stored.Unreadable.also { unreadable-- }
            return kept[name]?.let { Stored.Found(it) } ?: Stored.None
        }

        override fun set(name: String, secret: ByteArray): Boolean = !full && kept.put(name, secret).let { true }

        override fun delete(name: String) {
            kept.remove(name)
        }
    }

    private fun source(n: Int, enabled: Boolean = true) = UserSource("https://example.com/$n", "S$n", "s$n", enabled)

    private suspend fun SourceList.ready() = apply { withTimeout(5000) { ready.first { it } } }

    @Test fun theListIsSavedAndReadAgain() = runBlocking<Unit> {
        val vault = Vault()
        val list = SourceList(vault).ready()
        assertTrue(list.list.value.isEmpty())
        assertTrue(list.change { it.with(source(1)).with(source(2)) })
        assertTrue(list.change { it.edited(source(1).url) { s -> s.copy(enabled = false, allowDownloads = true) } })
        val again = SourceList(vault).ready()
        assertEquals(listOf(source(1).copy(enabled = false, allowDownloads = true), source(2)), again.list.value)
        assertTrue(again.change { emptyList() })
        assertEquals("[]", String(vault.kept.getValue("sources")))
    }

    @Test fun aListThatIsntSavedStaysAsItWas() = runBlocking<Unit> {
        val vault = Vault()
        val list = SourceList(vault).ready()
        assertTrue(list.change { it.with(source(1)) })
        vault.full = true
        assertFalse(list.change { it.with(source(2)) })
        assertEquals(listOf(source(1)), list.list.value)
    }

    @Test fun oneThatCantBeReadYetIsntWrittenOver() = runBlocking<Unit> {
        val vault = Vault()
        SourceList(vault).ready().change { it.with(source(1)) }
        // The Keystore isn't up as the app starts, and is by the time a source is added.
        vault.unreadable = 2
        val list = SourceList(vault, waits = listOf(1L))
        assertTrue(list.change { it.with(source(2)) })
        assertEquals(listOf(source(1), source(2)), list.list.value)
        assertEquals(listOf(source(1), source(2)), SourceList(vault).ready().list.value)
        // One that's damaged counts as empty.
        vault.kept["sources"] = "not a list".toByteArray()
        assertTrue(SourceList(vault).ready().list.value.isEmpty())
    }

    @Test fun aSourceThatWaitedForItsAddressIsBackAsItWas() = runBlocking<Unit> {
        val at = File(tmp.root, "sources_waiting.json")
        val box = WaitingSource("Box", "box.example", enabled = false, allowDownloads = true, place = 1, quality = "low")
        val other = WaitingSource("Other", "other.example", enabled = true, allowDownloads = false, place = 9)
        at.writeText(TrackJson.write(WaitingSource.write(listOf(box, other))))
        val vault = Vault()
        SourceList(vault).ready().change { listOf(source(1), source(2)) }
        val list = SourceList(vault, file = JsonFile { at }).ready()
        assertEquals(listOf(box, other), list.waiting.value)

        // Typed in as a new one: it is known by its name and host.
        val typed = UserSource("https://box.example/k1", "Box", "box", enabled = true)
        assertTrue(list.add(typed))
        assertEquals(listOf(source(1), typed.copy(enabled = false, allowDownloads = true, quality = "low"), source(2)), list.list.value)
        assertEquals(listOf(other), list.waiting.value)

        // Typed in for the one that waits: it may have moved and changed its name.
        val moved = UserSource("https://moved.example/k2", "New name", "other", enabled = false, allowDownloads = true)
        assertTrue(list.add(moved, other))
        assertEquals(moved.copy(enabled = true, allowDownloads = false), list.list.value.last())
        assertTrue(list.waiting.value.isEmpty())
        assertFalse(at.exists())
        // Any other is as it says itself.
        assertTrue(list.add(source(3)))
        assertEquals(source(3), list.list.value.last())
    }

    @Test fun oneThatIsNoLongerWaitedForStaysAwayUntilPutBack() = runBlocking<Unit> {
        val at = File(tmp.root, "sources_waiting.json")
        val box = WaitingSource("Box", "box.example", enabled = true, allowDownloads = true, place = 0)
        at.writeText(TrackJson.write(WaitingSource.write(listOf(box))))
        val vault = Vault(full = true)
        val list = SourceList(vault, file = JsonFile { at }).ready()
        // Not saved: it goes on waiting.
        assertFalse(list.add(UserSource("https://box.example/k1", "Box", "box")))
        assertEquals(listOf(box), list.waiting.value)
        list.changeWaiting { it - box }
        assertTrue(SourceList(vault, file = JsonFile { at }).ready().waiting.value.isEmpty())
        list.changeWaiting { it + box }
        assertEquals(listOf(box), SourceList(vault, file = JsonFile { at }).ready().waiting.value)
    }

    @Test fun oneAddressIsInTheListOnce() = runBlocking<Unit> {
        val list = SourceList(Vault()).ready()
        list.change { listOf(source(1), source(2), source(1).copy(name = "Again")) }
        assertEquals(listOf("S1", "S2"), list.list.value.map { it.name })
        assertEquals(list.list.value, list.list.value.with(source(2, enabled = false)))
    }

    @Test fun sourcesMoveAndComeBack() {
        val list = listOf(source(1), source(2), source(3))
        fun order(l: List<UserSource>) = l.joinToString("") { it.name.drop(1) }
        assertEquals("213", order(list.moved(source(1).url, 1)))
        assertEquals("231", order(list.moved(source(1).url, 9)))
        assertEquals("132", order(list.moved(source(3).url, -1)))
        assertEquals("123", order(list.moved(source(1).url, -1)))
        assertEquals("123", order(list.moved("https://example.com/other", 1)))
        // Undo puts one back where it was, or at the end of a list that got shorter.
        assertEquals("123", order(list.without(source(2).url).with(source(2), 1)))
        assertEquals("13", order(listOf(source(1)).with(source(3), 2)))
    }
}
