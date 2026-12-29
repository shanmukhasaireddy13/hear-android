package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.songOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

/**
 * The songs music videos play as: the album recording, when YouTube Music has one. Each is looked
 * up once and kept while the app runs; a lookup that failed is not, so the next play asks again.
 */
class SongVersions(private val find: suspend (video: Track, clean: Boolean) -> Track?) {
    internal constructor(services: YtmServices) : this({ video, clean ->
        val premium = services.api.account?.let { services.resolver.isPremium(it) } ?: false
        services.api.songOf(video, premium, clean)
    })

    /** What a lookup came to: a song, none, or [failed]. */
    private class Found(val song: Track?, val failed: Boolean = false)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val known = object : LinkedHashMap<String, CompletableDeferred<Found>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CompletableDeferred<Found>>?): Boolean = size > KEPT
    }

    /**
     * The song of the music video [video], never an explicit one with [clean]. Null when it has
     * none, or it is not known within [waitMs]: the lookup goes on then, for the next time.
     */
    suspend fun of(video: Track, clean: Boolean, waitMs: Long = WAIT_MS): Track? {
        if (!video.musicVideo) return null
        return withTimeoutOrNull(waitMs) { lookUp(video, clean).await() }?.song
    }

    /** As [of], but a lookup that failed or isn't done within [waitMs] throws: null is only "it has none". */
    suspend fun surely(video: Track, clean: Boolean, waitMs: Long = SURE_WAIT_MS): Track? {
        if (!video.musicVideo) return null
        val found = withTimeoutOrNull(waitMs) { lookUp(video, clean).await() }
        if (found == null || found.failed) throw IOException("the song of ${video.id} could not be looked up")
        return found.song
    }

    private fun lookUp(video: Track, clean: Boolean): CompletableDeferred<Found> {
        val key = "${video.id} $clean"
        return synchronized(known) {
            known[key] ?: CompletableDeferred<Found>().also { d ->
                known[key] = d
                scope.launch {
                    val found = try {
                        Found(find(video, clean))
                    } catch (e: CancellationException) {
                        Found(null, failed = true)
                    } catch (_: Exception) {
                        Found(null, failed = true)
                    }
                    if (found.failed) synchronized(known) { known.remove(key) }
                    d.complete(found)
                }
            }
        }
    }

    private companion object {
        const val KEPT = 500
        const val WAIT_MS = 4_000L

        /** Nothing waits to be heard behind a download, as on the desktop. */
        const val SURE_WAIT_MS = 20_000L
    }
}
