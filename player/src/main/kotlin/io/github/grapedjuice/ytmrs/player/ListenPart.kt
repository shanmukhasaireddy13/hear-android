package io.github.grapedjuice.ytmrs.player

import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.CoroutineScope
import java.util.TimeZone

/**
 * Follows one play from the places in the song the player says it is at, and adds up how much
 * of it was heard: only what passed while it played, never what was seeked over.
 */
internal class ListenMeter {
    /** The play going on, or null between songs. */
    var play: Play? = null
        private set

    /** Where the stretch now playing began, or null while it is silent. */
    private var from: Long? = null
    private var heard = 0L

    fun begin(p: Play, positionMs: Long) {
        play = p
        heard = 0
        from = positionMs
    }

    /** Sound starts or stops at [positionMs]. */
    fun playing(on: Boolean, positionMs: Long) {
        if (play == null) return
        add(positionMs)
        from = if (on) positionMs else null
    }

    /** The place jumped (a seek, another song), from [oldMs] to [newMs]. */
    fun jumped(oldMs: Long, newMs: Long) {
        if (from == null) return
        add(oldMs)
        from = newMs
    }

    /** The play as it is at [positionMs]. */
    fun now(positionMs: Long): Play? {
        if (from != null) {
            add(positionMs)
            from = positionMs
        }
        return play?.copy(heardMs = heard)
    }

    /** It is over: the play as it goes in the log, with whatever [jumped], [playing] and [now] added up. */
    fun end(end: PlayEnd, nowMs: Long): Play? {
        val p = play?.copy(heardMs = heard, ended = end, endedMs = nowMs)
        play = null
        from = null
        return p
    }

    private fun add(until: Long) {
        from?.let { heard += (until - it).coerceAtLeast(0) }
    }
}

/** Notes every play in the listening history, while it is kept ([Listening.keep]). */
@OptIn(UnstableApi::class)
internal class ListenPart(private val services: YtmServices, private val main: Handler) : PlaybackPart, Player.Listener {
    private lateinit var player: SwapPlayer
    private val listening = services.listening
    private val meter = ListenMeter()

    /** The [Listening.era] the play going on began in. */
    private var era = 0

    /** The song reached its end and waits there (the sleep timer): however it goes on, it was played out. */
    private var playedOut = false

    /** Keeps the play going on up to date on the disk while it plays. */
    private val tick = object : Runnable {
        override fun run() {
            if (!player.isPlaying) return
            save()
            main.postDelayed(this, SAVE_EVERY_MS)
        }
    }

    override fun attach(player: SwapPlayer, scope: CoroutineScope) {
        this.player = player
        player.addListener(this)
    }

    override fun detach() {
        main.removeCallbacks(tick)
        player.removeListener(this)
        meter.now(at())
        end(PlayEnd.Quit)
    }

    private fun at(): Long = player.currentPosition.coerceAtLeast(0)

    // Comes before onMediaItemTransition: a song's last stretch is added up at its own last place.
    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
        meter.jumped(oldPosition.positionMs, newPosition.positionMs)
        if (reason == Player.DISCONTINUITY_REASON_SEEK) playedOut = false
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        end(
            when {
                reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT -> PlayEnd.Done
                mediaItem == null -> PlayEnd.Stopped
                else -> PlayEnd.Changed
            },
        )
        if (player.isPlaying) begin()
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        if (playbackState != Player.STATE_ENDED) return
        meter.now(at())
        end(PlayEnd.Done)
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) playedOut = true
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        main.removeCallbacks(tick)
        if (isPlaying && meter.play == null) {
            begin()
        } else {
            meter.playing(isPlaying, at())
            if (!isPlaying) save()
        }
        if (isPlaying) main.postDelayed(tick, SAVE_EVERY_MS)
    }

    private fun begin() {
        val item = player.currentMediaItem ?: return
        if (item.mediaId.isEmpty() || !listening.keep.value) return
        era = listening.era
        playedOut = false
        val now = System.currentTimeMillis()
        val track = item.toTrack()
        meter.begin(
            Play(
                song = track,
                startedMs = now,
                utcOffsetMin = TimeZone.getDefault().getOffset(now) / 60_000,
                heardMs = 0,
                lengthMs = player.duration.takeIf { it > 0 } ?: track.duration?.let { it * 1000L },
                ended = PlayEnd.Quit,
                context = contextOf(
                    origin = item.origin, mixed = item.mixed, alone = item.requestMetadata.extras?.getBoolean(EXTRA_RADIO) == true,
                    source = services.queueSettings.source.value, guest = services.jam.guest,
                ),
                account = services.api.account?.historyKey(),
            ),
            at(),
        )
        save()
    }

    private fun save() {
        meter.now(at())?.let { listening.going(it, era) }
    }

    private fun end(end: PlayEnd) {
        val p = meter.end(if (playedOut) PlayEnd.Done else end, System.currentTimeMillis())
        playedOut = false
        // A song passed over before any of it was heard says nothing.
        if (p != null) listening.over(p, era, keep = p.heardMs >= MIN_HEARD_MS)
    }

    companion object {
        private const val SAVE_EVERY_MS = 30_000L
        private const val MIN_HEARD_MS = 1_000L

        /** Where a song came from: why it is in the queue comes before what the queue was started from. */
        fun contextOf(origin: Origin, mixed: Boolean, alone: Boolean, source: PlaySource?, guest: Boolean): PlayContext? = when {
            guest -> PlayContext(PlayFrom.JAM)
            origin == Origin.User -> PlayContext(PlayFrom.QUEUE)
            origin == Origin.Auto || mixed -> PlayContext(PlayFrom.RADIO)
            alone -> PlayContext(PlayFrom.SONG)
            source == null -> null
            else -> PlayContext(
                when (source.kind) {
                    SourceKind.Album -> PlayFrom.ALBUM
                    SourceKind.Playlist -> PlayFrom.PLAYLIST
                    SourceKind.Artist -> PlayFrom.ARTIST
                    SourceKind.Radio -> PlayFrom.RADIO
                    SourceKind.Songs -> PlayFrom.SONGS
                },
                source.browseId, source.name.takeIf { it.isNotBlank() },
            )
        }
    }
}
