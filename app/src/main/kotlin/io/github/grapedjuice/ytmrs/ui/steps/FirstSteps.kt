package io.github.grapedjuice.ytmrs.ui.steps

import android.content.Context
import android.content.pm.PackageManager
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.toSize
import androidx.core.content.edit
import io.github.grapedjuice.ytmrs.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The things a new listener is shown, in the order they usually come up: what each hint is called, and what it says to do. */
internal enum class Step(@StringRes val title: Int, @StringRes val words: Int) {
    Play(R.string.step_play, R.string.step_play_words),
    SwipePlayer(R.string.step_swipe_player, R.string.step_swipe_player_words),
    SwipeSong(R.string.step_swipe_song, R.string.step_swipe_song_words),
    Hold(R.string.step_hold, R.string.step_hold_words),
    Lyrics(R.string.step_lyrics, R.string.step_lyrics_words),
}

/** What on the screen a hint can point at. */
internal enum class Spot {
    /** The round Play on one of Home's big cards. */
    PlayButton,

    /** A song to tap or to hold, that can't be swiped. */
    Song,

    /** A song's row, which can be swiped right, too. */
    SongRow,
    MiniPlayer,

    /** Now Playing's Lyrics button. */
    LyricsButton,
}

/** Where a [spot] is in the window right now. [page] is the page it is on; null for what is over the pages. */
@Stable
internal class Place(val spot: Spot, val page: Long?) {
    var bounds by mutableStateOf(Rect.Zero)
}

/**
 * The first steps: five hints that each go when their thing is done, or all at once with Skip,
 * and don't come back. They start by themselves on a new install only; someone who had the app
 * before it had them never sees them, unless they are started from Settings.
 */
@Stable
internal class FirstSteps(context: Context, private val scope: CoroutineScope) {
    private val context = context.applicationContext
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val prefs by lazy { this.context.getSharedPreferences("first_steps", Context.MODE_PRIVATE) }
    private var known = false

    /** The ones still to do; empty when they are over, or not read yet. */
    var left by mutableStateOf<List<Step>>(emptyList())
        private set

    val running: Boolean get() = left.isNotEmpty()

    /** A hint is up: what it points at stays where it is. */
    var pointing by mutableStateOf(false)

    /** Where the things to point at are, while there is something to point out. */
    val places = mutableStateListOf<Place>()

    /** Reads what is left of them, once. The very first time, that depends on whether the app is new here. */
    suspend fun read() {
        if (known) return
        val saved = withContext(disk) {
            val text = prefs.getString(LEFT, null)
            if (text != null) return@withContext StepRules.read(text)
            val first: List<Step> = if (isNew()) Step.entries else emptyList()
            write(first)
            first
        }
        // Started from Settings in the meantime.
        if (known) return
        known = true
        left = saved
    }

    /** [step] was done, whether its hint was up or not. */
    fun did(step: Step) {
        if (step in left) set(left - step)
    }

    /** None of them anymore. */
    fun skip() = set(emptyList())

    /** All of them again. */
    fun start() = set(Step.entries)

    private fun set(steps: List<Step>) {
        known = true
        left = steps
        scope.launch(disk) { write(steps) }
    }

    private fun write(steps: List<Step>) = prefs.edit { putString(LEFT, StepRules.write(steps)) }

    /** Installed, and never updated since. */
    private fun isNew(): Boolean = try {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        info.firstInstallTime == info.lastUpdateTime
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    private companion object {
        const val LEFT = "left"
    }
}

/** The parts of the first steps that need no screen. */
internal object StepRules {
    fun write(steps: List<Step>): String = steps.joinToString(",") { it.name }

    fun read(text: String): List<Step> = text.split(',').mapNotNull { n -> Step.entries.firstOrNull { it.name == n } }

    /** Which hint it is, counted from 1, when [left] are still to do. */
    fun number(left: List<Step>): Int = Step.entries.size - left.size + 1

    /** Of [places], the one to point at: the [current] one as long as all of it is within [area], else the topmost that is. */
    fun <T : Any> choose(places: List<T>, area: Rect, current: T?, bounds: (T) -> Rect): T? {
        val seen = places.filter { bounds(it).inside(area) }
        return seen.firstOrNull { it === current } ?: seen.minWithOrNull(compareBy({ bounds(it).top }, { bounds(it).left }))
    }

    private fun Rect.inside(area: Rect): Boolean =
        width > 0f && height > 0f && left >= area.left && right <= area.right && top >= area.top && bottom <= area.bottom

    /** The hole around [bounds]: [pad] wider all around, and [margin] away from the edges of a screen of [width] by [height]. */
    fun hole(bounds: Rect, pad: Float, margin: Float, width: Float, height: Float): Rect = Rect(
        (bounds.left - pad).coerceAtLeast(margin), (bounds.top - pad).coerceAtLeast(margin),
        (bounds.right + pad).coerceAtMost(width - margin), (bounds.bottom + pad).coerceAtMost(height - margin),
    )

    /**
     * Where a card [card] tall goes, between [top] and [bottom]: [gap] under the hole or over it,
     * on the side with more room. When there is too little there, too, it covers a part of the hole.
     */
    fun cardTop(hole: Rect, card: Int, top: Int, bottom: Int, gap: Int): Int {
        val under = bottom - hole.bottom >= hole.top - top
        val y = if (under) hole.bottom.toInt() + gap else hole.top.toInt() - gap - card
        return y.coerceAtMost(bottom - card).coerceAtLeast(top)
    }
}

/** The first steps of the app around it; null outside of the app's own screen. */
internal val LocalFirstSteps = staticCompositionLocalOf<FirstSteps?> { null }

/** The page around it, by its key in the back stack. */
internal val LocalStepsPage = staticCompositionLocalOf<Long?> { null }

/** Lets the first steps point at this. Once they are over it costs nothing. */
@Composable
internal fun Modifier.stepSpot(spot: Spot, here: Boolean = true): Modifier {
    val steps = LocalFirstSteps.current ?: return this
    if (!here || !steps.running) return this
    val page = LocalStepsPage.current
    val place = remember(steps, spot, page) { Place(spot, page) }
    DisposableEffect(place) {
        steps.places += place
        onDispose { steps.places -= place }
    }
    return onGloballyPositioned { place.bounds = Rect(it.positionInRoot(), it.size.toSize()) }
}
