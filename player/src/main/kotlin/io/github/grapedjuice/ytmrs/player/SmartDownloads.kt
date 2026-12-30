package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.Track
import kotlin.math.pow

/**
 * Smart downloads: which songs the app keeps downloaded by itself, worked out from the plays on
 * this phone. Plain data in, plain data out; [Offline] downloads and removes them.
 */
object SmartDownloads {
    /** How many songs there are to choose from in Settings. */
    val COUNTS = listOf(25, 50, 100)
    const val DEFAULT_COUNT = 50

    /** The choice nearest to [n], for a number saved by another version. */
    fun nearest(n: Int): Int = COUNTS.minBy { kotlin.math.abs(it.toLong() - n) }

    private const val DAY_MS = 86_400_000.0

    /** A play this many days ago says half as much as one now. */
    private const val HALF_DAYS = 30.0

    /** Longer ones (episodes, hour long mixes) would take the room of many songs. */
    private const val LONGEST_MS = 20 * 60_000L

    /** [fetch] is to be downloaded, best first; [drop] is to go. Those of it in [leaveOut] are not to be fetched again. */
    data class Plan(val fetch: List<Track>, val drop: Set<String>, val leaveOut: Set<String> = emptySet())

    /** Songs played often and lately first. One skipped more often than played is none of them. */
    fun ranked(plays: List<Play>, now: Long): List<Track> = plays.groupBy { it.song.id }.values.mapNotNull { own ->
        val counted = own.filter { it.counts }
        if (counted.isEmpty() || own.count { it.skipped } > counted.size) return@mapNotNull null
        val last = own.maxBy { it.startedMs }
        val length = last.lengthMs ?: last.song.duration?.let { it * 1000L }
        if (length != null && length > LONGEST_MS) return@mapNotNull null
        last.song to counted.sumOf { 0.5.pow((now - it.startedMs).coerceAtLeast(0) / DAY_MS / HALF_DAYS) }
    }.sortedWith(compareByDescending<Pair<Track, Double>> { it.second }.thenBy { it.first.id }).map { it.first }

    /**
     * What to change so that the [count] best songs are here. [downloads] is what is on the phone
     * now: the listener's own stay and don't count. Those in [wanted] will be theirs soon, and are
     * left alone too, as are the ones in [busy] (one may be playing). [out] says what is not to be
     * here at all: a song that is hidden, disliked, or was taken off the phone.
     *
     * Songs that are no longer among the best go only once there are more than [count] complete ones:
     * while the new ones wait for Wi-Fi, or the history was just cleared, the old ones stay.
     */
    fun plan(
        plays: List<Play>,
        now: Long,
        count: Int,
        downloads: List<Downloaded>,
        wanted: Set<String>,
        busy: Set<String>,
        out: (Track) -> Boolean,
    ): Plan {
        // With no history (cleared, or it could not be read) there is nothing to go by: all stays as it is.
        if (plays.isEmpty()) return Plan(emptyList(), emptySet())
        val (auto, own) = downloads.partition { it.auto }
        val owned = own.flatMapTo(HashSet()) { it.names }
        // A music video whose song the listener has goes, and isn't fetched again.
        owned += auto.filter { d -> d.names.any { it in owned } }.flatMap { it.names }
        // Nor is one whose song is not to be here. The video itself may be: only its entry says that it is that song.
        val songOut = auto.filter { d -> d.song?.let(out) == true && !out(d.track) }.map { it.id }
        owned += songOut
        val ranked = ranked(plays, now).filter { !out(it) }
        val picks = ranked.asSequence().filter { it.id !in owned && it.id !in wanted }.take(count).toList()
        val picked = picks.mapTo(HashSet()) { it.id }
        // Not complete and no longer picked, not to be here, or here already as the listener's own: nothing is lost with it.
        val (gone, stay) = auto.filter { d -> d.names.none { it in wanted } }.partition { d ->
            out(d.track) || d.song?.let(out) == true || d.names.any { it in owned } || d.size == 0L && d.names.none { it in picked }
        }
        val here = stay.filter { it.size > 0 }
        val place = ranked.withIndex().associate { (i, t) -> t.id to i }
        val worstFirst = here.sortedWith(compareByDescending<Downloaded> { d -> d.names.minOf { place[it] ?: Int.MAX_VALUE } }.thenBy { it.at })
        val over = worstFirst.take((here.size - count).coerceAtLeast(0))
        val complete = here.flatMapTo(HashSet()) { it.names }
        val drop = (gone + over).filter { d -> d.names.none { it in busy } }.mapTo(LinkedHashSet()) { it.id }
        return Plan(
            // One not complete yet is asked for again: it may have failed.
            fetch = picks.filter { it.id !in complete },
            drop = drop,
            // One that stays for now still has its entry, and is settled when it goes.
            leaveOut = songOut.filterTo(HashSet()) { it in drop },
        )
    }
}
