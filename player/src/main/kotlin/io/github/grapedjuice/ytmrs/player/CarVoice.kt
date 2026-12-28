package io.github.grapedjuice.ytmrs.player

import android.content.Context
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.InnerTube
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Track
import kotlinx.coroutines.CancellationException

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
        val lists = library.phonePlaylists().map { it.name to CarIds.list(CarIds.LOCAL, it.id) } + account.mapNotNull { c -> nodeOf(c)?.let { c.title to it } }
        val at = lists.indexOfFirst { SpokenNames.same(it.first, name) }.takeIf { it >= 0 }
            // Only asked for as a playlist may it be written another way: any words may be a song's.
            ?: if (r.focus == VoiceFocus.Playlist) r.best(lists.map { VoiceChoice(VoiceFocus.Playlist, it.first) }) else null
        return at?.let { library.whole(lists[it].second) }
    }

    private suspend fun online(r: VoiceRequest): CarFound? = when (r.focus) {
        VoiceFocus.Song -> song(r, services.api.searchSongs(r.query).tracks.filter { library.limits.allows(it) })
        VoiceFocus.Artist -> card(r, services.api.searchCards(r.query, InnerTube.Filter.Artists), VoiceFocus.Artist)
        VoiceFocus.Album -> card(r, services.api.searchCards(r.query, InnerTube.Filter.Albums), VoiceFocus.Album)
        VoiceFocus.Playlist -> card(r, services.api.searchCards(r.query, InnerTube.Filter.Playlists), VoiceFocus.Playlist)
        VoiceFocus.Any -> {
            val all = library.search(r.query)
            // An artist's name alone means the artist, so they come first among equals.
            val cards = all.artists.take(3).map { it to choice(it, VoiceFocus.Artist) }
            val more = all.albums.take(5).map { it to choice(it, VoiceFocus.Album) } + all.playlists.take(3).map { it to choice(it, VoiceFocus.Playlist) }
            val tracks = all.songs.filter { library.limits.allows(it) }
            val songs = tracks.map { choice(it) }
            val best = r.best(cards.map { it.second } + songs + more.map { it.second })
            when {
                best == null -> tracks.firstOrNull()?.let { CarFound.withRadio(it) }
                best < cards.size -> open(cards[best].first)
                best < cards.size + songs.size -> CarFound.withRadio(tracks[best - cards.size])
                else -> open(more[best - cards.size - songs.size].first)
            }
        }
    }

    /** The song that was meant, else the first one found. */
    private fun song(r: VoiceRequest, found: List<Track>): CarFound? = (r.best(found.map { choice(it) })?.let { found[it] } ?: found.firstOrNull())?.let { CarFound.withRadio(it) }

    private suspend fun card(r: VoiceRequest, found: List<Card>, kind: VoiceFocus): CarFound? =
        (r.best(found.map { choice(it, kind) })?.let { found[it] } ?: found.firstOrNull())?.let { open(it) }

    private suspend fun open(c: Card): CarFound? = nodeOf(c)?.let { library.whole(it) }?.takeIf { it.tracks.isNotEmpty() }

    /** The list a card opens. */
    private fun nodeOf(c: Card): String? = when (val t = c.target) {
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

    private companion object {
        /** What people call these lists, besides the names the app gives them. */
        val LIKED_NAMES = listOf("liked songs", "liked music", "liked", "likes", "favorites")
        val DOWNLOAD_NAMES = listOf("downloads", "downloaded songs", "downloaded music", "offline music")
    }
}
