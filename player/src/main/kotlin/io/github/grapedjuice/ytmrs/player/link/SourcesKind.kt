package io.github.grapedjuice.ytmrs.player.link

import io.github.grapedjuice.ytmrs.innertube.get
import io.github.grapedjuice.ytmrs.innertube.sources.AddError
import io.github.grapedjuice.ytmrs.innertube.sources.SourceNotAdded
import io.github.grapedjuice.ytmrs.innertube.sources.UserSource
import io.github.grapedjuice.ytmrs.innertube.sources.onThisPhone
import io.github.grapedjuice.ytmrs.innertube.str
import io.github.grapedjuice.ytmrs.link.LinkCaps
import io.github.grapedjuice.ytmrs.link.LinkKind
import io.github.grapedjuice.ytmrs.link.LinkLedger
import io.github.grapedjuice.ytmrs.link.SavedAs
import io.github.grapedjuice.ytmrs.link.SyncItem
import io.github.grapedjuice.ytmrs.link.Taken
import io.github.grapedjuice.ytmrs.player.sources.SourceList
import io.github.grapedjuice.ytmrs.player.sources.with
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The user's audio sources and their order. An address can hold a key: it goes only to the
 * computers this is switched on for, is told of by a hash alone, and is never logged. Whether a
 * source is switched on, and used for downloads, is each device's own.
 */
internal class SourcesKind(
    private val list: SourceList,
    /** Asks an address whether a source is there, as for one that is typed in. Throws [SourceNotAdded]. */
    private val check: suspend (String) -> UserSource,
    /** Hears how many came. */
    private val arrived: (Int) -> Unit,
) : LinkKind {
    override val name = LinkCaps.SOURCES
    override val deletions = true
    override val settles = true
    override val secret = true
    override val ready: Boolean get() = list.ready.value
    override val changes: Flow<Any?> =
        combine(list.list, list.ready) { all, ready -> if (ready) all.map { it.url } else null }.filterNotNull().distinctUntilChanged().drop(1)

    private val asking = Semaphore(AT_ONCE)

    // Of the message that is being taken: what the new addresses answered, and what is to be done.
    private val asked = HashMap<String, Answer>()
    private val new = ArrayList<UserSource>()
    private val gone = HashSet<String>()
    private var order: List<String>? = null
    private var firstOrder = false

    /** A [source], or none there: [later] when it could not be reached just now. */
    private class Answer(val source: UserSource?, val later: Boolean)

    /** What there is, once it is read. */
    private suspend fun all(): List<UserSource> {
        list.ready.first { it }
        return list.list.value
    }

    override suspend fun items(): Map<String, String> {
        val ids = shared(all()).map { idOf(it.url) }
        return ids.associateWith { "" } + (ORDER to ids.joinToString(" "))
    }

    override suspend fun data(id: String): JsonElement? {
        val shared = shared(all())
        if (id == ORDER) return buildJsonObject { put("ids", JsonArray(shared.map { JsonPrimitive(idOf(it.url)) })) }
        val source = shared.firstOrNull { idOf(it.url) == id } ?: return null
        return buildJsonObject {
            put("url", source.url)
            put("name", source.name)
        }
    }

    /** The addresses that are new here are asked first, a few at a time. */
    override suspend fun prepare(items: List<SyncItem>) {
        asked.clear()
        new.clear()
        gone.clear()
        order = null
        val here = all().mapTo(HashSet()) { it.url }
        val urls = items.mapNotNull { address(it.id, it.data) }.filter { it !in here }.distinct().take(MAX)
        val answers = coroutineScope { urls.map { url -> async { asking.withPermit { ask(url) } } }.awaitAll() }
        urls.zip(answers).toMap(asked)
    }

    private suspend fun ask(url: String): Answer = try {
        // Its address is what it goes by on both sides, so it must be written the same.
        Answer(check(url).takeIf { it.url == url }, later = false)
    } catch (e: SourceNotAdded) {
        Answer(null, later = e.why == AddError.Unreachable)
    }

    override suspend fun take(id: String, data: JsonElement?, first: Boolean): Taken {
        if (id == ORDER) {
            val ids = data["ids"] as? JsonArray ?: return Taken.Unusable
            order = ids.mapNotNull { it.str }.take(MAX)
            firstOrder = first
            return Taken.Yes
        }
        if (data == null) {
            gone += id
            return Taken.Yes
        }
        val url = address(id, data) ?: return Taken.Unusable
        if (all().any { it.url == url }) return Taken.Yes
        val answer = asked[url] ?: return Taken.Later
        val source = answer.source ?: return if (answer.later) Taken.Later else Taken.Unusable
        new += source.copy(enabled = true, allowDownloads = false)
        return Taken.Yes
    }

    override suspend fun done(): Boolean {
        var added = 0
        val saved = list.change { was ->
            val left = was.filter { idOf(it.url) !in gone }
            val now = new.fold(left) { so, source -> if (so.size < MAX) so.with(source) else so }
            added = now.size - left.size
            order?.let { inOrder(now, it, firstOrder) } ?: now
        }
        if (saved && added > 0) arrived(added)
        return saved
    }

    /** The list is saved as it changes, and an empty one too: with none saved, what was here is lost, not removed. */
    override suspend fun savedAs(stamp: Long): SavedAs {
        all()
        return list.restored ?: if (list.asSaved) SavedAs.Same else SavedAs.Older
    }

    override suspend fun keep(stamp: Long): Boolean {
        list.seen()
        return true
    }

    companion object {
        /** The item that has the ids in the order the sources are asked. */
        const val ORDER = "order"

        /** The most sources there are to sync. */
        private const val MAX = 50
        private const val AT_ONCE = 6
        private const val URL_MAX = 2048

        fun idOf(url: String): String = LinkLedger.hash(url)

        /** Those a computer can use: not one on this phone itself, whose address would mean the computer there. */
        fun shared(all: List<UserSource>): List<UserSource> = all.filter { !onThisPhone(it.url) }

        /** The address in [data], if it is the one [id] stands for and leads somewhere from here. */
        private fun address(id: String, data: JsonElement?): String? =
            data["url"].str?.takeIf { it.length <= URL_MAX && idOf(it) == id && !onThisPhone(it) }

        /**
         * [all] with the sources named in [ids] in that order. They take the places they have
         * among the others, which stay where they are; the [first] time they go before the others.
         */
        fun inOrder(all: List<UserSource>, ids: List<String>, first: Boolean): List<UserSource> {
            val places = HashMap<String, Int>()
            for ((i, id) in ids.withIndex()) if (id !in places) places[id] = i
            val named = all.filter { idOf(it.url) in places }.sortedBy { places.getValue(idOf(it.url)) }
            if (first) return named + all.filter { idOf(it.url) !in places }
            val next = named.iterator()
            return all.map { if (idOf(it.url) in places) next.next() else it }
        }
    }
}
