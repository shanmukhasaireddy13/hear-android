package io.github.grapedjuice.ytmrs.link

import io.github.grapedjuice.ytmrs.innertube.bool
import io.github.grapedjuice.ytmrs.innertube.get
import io.github.grapedjuice.ytmrs.innertube.long
import io.github.grapedjuice.ytmrs.innertube.str
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.security.MessageDigest

/**
 * When each thing that syncs last changed here, without the rest of the app having to know:
 * every item's value is kept as a hash, and one that differs at the next look changed now. The
 * hash is only ever compared with this app's own.
 */
class LinkLedger(saved: JsonElement? = null) {
    /**
     * [at] 0 is from before the ledger. A [gone] one was deleted then. A [bad] one never was
     * here: the other side's could not be used, and is only asked for again once it changes.
     * [noted] is when that was by this phone's own clock: [at] may be from another's.
     */
    private class Mark(val hash: String?, val at: Long, val gone: Boolean, val bad: Boolean = false, val noted: Long = at)

    private val kinds = HashMap<String, MutableMap<String, Mark>>()

    /**
     * How many items of each kind are held (not gone), counted as they are marked: [takes] is
     * asked with every item of a message, so a big first sync must not count them all each time.
     */
    private val held = HashMap<String, Long>()

    /** The number each kind was saved with last ([stamped]). */
    private val stamps = HashMap<String, Long>()

    init {
        saved[STAMPS].let { it as? JsonObject }?.forEach { (kind, n) -> n.long?.let { stamps[kind] = it } }
        (saved as? JsonObject)?.forEach { (kind, marks) ->
            if (marks is JsonObject && kind != STAMPS) kinds[kind] = marks.mapNotNullTo(ArrayList()) { (id, m) -> mark(m)?.let { id to it } }.toMap(LinkedHashMap())
        }
    }

    private fun mark(m: JsonElement): Mark? {
        val gone = m["del"].bool ?: false
        val bad = m["bad"].bool ?: false
        val hash = m["h"].str
        val at = (m["at"].long ?: 0).coerceAtLeast(0)
        return if (gone || bad || hash != null) Mark(hash.takeIf { !gone && !bad }, at, gone, bad, m["n"].long ?: at) else null
    }

    /** How many items of [kind] are held: what a kind's [limit] is counted against. */
    private fun holds(kind: String): Long =
        held[kind] ?: kinds[kind].orEmpty().values.count { !it.gone }.toLong().also { held[kind] = it }

    /** Notes [m] as item [id] of [kind], keeping how many are held. */
    private fun note(kind: String, id: String, m: Mark) {
        val marks = kinds.getOrPut(kind) { LinkedHashMap() }
        // Before [m] is in: a count taken now would have it already.
        val before = holds(kind)
        val was = marks.put(id, m)
        held[kind] = before + when {
            m.gone -> if (was != null && !was.gone) -1 else 0
            was == null || was.gone -> 1
            else -> 0
        }
    }

    /**
     * What this counts as to a computer that things are kept the same with [since] then, by this
     * phone's clock. A first meeting puts both sides together, and nothing from before it has a
     * say there: a value from before has no time (0), and a deletion was none (null). Without
     * [deletions], one is only this phone's own, and stands.
     */
    private fun Mark.counts(since: Long, deletions: Boolean): Long? = when {
        bad || noted >= since -> at
        !gone -> 0
        deletions -> null
        else -> at
    }

    /**
     * The number of the last save of [kind]. The settings it speaks of hold the same one and are
     * saved first ([LinkKind.keep]), so that a start knows which of the two is newer.
     */
    fun stamp(kind: String): Long = stamps[kind] ?: 0

    /** [kind] is about to be saved: its next number. From the clock, for the next ledger to go on from there when this one is forgotten. */
    fun stamped(kind: String, now: Long): Long = maxOf(stamp(kind) + 1, now).also { stamps[kind] = it }

    /**
     * What there is of [kind] ([values], as [look] has them) was not saved together with this, as
     * [how] says. Nobody deleted what is missing: a computer that has it gave it or was given it,
     * and it is new here. What is different comes from before this if the values are
     * [SavedAs.Older]: with the time 0, a computer's own is the later one. If they are newer it was
     * changed, which the [look] that follows sees. Someone who [SavedAs.Restored] them meant them
     * all, as of [now]. The ids that changed come back.
     */
    fun settle(kind: String, values: Map<String, String>, how: SavedAs, now: Long): Set<String> {
        val marks = kinds[kind] ?: return emptySet()
        if (how == SavedAs.Same) return emptySet()
        // The count of what is held is taken again: this goes over them all.
        held -= kind
        marks.entries.removeAll { (id, m) -> !m.gone && !m.bad && id !in values }
        if (how == SavedAs.Newer) return emptySet()
        for ((id, value) in values) {
            val hash = hash(value)
            val was = marks[id]
            if (how == SavedAs.Restored) note(kind, id, Mark(hash, after(was, now), gone = false, noted = now))
            else if (was?.hash != hash) note(kind, id, Mark(hash, 0, gone = false))
        }
        return if (how == SavedAs.Restored) values.keys.toSet() else emptySet()
    }

    /** Nothing is known of [kind] any more: the next look is the first again. */
    fun forget(kind: String) {
        kinds -= kind
        held -= kind
        stamps -= kind
    }

    /** Whether there has been a look at [kind]. */
    operator fun contains(kind: String): Boolean = kind in kinds

    /** Whether anything is known of item [id]. */
    fun knows(kind: String, id: String): Boolean = kinds[kind]?.containsKey(id) == true

    /**
     * Looks at [values] (each item of [kind] with a text that differs when its value does): a new
     * or changed one gets the time [now], and so does one that is gone, but never one before what
     * it takes the place of ([after]). The first look at a kind gives them all 0, as nobody
     * knows. The ids that changed come back. A deletion the other side is told of ([deletions])
     * is forgotten after [FORGET_MS]; one it is not keeps the other's copy from coming back, for
     * good.
     */
    fun look(kind: String, values: Map<String, String>, now: Long, deletions: Boolean): Set<String> {
        val first = kind !in kinds
        val marks = kinds.getOrPut(kind) { LinkedHashMap() }
        val changed = LinkedHashSet<String>()
        for ((id, value) in values) {
            val hash = hash(value)
            val was = marks[id]
            if (was?.hash == hash) continue
            note(kind, id, Mark(hash, if (first) 0 else after(was, now), gone = false, noted = now))
            changed += id
        }
        for ((id, m) in marks.entries.toList()) {
            if (id in values) continue
            if (!m.gone && !m.bad) {
                note(kind, id, Mark(null, after(m, now), gone = true, noted = now))
                changed += id
            } else if (m.gone && deletions && now - m.at > FORGET_MS) {
                marks -= id
            }
        }
        return changed
    }

    /**
     * When something that was as [was] says changed, if that is [now]. What it was can have a later
     * time: from a computer whose clock is ahead (as far as [sane] lets it), or from before this
     * phone's clock was set back. With the plain time, the older value would win and come back.
     * One further ahead is only known here, from when this phone's clock was wrong: a computer
     * noted its own now for it. The plain time is after that, and before what changes there next.
     */
    private fun after(was: Mark?, now: Long): Long = if (was == null || was.at > now + AHEAD_MS) now else maxOf(now, was.at + 1)

    /**
     * The times of [ids] (all when null) as they are sent to a computer that things are kept the
     * same with [since] then ([counts]): negative for a deletion. Without [deletions], deleted ones
     * are left out.
     */
    fun times(kind: String, deletions: Boolean, ids: Set<String>? = null, since: Long = 0): Map<String, Long> {
        val times = LinkedHashMap<String, Long>()
        for ((id, m) in kinds[kind].orEmpty()) {
            if ((ids != null && id !in ids) || m.bad || (m.gone && !deletions)) continue
            val at = m.counts(since, deletions) ?: continue
            times[id] = if (m.gone) -at else at
        }
        return times
    }

    /**
     * Which of the other side's [times] to ask for: what is newer there, or not here at all as
     * long as there is room ([limit]). With [settle], also what is from before on both sides,
     * for the kind's own rule. What is here counts as it does to that side ([since], [counts]).
     */
    fun wanted(kind: String, times: Map<String, Long>, now: Long, deletions: Boolean, settle: Boolean, since: Long = 0, limit: Long = MAX_ITEMS.toLong()): List<String> {
        // A deleted one doesn't take room: a history that was cleared or trimmed must not keep
        // what was played since from coming over.
        val marks = kinds[kind].orEmpty()
        var room = limit - holds(kind)
        return times.filter { (id, signed) ->
            val gone = signed < 0
            val at = sane(if (gone) -signed else signed, now)
            val mine = marks[id]
            val own = mine?.counts(since, deletions)
            when {
                gone && !deletions -> false
                mine == null -> !gone && room-- > 0
                // Deleted here before the two were paired: it comes back.
                own == null -> !gone
                mine.bad -> !gone && at > own
                at == 0L && own == 0L -> settle
                else -> at > own
            }
        }.keys.toList()
    }

    /**
     * Whether an item from the other side with the time [at] is (still) to be taken: one that is
     * [gone] there only if it ever was here, a new one only if there is room ([limit]) for it
     * beside the [coming] ones that are taken with it. What is here counts as in [wanted].
     */
    fun takes(kind: String, id: String, at: Long, now: Long, gone: Boolean, coming: Int = 0, deletions: Boolean = true, since: Long = 0, limit: Long = MAX_ITEMS.toLong()): Boolean {
        val marks = kinds[kind].orEmpty()
        val mine = marks[id] ?: return !gone && holds(kind) + coming < limit
        if (gone && mine.bad) return false
        val own = mine.counts(since, deletions) ?: return !gone
        val theirs = sane(at, now)
        return theirs > own || (theirs == 0L && own == 0L && !mine.bad)
    }

    /** Whether both sides have [id] from before they were paired: the kind's rule decides then. */
    fun unsettled(kind: String, id: String, at: Long, since: Long = 0): Boolean =
        at == 0L && kinds[kind]?.get(id)?.let { !it.gone && it.counts(since, deletions = true) == 0L } == true

    /**
     * The time to note for [id], taken from the other side as of [at]. One that is settled here
     * ([now] too) changed now, and so did one that is not later than what it takes the place of,
     * which only did not count there: whoever else knows of that hears that this comes after it.
     */
    fun timeOf(kind: String, id: String, at: Long, now: Long, settled: Boolean): Long {
        val mine = kinds[kind]?.get(id)
        return if (settled || (mine != null && mine.at > 0 && mine.at >= sane(at, now))) after(mine, now) else at
    }

    /**
     * Item [id] is now [value] (null: deleted) as of [at]: a change taken in is not one made
     * here. The clock [at] is from is [ahead] of this phone's.
     */
    fun put(kind: String, id: String, value: String?, at: Long, now: Long, ahead: Long = 0) {
        note(kind, id, Mark(value?.let(::hash), sane(at, now), value == null, noted = minOf(now, at - ahead)))
    }

    /** The other side's [id] as of [at] can't be used here, where there is none. */
    fun bad(kind: String, id: String, at: Long, now: Long) {
        note(kind, id, Mark(null, sane(at, now), gone = false, bad = true))
    }

    /** What to keep of [kind], or of all but [without]. */
    fun save(kind: String): JsonObject = marks(kinds[kind].orEmpty())

    fun save(without: Set<String>): JsonObject = JsonObject(
        kinds.filterKeys { it !in without }.mapValues { marks(it.value) } +
            (STAMPS to JsonObject(stamps.filterKeys { it !in without }.mapValues { JsonPrimitive(it.value) })),
    )

    private fun marks(m: Map<String, Mark>) = JsonObject(
        m.mapValues { (_, x) ->
            buildJsonObject {
                x.hash?.let { put("h", it) }
                put("at", x.at)
                if (x.at > 0 && x.noted != x.at) put("n", x.noted)
                if (x.gone) put("del", true)
                if (x.bad) put("bad", true)
            }
        },
    )

    companion object {
        /** What [stamps] are saved as, beside the kinds. */
        private const val STAMPS = "stamps"

        /** A deletion is remembered for 180 days. */
        const val FORGET_MS = 180L * 24 * 60 * 60 * 1000

        /** No more items of one kind are taken from a computer than make this many. The computer has the same limit. */
        const val MAX_ITEMS = 20_000

        /** A clock may be this far ahead; a later time counts as now. */
        const val AHEAD_MS = 10L * 60 * 1000

        internal fun sane(at: Long, now: Long): Long = if (at > now + AHEAD_MS) now else at.coerceAtLeast(0)

        /** The first 16 hex characters of [text]'s SHA-256. */
        fun hash(text: String): String =
            LinkCrypto.hex(MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).copyOf(8))
    }
}
