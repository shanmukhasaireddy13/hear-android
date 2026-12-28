package io.github.grapedjuice.ytmrs.ui.home

import io.github.grapedjuice.ytmrs.innertube.ArtistPage
import io.github.grapedjuice.ytmrs.innertube.ArtistShelfKind
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.episode
import io.github.grapedjuice.ytmrs.player.ArtistNames
import io.github.grapedjuice.ytmrs.player.Play
import io.github.grapedjuice.ytmrs.player.YtmServices
import io.github.grapedjuice.ytmrs.ui.ContentFilter
import io.github.grapedjuice.ytmrs.ui.listKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/** The rows Home makes by itself from what was played on this phone. */
internal data class Own(
    /** Songs heard a lot some time ago and hardly since, the most heard first. */
    val forgotten: List<Track> = emptyList(),
    /** What there is by the artists heard lately that was not played yet. */
    val artists: List<Card> = emptyList(),
    /** The history was looked at. */
    val ready: Boolean = false,
) {
    /** Without what [f] leaves out or dims. */
    fun by(f: ContentFilter): Own = copy(forgotten = f.tracks(forgotten).filterNot(f::dims), artists = artists.filter { f.offers(it) && (it.target as? Target.Song)?.let { s -> f.dims(s.track) } != true })
}

internal class OwnRows(private val services: YtmServices) {
    private val _own = MutableStateFlow(Own())
    val own: StateFlow<Own> = _own.asStateFlow()

    /** The artists asked about last, and when. */
    private var asked: List<String> = emptyList()
    private var askedAt = 0L

    /** Looks at the history again; the artists' pages are asked for a few times a day at most. */
    suspend fun refresh() {
        val plays = services.listening.plays()
        val now = System.currentTimeMillis()
        val forgotten = withContext(Dispatchers.Default) { OwnRules.forgotten(plays, now) }
        _own.update { it.copy(forgotten = forgotten, ready = true) }
        val hidden = services.hidden.state.value
        val artists = withContext(Dispatchers.Default) { OwnRules.artists(plays, now) { hidden.artist(it) } }
        val ids = artists.mapNotNull { it.id }
        if (ids.isEmpty()) {
            _own.update { it.copy(artists = emptyList()) }
            return
        }
        if ((ids == asked && now - askedAt in 0 until AGAIN_MS) || !services.online.value) return
        val pages = coroutineScope { ids.map { id -> async(Dispatchers.IO) { page(id) } }.awaitAll() }.filterNotNull()
        if (pages.isEmpty()) return
        asked = ids
        askedAt = now
        val cards = withContext(Dispatchers.Default) { OwnRules.fromArtists(pages, plays.mapTo(HashSet()) { it.song.id }) }
        _own.update { it.copy(artists = cards) }
    }

    private suspend fun page(id: String): ArtistPage? = try {
        services.api.artist(id)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private companion object {
        const val AGAIN_MS = 6 * 3_600_000L
    }
}

/** How the rows are picked from the plays. */
internal object OwnRules {
    private const val DAY_MS = 86_400_000L

    /** What was not heard for this long can be forgotten. */
    private const val AWAY_MS = 30 * DAY_MS

    /** How far back an artist counts as heard lately. */
    private const val LATELY_MS = 60 * DAY_MS

    /** Counted plays that make a favorite, and an artist one of yours. */
    private const val FAVORITE = 3

    /** The artists the day's few are picked from. */
    private const val POOL = 10

    /**
     * Songs played at least three times before the last 30 days and hardly in them: under a
     * fifth of the time they were heard for before. The most heard first.
     */
    fun forgotten(plays: List<Play>, now: Long, max: Int = 100): List<Track> {
        class Sum(var song: Track, var before: Long = 0, var since: Long = 0, var times: Int = 0)
        val sums = LinkedHashMap<String, Sum>()
        for (p in plays) {
            // An episode is heard once, and none is missed for it.
            if (p.song.episode) continue
            val s = sums.getOrPut(p.song.id) { Sum(p.song) }
            s.song = p.song
            if (p.startedMs < now - AWAY_MS) {
                s.before += p.heardMs
                if (p.counts) s.times++
            } else {
                s.since += p.heardMs
            }
        }
        return sums.values.filter { it.times >= FAVORITE && it.since * 5 < it.before }.sortedByDescending { it.before }.take(max).map { it.song }
    }

    /**
     * [take] of the artists played most in the last 60 days, other ones each day while there are
     * more. Only those with a channel, and none that is [hidden].
     */
    fun artists(plays: List<Play>, now: Long, take: Int = 5, hidden: (String) -> Boolean): List<Link> {
        val lately = plays.filter { it.counts && it.startedMs > now - LATELY_MS }
        val names = ArtistNames(lately)
        val times = LinkedHashMap<String, Int>()
        val links = HashMap<String, Link>()
        for (p in lately) {
            val l = names.link(p.song.artists.firstOrNull() ?: continue)
            val id = l.id?.takeIf { it.startsWith("UC") && !hidden(it) } ?: continue
            times[id] = (times[id] ?: 0) + 1
            links[id] = l
        }
        val top = times.entries.filter { it.value >= FAVORITE }.sortedByDescending { it.value }.take(POOL).map { links.getValue(it.key) }
        if (top.size <= take) return top
        val from = Math.floorMod(Math.floorDiv(now, DAY_MS), top.size.toLong()).toInt()
        return List(take) { top[(from + it) % top.size] }
    }

    /** From each artist in turn: songs of theirs not in [heard], and their newest albums and singles. */
    fun fromArtists(pages: List<ArtistPage>, heard: Set<String>, max: Int = 24): List<Card> {
        val each = pages.map { p ->
            val by = listOf(Link(p.name, p.id))
            val songs = p.topSongs.filter { it.id !in heard }.map { it.asCard() }
            val albums = p.shelf(ArtistShelfKind.Albums)?.cards.orEmpty().map { it.copy(detail = p.name, links = by) }
            val singles = p.shelf(ArtistShelfKind.Singles)?.cards.orEmpty().map { it.copy(detail = p.name, links = by) }
            listOfNotNull(songs.getOrNull(0), albums.getOrNull(0), songs.getOrNull(1), singles.getOrNull(0), songs.getOrNull(2), albums.getOrNull(1))
        }
        val turns = each.maxOfOrNull { it.size } ?: 0
        return (0 until turns).flatMap { i -> each.mapNotNull { it.getOrNull(i) } }.distinctBy { it.target.listKey }.take(max)
    }
}
