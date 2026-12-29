package io.github.grapedjuice.ytmrs.ui.lyrics

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.ScrollAxisRange
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.verticalScrollAxisRange
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.LifecycleStartEffect
import io.github.grapedjuice.ytmrs.ui.ColorEase
import io.github.grapedjuice.ytmrs.ui.Follow
import io.github.grapedjuice.ytmrs.ui.LocalMotion
import io.github.grapedjuice.ytmrs.ui.LyricsLook
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** This many lines have their glow made ready: the one being sung and those after it. */
private const val GLOWING = 4

/**
 * The timed lyrics: set out, following the song, moved by hand, with their taps. All lines are there at once, each
 * measured once, and only their layers move: nothing is composed or measured as the song goes on.
 */
@Composable
internal fun LyricsColumn(
    laid: LaidLyrics,
    ink: LyricsInk,
    /** The height of the pane, in px, and the part of it down which the line being sung is held. */
    viewH: Float,
    anchor: Float,
    margin: Dp,
    /** Where the song is, in ms. It must not step back by itself. */
    position: () -> Long,
    offsetMs: Int,
    playing: Boolean,
    /** Changes when the song jumps: a seek, from wherever. */
    jumps: Int,
    follow: Follow,
    /** Lines are darker the further they are from the one being sung. */
    dimFar: Boolean,
    /** The lines picked, while lines are being picked; null when they are not. */
    picked: List<Int>?,
    onLine: (Int) -> Unit,
    onHold: ((Int) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val positionNow by rememberUpdatedState(position)
    val offsetNow by rememberUpdatedState(offsetMs)
    val playingNow by rememberUpdatedState(playing)
    val laidNow by rememberUpdatedState(laid)
    val viewNow by rememberUpdatedState(viewH)
    val anchorNow by rememberUpdatedState(anchor)
    val time = remember { { songTime(positionNow(), offsetNow, laidNow.wordTimed) } }

    // In place from the first frame on. The song's place is only looked at: that it changes must not compose this again.
    val stage = remember(follow) { LyricsStage(follow).also { Snapshot.withoutReadObservation { it.lay(laid, viewH, anchor, time()) } } }
    SideEffect {
        stage.hold(picked != null)
        // Before the new lines are measured, so that they and the scroll change in the same frame.
        stage.lay(laid, viewH, anchor, time())
    }
    LaunchedEffect(stage) { stage.run(time) { playingNow } }
    LaunchedEffect(stage, playing, offsetMs) { stage.wake() }
    LaunchedEffect(stage, jumps) { stage.sought() }
    LaunchedEffect(stage, follow) { snapshotFlow { follow.manual }.collect { stage.wake() } }
    LifecycleStartEffect(stage) {
        // Does nothing but after the app was away.
        stage.lay(laidNow, viewNow, anchorNow, time())
        onStopOrDispose { stage.leave() }
    }

    val scope = rememberCoroutineScope()
    val pages = remember { LyricsPages(scope) }
    val painter = remember { QuadPainter() }
    LaunchedEffect(stage, laid) {
        snapshotFlow { stage.seen to stage.current }.collect { (seen, current) ->
            val from = max(current, 0)
            pages.want(laid, seen, from..min(from + GLOWING - 1, laid.lines.size - 1))
        }
    }

    val scroll = rememberScrollableState { stage.dragBy(it) }
    LaunchedEffect(stage, scroll) { snapshotFlow { scroll.isScrollInProgress }.collect { stage.touching(it) } }
    val places = remember(laid, viewH, anchor) { places(laid.heights, laid.lines.size, viewH, anchor) }
    val style = laid.style
    Box(
        modifier.fillMaxSize().clipToBounds()
            .semantics {
                isTraversalGroup = true
                verticalScrollAxisRange = ScrollAxisRange({ stage.top }, { stage.most })
            }
            // Turned around: moving up with a finger goes further down the lyrics, and so does a screen reader's scroll.
            .scrollable(scroll, Orientation.Vertical, reverseDirection = true),
    ) {
        Layout(
            content = {
                for (line in laid.lines) {
                    key(line.index) {
                        ColumnLine(line, stage, pages, painter, style, ink, follow, dimFar, picked?.let { line.index in it }, onLine, onHold)
                    }
                }
                laid.credits?.let { credits ->
                    LyricsCredits(
                        credits, stage, pages, painter, style, ink,
                        Modifier.graphicsLayer {
                            translationY = stage.offset(laid.lines.size)
                            val size = if (style.moves) LyricShare.REST_SCALE else 1f
                            scaleX = size
                            scaleY = size
                            transformOrigin = credits.align.origin()
                        },
                    )
                }
            },
            modifier = Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true).graphicsLayer { translationY = -stage.top },
        ) { measurables, constraints ->
            val x = margin.roundToPx()
            val blocks = measurables.map { it.measure(Constraints()) }
            layout(constraints.maxWidth, places.contentH.roundToInt()) {
                for (i in blocks.indices) blocks[i].place(x, places.top(i).roundToInt())
            }
        }
    }
}

/** One line, in the layer that moves it. */
@Composable
private fun ColumnLine(
    line: LaidLine, stage: LyricsStage, pages: LyricsPages, painter: QuadPainter, style: LyricsStyle, ink: LyricsInk,
    follow: Follow, dimFar: Boolean, picked: Boolean?, onLine: (Int) -> Unit, onHold: ((Int) -> Unit)?,
) {
    val i = line.index
    val dim = lineDim(i, stage, follow, dimFar, picking = picked != null)
    val mark = animateFloatAsState(if (picked == true) 1f else 0f, LocalMotion.current.fadeTween(150), label = "lyricsPicked")
    LyricsLine(
        line, stage, pages, painter, style, ink, dim, mark, picked,
        onClick = { onLine(i) },
        onHold = if (onHold == null || line.time.instrumental) null else ({ onHold(i) }),
        modifier = Modifier.graphicsLayer {
            translationY = stage.offset(i)
            val size = when {
                !style.moves -> 1f
                picked != null -> mix(LyricShare.REST_SCALE, 1f, mark.value)
                else -> stage.scale(i)
            }
            scaleX = size
            scaleY = size
            transformOrigin = line.align.origin()
        },
    )
}

/** How bright the unsung words of line [i] are: always the same, or with [dimFar] less the further it is from the one being sung. */
@Composable
private fun lineDim(i: Int, stage: LyricsStage, follow: Follow, dimFar: Boolean, picking: Boolean): State<Float> {
    if (!dimFar) return remember { mutableFloatStateOf(LyricAlpha.UNSUNG) }
    // Composed again only when its own brightness changes.
    val rest by remember(i, stage, follow, picking) { derivedStateOf { LyricsLook.rest(i, stage.current, true, follow.manual || picking) } }
    return animateFloatAsState(rest, LocalMotion.current.fadeTween(500, ColorEase), label = "lyricsDim")
}

/** What a line grows and shrinks from: the middle of the edge at its side. */
private fun RowAlign.origin(): TransformOrigin = when (this) {
    RowAlign.Left -> FromLeft
    RowAlign.Center -> TransformOrigin.Center
    RowAlign.Right -> FromRight
}

private val FromLeft = TransformOrigin(0f, 0.5f)
private val FromRight = TransformOrigin(1f, 0.5f)
