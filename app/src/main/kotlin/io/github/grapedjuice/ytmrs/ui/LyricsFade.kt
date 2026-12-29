package io.github.grapedjuice.ytmrs.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

/**
 * The fade of the Lyrics screen over the player, [amount] 0 to 1, by [open] and [close]. A finger on the back
 * gesture, or a screen that starts with the lyrics up, sets [amount] itself, and that counts as well.
 *
 * Its screen is composed in the first frame after [open], all lines at once, which makes that frame a long one.
 * So the fade starts in the frame after it: started before, it would leap ahead by as long as that frame took.
 */
@Stable
class LyricsFade internal constructor(private val scope: CoroutineScope) {
    val amount = Animatable(0f)

    // The opening and the closing at work, the latest of each.
    private var coming by mutableStateOf<Job?>(null)
    private var leaving by mutableStateOf<Job?>(null)

    /** The opening while it has not begun to move. */
    private var waiting: Job? = null

    /** Open or on its way there, from the moment it is told: [amount] moves only later. */
    val isOpen: Boolean get() = (coming != null || amount.targetValue > 0.5f) && leaving == null

    fun open(spec: AnimationSpec<Float>) {
        val closing = leaving
        leaving = null
        if (waiting?.isActive == true) return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            // Only a screen that isn't there yet has anything to wait for.
            if (amount.value <= UNSEEN) {
                // What is left of a closing would move it under the wait.
                closing?.cancel()
                val at = amount.value
                val goal = amount.targetValue
                withFrameNanos {}
                // Put somewhere else meanwhile: it is theirs now.
                if (amount.value != at || amount.targetValue != goal) return@launch
            }
            if (waiting === coroutineContext.job) waiting = null
            amount.animateTo(1f, spec)
        }
        coming = job
        waiting = job
        // Also runs for a job that was cancelled before it could start.
        job.invokeOnCompletion {
            if (coming === job) coming = null
            if (waiting === job) waiting = null
        }
        job.start()
    }

    fun close(spec: AnimationSpec<Float>) {
        stopWaiting()
        val job = scope.launch(start = CoroutineStart.LAZY) { amount.animateTo(0f, spec) }
        leaving = job
        job.invokeOnCompletion { if (leaving === job) leaving = null }
        job.start()
    }

    /** Closed at once, as when Now Playing has gone with it. */
    suspend fun shut() {
        stopWaiting()
        amount.snapTo(0f)
    }

    // One that already moves is stopped by what moves [amount] next, which then has its speed to go on from.
    private fun stopWaiting() {
        waiting?.cancel()
        waiting = null
        coming = null
    }
}

/** At this or under, the Lyrics screen is not seen (see [LyricsOver][io.github.grapedjuice.ytmrs.ui.np.LyricsOver]). */
internal const val UNSEEN = 0.01f
