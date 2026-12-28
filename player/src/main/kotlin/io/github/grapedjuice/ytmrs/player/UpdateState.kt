package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.update.Update
import io.github.grapedjuice.ytmrs.innertube.update.UpdateChannel
import io.github.grapedjuice.ytmrs.innertube.update.UpdateProblem

/** Where updating stands, for Settings › Updates. */
sealed interface UpdateState {
    /** The newer release this is about, if any. */
    val update: Update? get() = null

    /** Not asked yet. */
    data object Idle : UpdateState
    data object Checking : UpdateState

    /** Nothing newer (or no releases at all yet). */
    data object UpToDate : UpdateState

    data class Available(override val update: Update) : UpdateState
    data class Downloading(override val update: Update, val done: Long, val total: Long) : UpdateState

    /** Downloaded and checked: it can be installed. */
    data class Ready(override val update: Update) : UpdateState

    /** Android is installing it; [asked]: it wants the person to confirm in its own window first. */
    data class Installing(override val update: Update, val asked: Boolean = false) : UpdateState

    /** GitHub is limiting checks from this network for about [minutes]. */
    data class Limited(val minutes: Int) : UpdateState

    /** The check failed, or with an [update] its download or install. */
    data class Failed(val problem: UpdateProblem, override val update: Update? = null) : UpdateState
}

/** What can happen to an [UpdateState]. */
sealed interface UpdateEvent {
    /** The person asks for a check. */
    data object Check : UpdateEvent

    /** A check found a newer release; [ready]: its package is here from before. */
    data class Found(val update: Update, val ready: Boolean = false) : UpdateEvent
    data object NoneFound : UpdateEvent
    data class Limited(val minutes: Int) : UpdateEvent

    /** Kept from the last run. */
    data class Kept(val update: Update, val ready: Boolean) : UpdateEvent
    data class Start(val update: Update) : UpdateEvent
    data class Progress(val done: Long, val total: Long) : UpdateEvent
    data object Finished : UpdateEvent

    /** The person installs it. */
    data object Install : UpdateEvent

    /** Android asks the person to confirm. */
    data object Asked : UpdateEvent

    /** The download or the install was called off. */
    data object Stopped : UpdateEvent
    data class Broke(val problem: UpdateProblem) : UpdateEvent

    /** The release is not offered any more: skipped, or the channel was changed. */
    data object Dropped : UpdateEvent
}

/** The one order things can happen in: an event that does not fit where updating stands changes nothing. */
object UpdateRules {
    /** The channel in use: the one [picked] and stored, or Nightly when none was or Stable isn't available. */
    fun channel(picked: String?, stableAvailable: Boolean): UpdateChannel =
        if (stableAvailable && picked == UpdateChannel.Stable.name) UpdateChannel.Stable else UpdateChannel.Nightly

    fun next(s: UpdateState, e: UpdateEvent): UpdateState {
        val u = s.update
        // A download or an install under way is not disturbed by what a check says.
        val working = s is UpdateState.Downloading || s is UpdateState.Installing
        return when (e) {
            UpdateEvent.Check -> if (working) s else UpdateState.Checking
            is UpdateEvent.Found -> when {
                working -> s
                s is UpdateState.Ready && u?.version == e.update.version -> s
                e.ready -> UpdateState.Ready(e.update)
                else -> UpdateState.Available(e.update)
            }
            UpdateEvent.NoneFound -> when {
                working || s == UpdateState.UpToDate -> s
                s == UpdateState.Checking -> UpdateState.UpToDate
                else -> UpdateState.Idle
            }
            is UpdateEvent.Limited -> if (s == UpdateState.Checking) UpdateState.Limited(e.minutes) else s
            is UpdateEvent.Kept -> when {
                s != UpdateState.Idle -> s
                e.ready -> UpdateState.Ready(e.update)
                else -> UpdateState.Available(e.update)
            }
            is UpdateEvent.Start -> if (s is UpdateState.Available || (s is UpdateState.Failed && u != null)) UpdateState.Downloading(e.update, 0, e.update.size) else s
            is UpdateEvent.Progress -> if (s is UpdateState.Downloading) s.copy(done = e.done, total = e.total) else s
            UpdateEvent.Finished -> if (s is UpdateState.Downloading) UpdateState.Ready(s.update) else s
            UpdateEvent.Install -> when (s) {
                is UpdateState.Ready -> UpdateState.Installing(s.update)
                // Android's window was left without an answer: it is asked again.
                is UpdateState.Installing -> if (s.asked) s.copy(asked = false) else s
                else -> s
            }
            UpdateEvent.Asked -> if (s is UpdateState.Installing) s.copy(asked = true) else s
            UpdateEvent.Stopped -> when (s) {
                is UpdateState.Downloading -> UpdateState.Available(s.update)
                is UpdateState.Installing -> UpdateState.Ready(s.update)
                else -> s
            }
            is UpdateEvent.Broke -> if (working || s == UpdateState.Checking) UpdateState.Failed(e.problem, u) else s
            UpdateEvent.Dropped -> if (s is UpdateState.Installing || u == null) s else UpdateState.Idle
        }
    }

    /** Whether the app offers [found] by itself: not once it was skipped. A later one is offered again. */
    fun offered(found: Update?, skipped: String?): Update? = found?.takeIf { it.version != skipped }

    /** Whether the app downloads version [found] by itself: not one skipped, or refused before for what it is. */
    fun fetched(found: String, skipped: String?, refused: String?): Boolean = found != skipped && found != refused

    /** Whether [every] ms have gone by since the last check (or the clock went back past it). */
    fun due(checkedAt: Long, now: Long, every: Long = DAY_MS): Boolean = checkedAt <= 0L || now - checkedAt >= every || now < checkedAt

    const val DAY_MS = 24 * 60 * 60 * 1000L
}
