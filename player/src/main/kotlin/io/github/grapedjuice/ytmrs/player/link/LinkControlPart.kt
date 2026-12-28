package io.github.grapedjuice.ytmrs.player.link

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import io.github.grapedjuice.ytmrs.cast.CastVolume
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.jam.Cmd
import io.github.grapedjuice.ytmrs.jam.JamWire
import io.github.grapedjuice.ytmrs.link.LinkCmd
import io.github.grapedjuice.ytmrs.link.LinkQueue
import io.github.grapedjuice.ytmrs.link.LinkState
import io.github.grapedjuice.ytmrs.player.Origin
import io.github.grapedjuice.ytmrs.player.PlaybackPart
import io.github.grapedjuice.ytmrs.player.PlayerQueue
import io.github.grapedjuice.ytmrs.player.QueuePlan
import io.github.grapedjuice.ytmrs.player.SwapPlayer
import io.github.grapedjuice.ytmrs.player.YtmServices
import io.github.grapedjuice.ytmrs.player.goesBy
import io.github.grapedjuice.ytmrs.player.jumpBy
import io.github.grapedjuice.ytmrs.player.playOn
import io.github.grapedjuice.ytmrs.player.seekInSong
import io.github.grapedjuice.ytmrs.player.skipTo
import io.github.grapedjuice.ytmrs.player.toMediaItem
import io.github.grapedjuice.ytmrs.player.toTrack
import io.github.grapedjuice.ytmrs.player.withOrigin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch

/**
 * Lets a computer control the phone's player: what it asks goes the way of the app's own buttons,
 * through [session], the player the media session has, so a speaker it casts to and a jam's host
 * are asked just the same. [inForeground] says whether the service is.
 */
@OptIn(UnstableApi::class)
internal class LinkControlPart(
    private val context: Context,
    private val services: YtmServices,
    private val inForeground: () -> Boolean,
    private val mayStart: () -> Boolean,
    private val session: () -> Player?,
) : PlaybackPart, LinkControls, Player.Listener {
    private lateinit var player: SwapPlayer
    private lateinit var scope: CoroutineScope
    private val link get() = services.link
    private val guest: Boolean get() = services.jam.guest

    override fun attach(player: SwapPlayer, scope: CoroutineScope) {
        this.player = player
        this.scope = scope
        link.controls = this
    }

    override fun detach() {
        link.controls = null
    }

    // ------------------------------------------------------------------ what plays

    private var changed: (() -> Unit)? = null
    private var following: Job? = null

    private val volumeChanges = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            changed?.invoke()
        }
    }

    override fun follow(changed: (() -> Unit)?) {
        val was = this.changed != null
        this.changed = changed
        if (was == (changed != null)) return
        if (changed == null) {
            player.removeListener(this)
            following?.cancel()
            context.unregisterReceiver(volumeChanges)
            return
        }
        player.addListener(this)
        following = scope.launch(Dispatchers.Main) {
            merge<Any?>(services.jam.state, services.casting.volume, services.library?.likeChanges ?: emptyFlow<Any?>()).collect { this@LinkControlPart.changed?.invoke() }
        }
        ContextCompat.registerReceiver(context, volumeChanges, IntentFilter(VOLUME_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onEvents(player: Player, events: Player.Events) {
        changed?.invoke()
    }

    override val up: Boolean get() = inForeground()
    override val jam: Boolean get() = services.jam.active

    // The queue in play order, for as long as it is the same one.
    private var orderOf: Timeline? = null
    private var orderShuffled = false
    private var order: List<Int> = emptyList()
    private var ids: List<String> = emptyList()

    private fun order(): List<Int> {
        val timeline = player.currentTimeline
        if (timeline !== orderOf || player.shuffleModeEnabled != orderShuffled) {
            orderOf = timeline
            orderShuffled = player.shuffleModeEnabled
            order = QueuePlan.playOrder(PlayerQueue(player))
            ids = order.map { player.getMediaItemAt(it).mediaId }
        }
        return order
    }

    /** The song whose like was asked for. */
    private var lookedUp: String? = null

    override fun state(): LinkState {
        val jam = services.jam.state.value
        val track = player.currentMediaItem?.toTrack() ?: return LinkState(volume = volume(), jam = jam.active, host = jam.active && jam.host)
        val library = services.library
        if (track.id != lookedUp) {
            lookedUp = track.id
            library?.lookUpLike(track.id)
        }
        val index = order().indexOf(player.currentMediaItemIndex).coerceAtLeast(0)
        val sounds = player.isPlaying
        return LinkState(
            track = track,
            index = index,
            count = order.size,
            playing = sounds,
            loading = !sounds && !Util.shouldShowPlayButton(player),
            pos = player.currentPosition.coerceAtLeast(0),
            dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: ((track.duration ?: 0) * 1000L),
            liked = library?.isLiked(track.id) ?: false,
            disliked = library?.isDisliked(track.id) ?: false,
            repeat = LinkQueues.repeat(player.repeatMode),
            shuffle = player.shuffleModeEnabled,
            volume = volume(),
            jam = jam.active,
            host = jam.active && jam.host,
            queue = LinkPlaces.number(ids, index),
            speed = player.playbackParameters.speed,
        )
    }

    override fun songs(from: Int, most: Int): List<Track> = order().drop(from).take(most).map { player.getMediaItemAt(it).toTrack() }

    // ------------------------------------------------------------------ the volume

    private val audio = context.getSystemService(AudioManager::class.java)

    /** What was asked for, and the step of the phone's that it came to: the computer's slider stays where it was put. */
    private var asked = 0f
    private var askedStep = -1

    /** How loud it is, 0 to 1: the speaker it casts to, or else the phone's music. */
    private fun volume(): Float {
        services.casting.volume.value?.let { return CastVolume.toLevel(it) }
        val step = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        return if (step == askedStep) asked else step.toFloat() / audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
    }

    private fun setVolume(value: Float) {
        if (services.casting.volume.value != null) return services.casting.setVolume(CastVolume.toSteps(value))
        val step = Math.round(value * audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)).coerceAtLeast(if (value > 0f) 1 else 0)
        try {
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, step, 0)
        } catch (_: SecurityException) {
            // Not while Do Not Disturb has it.
            return
        }
        asked = value
        askedStep = step
    }

    // ------------------------------------------------------------------ what is asked

    override fun run(cmd: LinkCmd): String? {
        val p = session() ?: return LinkAnswers.AWAY
        return when (cmd) {
            is LinkCmd.Volume -> {
                setVolume(cmd.value)
                null
            }
            is LinkCmd.Like -> rate { services.library?.setLiked(it, cmd.on) }
            is LinkCmd.Dislike -> rate { t -> services.library?.setDisliked(t, cmd.on) { if (cmd.on) skipDisliked(p, t.id) } }
            else -> if (guest) ask(p, cmd) else act(p, cmd)
        }
    }

    private fun act(p: Player, cmd: LinkCmd): String? {
        when (cmd) {
            LinkCmd.Play -> return starting(p) { p.playOn() }
            LinkCmd.Next -> return starting(p) { services.jumpBy(p, 1) }
            LinkCmd.Prev -> return starting(p) { services.jumpBy(p, -1) }
            LinkCmd.Pause -> p.pause()
            LinkCmd.Shuffle -> {
                services.jam.hostOwnOrder()
                p.shuffleModeEnabled = !p.shuffleModeEnabled
            }
            is LinkCmd.Repeat -> p.repeatMode = LinkQueues.repeatMode(cmd.mode)
            is LinkCmd.Seek -> return seek(p, cmd.pos)
            is LinkCmd.Jump -> {
                val i = at(cmd.index, cmd.id) ?: return LinkAnswers.MOVED
                if (i != p.currentMediaItemIndex) return starting(p) { services.skipTo(p, i) }
            }
            is LinkCmd.Remove -> p.removeMediaItem(at(cmd.index, cmd.id)?.takeIf { it != p.currentMediaItemIndex } ?: return LinkAnswers.MOVED)
            is LinkCmd.Move -> if (at(cmd.from, cmd.id) == null || !move(p, cmd.from, cmd.to)) return LinkAnswers.MOVED
            is LinkCmd.Add -> return add(p, cmd.track, cmd.next)
            else -> return LinkAnswers.BAD
        }
        return null
    }

    /** A jam's guest asks its host, who may not take it. */
    private fun ask(p: Player, cmd: LinkCmd): String? {
        val jam = services.jam
        val room = jam.state.value
        if (!(if (cmd is LinkCmd.Add) room.queue else room.control)) return LinkAnswers.JAM
        when (cmd) {
            LinkCmd.Play -> p.play()
            LinkCmd.Pause -> p.pause()
            LinkCmd.Next -> jam.request(Cmd.Skip)
            LinkCmd.Prev -> jam.request(Cmd.Prev)
            is LinkCmd.Seek -> return seek(p, cmd.pos)
            is LinkCmd.Add -> jam.request(if (cmd.next) Cmd.Next(cmd.track) else Cmd.Add(cmd.track))
            else -> return LinkAnswers.JAM
        }
        return null
    }

    private fun starting(p: Player, block: () -> Unit): String? {
        if (p.mediaItemCount == 0) return LinkAnswers.EMPTY
        if (!mayStart()) return LinkAnswers.AWAY
        block()
        return null
    }

    private fun seek(p: Player, pos: Long): String? {
        if (p.mediaItemCount == 0) return LinkAnswers.EMPTY
        p.seekInSong(if (p.duration > 0) pos.coerceAtMost(p.duration) else pos)
        return null
    }

    private fun rate(how: (Track) -> Unit): String? {
        how(player.currentMediaItem?.toTrack() ?: return LinkAnswers.EMPTY)
        return null
    }

    /** Dislike goes on to the next song, with that setting on. */
    private fun skipDisliked(p: Player, id: String) {
        if (services.playbackPrefs.skipOnDislike.value && !guest && player.currentMediaItem?.mediaId == id && link.now.value.picked == null) services.jumpBy(p, 1)
    }

    /** The list index of the song at place [place], while that is still [id]. */
    private fun at(place: Int, id: String): Int? = order().getOrNull(place)?.takeIf { player.getMediaItemAt(it).goesBy(id) }

    private fun move(p: Player, from: Int, to: Int): Boolean {
        if (from == to) return true
        val landing = LinkPlaces.move(PlayerQueue(p), from, to) ?: return false
        services.jam.hostOwnOrder()
        val item = p.getMediaItemAt(landing.from)
        // Taken out and put in: with shuffle on its place in the list can stay the same as it moves.
        p.removeMediaItem(landing.from)
        p.addMediaItem(landing.to, if (landing.added) item.withOrigin(Origin.User) else item)
        return true
    }

    private fun add(p: Player, track: Track, next: Boolean): String? {
        if (p.mediaItemCount == 0 || (track.explicit && services.playbackPrefs.hideExplicit.value)) return LinkAnswers.EMPTY
        val q = PlayerQueue(p)
        p.addMediaItem(if (next) QueuePlan.playNextAt(q) else QueuePlan.addToQueueAt(q), services.jam.hostEntry(track.toMediaItem(origin = Origin.User), next))
        return null
    }

    override fun play(queue: LinkQueue): String? {
        val host = link.host ?: return LinkAnswers.AWAY
        if (queue.playing && !mayStart()) return LinkAnswers.AWAY
        host.load(LinkQueues.toPhone(queue, services.playbackPrefs.hideExplicit.value) ?: return LinkAnswers.EMPTY, queue.playing)
        return null
    }

    override fun hand(): LinkQueue? {
        val host = link.host ?: return null
        val q = LinkQueues.toComputer(host.queue() ?: return null, host.playing)
        return q.takeIf { JamWire.isVideoId(it.items[it.index].id) }
    }

    override fun pause() {
        link.host?.pause()
    }

    private companion object {
        /** Sent by the system when any of the phone's volumes changes; it has no name in the SDK. */
        const val VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
    }
}
