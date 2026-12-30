package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.show
import io.github.grapedjuice.ytmrs.player.Downloaded
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** What came of getting a song's lyrics. */
internal enum class LyricsGot {
    /** Nobody had to be asked. */
    Kept,

    /** Every source answered, if only that it has none. */
    Whole,

    /** A source did not answer. What the others had is kept meanwhile. */
    Partly,
}

/** The songs of [downloads] to get lyrics for on this network: those of Smart downloads wait for Wi-Fi ([smartHeld]) in this too. */
internal fun mayAskLyrics(downloads: List<Downloaded>, smartHeld: Boolean): List<Downloaded> =
    if (smartHeld) downloads.filter { !it.auto } else downloads

/**
 * Gets the lyrics of downloaded songs along, to have them with no network. The lyrics services are
 * gone easy on: songs are asked for one after the other and only those downloaded lately, not
 * everything on the phone. One a source failed for is tried again later, a few times at most, and
 * when it fails for several in a row nobody is asked for a while.
 */
internal class LyricsForDownloads(
    private val downloads: StateFlow<List<Downloaded>>,
    /** Whether downloads may run now: there is a network, and it is Wi-Fi when they wait for that. */
    private val allowed: StateFlow<Boolean>,
    private val look: suspend (Track) -> LyricsGot,
    private val gapMs: Long = 2_000,
    private val pauseMs: Long = 15 * 60_000,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** How often each song was tried, by the id its lyrics are kept under. */
    private val tries = HashMap<String, Int>()

    /** Goes on for as long as the app runs. */
    suspend fun run() {
        var failed = 0
        while (true) {
            allowed.first { it }
            val song = next(downloads.first { next(it) != null }) ?: continue
            if (song.id in tries) {
                // Only songs that failed are left. A new download doesn't wait for them.
                val new = withTimeoutOrNull(pauseMs) { downloads.first { l -> next(l)?.let { it.id !in tries } == true } }
                if (new != null || !allowed.value) continue
            }
            when (look(song)) {
                LyricsGot.Kept -> tries[song.id] = TRIES
                LyricsGot.Whole -> {
                    tries[song.id] = TRIES
                    failed = 0
                    delay(gapMs)
                }
                LyricsGot.Partly -> {
                    // The network went meanwhile: that try doesn't count.
                    if (!allowed.value) continue
                    tries[song.id] = (tries[song.id] ?: 0) + 1
                    failed++
                    delay(if (failed % IN_A_ROW == 0) pauseMs else gapMs)
                }
            }
        }
    }

    /**
     * The song of [l] to get lyrics for next, the least tried first; null when there is none. A music
     * video kept as its song plays as that, so the lyrics are the song's. No podcast episodes, and no
     * uploads: what people call their own files stays on the phone.
     */
    private fun next(l: List<Downloaded>): Track? = l
        .filter { it.size > 0 && now() - it.at < LATELY_MS }
        .map { it.song ?: it.track }
        .filter { !it.uploaded && it.show == null && (tries[it.id] ?: 0) < TRIES }
        .minByOrNull { tries[it.id] ?: 0 }

    companion object {
        /** How long after its download a song's lyrics are still fetched (the app was closed, there was no network). */
        const val LATELY_MS = 3 * 24 * 60 * 60_000L

        /** How often a song is tried while the app runs. */
        const val TRIES = 3

        /** After this many songs in a row that a source failed for, nobody is asked for a while. */
        const val IN_A_ROW = 3
    }
}
