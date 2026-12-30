package io.github.grapedjuice.ytmrs.player

import android.os.Handler
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The queue's own rules: shuffling keeps the person's added songs next; with autoplay off,
 * playback stops where the autoplay songs begin; the sleep timer hears about songs ending.
 */
@OptIn(UnstableApi::class)
internal class QueueRules(private val services: YtmServices, private val main: Handler) : PlaybackPart, Player.Listener {
    private lateinit var player: SwapPlayer
    private lateinit var scope: CoroutineScope

    /** Songs (by id) that started playing in the queue as it is: "Shuffle only unplayed album tracks" leaves them behind. */
    private val played = HashSet<String>()

    /** The same, for autoplay to leave out. */
    val heardIds: Set<String> get() = played

    /** Smart shuffle's fetch of songs to mix in. */
    private var mixJob: Job? = null

    /** The last batch of a list's rest ([PlayerController.addRest]) seen to. */
    private var lastRest = 0

    override fun attach(player: SwapPlayer, scope: CoroutineScope) {
        this.player = player
        this.scope = scope
        player.addListener(this)
        // Smart shuffle switched on mixes into the queue as it is; off, its songs still to come go.
        scope.launch {
            // Once the saved setting is read: until then it only looks off.
            services.playbackPrefs.loaded.await()
            services.playbackPrefs.smartShuffle.collect { on -> main.post { if (on) smartMix(player) else dropMixed(player) } }
        }
    }

    override fun detach() = player.removeListener(this)

    /** A new queue: nothing in it has played yet. */
    fun newQueue() {
        mixJob?.cancel()
        played.clear()
    }

    /** The song [id] started playing. */
    fun heard(id: String) {
        played += id
    }

    override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
        if (!shuffleModeEnabled) {
            dropMixed(player)
            return logOrder(player, "in order")
        }
        if (player.mediaItemCount == 0) return
        val count = player.mediaItemCount
        val current = player.currentMediaItemIndex
        val added = (current + 1 until count).takeWhile { player.getMediaItemAt(it).origin == Origin.User }
        val unplayedOnly = unplayedOnly()
        val heard = if (unplayedOnly) heardPlaces() else emptySet()
        player.setShuffleOrder(QueueShuffleOrder(ShuffleRules.order(count, current, added, heard, unplayedOnly)))
        logOrder(player, if (unplayedOnly) "shuffled, unplayed only, heard ${heard.sorted()}" else "shuffled")
        smartMix(player)
    }

    /** During an album, with the setting on, only tracks not heard yet in this queue are shuffled. */
    private fun unplayedOnly(): Boolean = services.playbackPrefs.shuffleUnplayedAlbums.value &&
        services.queueSettings.source.value?.kind == SourceKind.Album && !services.jam.active

    /** The places in the queue of the songs heard in it. */
    private fun heardPlaces(): Set<Int> = (0 until player.mediaItemCount).filterTo(HashSet()) { player.getMediaItemAt(it).mediaId in played }

    override fun onTimelineChanged(timeline: Timeline, reason: Int) {
        if (reason != Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) return
        val batch = (0 until player.mediaItemCount).maxOfOrNull { player.getMediaItemAt(it).restBatch } ?: 0
        if (batch <= lastRest) return
        lastRest = batch
        if (player.shuffleModeEnabled) mixRest(batch)
    }

    /**
     * The rest of a list came in while shuffling. The player puts a batch added at the end after
     * all it had, so the songs there first would still all play first: what is to come is
     * shuffled again over old and new, behind the person's added songs and ahead of autoplay's.
     */
    private fun mixRest(batch: Int) {
        // Smart shuffle's songs still to come go, to be mixed in afresh among all of them.
        if (!services.jam.active) dropMixed(player)
        val q = PlayerQueue(player)
        // What was there before is read without the new songs: the player may have put them anywhere.
        fun old(i: Int) = player.getMediaItemAt(i).restBatch != batch
        val before = QueuePlan.played(q, q.size).filter(::old)
        val upcoming = QueuePlan.upcoming(q).filter(::old)
        val added = upcoming.takeWhile { q.origin(it) == Origin.User }
        val autoplay = upcoming.filter { q.origin(it) == Origin.Auto }
        val heard = if (unplayedOnly()) heardPlaces() else emptySet()
        player.setShuffleOrder(QueueShuffleOrder(ShuffleRules.withRest(q.size, q.currentIndex, before, added, heard, autoplay)))
        logOrder(player, "rest of the list mixed in")
        smartMix(player)
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || mediaItem == null) return
        if (mediaItem.origin == Origin.Auto && !services.queueSettings.autoplay.value) player.pause()
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) services.sleepTimer.songEnded()
    }

    /**
     * Smart shuffle: while shuffling, songs like the one playing are mixed into what is still
     * to come, one after every three ([ShuffleRules.mixSlots]). Not in a jam.
     */
    @OptIn(UnstableApi::class)
    private fun smartMix(player: SwapPlayer) {
        mixJob?.cancel()
        if (!mixable(player)) return
        // Episodes keep to themselves.
        val seed = player.currentMediaItem?.takeUnless { it.episode }?.mediaId ?: return
        mixJob = scope.launch {
            val tracks = try {
                services.api.radio(seed)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "nothing to mix in for $seed: ${PlaybackServiceLog.redact(e.toString())}")
                return@launch
            }
            main.post {
                // Still shuffling the queue this was asked for.
                if (!mixable(player)) return@post
                if (player.currentMediaItem?.mediaId != seed) return@post
                val banned = services.queueSettings.banned.value
                val clean = services.playbackPrefs.hideExplicit.value
                val hidden = services.hidden.state.value
                val queued = (0 until player.mediaItemCount).mapTo(HashSet()) { player.getMediaItemAt(it).mediaId }
                val fresh = ShuffleRules.mixable(tracks, { it.id }, queued) { it.isBannedBy(banned) || hidden.hides(it) || services.lists.leavesOut(it) || (clean && it.explicit) }
                val slots = ShuffleRules.mixSlots(upcoming(player).size, fresh.size)
                slots.forEachIndexed { k, after ->
                    // The song it follows in the play order: the queue's own `after`-th, past the k mixed in so far.
                    val before = upcoming(player).getOrNull(after + k - 1) ?: return@forEachIndexed
                    // Put right behind it in the list, which the shuffle order plays right after it.
                    player.addMediaItem(before + 1, fresh[k].toMediaItem(origin = Origin.Context).withMixed(true))
                }
                if (slots.isNotEmpty()) Log.i(TAG, "smart shuffle mixed in ${slots.size} songs")
                logOrder(player, "mixed")
            }
        }
    }

    /**
     * Whether Smart shuffle has something to do: on, shuffling, and nothing mixed into what is
     * to come already (a queue put back at launch keeps its own). Not in a jam, whose queue is
     * everyone's.
     */
    private fun mixable(player: SwapPlayer): Boolean =
        services.playbackPrefs.smartShuffle.value && player.shuffleModeEnabled && !services.jam.active &&
            upcoming(player).none { player.getMediaItemAt(it).mixed }

    /** The list indices of the songs still to come, in the order they will play. */
    @OptIn(UnstableApi::class)
    private fun upcoming(player: SwapPlayer): List<Int> {
        val timeline = player.currentTimeline
        val out = ArrayList<Int>()
        if (timeline.isEmpty) return out
        var i = timeline.getNextWindowIndex(player.currentMediaItemIndex, Player.REPEAT_MODE_OFF, player.shuffleModeEnabled)
        while (i != C.INDEX_UNSET && out.size < timeline.windowCount) {
            out += i
            i = timeline.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, player.shuffleModeEnabled)
        }
        return out
    }

    /** Debug builds say what plays next after a shuffle: each song's place in the list, a mixed-in one starred. */
    private fun logOrder(player: SwapPlayer, why: String) {
        if (!BuildConfig.DEBUG) return
        val order = upcoming(player).joinToString(" ") { if (player.getMediaItemAt(it).mixed) "$it*" else "$it" }
        Log.d(TAG, "play order ($why): at ${player.currentMediaItemIndex}, then $order")
    }

    /** Smart shuffle's songs go again once shuffle (or the setting) is switched off: all but the one playing and those already heard. */
    private fun dropMixed(player: SwapPlayer) {
        mixJob?.cancel()
        if (services.jam.guest) return
        val current = player.currentMediaItemIndex
        for (i in player.mediaItemCount - 1 downTo 0) {
            val item = player.getMediaItemAt(i)
            if (item.mixed && i != current && item.mediaId !in played) player.removeMediaItem(i)
        }
    }

    private companion object {
        const val TAG = "aeri"
    }
}
