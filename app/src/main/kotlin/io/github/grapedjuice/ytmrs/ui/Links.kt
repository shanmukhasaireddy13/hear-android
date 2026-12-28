package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.innertube.BrowsePage
import io.github.grapedjuice.ytmrs.innertube.Credit
import io.github.grapedjuice.ytmrs.innertube.InnerTube
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.YtLink
import io.github.grapedjuice.ytmrs.innertube.YtLinks
import io.github.grapedjuice.ytmrs.jam.JamCodes
import io.github.grapedjuice.ytmrs.player.elsewhere.Elsewhere
import io.github.grapedjuice.ytmrs.player.elsewhere.ElsewhereFound
import io.github.grapedjuice.ytmrs.player.elsewhere.ElsewhereLink
import io.github.grapedjuice.ytmrs.player.elsewhere.ElsewhereLinks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A link given to the app: a jam's, one to YouTube Music or YouTube, or one to a song at another music service. */
sealed interface AppLink {
    data class Jam(val code: String) : AppLink
    data class Yt(val link: YtLink) : AppLink
    data class Elsewhere(val link: ElsewhereLink) : AppLink
}

object AppLinks {
    private val WHITESPACE = Regex("\\s+")
    private val EDGE = charArrayOf('<', '>', '(', ')', '"', '\'', ',', '.', '!', ';')

    /** The first link in [text] (a jam's code, or an address of YouTube Music, YouTube or another music service), or null when it holds none. */
    fun parse(text: String): AppLink? = text.split(WHITESPACE).firstNotNullOfOrNull { word ->
        val w = word.trim(*EDGE)
        JamCodes.fromLink(w)?.let { AppLink.Jam(it) } ?: YtLinks.parse(w)?.let { AppLink.Yt(it) } ?: ElsewhereLinks.parse(w)?.let { AppLink.Elsewhere(it) }
    }

    /**
     * Whether an intent's link is still to be acted on: not when the activity is made again from
     * saved state ([restored]), and not when the system replays the intent a task was started
     * with (reopened from Recents), which its [flags] say.
     */
    fun fresh(restored: Boolean, flags: Int): Boolean =
        !restored && flags and android.content.Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0

    /** The page [target] opens. */
    fun route(target: Target): Route? = when (target) {
        is Target.Album -> Route.Album(target.id)
        is Target.Playlist -> Route.Playlist(target.id)
        is Target.Artist -> Route.Artist(target.id)
        is Target.Song -> null
    }
}

/** Asks YouTube Music for what a link stands for, and for a song's credits and related pages. Calls run on the IO pool. */
class Lookup(private val api: InnerTube, private val finder: () -> Elsewhere) {
    /** A song by its id; null when there is no such thing. */
    suspend fun song(id: String): Track? = withContext(Dispatchers.IO) { api.song(id) }

    /** The page an address stands for (an artist's `@handle`, an album's list); null when it is none. */
    suspend fun resolve(url: String): Target? = withContext(Dispatchers.IO) { api.resolveUrl(url) }

    /** What a link to another music service names, on YouTube Music. */
    suspend fun elsewhere(link: ElsewhereLink): ElsewhereFound = withContext(Dispatchers.IO) { finder().find(link) }

    /** A song's credits: empty when it has none (a video or an upload). */
    suspend fun credits(videoId: String): List<Credit> = withContext(Dispatchers.IO) { api.credits(videoId) }

    /** A song's Related page: similar songs, playlists and artists. */
    suspend fun related(videoId: String): BrowsePage = withContext(Dispatchers.IO) { api.related(videoId) }
}
