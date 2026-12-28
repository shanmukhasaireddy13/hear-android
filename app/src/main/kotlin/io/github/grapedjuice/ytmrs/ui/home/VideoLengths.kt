package io.github.grapedjuice.ytmrs.ui.home

import io.github.grapedjuice.ytmrs.innertube.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** How long Home's videos are: the feed doesn't say, so [ask] is, once for each of them. */
internal class VideoLengths(private val ask: suspend (List<String>) -> List<Track>) {
    private val _known = MutableStateFlow<Map<String, Int>>(emptyMap())

    /** In seconds, by the video's id. */
    val known: StateFlow<Map<String, Int>> = _known.asStateFlow()

    private val asked = HashSet<String>()

    /** Gets those of [ids] that were not asked for before. When it can't, their pictures go without. */
    suspend fun load(ids: List<String>) {
        val new = ids.filter { asked.add(it) }
        if (new.isEmpty()) return
        try {
            val found = ask(new)
            _known.update { known -> known + found.mapNotNull { t -> t.duration?.let { t.id to it } } }
        } catch (e: CancellationException) {
            // The row went away meanwhile: asked for when it comes back.
            asked.removeAll(new.toSet())
            throw e
        } catch (_: Exception) {
            // A nicety, not worth a message.
        }
    }
}
