package io.github.grapedjuice.ytmrs.player

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.Handler
import android.os.SystemClock
import android.util.Log

/**
 * Whether what the system says is sounding on the phone includes another app's music or game. This
 * is the whole decision, with no Android in it but the numbers for usage and content type.
 *
 * The system does not say whose a sound is, only what kind it is. The phone's own player plays
 * media of the music kind, so while it plays nothing of that kind is counted: it may be two at
 * once, as one song fades into the next. Anything else of media or game usage is another app's.
 */
internal class OtherAudioRules {
    /** One sound playing now. */
    data class Sound(val usage: Int, val content: Int)

    var plays = false
        private set

    private var ownPlayed = false
    private var ownStoppedAt: Long? = null
    private var quietSince: Long? = null

    /**
     * What sounds at [now], and whether the phone's own player plays. Returns in how long to look
     * again even if nothing else changes, or null when there is no need.
     */
    fun look(sounds: List<Sound>, own: Boolean, now: Long): Long? {
        if (own) {
            ownStoppedAt = null
        } else if (ownPlayed) {
            ownStoppedAt = now
        }
        ownPlayed = own
        // The system can list the own player a moment after it stopped.
        val tail = ownStoppedAt?.let { OWN_TAIL_MS - (now - it) }?.takeIf { it > 0 }

        val counted = sounds.filter { it.usage == AudioAttributes.USAGE_MEDIA || it.usage == AudioAttributes.USAGE_GAME }
        val heard = counted.any { !(it.likeOwn() && (own || tail != null)) }
        var again = tail?.takeIf { counted.any { it.likeOwn() } }

        if (heard) {
            plays = true
            quietSince = null
        } else if (plays) {
            val since = quietSince ?: now.also { quietSince = it }
            val left = QUIET_MS - (now - since)
            if (left > 0) {
                again = minOf(left, again ?: left)
            } else {
                plays = false
                quietSince = null
            }
        }
        return again
    }

    fun reset() {
        plays = false
        ownPlayed = false
        ownStoppedAt = null
        quietSince = null
    }

    private fun Sound.likeOwn() = usage == AudioAttributes.USAGE_MEDIA && content == AudioAttributes.CONTENT_TYPE_MUSIC

    companion object {
        /** Longer than most apps are silent between one song and the next. */
        const val QUIET_MS = 2_000L

        /** How long after the own player stops its sound may still be listed. */
        const val OWN_TAIL_MS = 500L
    }
}

/** Whether another app plays music on this phone now. Main thread. */
internal class OtherAudio(
    context: Context,
    private val main: Handler,
    private val ownPlays: () -> Boolean,
    private val changed: (Boolean) -> Unit,
) {
    private val audio: AudioManager? = context.getSystemService(AudioManager::class.java)
    private val rules = OtherAudioRules()
    private var watching = false
    private val again = Runnable { check() }

    private val sounds = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>) = check()
    }

    val plays: Boolean get() = rules.plays

    fun start() {
        if (watching || audio == null) return
        watching = true
        try {
            audio.registerAudioPlaybackCallback(sounds, main)
        } catch (e: RuntimeException) {
            // It then only knows what it sees when check() is called.
            Log.w("aeri", "not told what else is playing", e)
        }
        check()
    }

    fun stop() {
        if (!watching) return
        watching = false
        main.removeCallbacks(again)
        try {
            audio?.unregisterAudioPlaybackCallback(sounds)
        } catch (e: RuntimeException) {
            Log.w("aeri", "could not stop being told what else is playing", e)
        }
        rules.reset()
    }

    /** Looks again: the phone's own player started or stopped. */
    fun check() {
        if (!watching) return
        val now = try {
            audio?.activePlaybackConfigurations.orEmpty()
        } catch (e: RuntimeException) {
            Log.w("aeri", "can't see what else is playing", e)
            return
        }
        main.removeCallbacks(again)
        val before = rules.plays
        val wait = rules.look(
            now.map { OtherAudioRules.Sound(it.audioAttributes.usage, it.audioAttributes.contentType) },
            ownPlays(),
            SystemClock.uptimeMillis(),
        )
        if (wait != null) main.postDelayed(again, wait)
        if (rules.plays != before) changed(rules.plays)
    }
}
