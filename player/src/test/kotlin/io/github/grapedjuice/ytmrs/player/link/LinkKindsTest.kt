package io.github.grapedjuice.ytmrs.player.link

import io.github.grapedjuice.ytmrs.innertube.scrobble.Credentials
import io.github.grapedjuice.ytmrs.innertube.scrobble.Stored
import io.github.grapedjuice.ytmrs.innertube.sources.AddError
import io.github.grapedjuice.ytmrs.innertube.sources.SourceNotAdded
import io.github.grapedjuice.ytmrs.innertube.sources.UserSource
import io.github.grapedjuice.ytmrs.link.LinkCaps
import io.github.grapedjuice.ytmrs.link.LinkIn
import io.github.grapedjuice.ytmrs.link.LinkKind
import io.github.grapedjuice.ytmrs.link.LinkLedger
import io.github.grapedjuice.ytmrs.link.LinkSync
import io.github.grapedjuice.ytmrs.link.LinkWire
import io.github.grapedjuice.ytmrs.link.SavedAs
import io.github.grapedjuice.ytmrs.link.SyncItem
import io.github.grapedjuice.ytmrs.link.Taken
import io.github.grapedjuice.ytmrs.player.EqSound
import io.github.grapedjuice.ytmrs.player.Hidden
import io.github.grapedjuice.ytmrs.player.HiddenArtist
import io.github.grapedjuice.ytmrs.player.Normalization
import io.github.grapedjuice.ytmrs.player.sources.SourceList
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkKindsTest {
    private fun json(text: String): JsonElement = Json.parseToJsonElement(text)

    /** What one message of [items] comes to: what each was taken as. */
    private suspend fun LinkKind.message(vararg items: SyncItem, first: Boolean = false): List<Taken> {
        prepare(items.toList())
        val taken = items.map { take(it.id, it.data, first) }
        if (Taken.Yes in taken) assertTrue(done())
        return taken
    }

    // ------------------------------------------------------------------ sound

    @Test
    fun `the sound is written as the computer writes it`() {
        val eq = EqSound(true, listOf(3.5f, 0f, -2f) + List(7) { 0f })
        val all = SoundValues.of(eq, noClip = false, level = Normalization.Quiet)
        assertEquals(mapOf("eq" to "1", "eq_gains" to "3.5,0,-2,0,0,0,0,0,0,0", "eq_no_clip" to "0", "normalize" to "quiet"), all)
        for (level in Normalization.entries) assertEquals(level, SoundValues.level(SoundValues.of(eq, true, level).getValue("normalize")))
        assertNull(SoundValues.level("loud"))
        assertNull(SoundValues.switch("yes"))
    }

    // ------------------------------------------------------------------ hidden

    private val song = "dQw4w9WgXcQ"
    private val other = "aaaaaaaaaaa"

    private fun hidden(start: Hidden) = MutableStateFlow(start).let { state -> state to HiddenKind(state, {}, { state.update(it) }) }

    @Test
    fun `hidden songs and artists come and go`() = runBlocking {
        val (state, kind) = hidden(Hidden(setOf(song), mapOf(song to "Kept"), mapOf("UC1" to HiddenArtist("One", "UC1"))))
        assertEquals(setOf("s:$song", "a:UC1"), kind.items().keys)
        val taken = kind.message(
            SyncItem("s:$song", 5, null),
            SyncItem("s:$other", 5, json("""{"title":" \u202eNew\u0007 "}""")),
            SyncItem("a:UC1", 5, null),
            SyncItem("a:UC2", 5, json("""{"name":"\u2067Two\u2069","main":"UC3"}""")),
            SyncItem("s:not a song", 5, json("{}")),
            SyncItem("a:<b>", 5, json("{}")),
            SyncItem("x:1", 5, json("{}")),
        )
        assertEquals(List(4) { Taken.Yes } + List(3) { Taken.Unusable }, taken)
        assertEquals(Hidden(setOf(other), mapOf(other to "New"), mapOf("UC2" to HiddenArtist("Two", "UC3"))), state.value)
        assertEquals(json("""{"title":"New"}"""), kind.data("s:$other"))
        assertEquals(json("""{"name":"Two","main":"UC3"}"""), kind.data("a:UC2"))
        assertNull(kind.data("s:$song"))
    }

    @Test
    fun `a title that is not known does not take the one here`() = runBlocking {
        val (state, kind) = hidden(Hidden(setOf(song), mapOf(song to "Kept")))
        val before = kind.items()
        kind.message(SyncItem("s:$song", 5, json("""{"title":""}""")), SyncItem("a:UC1", 5, json("""{"name":"One","main":"no id!"}""")))
        assertEquals("Kept", state.value.titles[song])
        assertEquals(HiddenArtist("One", "UC1"), state.value.artists["UC1"])
        assertEquals(before["s:$song"], kind.items()["s:$song"])
    }

    // ------------------------------------------------------------------ sources

    private class Vault : Credentials {
        private val kept = ConcurrentHashMap<String, ByteArray>()

        /** The names of those that are there, but can't be read until they are saved anew. */
        val damaged: MutableSet<String> = ConcurrentHashMap.newKeySet()
        override fun get(name: String): Stored<ByteArray> = if (name in damaged) Stored.Unreadable else kept[name]?.let { Stored.Found(it) } ?: Stored.None
        override fun set(name: String, secret: ByteArray): Boolean {
            kept[name] = secret
            damaged -= name
            return true
        }

        override fun delete(name: String) {
            kept.remove(name)
        }
    }

    private fun source(n: Any, at: String = "https://example.com/$n") = UserSource(at, "S$n", "s$n")
    private fun id(s: UserSource) = SourcesKind.idOf(s.url)
    private fun names(list: SourceList) = list.list.value.map { it.name }

    private suspend fun list(vararg all: UserSource) = SourceList(Vault()).also { l ->
        withTimeout(5000) { l.ready.first { it } }
        l.change { all.toList() }
    }

    private fun url(s: UserSource) = JsonObject(mapOf("url" to JsonPrimitive(s.url), "name" to JsonPrimitive("Another name")))
    private fun order(vararg all: UserSource) = json(all.joinToString(",", """{"ids":[""", "]}") { "\"${id(it)}\"" })

    @Test
    fun `sources go by a hash, and those on the phone stay`() = runBlocking {
        val own = source("own", "http://127.0.0.1:8080/key")
        val kind = SourcesKind(list(own, source(1), source(2)), { error("not asked") }, {})
        assertEquals(setOf(id(source(1)), id(source(2)), "order"), kind.items().keys)
        // Neither the ids nor what tells of a change gives an address away.
        assertFalse(kind.items().toString().contains("example"))
        assertEquals(order(source(1), source(2)), kind.data("order"))
        assertNull(kind.data(id(own)))
        assertEquals(LinkLedger.hash("https://example.com/1"), id(source(1)))
    }

    @Test
    fun `sources that were never saved were not removed by anyone`() = runBlocking {
        val vault = Vault()
        fun kind(list: SourceList) = SourcesKind(list, { error("not asked") }, {})
        val first = SourceList(vault)
        assertEquals(SavedAs.Older, kind(first).savedAs(1))
        assertTrue(first.change { listOf(source(1)) })
        assertEquals(SavedAs.Same, kind(first).savedAs(1))
        // An empty list is saved as one.
        assertTrue(first.change { emptyList() })
        assertEquals(SavedAs.Same, kind(SourceList(vault)).savedAs(7))
    }

    @Test
    fun `restored sources count as that until the ledger with them is saved`() = runBlocking {
        val vault = Vault()
        assertTrue(SourceList(vault).change { listOf(source(1)) })
        vault.set(SourceList.RESTORED, byteArrayOf(1))
        fun kind() = SourcesKind(SourceList(vault), { error("not asked") }, {})
        assertEquals(SavedAs.Restored, kind().savedAs(1))
        val kind = kind()
        assertEquals(SavedAs.Restored, kind.savedAs(1))
        assertTrue(kind.keep(2))
        // The app may be gone before the ledger is saved, which comes after this.
        assertEquals(SavedAs.Newer, kind().savedAs(1))
        assertTrue(kind.keep(3))
        assertEquals(SavedAs.Same, kind().savedAs(3))
        assertEquals(Stored.None, vault.get(SourceList.RESTORED))
    }

    @Test
    fun `a source that comes is asked first`() = runBlocking {
        var came = 0
        val asked = ArrayList<String>()
        val list = list(source(1))
        val kind = SourcesKind(
            list,
            { url ->
                synchronized(asked) { asked += url }
                when (url) {
                    source(2).url -> source(2).copy(allowDownloads = true)
                    source(3).url -> throw SourceNotAdded(AddError.Unreachable)
                    source(5).url -> source(6)
                    else -> throw SourceNotAdded(AddError.NotASource)
                }
            },
            { came += it },
        )
        val local = source("pc", "http://localhost:9/")
        val taken = kind.message(
            SyncItem(id(source(1)), 5, url(source(1))),
            SyncItem(id(source(2)), 5, url(source(2))),
            SyncItem(id(source(3)), 5, url(source(3))),
            SyncItem(id(source(4)), 5, url(source(4))),
            // Written another way than the source itself is kept under, not its own id, and the computer's own.
            SyncItem(id(source(5)), 5, url(source(5))),
            SyncItem(id(source(1)), 5, url(source(7))),
            SyncItem(id(local), 5, url(local)),
        )
        assertEquals(listOf(Taken.Yes, Taken.Yes, Taken.Later, Taken.Unusable, Taken.Unusable, Taken.Unusable, Taken.Unusable), taken)
        assertEquals((2..5).map { source(it).url }.toSet(), asked.toSet())
        assertEquals(listOf(source(1), source(2)), list.list.value)
        assertEquals(1, came)
    }

    @Test
    fun `the order the first time, and after that`() = runBlocking {
        val list = list(source("a"), source(1), source("b"), source(2))
        val kind = SourcesKind(list, { error("not asked") }, {})
        kind.message(SyncItem("order", 5, order(source(2), source(9), source(1))))
        assertEquals(listOf("Sa", "S2", "Sb", "S1"), names(list))
        kind.message(SyncItem("order", 0, order(source(1), source(2))), first = true)
        assertEquals(listOf("S1", "S2", "Sa", "Sb"), names(list))
        kind.message(SyncItem(id(source(2)), 6, null))
        assertEquals(listOf("S1", "Sa", "Sb"), names(list))
    }

    @Test
    fun `both lists come together, the computer's first`() = runBlocking {
        val (here, there) = list(source("p"), source("x")) to list(source("x"), source("d"))
        connect(here, LinkLedger(), there, LinkLedger(), 1_000)
        assertEquals(listOf("Sx", "Sd", "Sp"), names(here))
        assertEquals(names(here), names(there))
    }

    @Test
    fun `one added over a list that could not be read removes none of the others`() = runBlocking {
        val vault = Vault()
        val (here, there) = SourceList(vault) to list(source(1), source(2))
        val (phone, desk) = LinkLedger() to LinkLedger()
        connect(here, phone, there, desk, 1_000)
        connect(SourceList(vault), phone, there, desk, 2_000)
        assertEquals(listOf("S1", "S2"), names(there))
        vault.damaged += "sources"
        // No computer is there as it is added, nor before the app is started again.
        val lost = SourceList(vault, waits = listOf(1L))
        assertTrue(lost.change { it + source(3) })
        assertEquals(SavedAs.Restored, SourcesKind(lost, { error("not asked") }, {}).savedAs(1))
        val again = SourceList(vault)
        connect(again, phone, there, desk, 3_000)
        assertEquals(setOf("S1", "S2", "S3"), names(again).toSet())
        assertEquals(names(again), names(there))
        // From then on one that is gone was removed.
        connect(SourceList(vault), phone, there, desk, 4_000)
        val last = SourceList(vault)
        assertTrue(last.change { all -> all.filter { it != source(1) } })
        connect(last, phone, there, desk, 5_000)
        assertEquals(setOf("S2", "S3"), names(there).toSet())
        assertEquals(names(last), names(there))
    }

    /** The phone, with [here] and what it [knew], is connected with a computer until neither has more to say, both just started. */
    private suspend fun connect(here: SourceList, knew: LinkLedger, there: SourceList, deskKnew: LinkLedger, now: Long) {
        val asks: suspend (String) -> UserSource = { url -> source(url.substringAfterLast('/')) }
        // The computer never asks about what is from before on both sides.
        class Desk(val kind: SourcesKind) : LinkKind by kind {
            override val settles = false
        }
        for (list in listOf(here, there)) withTimeout(5000) { list.ready.first { it } }
        val sent = List(2) { ArrayDeque<JsonObject>() }
        val names = setOf(LinkCaps.SOURCES)
        val phone = LinkSync(knew, listOf(SourcesKind(here, asks) {}), { now }, {})
        val desk = LinkSync(deskKnew, listOf(Desk(SourcesKind(there, asks) {})), { now }, {})
        val peers = List(2) { i -> LinkSync.Peer(names) { sent[i] += it } }
        phone.join(peers[0])
        desk.join(peers[1])
        var n = 0
        while (sent.any { it.isNotEmpty() }) {
            check(n++ < 100) { "they never stop" }
            sent[0].removeFirstOrNull()?.let { desk.hear(peers[1], heard(it)) }
            sent[1].removeFirstOrNull()?.let { phone.hear(peers[0], heard(it)) }
        }
    }

    private fun heard(o: JsonObject): LinkIn = LinkWire.read(o)!!
}
