package io.github.grapedjuice.ytmrs.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.grapedjuice.ytmrs.innertube.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Play and Shuffle on a playlist still loading page by page: they take every song of it, not
 * only the ones loaded by then.
 */
@Stable
internal class WholePlay(
    /** Every song of the list, loading what is left of them. */
    private val load: suspend () -> Whole<Track>,
    /** The number of the list the player is on: it goes up as another one starts. */
    private val started: () -> Int,
    /** Puts the rest of list [started] in the queue, if that is still the queue. */
    private val addRest: (started: Int, rest: List<Track>) -> Boolean,
    /** What else must be as it was when a wait is over: what plays, and the page being up. */
    private val now: () -> Any?,
    /** A page did not load. */
    private val failed: () -> Unit,
    /** Runs a wait with the player kept, so it still ends in songs with the screen off. */
    private val holding: suspend (suspend () -> Unit) -> Unit = { it() },
) {
    /** The songs are being waited for: Shuffle shows a spinner. */
    var waiting by mutableStateOf(false)
        private set
    private var job: Job? = null
    private var then: (List<Track>) -> Unit = {}
    private var pressedOn: Any? = null

    private fun playing(): Any = started() to now()

    /**
     * [use] gets every song once they are all here (those that did load, when a page does not).
     * A press while waiting takes the place of the one before, with no second load; one made
     * before something else started to play is let go.
     */
    fun whenAll(scope: CoroutineScope, use: (List<Track>) -> Unit) {
        then = use
        pressedOn = playing()
        if (job?.isActive == true) return
        waiting = true
        job = scope.launch {
            holding held@{
                val all = load()
                waiting = false
                if (playing() != pressedOn) return@held
                if (!all.complete) failed()
                then(all.items)
            }
        }
    }

    /**
     * Starts what is here at once ([start]), then hands the player [rest] of the whole list, or
     * of what did load of it. [scope] should outlive the page and its screen.
     */
    fun startThenRest(scope: CoroutineScope, start: () -> Unit, rest: (List<Track>) -> List<Track>) {
        cancel()
        val before = started()
        start()
        val number = started()
        // Nothing started: there is no list to add to.
        if (number == before) return
        scope.launch {
            holding {
                val all = load()
                val more = rest(all.items)
                if (more.isNotEmpty()) addRest(number, more)
                // Not said over another list started meanwhile.
                if (!all.complete && started() == number) failed()
            }
        }
    }

    /** What was waited for is not wanted any more. The pages already loaded stay. */
    fun cancel() {
        job?.cancel()
        job = null
        waiting = false
    }
}
