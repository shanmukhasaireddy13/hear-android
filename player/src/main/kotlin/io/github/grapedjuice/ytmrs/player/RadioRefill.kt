package io.github.grapedjuice.ytmrs.player

import android.os.Handler
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import io.github.grapedjuice.ytmrs.innertube.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Which of a radio's songs autoplay adds, and when it needs more. */
internal object RadioRules {
    /** With this many songs or fewer still to come, more are fetched. */
    const val LOW = 3

    /**
     * The [radio]'s songs that are new here, in its order: none that is in the queue already or
     * was heard in it ([known], by id), none twice, and none that is [barred] (an artist the
     * person doesn't want, a hidden song, a video).
     */
    fun fresh(radio: List<Track>, known: Set<String>, barred: (Track) -> Boolean): List<Track> {
        val seen = HashSet(known)
        return radio.filter { seen.add(it.id) && !barred(it) }
    }

    /** Whether the queue wants more songs: autoplay is on and adds to it already, and it is about to run out. */
    fun wants(autoplay: Boolean, repeat: Boolean, guest: Boolean, toCome: Int, lastIsAuto: Boolean): Boolean =
        autoplay && !repeat && !guest && lastIsAuto && toCome <= LOW
}

/**
 * Keeps autoplay going: when its songs are about to run out, the radio of the last one is added
 * after them, leaving out what is in the queue or was heard in it. A radio starts out near its
 * song and drifts on from there, as it does in YouTube Music.
 */
@OptIn(UnstableApi::class)
internal class RadioRefill(private val services: YtmServices, private val main: Handler, private val heard: () -> Set<String>) : PlaybackPart, Player.Listener {
    private lateinit var player: SwapPlayer
    private lateinit var scope: CoroutineScope
    private var job: Job? = null

    /** The last song whose radio was asked for: it is not asked for twice in a row, whatever came of it. */
    private var asked: String? = null

    override fun attach(player: SwapPlayer, scope: CoroutineScope) {
        this.player = player
        this.scope = scope
        player.addListener(this)
    }

    override fun detach() = player.removeListener(this)

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        // Another queue was put in: what was asked for is not wanted any more.
        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) {
            job?.cancel()
            asked = null
        }
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_IS_PLAYING_CHANGED)) look()
    }

    private fun wants(): Boolean {
        val count = player.mediaItemCount
        if (count == 0) return false
        return RadioRules.wants(
            services.queueSettings.autoplay.value, player.repeatMode != Player.REPEAT_MODE_OFF, services.jam.guest,
            toCome(), player.getMediaItemAt(count - 1).origin == Origin.Auto,
        )
    }

    /** Songs still to come in play order, counted only as far as it matters. */
    private fun toCome(): Int {
        val timeline = player.currentTimeline
        var i = player.currentMediaItemIndex
        var n = 0
        while (n <= RadioRules.LOW) {
            i = timeline.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, player.shuffleModeEnabled)
            if (i == C.INDEX_UNSET) break
            n++
        }
        return n
    }

    private fun look() {
        if (!player.isPlaying || job?.isActive == true || !wants()) return
        val seed = player.getMediaItemAt(player.mediaItemCount - 1).mediaId
        if (seed == asked) return
        asked = seed
        job = scope.launch {
            val radio = try {
                services.api.radio(seed)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "no more radio: ${e.javaClass.simpleName}")
                // Offline maybe: the next song asks again.
                main.post { if (asked == seed) asked = null }
                return@launch
            }
            main.post {
                val count = player.mediaItemCount
                // The queue is still the one this was asked for, and still wants it.
                if (count == 0 || !player.getMediaItemAt(count - 1).goesBy(seed) || !wants()) return@post
                val banned = services.queueSettings.banned.value
                val clean = services.playbackPrefs.hideExplicit.value
                val hidden = services.hidden.state.value
                val known = (0 until count).flatMapTo(HashSet(heard())) { i -> player.getMediaItemAt(i).let { listOf(it.mediaId, it.listedId) } }
                val more = RadioRules.fresh(radio, known) { it.isBannedBy(banned) || hidden.hides(it) || services.lists.leavesOut(it) || (clean && it.explicit) }
                player.addMediaItems(more.map { it.toMediaItem(origin = Origin.Auto) })
                if (BuildConfig.DEBUG) Log.d(TAG, "autoplay goes on with ${more.size} of ${radio.size} songs")
            }
        }
    }

    private companion object {
        const val TAG = "aeri"
    }
}
