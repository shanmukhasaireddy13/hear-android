package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.TrackPage
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** One account's LM read, kept across retries. Like the edits, page merges run on Main. */
internal class LikedPages {
    private var token: String? = null
    private var tracks = emptyList<Track>()
    // Count progress by the rows received, even if every new song was just unliked.
    private val seen = HashSet<String>()
    private val edited = HashSet<String>()
    private val consumed = HashSet<String>()

    fun edit(track: Track, on: Boolean): List<Track> {
        edited += track.id
        val rest = tracks.filterNot { it.id == track.id }
        tracks = if (on) listOf(track) + rest else rest
        return tracks
    }

    suspend fun read(
        fetch: suspend (String?) -> Load<TrackPage>,
        preview: (List<Track>) -> Unit,
    ): Load<List<Track>> {
        // The header can report just the first page's size. Follow the actual continuation.
        // Unlike a one-shot playlist, LM publishes progress as it goes. Allow large libraries
        // past the usual 50 continuations, but bound even a server inventing fresh ids forever.
        repeat(MAX_PAGES_PER_READ) {
            val result = fetch(token)
            currentCoroutineContext().ensureActive()
            when (result) {
                is Load.Failed -> return result
                Load.Loading -> error("Expected a page")
                is Load.Ready -> {
                    val page = result.value
                    val next = page.continuation
                    if (next != null && next.isBlank()) return Load.Failed(R.string.error_generic)
                    val fresh = page.tracks.filter { seen.add(it.id) }
                    tracks = tracks + fresh.filterNot { it.id in edited }
                    // As in InnerTube.playlist, keep fresh songs even on a looping token.
                    if (next == null || next == token || next in consumed || (token != null && fresh.isEmpty())) {
                        consumed.clear()
                        seen.clear()
                        edited.clear()
                        return Load.Ready(tracks)
                    }
                    if (tracks.isNotEmpty()) preview(tracks)
                    token?.let { consumed += it }
                    token = next
                }
            }
        }
        // Keep the cursor for a manual retry instead of declaring a capped list complete.
        return Load.Failed(R.string.liked_page_limit)
    }

    companion object {
        const val MAX_PAGES_PER_READ = 500
    }
}
