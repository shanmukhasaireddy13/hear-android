package io.github.grapedjuice.ytmrs.ui.lyrics

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.ui.Ytm
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.roundToInt

/** Around the mark of a picked line, in dp. The phone's own. */
private const val MARK_X = 10f
private const val MARK_Y = 6f
private const val MARK_RADIUS = 14f

/**
 * One line with all that belongs to it, in a block as wide as the lyrics. Its words, their pictures and how they stand
 * come from elsewhere; this only draws them, again whenever the [stage] says so. Nothing in here recomposes as it is sung.
 */
@Composable
internal fun LyricsLine(
    line: LaidLine,
    stage: LyricsStage,
    pages: LyricsPages,
    painter: QuadPainter,
    style: LyricsStyle,
    ink: LyricsInk,
    /** How bright its unsung words are, and how much of the mark of a picked line there is. */
    dim: State<Float>,
    mark: State<Float>,
    /** Whether the line is picked, while lines are being picked; null when they are not. */
    picked: Boolean?,
    onClick: (() -> Unit)?,
    onHold: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val press = remember { MutableInteractionSource() }
    val note = remember(line.note) { line.note?.let { NotePainter(it) } }
    val look = remember { NoteLook() }
    val rest = stringResource(R.string.lyrics_break)
    Box(
        modifier.exactly(ceil(style.width).toInt(), line.height.roundToInt())
            .then(
                when {
                    line.note != null -> Modifier.semantics { contentDescription = rest }
                    // An empty row: nothing to say, though a tap on it plays from there.
                    line.spoken.isEmpty() -> Modifier.clearAndSetSemantics {}
                    else -> Modifier.semantics {
                        text = AnnotatedString(line.spoken)
                        if (picked != null) selected = picked
                    }
                },
            )
            .then(
                if (onClick == null && onHold == null) {
                    Modifier
                } else {
                    Modifier.combinedClickable(
                        interactionSource = press, indication = null,
                        onLongClickLabel = if (onHold == null) null else stringResource(R.string.lyrics_pick), onLongClick = onHold, onClick = onClick ?: {},
                    )
                },
            )
            .drawBehind {
                // Not once in view yet: nothing to draw, which the first frame has enough of without it.
                if (stage.tick(line.index) == 0) return@drawBehind
                drawLyricsLine(line, stage.light(line.index), pages, painter, style, ink, dim.value, mark.value, picked != null, note, look)
            },
        contentAlignment = AbsoluteAlignment.TopLeft,
    ) {
        // The press has round corners. It is a layer of its own: cut to them with the words, their glow would end in straight lines.
        if (onClick != null && line.right > line.left) {
            Box(
                Modifier.absoluteOffset { IntOffset(line.left.roundToInt(), style.pad.roundToInt()) }
                    .exactly(ceil(line.right - line.left).toInt(), (line.height - 2f * style.pad).roundToInt().coerceAtLeast(0))
                    .clip(Ytm.corners.thumb(12)).indication(press, LocalIndication.current),
            )
        }
    }
}

/** This size in px, whatever is around it. */
internal fun Modifier.exactly(width: Int, height: Int): Modifier = layout { measurable, _ ->
    val placed = measurable.measure(Constraints.fixed(width, height))
    layout(width, height) { placed.place(0, 0) }
}

/**
 * Draws [line] as it stands in [light]. While lines are being [picking], none is lit: a picked one is bright as a
 * whole, by its [mark]. [note] and [look] are for a break.
 */
internal fun DrawScope.drawLyricsLine(
    line: LaidLine,
    light: LineLight,
    pages: LyricsPages,
    painter: QuadPainter,
    style: LyricsStyle,
    ink: LyricsInk,
    dim: Float,
    mark: Float,
    picking: Boolean,
    note: NotePainter?,
    look: NoteLook,
) {
    val canvas = drawContext.canvas.nativeCanvas
    if (mark > 0f) {
        val x = MARK_X * style.dp
        val y = MARK_Y * style.dp
        drawRoundRect(
            Color(ink.text), Offset(line.left - x, style.pad - y), Size(line.right - line.left + 2f * x, line.height - 2f * style.pad + 2f * y),
            CornerRadius(MARK_RADIUS * style.dp), alpha = 0.12f * mark,
        )
    }
    if (note != null) {
        if (picking) look.opacity = 0f else noteLook(light, line.time.dur, look)
        note.draw(canvas, look, ink, ink.share(dim), style.glows)
        return
    }
    val lit = if (picking) null else light
    val words = if (picking) mix(ink.share(LyricAlpha.UNSUNG), 1f, mark) else ink.share(dim)
    line.main?.let { painter.words(canvas, it, pages, lit, style, ink, words, 1f, 0f) }
    line.background?.let { painter.words(canvas, it, pages, lit, style, ink, words, 1f, 0f) }
    // Lines far from the one being sung, where they are to be darker, take these along. They are never brighter than usual.
    val far = min(dim / LyricAlpha.UNSUNG, 1f)
    // The layer around this makes a line at rest smaller. The outline stays as wide.
    val size = when {
        !light.moves -> 1f
        picking -> mix(LyricShare.REST_SCALE, 1f, mark)
        else -> light.scale
    }
    line.roman?.let { pill ->
        val there = light.roman * far
        val dy = above(light, light.roman, pill.size)
        drawPill(pill, ink, style.dp / size, there, dy)
        pill.words?.let { painter.words(canvas, it, pages, lit, style, ink, if (picking) words else ink.share(LyricAlpha.UNSUNG), there, dy) }
        pill.still?.let { painter.still(canvas, it, pages, ink.text, ink.share(LyricAlpha.ROMAN) * there, dy) }
    }
    line.translation?.let {
        val there = light.translation * far
        painter.still(canvas, it, pages, ink.text, ink.share(LyricAlpha.TRANSLATION) * there, above(light, light.translation, it.body.font.size))
    }
}

/** Where text that has come in to [share] of the way is from its place: it comes from a little above. */
private fun above(light: LineLight, share: Float, size: Float): Float = if (light.moves) -LyricEm.DECO_RISE * size * (1f - share) else 0f
