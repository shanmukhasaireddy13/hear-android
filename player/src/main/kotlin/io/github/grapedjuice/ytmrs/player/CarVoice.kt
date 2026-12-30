package io.github.grapedjuice.ytmrs.player

import android.content.Context
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.InnerTube
import io.github.grapedjuice.ytmrs.innertube.SearchLead
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeoutOrNull

/** What a press or a request plays: [tracks] from the one at [index], or with [radio] that one and its radio. */
internal class CarFound(
    val tracks: List<Track>,
    val index: Int = 0,
    val source: PlaySource? = null,
    val radio: Boolean = false,
    /** The list was asked for and no song in it. */
    val whole: Boolean = false,
) {
    companion object {
        fun withRadio(t: Track) = CarFound(listOf(t), source = PlaySource(SourceKind.Radio, t.title), radio = true)
    }
}

/** Finds what was asked for by voice: "play X", in the car or from the phone's assistant. */
internal class CarVoice(private val context: Context, private val services: YtmServices, private val library: CarLibrary) {
    /** What [r] plays, or null when there is nothing like it. */
    suspend fun find(r: VoiceRequest): CarFound? {
        library.settled()
        if (r.anything) return something()
        own(r)?.let { return it }
        if (services.online.value) {
            try {
                online(r)?.let { return it }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // No answer: what is on the phone may do.
            }
        }
        return onPhone(r)
    }

    /** "Play some music", with no queue to go on with: the liked songs, else the downloads, else what Home starts with. */
    private suspend fun something(): CarFound? = listOf(CarIds.LIKED, CarIds.DOWNLOADS, CarIds.HOME).firstNotNullOfOrNull { list ->
        try {
            library.pressed(CarPlay(list, null, shuffle = true))?.takeIf { it.tracks.isNotEmpty() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    /** One of the listener's own lists, when the request names one: these go before anything on YouTube Music. */
    private suspend fun own(r: VoiceRequest): CarFound? {
        if (r.focus != VoiceFocus.Any && r.focus != VoiceFocus.Playlist) return null
        val name = r.listName
        if ((LIKED_NAMES + context.getString(R.string.car_liked)).any { SpokenNames.same(it, name) }) return library.whole(CarIds.LIKED)
        if ((DOWNLOAD_NAMES + context.getString(R.string.car_downloads)).any { SpokenNames.same(it, name) }) return library.whole(CarIds.DOWNLOADS)
        val account: List<Card> = try {
            library.accountPlaylists(quiet = true)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
        val lists = library.phonePlaylists().map { it.name to CarIds.list(CarIds.LOCAL, it.id) } + account.mapNotNull { c -> nodeOf(c.target)?.let { c.title to it } }
        val at = lists.indexOfFirst { SpokenNames.same(it.first, name) }.takeIf { it >= 0 }
            // Only asked for as a playlist may it be written another way: any words may be a song's.
            ?: if (r.focus == VoiceFocus.Playlist) r.best(lists.map { VoiceChoice(VoiceFocus.Playlist, it.first) }) else null
        return at?.let { library.whole(lists[it].second) }
    }

    private suspend fun online(r: VoiceRequest): CarFound? = when (r.focus) {
        VoiceFocus.Song -> song(r)
        VoiceFocus.Artist -> card(r, InnerTube.Filter.Artists, VoiceFocus.Artist)
        VoiceFocus.Album -> card(r, InnerTube.Filter.Albums, VoiceFocus.Album)
        VoiceFocus.Playlist -> card(r, InnerTube.Filter.Playlists, VoiceFocus.Playlist)
        VoiceFocus.Any -> any(r)
    }

    /**
     * YouTube Music's own answer to [query] (null when it can't be had) and what [ask] finds, asked for at the same
     * time. Either may fail by itself. Once [ask] has found something, the other is waited for only [MORE_MS] longer.
     */
    private suspend fun <T> together(query: String, ask: suspend () -> List<T>): Pair<SearchLead?, Result<List<T>>> = supervisorScope {
        val lead = async { attempt { services.api.searchLead(query) }.getOrNull() }
        val found = attempt { ask() }
        val answer = if (found.getOrNull().isNullOrEmpty()) lead.await() else withTimeoutOrNull(MORE_MS) { lead.await() }
        lead.cancel()
        answer to found
    }

    private suspend fun <T> attempt(ask: suspend () -> T): Result<T> = try {
        Result.success(ask())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    /** The song that was meant, else the Top result or the first one found. */
    private suspend fun song(r: VoiceRequest): CarFound? {
        val (lead, asked) = together(r.query) { services.api.searchSongs(r.query).tracks.filter { library.limits.allows(it) } }
        val top = (lead?.top?.target as? Target.Song)?.track?.takeIf { library.limits.allows(it) }
        val found = asked.getOrElse { if (top == null) throw it else emptyList() }
        val tracks = listOfNotNull(top) + found
        return r.meant(top?.let { choice(it) }, emptyList(), found.map { choice(it) })?.let { CarFound.withRadio(tracks[it]) }
    }

    private suspend fun card(r: VoiceRequest, filter: InnerTube.Filter, kind: VoiceFocus): CarFound? {
        val (lead, asked) = together(r.query) { services.api.searchCards(r.query, filter) }
        val top = lead?.top?.takeIf {
            when (kind) {
                VoiceFocus.Artist -> it.target is Target.Artist
                VoiceFocus.Album -> it.target is Target.Album
                else -> it.target is Target.Playlist
            }
        }
        val ranked = when (kind) {
            VoiceFocus.Artist -> lead?.artists
            VoiceFocus.Album -> lead?.albums
            else -> lead?.playlists
        }.orEmpty()
        // With no playlists of its own choice, the listeners' ones count too.
        val more = if (kind == VoiceFocus.Playlist && ranked.isEmpty()) listeners(r.query, wait = top == null && asked.getOrNull().isNullOrEmpty()) else emptyList()
        val found = asked.getOrElse { if (top == null && ranked.isEmpty() && more.isEmpty()) throw it else emptyList() } + more
        fun choices(l: List<Card>) = l.map { choice(it, kind) }
        val meant = r.meant(top?.let { choice(it, kind) }, choices(ranked), choices(found)) ?: return null
        if (top == null || meant != 0) return open((listOfNotNull(top) + ranked + found)[meant].target)
        attempt { open(top.target) }.getOrNull()?.let { return it }
        // A Top result that doesn't open: what would be picked without it, wherever it is listed.
        val others = ranked.filter { it.target != top.target }
        val rest = found.filter { it.target != top.target }
        return r.meant(null, choices(others), choices(rest))?.let { open((others + rest)[it].target) }
    }

    /** The playlists YouTube Music's listeners made for [query], none when they can't be had. Only [MORE_MS] are spent on them unless they are all there is to [wait] for. */
    private suspend fun listeners(query: String, wait: Boolean): List<Card> {
        suspend fun ask() = attempt { services.api.searchCards(query, InnerTube.Filter.Community) }.getOrNull()
        return (if (wait) ask() else withTimeoutOrNull(MORE_MS) { ask() }).orEmpty().filter { it.target is Target.Playlist }
    }

    private suspend fun any(r: VoiceRequest): CarFound? {
        val all = library.search(r.query)
        val limits = library.limits
        val tracks = all.songs.filter { limits.allows(it) }
        val lists = all.albums.take(5) + (all.playlists + all.community).take(3)
        // An artist's name alone means the artist, so they come first among equals.
        val found: List<Pair<VoiceChoice, Target>> =
            all.artists.take(3).map { choice(it) to it.target } + tracks.map { choice(it) to Target.Song(it) } + lists.map { choice(it) to it.target }
        val top = all.lead?.takeIf { c -> c.target.let { it !is Target.Song || limits.allows(it.track) } }
        // With none meant, the first song.
        suspend fun play(t: Target?): CarFound? = when (t) {
            null -> tracks.firstOrNull()?.let { CarFound.withRadio(it) }
            is Target.Song -> CarFound.withRadio(t.track)
            else -> open(t)
        }
        val meant = r.meant(top?.let { choice(it) }, emptyList(), found.map { it.first })
        if (top == null || meant != 0) return play(meant?.let { found[if (top == null) it else it - 1].second })
        attempt { play(top.target) }.getOrNull()?.let { return it }
        // A Top result that doesn't open: what would be picked without it, wherever it is listed.
        val others = found.filter { it.second != top.target }
        return play(r.best(others.map { it.first })?.let { others[it].second })
    }

    private suspend fun open(t: Target): CarFound? = nodeOf(t)?.let { library.whole(it) }?.takeIf { it.tracks.isNotEmpty() }

    /** The list [t] is. */
    private fun nodeOf(t: Target): String? = when (t) {
        is Target.Album -> CarIds.list(CarIds.ALBUM, t.id)
        is Target.Playlist -> CarIds.list(CarIds.PLAYLIST, t.id.removePrefix("VL"))
        is Target.Artist -> CarIds.list(CarIds.ARTIST, t.id)
        is Target.Song -> null
    }

    /** With no connection: among the downloads, the song meant and the rest after it, or all of an artist or album. */
    private suspend fun onPhone(r: VoiceRequest): CarFound? {
        val all = library.songs(CarIds.DOWNLOADS)
        val tracks = all.tracks.filter { library.limits.allows(it) }
        fun by(name: String) = tracks.filter { t -> t.artists.any { SpokenNames.score(name, it.name) >= SpokenNames.STRONG } }
        fun list(some: List<Track>) = some.takeIf { it.isNotEmpty() }?.let { CarFound(it, source = all.source, whole = true) }
        return when (r.focus) {
            VoiceFocus.Playlist -> null
            VoiceFocus.Artist -> list(by(r.name))
            VoiceFocus.Album -> list(tracks.filter { SpokenNames.score(r.name, it.album?.name.orEmpty(), brackets = true) >= SpokenNames.STRONG })
            VoiceFocus.Song, VoiceFocus.Any -> {
                val at = r.best(tracks.map { choice(it) })
                if (at != null) CarFound(tracks, at, all.source) else if (r.focus == VoiceFocus.Any) list(by(r.name)) else null
            }
        }
    }

    private fun choice(t: Track) = VoiceChoice(VoiceFocus.Song, t.title, t.artists.map { it.name }, t.album?.name.orEmpty())

    private fun choice(c: Card, kind: VoiceFocus) = VoiceChoice(kind, c.title, c.links.map { it.name }.ifEmpty { listOf(c.detail) })

    /** [c] as the kind of thing it opens. */
    private fun choice(c: Card): VoiceChoice = when (val t = c.target) {
        is Target.Song -> choice(t.track)
        is Target.Artist -> choice(c, VoiceFocus.Artist)
        is Target.Album -> choice(c, VoiceFocus.Album)
        is Target.Playlist -> choice(c, VoiceFocus.Playlist)
    }

    private companion object {
        /** How much longer a request that has something to play waits for what may be better. */
        const val MORE_MS = 2_000L

        /** What people call these lists, besides the names the app gives them. */
        val LIKED_NAMES = listOf("liked songs", "liked music", "liked", "likes", "favorites")
        val DOWNLOAD_NAMES = listOf("downloads", "downloaded songs", "downloaded music", "offline music")
    }
}
