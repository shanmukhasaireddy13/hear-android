package io.github.grapedjuice.ytmrs

import io.github.grapedjuice.ytmrs.innertube.CoverSong
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.episode
import io.github.grapedjuice.ytmrs.ui.ShownClip
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File

/** The song that plays, and the address of the cover it shows. */
internal data class ClipSong(val track: Track, val artwork: String?)

/** Whether covers may move at all, and whether their clips are only downloaded over Wi-Fi. */
internal data class ClipRules(val allowed: Boolean, val wifiOnly: Boolean)

/**
 * What a clip for [track] is looked up by, or null when there is none to look for: uploads and
 * episodes have none, nor has a video without an album. A song's album may still be missing.
 */
internal fun clipFor(track: Track): CoverSong? {
    val artist = track.artists.firstOrNull()?.name
    val album = track.album?.name?.takeIf { it.isNotBlank() }
    if (track.uploaded || track.episode || track.title.isBlank() || artist.isNullOrBlank()) return null
    if (track.video && album == null) return null
    return CoverSong(track.id, track.title, artist, album)
}

/**
 * The clip that plays in place of the playing song's cover. It is only looked for while Now Playing
 * is open, and stays until a song with another cover plays: it is there when Now Playing opens again,
 * and goes on through the songs of an album.
 */
class CoverClips internal constructor(
    /** A song's clip that is on the phone already. */
    private val kept: suspend (song: CoverSong, side: Int) -> File?,
    /** The address of a song's clip. */
    private val find: suspend (song: CoverSong) -> String?,
    /** Downloads the clip at an address. */
    private val load: suspend (url: String, side: Int) -> File?,
    /** The name of the album a song is on, for the lists that leave it out. */
    private val album: suspend (id: String) -> String?,
    private val metered: () -> Boolean,
    /** Where the clips are kept, and the list of what was found. */
    private val folder: () -> File,
    /** How long a song has to stay before anyone is asked: skipping through songs asks for none of them. */
    private val settleMs: Long = 600,
) {
    private val _shown = MutableStateFlow<ShownClip?>(null)

    /** The clip to show, or null for the cover as it is. */
    val shown: StateFlow<ShownClip?> = _shown.asStateFlow()

    /** The song [shown] is of, with its album as far as it is known. */
    private var shownFor: CoverSong? = null

    /** The albums asked for lately by song id, null for a song that has none. */
    private val albums = object : LinkedHashMap<String, String?>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String?>?): Boolean = size > ALBUMS
    }

    private data class Wanted(val song: CoverSong?, val artwork: String?, val rules: ClipRules, val open: Boolean, val network: Int)

    /**
     * Keeps [shown] right until it is cancelled. [open] is whether Now Playing is, [side] the cover's
     * width in px (0 until it is known), and [network] changes when a network comes: what failed or
     * waited for Wi-Fi is tried again.
     */
    internal suspend fun follow(song: Flow<ClipSong?>, rules: Flow<ClipRules>, open: Flow<Boolean>, side: Flow<Int>, network: Flow<Int>) {
        combine(song, rules, open, network) { s, r, o, n -> Wanted(s?.let { clipFor(it.track) }, s?.artwork, r, o, n) }
            .distinctUntilChanged()
            .collectLatest { show(it, side) }
    }

    private suspend fun show(wanted: Wanted, side: Flow<Int>) {
        val song = wanted.song
        val now = _shown.value
        if (now != null) {
            if (song != null && wanted.rules.allowed && goesOn(now, song, wanted.artwork)) {
                if (song.album != null) shownFor = song
                if (now.artwork != wanted.artwork) _shown.value = now.copy(artwork = wanted.artwork)
                // Clearing it in Settings › Storage takes the file away.
                if (!wanted.open || withContext(Dispatchers.IO) { now.file.isFile }) return
            }
            _shown.value = null
        }
        if (song == null || !wanted.rules.allowed || !wanted.open) return
        val file = try {
            delay(settleMs)
            clip(song, wanted.rules.wifiOnly, side.first { it > 0 }.coerceAtMost(MAX_SIDE))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The cover stays as it is.
            null
        } ?: return
        currentCoroutineContext().ensureActive()
        shownFor = if (song.album != null) song else song.copy(album = albums[song.id])
        _shown.value = ShownClip(wanted.artwork, file)
    }

    /** Whether the clip [now] shown is also [song]'s: the same song, or one of the same album with the same cover. */
    private fun goesOn(now: ShownClip, song: CoverSong, artwork: String?): Boolean {
        val of = shownFor ?: return false
        if (song.id == of.id) return true
        return song.album != null && song.album == of.album && song.artist == of.artist && artwork != null && artwork == now.artwork
    }

    private suspend fun clip(song: CoverSong, wifiOnly: Boolean, side: Int): File? {
        kept(song, side)?.let { return it }
        if (wifiOnly && metered()) return null
        val whole = if (song.album != null) song else song.copy(album = albumOf(song.id) ?: return null)
        // The album may have come too late, for a song that is over.
        currentCoroutineContext().ensureActive()
        val url = find(whole) ?: return null
        // A Wi-Fi can be set to metered while it is in use.
        if (wifiOnly && metered()) return null
        return load(url, side)
    }

    private suspend fun albumOf(id: String): String? {
        if (id in albums) return albums[id]
        return album(id)?.takeIf { it.isNotBlank() }.also { albums[id] = it }
    }

    /** How much room the clips take, with the list of what was found. */
    suspend fun bytes(): Long = withContext(Dispatchers.IO) { folder().walk().filter { it.isFile }.sumOf { it.length() } }

    /** Deletes the clips and the list of what was found; the folders stay. A clip that plays ends within a lap, and its cover is still again. */
    suspend fun clear() {
        withContext(Dispatchers.IO) { folder().walk().filter { it.isFile }.toList().forEach { it.delete() } }
    }

    internal companion object {
        /**
         * The widest clip asked for, in px. Stretched to a phone's cover it still looks fine in motion,
         * and it is about 7 MB, where one of 1080 is three times that.
         */
        const val MAX_SIDE = 768

        private const val ALBUMS = 50
    }
}
