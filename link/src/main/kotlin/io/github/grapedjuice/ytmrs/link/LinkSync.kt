package io.github.grapedjuice.ytmrs.link

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.util.concurrent.CopyOnWriteArraySet
import kotlin.math.abs

/** What taking an item in came to. */
enum class Taken {
    /** It is what this phone has now. */
    Yes,

    /** This phone's own value stands, by the kind's rule for the first sync. */
    Own,

    /** The phone can't use it: it keeps its own and does not send that back. */
    Unusable,

    /** Not now: it is asked for again the next time the computer connects. */
    Later,
}

/** How what was read at the start stands to the ledger that speaks of it. */
enum class SavedAs {
    /** They were saved together. */
    Same,

    /** It is from before that ledger: the app was gone before it was saved, or it was lost. */
    Older,

    /** It was saved, and the ledger with it was not. */
    Newer,

    /** Someone put it in the place of what there was: from a backup. */
    Restored;

    companion object {
        /** The number beside what was restored, which no ledger gets to. */
        const val RESTORED = Long.MAX_VALUE

        /** What was read has the number [number] beside it, and the ledger says [stamp]. */
        fun of(number: Long, stamp: Long): SavedAs = when {
            number == RESTORED -> Restored
            number < stamp -> Older
            number > stamp -> Newer
            else -> Same
        }
    }
}

/**
 * One kind of thing that syncs. The app has one for each: the sound's settings, hidden songs
 * and artists, sources. Its calls come one at a time, off the main thread.
 */
interface LinkKind {
    /** Its name on the wire, which is also the capability's. */
    val name: String

    /** Whether something deleted on one side goes on the other. */
    val deletions: Boolean

    /**
     * Whether the two sides' values can differ for an item both had before they first synced, so
     * that one must be picked ([take] with `first`).
     */
    val settles: Boolean

    /** The most items of it that are kept ([LinkLedger.MAX_ITEMS] is the least). */
    val limit: Long get() = LinkLedger.MAX_ITEMS.toLong()

    /**
     * There is something private in it: it is shared only with the computers it is switched on
     * for, and its ledger is kept with the secrets.
     */
    val secret: Boolean get() = false

    /** What there is can be read. A kind that is not ready is not shared, as nothing would look like all deleted. */
    val ready: Boolean get() = true

    /** Emits when an item may have changed from now on, whoever changed it. */
    val changes: Flow<Any?>

    /** Every item there is, by id, with a text that changes when its value does. */
    suspend fun items(): Map<String, String>

    /** Item [id] as it is sent, or null when it is gone. */
    suspend fun data(id: String): JsonElement?

    /** [items] of one message are about to be taken: what must be asked elsewhere first is asked here. It may take its time. */
    suspend fun prepare(items: List<SyncItem>) {}

    /**
     * Takes [data] in for [id] (null: delete it). With [first], both had one from before the
     * first sync, and the kind's rule picks. Items of one message come together, so what is
     * saved once for all of them can wait for [done].
     */
    suspend fun take(id: String, data: JsonElement?, first: Boolean): Taken

    /** All of a message's items are in. False when they could not be saved: then none was taken. */
    suspend fun done(): Boolean = true

    /**
     * Has what [items] says on the disk, with [stamp] beside it: only then is the ledger saved,
     * which says that it is here. Otherwise what a computer sent just before the app was gone would
     * look deleted at the next start, and go from the computer too. False when it could not be
     * saved. A kind that is saved as it changes needs nothing.
     */
    suspend fun keep(stamp: Long): Boolean = true

    /** How what was read at the start stands to what was [keep]t with [stamp]. */
    suspend fun savedAs(stamp: Long): SavedAs = SavedAs.Same
}

/**
 * Keeps [kinds] the same here and on the computers connected now, item by item: the later change
 * wins. Each side says when its items last changed, asks for what is newer on the other, and
 * sends what it is asked for. What one computer brings, the others hear of too. Call it from one
 * coroutine at a time.
 */
class LinkSync(
    private val ledger: LinkLedger,
    kinds: List<LinkKind>,
    private val now: () -> Long,
    /** The ledger changed: [LinkKind.name]s to save. */
    private val save: (Set<String>) -> Unit,
) {
    private val kinds = kinds.associateBy { it.name }
    private val peers = CopyOnWriteArraySet<Peer>()

    /** The kinds there has been a look at since the start. */
    private val met = HashSet<String>()

    /** Those whose ledger is to be saved. */
    private val due = HashSet<String>()

    /**
     * A connected computer: the names of the kinds it shares, since when each is kept the same
     * with it (by this phone's clock, [LinkLedger.times]), how far its own clock is ahead of
     * this phone's, and what sends it a message.
     */
    class Peer(val shares: Set<String>, val since: (String) -> Long = { 0 }, val ahead: Long = 0, val send: (JsonObject) -> Unit)

    /** [peer]'s session is up: it is told what there is of every kind it shares. */
    suspend fun join(peer: Peer) {
        peers += peer
        // It gets the whole list below: told of the changes too, it would ask for them twice.
        look(peer.shares, not = peer)
        for (k in kinds.values) {
            if (k.name in peer.shares) LinkWire.list(k.name, ledger.times(k.name, k.deletions, since = peer.since(k.name))).forEach(peer.send)
        }
    }

    /** [peer]'s session is over: nothing more is taken from it, not even what is being prepared. From any thread. */
    fun leave(peer: Peer) {
        peers -= peer
    }

    /** No computer shares the kinds of these [names] any more: what is known of them goes, and the next one starts anew. */
    fun forget(names: Set<String>) {
        for (name in names) ledger.forget(name)
        due -= names
        save(names)
    }

    /** Looks for changes made here since, in the kinds of these [names], and tells the computers. */
    suspend fun look(names: Set<String>) = look(names, not = null)

    private suspend fun look(names: Set<String>, not: Peer?) {
        val touched = HashSet<String>()
        for (k in kinds.values) {
            if (k.name !in names || !k.ready) continue
            // That there was nothing at the first look is worth remembering too.
            val fresh = k.name !in ledger
            val ids = look(k)
            if (ids.isEmpty() && !fresh && k.name !in due) continue
            touched += k.name
            tell(k, ids, not)
        }
        keep(touched)
    }

    private suspend fun look(k: LinkKind): Set<String> {
        val values = k.items()
        var changed = emptySet<String>()
        if (met.add(k.name)) {
            val how = k.savedAs(ledger.stamp(k.name))
            if (how != SavedAs.Same) due += k.name
            changed = ledger.settle(k.name, values, how, now())
        }
        return changed + ledger.look(k.name, values, now(), k.deletions)
    }

    /** Saves the ledger of the kinds [names], and of those it could not be saved for before: after what it says is here. */
    private suspend fun keep(names: Set<String>) {
        due += names
        if (due.isEmpty() || !due.toList().all { kinds.getValue(it).keep(ledger.stamped(it, now())) }) return
        save(due.toSet())
        due.clear()
    }

    private fun tell(k: LinkKind, ids: Set<String>, not: Peer? = null) {
        for (p in peers) {
            if (p === not || k.name !in p.shares) continue
            val times = ledger.times(k.name, k.deletions, ids, p.since(k.name))
            if (times.isNotEmpty()) LinkWire.list(k.name, times).forEach(p.send)
        }
    }

    /** Handles [m] from [peer] when it is about syncing; a kind it does not share is left alone. */
    suspend fun hear(peer: Peer, m: LinkIn) {
        when (m) {
            is LinkIn.Items -> {
                val k = shared(peer, m.kind) ?: return
                val ids = ledger.wanted(k.name, m.times, now(), k.deletions, k.settles, peer.since(k.name), k.limit)
                if (ids.isNotEmpty()) LinkWire.get(k.name, ids).forEach(peer.send)
            }
            is LinkIn.Get -> {
                val k = shared(peer, m.kind) ?: return
                val items = ledger.times(k.name, k.deletions, m.ids.toSet(), peer.since(k.name)).map { (id, at) ->
                    // One gone since the last look goes as deleted, where that is said at all.
                    SyncItem(id, abs(at), if (at < 0) null else k.data(id))
                }
                LinkWire.put(k.name, if (k.deletions) items else items.filter { it.data != null }).forEach(peer.send)
            }
            is LinkIn.Put -> take(peer, shared(peer, m.kind) ?: return, m.items)
            else -> {}
        }
    }

    /** Tells every computer that is connected all there is of every kind it shares, as at a first meeting, and what changed here is looked at. */
    suspend fun refresh() {
        for (p in peers.toList()) {
            look(p.shares, not = p)
            for (k in kinds.values) {
                if (k.name in p.shares) LinkWire.list(k.name, ledger.times(k.name, k.deletions, since = p.since(k.name))).forEach(p.send)
            }
        }
    }

    private fun shared(peer: Peer, kind: String): LinkKind? = kinds[kind]?.takeIf { kind in peer.shares }

    private suspend fun take(peer: Peer, k: LinkKind, items: List<SyncItem>) {
        val since = peer.since(k.name)
        val due = items.filter { (it.data != null || k.deletions) && ledger.takes(k.name, it.id, it.at, now(), gone = it.data == null, deletions = k.deletions, since = since, limit = k.limit) }
        if (due.isEmpty()) return
        k.prepare(due)
        // It may be gone by now, or no longer share this.
        if (peer !in peers) return
        // What is taken and what is noted of it go together.
        withContext(NonCancellable) { takeNow(peer, k, due) }
    }

    private suspend fun takeNow(peer: Peer, k: LinkKind, items: List<SyncItem>) {
        // Changes made here a moment ago count: they may be later than what came.
        val before = look(k)
        val since = peer.since(k.name)
        val settled = HashSet<String>()
        val unusable = HashSet<String>()
        val deleted = HashSet<String>()
        val came = LinkedHashMap<String, Long>()
        // Those the ledger does not know yet, which count for its limit.
        val new = HashSet<String>()
        var taken = 0
        for (item in items) {
            if (!ledger.takes(k.name, item.id, item.at, now(), gone = item.data == null, new.size, k.deletions, since, k.limit)) continue
            // Both had it from before they synced: settled here, with the time it is settled at.
            val first = item.data != null && ledger.unsettled(k.name, item.id, item.at, since)
            val what = k.take(item.id, item.data, first)
            if (what == Taken.Later) continue
            if (what == Taken.Yes) taken++
            if (item.data == null) deleted += item.id else deleted -= item.id
            // One that can't be used is known about, so it is not asked for again, but nothing is settled.
            if (what == Taken.Unusable) {
                unusable += item.id
                came[item.id] = item.at
            } else {
                val at = ledger.timeOf(k.name, item.id, item.at, now(), first)
                // With a time of its own, the computer it came from hears of it too.
                if (at != item.at) settled += item.id
                came[item.id] = at
            }
            if (!ledger.knows(k.name, item.id)) new += item.id
        }
        if (taken > 0 && !k.done()) {
            // Not saved, and not noted either: it is asked for again the next time.
            if (before.isNotEmpty()) keep(setOf(k.name))
            tell(k, before)
            return
        }
        // What is here now, with the times as they came: neither side takes it for a change made here.
        val values = k.items()
        for ((id, at) in came) {
            val value = values[id]
            // One that came and is not here all the same was not deleted.
            if (value == null && id !in deleted) {
                unusable += id
                ledger.bad(k.name, id, at, now())
            } else {
                // One settled here has its time from here.
                ledger.put(k.name, id, value, at, now(), if (id in settled) 0 else peer.ahead)
            }
        }
        // Taking one can change another (a list's order, with a new item in it): that is a change made here.
        val more = look(k)
        keep(setOf(k.name))
        tell(k, before + settled + more)
        tell(k, came.keys - settled - unusable, not = peer)
    }
}
