package io.github.grapedjuice.ytmrs.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.LongState
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameMillis
import kotlinx.coroutines.delay

/**
 * How tall one of the playing bars ([EqBars]) is after [t] ms, as a part of its room: from a
 * quarter to all of it in [ms], and back down in as long.
 */
internal fun eqBar(t: Long, ms: Int): Float {
    if (ms <= 0) return 1f
    val at = (t % (2L * ms)).toFloat() / ms
    return 0.25f + 0.75f * FastOutSlowInEasing.transform(if (at > 1f) 2f - at else at)
}

/**
 * The bars move this often: they are 14 dp tall, so more steps can't be told apart, and on a
 * 120 Hz screen three of four frames of a page that otherwise stands still aren't drawn.
 */
private const val EQ_STEP_MS = 28L

/** The bars' time in ms, from when they started moving, in steps of about [EQ_STEP_MS]. */
@Composable
internal fun rememberEqClock(): LongState {
    val clock = remember { mutableLongStateOf(0L) }
    LaunchedEffect(clock) {
        val start = withFrameMillis { it }
        while (true) {
            delay(EQ_STEP_MS)
            // Set in a frame, so that the same frame draws it.
            withFrameMillis { clock.longValue = it - start }
        }
    }
    return clock
}
