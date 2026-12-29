package io.github.grapedjuice.ytmrs.ui.lyrics

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.LyricLine
import io.github.grapedjuice.ytmrs.innertube.Lyrics
import io.github.grapedjuice.ytmrs.ui.LocalMotion
import io.github.grapedjuice.ytmrs.ui.LyricsTiming
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.np.PDim
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max

/** The height of a row, in em: what the letters take. */
private const val ROW = 1.21f

/**
 * Lyrics without times, scrolled by hand: a note that they have none, the lines, all as bright, with what is under each
 * of them as under timed ones, and the credits. [size] is their size in dp, from [LyricSize.plain].
 */
@Composable
internal fun PlainLyrics(
    lyrics: Lyrics,
    size: Float,
    weight: FontWeight,
    family: FontFamily,
    ink: LyricsInk,
    margin: Dp,
    romanization: Boolean,
    /** The text under a line, null for none. */
    translation: (LyricLine) -> String?,
    /** The picked lines while lines are being picked; null when they are not. Taps do something only then. */
    picked: List<Int>?,
    onLine: (Int) -> Unit,
    onHold: ((Int) -> Unit)?,
    align: RowAlign,
    /** The room between the lines, times the usual. */
    spacing: Float,
    scroll: ScrollState,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val look = remember(size, weight, family, density) {
        with(density) {
            PlainLook(
                size,
                main = plainStyle((size.dp).toSp(), weight, family),
                roman = plainStyle((size * LyricEm.ROMAN).dp.toSp(), FontWeight.SemiBold, family),
                translation = plainStyle((size * LyricEm.TRANSLATION).dp.toSp(), FontWeight.SemiBold, family),
            )
        }
    }
    val credits = creditTexts(lyrics)
    Column(modifier.fillMaxWidth().verticalScroll(scroll).padding(horizontal = margin), horizontalAlignment = align.column()) {
        Text(stringResource(R.string.lyrics_unsynced), color = PDim, fontSize = LyricDp.PLAIN_NOTE.sp, fontFamily = family, textAlign = align.text())
        Spacer(Modifier.height(LyricDp.PLAIN_NOTE_GAP.dp))
        lyrics.lines.forEachIndexed { i, line ->
            val text = LyricsTiming.lineText(line)
            PlainLine(
                text,
                roman = if (romanization) line.romanization?.besides(text) else null,
                translation = translation(line)?.besides(text),
                look, ink, align,
                picked = picked?.let { i in it },
                onClick = if (picked == null) null else ({ onLine(i) }),
                onHold = onHold?.let { hold -> { hold(i) } },
            )
            Spacer(Modifier.height(((LyricShare.PLAIN_GAP * size + LyricDp.PLAIN_GAP) * spacing).dp))
        }
        if (credits != null) {
            Spacer(Modifier.height(LyricDp.PLAIN_CREDIT_GAP.dp))
            val small = max(size * LyricEm.WRITERS, LyricDp.WRITERS_LEAST)
            credits.writers?.let { Text(it, color = PDim, fontSize = with(density) { small.dp.toSp() }, fontFamily = family, textAlign = align.text()) }
            if (credits.links.isNotEmpty()) {
                if (credits.writers != null) Spacer(Modifier.height((LyricShare.UNISON_GAP * small).dp))
                FlowRow(horizontalArrangement = align.row()) { for (link in credits.links) PlainLink(link, family) }
            }
        }
        Spacer(Modifier.height(LyricDp.PLAIN_END.dp))
    }
}

/** The type of plain lyrics. [em] is the size of the lines in dp. */
@Immutable
private class PlainLook(val em: Float, val main: TextStyle, val roman: TextStyle, val translation: TextStyle)

private fun plainStyle(size: TextUnit, weight: FontWeight, family: FontFamily) = TextStyle(
    fontFamily = family, fontSize = size, fontWeight = weight, lineHeight = ROW.em,
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
    textDirection = TextDirection.Content,
)

/** This text, unless there is none or it says the same as the [line] it is for. */
private fun String.besides(line: String): String? = takeIf { it.isNotBlank() && !it.trim().equals(line.trim(), ignoreCase = true) }

private fun RowAlign.text(): TextAlign = when (this) {
    RowAlign.Left -> TextAlign.Left
    RowAlign.Center -> TextAlign.Center
    RowAlign.Right -> TextAlign.Right
}

private fun RowAlign.column(): Alignment.Horizontal = when (this) {
    RowAlign.Left -> AbsoluteAlignment.Left
    RowAlign.Center -> Alignment.CenterHorizontally
    RowAlign.Right -> AbsoluteAlignment.Right
}

private fun RowAlign.row(): Arrangement.Horizontal = when (this) {
    RowAlign.Left -> Arrangement.Absolute.Left
    RowAlign.Center -> Arrangement.Center
    RowAlign.Right -> Arrangement.Absolute.Right
}

private fun RowAlign.box(): Alignment = when (this) {
    RowAlign.Left -> AbsoluteAlignment.TopLeft
    RowAlign.Center -> Alignment.TopCenter
    RowAlign.Right -> AbsoluteAlignment.TopRight
}

@Composable
private fun PlainLine(
    text: String, roman: String?, translation: String?, look: PlainLook, ink: LyricsInk, align: RowAlign,
    picked: Boolean?, onClick: (() -> Unit)?, onHold: (() -> Unit)?,
) {
    val motion = LocalMotion.current
    val press = remember { MutableInteractionSource() }
    val mark by animateFloatAsState(if (picked == true) 1f else 0f, motion.fadeTween(150), label = "plainPicked")
    val strength by animateFloatAsState(
        when (picked) {
            null -> ink.share(LyricAlpha.PLAIN)
            true -> 1f
            false -> ink.share(LyricAlpha.UNSUNG)
        },
        motion.fadeTween(150), label = "plainStrength",
    )
    // Left and right change places for a line read from the right.
    val at = remember(text, align) { sideOf(null, align, rtlBase(text)) }
    val color = Color(ink.text)
    val side = at.text()
    val gap = (look.em * LyricEm.DECO_GAP).dp
    Box(Modifier.fillMaxWidth(), contentAlignment = at.box()) {
        Box(
            Modifier
                .drawBehind {
                    if (mark == 0f) return@drawBehind
                    val x = 10.dp.toPx()
                    val y = 6.dp.toPx()
                    drawRoundRect(color, Offset(-x, -y), Size(size.width + 2 * x, size.height + 2 * y), CornerRadius(14.dp.toPx()), alpha = 0.12f * mark)
                }
                .then(if (picked != null) Modifier.semantics { selected = picked } else Modifier)
                .then(
                    if (onClick == null && onHold == null) {
                        Modifier
                    } else {
                        Modifier.combinedClickable(
                            interactionSource = press, indication = null,
                            onLongClickLabel = if (onHold == null) null else stringResource(R.string.lyrics_pick), onLongClick = onHold, onClick = onClick ?: {},
                        )
                    },
                ),
        ) {
            Column(horizontalAlignment = at.column()) {
                BasicText(text, style = look.main.copy(textAlign = side), color = ColorProducer { color.copy(alpha = strength) })
                if (roman != null) {
                    val em = look.em
                    Box(
                        Modifier.padding(top = gap)
                            .drawBehind {
                                drawPill(0f, 0f, size.width, size.height, (em * LyricEm.PILL_RADIUS).dp.toPx(), ink, LyricDp.PILL_LINE.dp.toPx(), 1f)
                            }
                            .padding(horizontal = (em * LyricEm.PILL_X + LyricDp.PILL_LINE).dp, vertical = (em * LyricEm.PILL_Y + LyricDp.PILL_LINE).dp),
                    ) {
                        // On two rows the text takes all the width there is; the pill goes by its widest row.
                        val rows = remember { FloatArray(2) }
                        BasicText(
                            roman,
                            Modifier.layout { measurable, limits ->
                                val placed = measurable.measure(limits.copy(minWidth = 0))
                                val left = floor(rows[0]).toInt()
                                val wide = (ceil(rows[1]).toInt() - left).coerceIn(0, placed.width)
                                layout(wide, placed.height) { placed.place(-left, 0) }
                            },
                            style = look.roman.copy(textAlign = side), color = ColorProducer { color.copy(alpha = ink.share(LyricAlpha.ROMAN)) },
                            onTextLayout = { text ->
                                rows[0] = (0 until text.lineCount).minOf { text.getLineLeft(it) }
                                rows[1] = (0 until text.lineCount).maxOf { text.getLineRight(it) }
                            },
                        )
                    }
                }
                if (translation != null) {
                    BasicText(
                        translation, Modifier.padding(top = gap), look.translation.copy(textAlign = side),
                        color = ColorProducer { color.copy(alpha = ink.share(LyricAlpha.TRANSLATION)) },
                    )
                }
            }
            // Without lines being picked a tap has nowhere to go, so it shows nothing.
            if (onClick != null) Box(Modifier.matchParentSize().clip(Ytm.corners.thumb(12)).indication(press, LocalIndication.current))
        }
    }
}

/** A part of Unison's credit. */
@Composable
private fun PlainLink(link: CreditText, family: FontFamily) {
    val opener = LocalUriHandler.current
    val press = remember { MutableInteractionSource() }
    val pressed by press.collectIsPressedAsState()
    val url = link.url
    Text(
        link.words, color = PDim, fontSize = LyricDp.PLAIN_CREDIT.sp, fontFamily = family, textDecoration = if (pressed) TextDecoration.Underline else null,
        modifier = if (url == null) Modifier else Modifier.clickable(press, indication = null, role = Role.Button) { opener.open(url) },
    )
}
