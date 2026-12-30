package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.Thumb
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.coverUrl
import io.github.grapedjuice.ytmrs.player.DownloadStatus
import io.github.grapedjuice.ytmrs.player.PlaybackPrefs
import kotlinx.coroutines.launch

/** Downloads of more songs than this ask first. */
const val BIG_DOWNLOAD = 100

/**
 * Downloads [tracks], as part of the album or playlist [listId] when given; [about] is that
 * list's card, and [tracks] then all of it, for its record. More than
 * [BIG_DOWNLOAD] songs ask first. Uploads download only signed in (only the account plays
 * them): signed out they are left out, and a toast says why.
 */
fun Ui.download(tracks: List<Track>, listId: String? = null, name: String? = null, about: Card? = null) {
    val states = offline.states.value
    val signedIn = library.signedIn
    val wanted = tracks.filter { states[it.id]?.status != DownloadStatus.Done }.distinctBy { it.id }
    val todo = wanted.filter { signedIn || !it.uploaded }
    if (todo.size < wanted.size) toast(string(R.string.upload_download_needs_sign_in))
    // A list with no songs has nothing to show later.
    val record = about?.takeIf { tracks.isNotEmpty() }?.asDownloadedList(tracks)
    // With every song on the phone already, the list itself is still noted.
    if (wanted.isEmpty()) {
        offline.own(tracks)
        record?.let(offline.lists::put)
    }
    if (todo.isEmpty()) return
    val go = {
        offline.own(tracks)
        offline.download(todo, listId)
        record?.let(offline.lists::put)
        // Off Wi-Fi with Wi-Fi only on (or on a network without internet) they wait: say so.
        val waiting = when (io.github.grapedjuice.ytmrs.player.Offline.waitingText(offline.notMet.value)) {
            null -> null
            io.github.grapedjuice.ytmrs.player.R.string.download_waiting_wifi -> R.plurals.toast_download_waiting_wifi
            else -> R.plurals.toast_download_waiting_network
        }
        toast(plural(waiting ?: R.plurals.toast_downloading, todo.size, todo.size))
    }
    if (todo.size <= BIG_DOWNLOAD) {
        go()
        return
    }
    // About 3.5 MB a song (four minutes of 128 kbps AAC).
    val size = android.text.format.Formatter.formatShortFileSize(context, todo.size * 3_500_000L)
    ask(ConfirmAsk(plural(R.plurals.download_n_songs_title, todo.size, todo.size), string(R.string.download_large_body, size), string(R.string.download)) { go() })
}

/**
 * Puts the covers of [tracks] in the image cache, so a downloaded song shows its cover
 * offline: the one the player shows, a tile's and the one a song row shows.
 */
internal fun Ui.keepCovers(tracks: List<Track>) {
    keepImages(tracks.flatMap { listOfNotNull(coverUrl(it.thumbs, 1200), coverUrl(it.thumbs, 544), coverUrl(it.thumbs, 256)) }.distinct())
}

/** The same for a downloaded list's cover, at the sizes its card and its page use. */
internal fun Ui.keepListCover(thumbs: List<Thumb>) =
    keepImages(listOfNotNull(coverUrl(thumbs, 1200), coverUrl(thumbs, 544), coverUrl(thumbs, 256)).distinct())

private fun Ui.keepImages(urls: List<String>) {
    if (urls.isEmpty()) return
    val loader = coil3.SingletonImageLoader.get(context)
    scope.launch(kotlinx.coroutines.Dispatchers.IO) {
        for (url in urls) {
            val request = coil3.request.ImageRequest.Builder(context).data(url)
                .memoryCachePolicy(coil3.request.CachePolicy.DISABLED).build()
            loader.execute(request)
        }
    }
}

/** Downloads every song of a list, fetched first by [all] (a playlist's beyond what is loaded). */
fun Ui.downloadAll(listId: String?, about: Card? = null, all: suspend () -> List<Track>?) {
    scope.launch {
        val tracks = all()
        if (tracks == null) toast(string(R.string.error_generic)) else download(tracks, listId, about = about)
    }
}

/** Turns Smart downloads off; with songs it downloaded here, asks first whether they go or stay. */
internal fun Ui.stopSmartDownloads(prefs: PlaybackPrefs) {
    fun stop(keep: Boolean) {
        prefs.setSmartDownloads(false)
        offline.endSmart(keep)
    }
    val n = offline.index.entries.value.count { it.auto && it.size > 0 }
    if (n == 0) return stop(keep = true)
    ask(
        ConfirmAsk(
            string(R.string.smart_downloads_off_title), plural(R.plurals.smart_downloads_off_body, n, n), string(R.string.smart_downloads_delete),
            other = string(R.string.smart_downloads_keep) to { stop(keep = true) },
        ) {
            stop(keep = false)
            toast(string(R.string.toast_downloads_removed))
        },
    )
}

/** Takes [track] off the phone (or stops its download). */
fun Ui.removeDownload(track: Track) {
    val done = offline.states.value[track.id]?.status == DownloadStatus.Done
    offline.remove(listOf(track.id))
    toast(string(if (done) R.string.toast_download_removed else R.string.toast_download_canceled))
}

/** Asks, then takes [ids] off the phone; [body] says which songs they are. */
fun Ui.removeDownloads(ids: kotlin.collections.Collection<String>, body: String) {
    if (ids.isEmpty()) return
    ask(ConfirmAsk(string(R.string.remove_downloads_title), body, string(R.string.remove_downloads)) {
        offline.remove(ids)
        toast(string(R.string.toast_download_removed))
    })
}

/** Stops the downloads of [ids] not finished yet; finished ones stay. */
fun Ui.cancelDownloads(ids: kotlin.collections.Collection<String>) {
    offline.cancel(ids)
    toast(string(R.string.toast_download_canceled))
}
