package io.github.grapedjuice.ytmrs.player

import android.util.Log
import io.github.grapedjuice.ytmrs.innertube.InnerTube
import io.github.grapedjuice.ytmrs.innertube.PlayerScript
import io.github.grapedjuice.ytmrs.innertube.WatchtimeTracker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong

/**
 * Where the song is, read on the player's own thread: its id and the place in it in seconds,
 * whether playback is over (ended or emptied), and whether it is moving ([playing]; not
 * paused or loading).
 */
class PlayPoint(val mediaId: String?, val positionSec: Double, val over: Boolean = false, val playing: Boolean = true)

/** What counts as a play to report, and how often a reported one is looked at. */
object PlayRules {
    /** A song that starts within this many seconds of its beginning is a new play. */
    const val NEW_PLAY_SEC = 3.0

    /**
     * Whether the play that began at [startSec] is a new one: from the beginning, not a song
     * picked up part way (a queue put back, a link's start time), which never counts. A jam
     * guest joining the host's song ([joinedJam]) is a play wherever in it the guest comes in.
     */
    fun newPlay(startSec: Double, joinedJam: Boolean): Boolean = joinedJam || startSec <= NEW_PLAY_SEC

    /**
     * How long (ms) until a reported play is looked at again, [elapsedSec] whole seconds after
     * it began: every second while it plays. Paused, the place in the song does not move, so
     * only a stretch heard and not yet reported ([pending]) needs another look, when its
     * report is due ([dueSec]); with none, null: nothing until playback changes.
     */
    fun nextLookMs(playing: Boolean, pending: Boolean, elapsedSec: Long, dueSec: Long): Long? = when {
        playing -> 1000L
        pending -> (dueSec - elapsedSec).coerceAtLeast(1) * 1000L
        else -> null
    }
}

/**
 * Reports each new play to YouTube so it lands in the account's watch history (and from there in
 * recommendations), and how much of it was heard while it plays, as the web player does (the
 * desktop app's `report_play` and `report_watchtime`). Signed in only; a play counts when it
 * starts from the beginning (not a queue picked up mid-song), or when a jam guest joins the
 * host's song, wherever in it ([PlayRules.newPlay]). Played from a download too, then
 * (if the phone is online) just the same. It runs beside playback and never touches it: a
 * failure only goes to the log.
 *
 * [point] reads the player (hopping to its thread); [sts] is the player script's signature
 * timestamp, or null when it cannot be had. While the song is paused nothing is read: the
 * service says when playback changes ([playbackChanged]).
 */
class PlayReporter(
    private val api: InnerTube,
    private val scripts: PlayerScript?,
    private val scope: CoroutineScope,
    private val point: suspend () -> PlayPoint,
) {
    private val token = AtomicLong()

    /** Told of every change in playback: a play being reported while paused is looked at again. */
    private val changed = Channel<Unit>(Channel.CONFLATED)

    /** Playback changed (play, pause, another song, the end): call from the player's listener. */
    fun playbackChanged() {
        changed.trySend(Unit)
    }

    /**
     * The song [videoId] began to play from [startSec]; a new play of it is reported when it
     * starts at the beginning, or when this is a jam guest joining the host's song ([joinedJam]).
     */
    fun started(videoId: String, startSec: Double, joinedJam: Boolean = false) {
        // Whatever play was being reported is over for it, as for a new generation on the desktop.
        val mine = token.incrementAndGet()
        changed.trySend(Unit)
        if (!PlayRules.newPlay(startSec, joinedJam)) return
        val session = api.account
        if (session == null) {
            if (BuildConfig.DEBUG) Log.d(TAG, "play of $videoId not reported: signed out")
            return
        }
        // Reported as the sign-in and channel that started it, or not at all.
        val who = session.sessionIndex to session.pageId
        scope.launch {
            val sts = try {
                scripts?.current()?.sts
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (BuildConfig.DEBUG) Log.d(TAG, "report play of $videoId without signatureTimestamp: ${e.javaClass.simpleName}")
                null
            }
            val w = try {
                api.reportPlay(videoId, sts)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "couldn't report play of $videoId: ${PlaybackServiceLog.redact(e.toString())}")
                return@launch
            }
            if (BuildConfig.DEBUG) Log.d(TAG, "reported play of $videoId")
            watchtime(videoId, mine, who, w)
        }
    }

    private suspend fun watchtime(videoId: String, mine: Long, who: Pair<Int, String?>, w: io.github.grapedjuice.ytmrs.innertube.Watchtime) {
        val begun = System.nanoTime()
        val first = point()
        val tracker = WatchtimeTracker(w, first.positionSec)
        var playing = first.playing
        while (true) {
            // Every second while it plays. Paused, the song stands still: wait for playback to
            // change (or for a stretch already heard to come due), not once a second.
            val wait = PlayRules.nextLookMs(playing, tracker.pending, ((System.nanoTime() - begun) / 1e9).toLong(), tracker.dueSec)
            if (playing) {
                delay(wait ?: 1000)
            } else {
                // A change from before the pause was seen is not news.
                changed.tryReceive()
                val stillPaused = point().let { !it.playing && it.mediaId == videoId && !it.over } && token.get() == mine
                if (stillPaused) {
                    if (wait == null) changed.receive() else withTimeoutOrNull(wait) { changed.receive() }
                }
            }
            val p = point()
            val gone = token.get() != mine || p.mediaId != videoId || p.over
            val elapsed = (System.nanoTime() - begun) / 1e9
            // Back from a pause with nothing to report: the reports due meanwhile were empty ones.
            if (!playing && !gone && !tracker.pending) tracker.idled(elapsed.toLong())
            playing = p.playing
            val step = tracker.tick(elapsed.toLong(), p.positionSec, gone)
            val range = step.send
            if (range != null) {
                val now = api.account
                if (now == null || now.sessionIndex to now.pageId != who) {
                    if (BuildConfig.DEBUG) Log.d(TAG, "stopped reporting listening time of $videoId: the account or channel changed")
                    return
                }
                try {
                    api.reportWatchtime(w, range, elapsed)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "couldn't report listening time of $videoId: ${PlaybackServiceLog.redact(e.toString())}")
                }
            }
            if (step.done) {
                if (BuildConfig.DEBUG) Log.d(TAG, "reported listening time of $videoId")
                return
            }
        }
    }

    private companion object {
        const val TAG = "aeri"
    }
}

/** Log text without any URL in it: stream and stats URLs are personal. */
internal object PlaybackServiceLog {
    fun redact(text: String): String = text.replace(Regex("""https?://\S+"""), "<url>")
}
