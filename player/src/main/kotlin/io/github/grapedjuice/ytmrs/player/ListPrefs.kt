package io.github.grapedjuice.ytmrs.player

import android.content.Context
import androidx.core.content.edit
import io.github.grapedjuice.ytmrs.innertube.Track
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What lists leave out or dim, and what a music video in them plays as. */
class ListPrefs(context: Context) {
    private val app = context.applicationContext
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + disk)
    private val prefs by lazy { app.getSharedPreferences("lists", Context.MODE_PRIVATE) }

    /** Done once the switches are read. */
    val loaded = CompletableDeferred<Unit>()

    /** One on/off choice, saved under [key]. */
    inner class Switch internal constructor(private val key: String, private val default: Boolean) {
        private val flow = MutableStateFlow(default)
        val on: StateFlow<Boolean> = flow.asStateFlow()

        fun set(on: Boolean) {
            if (flow.value == on) return
            flow.value = on
            scope.launch { prefs.edit { putBoolean(key, on) } }
        }

        internal fun read() {
            // Changed before it was read: that stands.
            flow.compareAndSet(default, prefs.getBoolean(key, default))
        }
    }

    /** Music videos and other videos are left out of lists. */
    val hideVideos = Switch("hide_videos", false)

    /** Home has no row of songs heard in Shorts. */
    val hideShorts = Switch("hide_shorts", false)

    /** Disliked songs are dimmed in lists. */
    val dimDisliked = Switch("dim_disliked", false)

    /** An official music video plays as its song ([SongVersions]). */
    val playSongs = Switch("play_songs", true)

    /** [t] is one that radio, autoplay and Smart shuffle don't add. */
    fun leavesOut(t: Track): Boolean = hideVideos.on.value && isVideo(t)

    init {
        scope.launch {
            for (s in listOf(hideVideos, hideShorts, dimDisliked, playSongs)) s.read()
            loaded.complete(Unit)
        }
    }

    /** Has what was changed on the disk before it returns. False when it could not be saved. */
    internal suspend fun flush(): Boolean = withContext(disk) { prefs.edit().commit() }

    companion object {
        /** Any kind of video, not a song. One of the account's own uploads always is a song. */
        fun isVideo(t: Track): Boolean = t.video && !t.uploaded
    }
}
