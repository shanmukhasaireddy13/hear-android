package io.github.grapedjuice.ytmrs.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.withSaveLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.LyricLine
import io.github.grapedjuice.ytmrs.innertube.LyricsSync
import io.github.grapedjuice.ytmrs.ui.np.PText
import io.github.grapedjuice.ytmrs.ui.np.pText

/**
 * One line. The sung line is full size and white; the others are at 38% and 95% (from the
 * leading edge). Word by word, the sung line is dim and its words light up as they are sung,
 * with a 16 soft edge and a glow.
 */
@Composable
internal fun LyricLineView(
    line: LyricLine,
    active: Boolean,
    sync: LyricsSync,
    options: LyricsOptions,
    pos: () -> Long,
    /** How bright the line is when it is not sung. */
    rest: Float,
    /** Whether the line is picked, while lines are being picked; null when they are not. */
    picked: Boolean?,
    onClick: (() -> Unit)?,
    onLongClick: (() -> Unit)?,
) {
    val motion = LocalMotion.current
    val k = options.scale
    val on by animateFloatAsState(
        if (picked ?: active || sync == LyricsSync.None) 1f else 0f,
        when (options.motion) {
            LyricsMotion.Glide -> motion.moveTween(500, Settle)
            LyricsMotion.Spring -> motion.spring(150f, 0.62f)
            LyricsMotion.Fade -> motion.fadeTween(350, ColorEase)
        },
        label = "lineOn",
    )
    // Dark text fades into a light page sooner than white into a dark one.
    val dim by animateFloatAsState(if (Ytm.light) rest + (1f - rest) * 0.22f else rest, motion.fadeTween(500, ColorEase), label = "lineRest")
    val grow = if (options.motion == LyricsMotion.Fade) 0f else 0.05f
    val mark by animateFloatAsState(if (picked == true) 1f else 0f, motion.fadeTween(150), label = "linePicked")
    val ink = PText
    // Sung word by word. A line of background vocals alone has no words of its own to light: it is lit whole.
    val words = sync == LyricsSync.Word && active && picked == null && !line.instrumental && line.text.isNotBlank() && LyricsTiming.mainWords(line).isNotEmpty()
    val bright = { (dim + (1f - dim) * on).coerceIn(0f, 1f) }
    val align = when (options.align) {
        LyricsAlign.Left -> TextAlign.Start
        LyricsAlign.Center -> TextAlign.Center
        LyricsAlign.Right -> TextAlign.End
    }
    val origin = TransformOrigin(options.align.ordinal / 2f, 0.5f)
    val press = remember { MutableInteractionSource() }
    Box(
        Modifier.padding(bottom = (20 * k * LyricsLook.SPACINGS[options.spacing]).dp)
            .graphicsLayer {
                // Its words light by themselves, each at once: only the unsung ones come up with the line.
                alpha = if (words) 1f else bright()
                val s = 1f - grow + grow * on
                scaleX = s
                scaleY = s
                transformOrigin = origin
            }
            .drawBehind {
                if (mark == 0f) return@drawBehind
                val dx = 10.dp.toPx()
                val dy = 6.dp.toPx()
                drawRoundRect(ink.copy(alpha = 0.12f * mark), Offset(-dx, -dy), Size(size.width + 2 * dx, size.height + 2 * dy), CornerRadius(14.dp.toPx()))
            }
            .then(if (picked != null) Modifier.semantics { selected = picked } else Modifier)
            .then(
                if (onClick == null && onLongClick == null) {
                    Modifier
                } else {
                    Modifier.combinedClickable(
                        interactionSource = press, indication = null,
                        onLongClickLabel = stringResource(R.string.lyrics_pick), onLongClick = onLongClick, onClick = onClick ?: {},
                    )
                },
            ),
    ) {
        Column(horizontalAlignment = options.align.horizontal()) {
            if (line.instrumental || line.text.isBlank()) {
                Text("• • •", color = pText(0.3f), fontSize = 22.sp, letterSpacing = 0.3.em, fontWeight = FontWeight.ExtraBold)
                return@Column
            }
            val style = TextStyle(fontFamily = uiFont, fontSize = (30 * k).sp, fontWeight = FontWeight(LyricsLook.WEIGHTS[options.weight]), lineHeight = 1.24.em, letterSpacing = (-0.015).em, textAlign = align)
            val text = LyricsTiming.lineText(line)
            if (words) {
                val unsung = pText(0.42f).alpha
                WordLine(line, text, style, { dim + (unsung - dim) * on.coerceIn(0f, 1f) }, pos)
            } else {
                Text(text, color = PText, style = style)
            }
            val under = if (words) Modifier.graphicsLayer { alpha = bright() } else Modifier
            if (options.romanization) line.romanization?.takeIf { it.isNotBlank() }?.let {
                Text(it, color = pText(0.6f), style = style.copy(fontSize = (30 * k * 0.6f).sp, fontWeight = FontWeight.SemiBold, lineHeight = 1.3.em), modifier = under)
            }
            if (options.translation) translationOf(line, options.target)?.let {
                Text(it, color = pText(0.62f), style = style.copy(fontSize = (30 * k * 0.56f).sp, fontWeight = FontWeight.SemiBold, lineHeight = 1.3.em), modifier = under)
            }
        }
        // The press has round corners. It is a layer of its own: cut to them with the words, their glow would end in straight lines.
        // Plain lyrics have nowhere to go on a tap, so a tap there shows nothing.
        if (onClick != null) Box(Modifier.matchParentSize().clip(Ytm.corners.thumb(12)).indication(press, LocalIndication.current))
    }
}

internal fun LyricsAlign.horizontal(): Alignment.Horizontal = when (this) {
    LyricsAlign.Left -> Alignment.Start
    LyricsAlign.Center -> Alignment.CenterHorizontally
    LyricsAlign.Right -> Alignment.End
}

/** What a line shows, as it is copied and shared: its text, and nothing for a pause. */
internal fun shownText(line: LyricLine): String = if (line.instrumental) "" else LyricsTiming.lineText(line).trim()

/** The line's translation in [lang]. */
fun translationOf(line: LyricLine, lang: String?): String? =
    (lang?.let { line.translations[it] } ?: line.translations.values.firstOrNull())?.takeIf { it.isNotBlank() }

/** A line's text as it is laid out. */
private class Laid(val text: TextLayoutResult) {
    /** The rows with both left-to-right and right-to-left letters in them: what is sung there isn't all on one side. */
    val mixed = BooleanArray(text.lineCount) { row ->
        val start = text.getLineStart(row)
        (start + 1 until text.getLineEnd(row, visibleEnd = true)).any { text.getBidiRunDirection(it) != text.getBidiRunDirection(start) }
    }

    /** Where letter [i] is sung up to when [share] of it is, across the row. */
    fun at(i: Int, share: Float): Float {
        val box = text.getBoundingBox(i)
        val ltr = text.getBidiRunDirection(i) == ResolvedTextDirection.Ltr
        return if (ltr) box.left + box.width * share else box.right - box.width * share
    }

    /** What is sung of the text when [share] of the [word] is. */
    fun sung(word: IntRange, share: Float, soft: Float): Sung {
        // The lit point: a fraction of the way through the sung word.
        val upTo = word.first + (word.last + 1 - word.first) * share
        var row = 0
        // Without the space a row ends in: its last word is all of it sung before that.
        while (row < text.lineCount && upTo >= text.getLineEnd(row, visibleEnd = true)) row++
        if (row == text.lineCount || upTo <= text.getLineStart(row)) return Sung(row, null)
        // The part of the word that is in this row.
        val start = text.getLineStart(row)
        val first = word.first.coerceAtLeast(start)
        val last = word.last.coerceIn(first, text.getLineEnd(row, visibleEnd = true) - 1)
        val from = at(first, 0f)
        val to = at(last, 1f)
        val letter = upTo.toInt()
        val x = if (letter > last) to else at(letter, upTo - letter)
        val (solid, gone) = LyricsTiming.litEdge(from, to, x, soft)
        return Sung(row, SungWord(start, first, from, to, solid, gone, LyricsTiming.glowEnd(from, to, x, soft), if (first == start) LyricsTiming.glowStrength(from, to, x, soft) else 1f))
    }
}

/** What is sung: all of the first [rows] rows, and in the one after them up to the [word], if any of that one is. */
private class Sung(val rows: Int, val word: SungWord?)

/**
 * The word being sung, across its row: [from] here [to] there, lit up to [solid] and not from [gone] on, with a glow
 * that is gone at [glowEnd] and has come up to [strength]. The row begins with letter [start], the word with [first].
 */
private class SungWord(
    val start: Int, val first: Int, val from: Float, val to: Float,
    val solid: Float, val gone: Float, val glowEnd: Float, val strength: Float,
)

/** The sung line, word by word: its text, [unsung] strong, and the sung part drawn over it lit, read each frame in the draw. */
@Composable
private fun WordLine(line: LyricLine, text: String, style: TextStyle, unsung: () -> Float, pos: () -> Long) {
    var layout by remember { mutableStateOf<Laid?>(null) }
    val words = remember(line) { LyricsTiming.mainWords(line) }
    val ranges = remember(line) { LyricsTiming.wordRanges(line) }
    val density = LocalDensity.current
    val soft = with(density) { 8.dp.toPx() }
    val ink = PText
    val lit = Ytm.lit
    // None on a light page.
    val glow = Ytm.litGlow.takeIf { it.alpha > 0f }?.let { Shadow(it, Offset.Zero, 14f) }
    val layer = remember { Paint() }
    val mask = remember { Paint().apply { blendMode = BlendMode.DstIn } }
    Text(
        text, color = ink, style = style, onTextLayout = { layout = Laid(it) },
        modifier = Modifier.drawWithContent {
            val laid = layout ?: return@drawWithContent
            val p = pos()
            val w = LyricsTiming.wordAt(words, p)
            val sung = if (w < 0) null else laid.sung(ranges[w], LyricsTiming.wordProgress(words[w], p), soft)
            if (sung != null && glow != null) drawGlow(laid, sung, lit, glow, soft, layer, mask)
            // Told to have no shadow each time: the text keeps the last one it was drawn with.
            drawText(laid.text, color = ink.copy(alpha = unsung()), shadow = Shadow.None)
            if (sung != null) drawLit(laid, sung, lit)
        },
    )
}

/** The letters that are sung, in [lit], the one being sung with a soft edge. */
private fun DrawScope.drawLit(laid: Laid, sung: Sung, lit: Color) {
    val l = laid.text
    // Letters reach a little out of their row's box at its sides.
    val side = 8.dp.toPx()
    if (sung.rows > 0) {
        val bottom = if (sung.rows == l.lineCount) size.height + side else l.getLineBottom(sung.rows - 1)
        clipRect(-side, -side, size.width + side, bottom) { drawText(l, color = lit, shadow = Shadow.None) }
    }
    val word = sung.word ?: return
    val top = l.getLineTop(sung.rows)
    val bottom = l.getLineBottom(sung.rows)
    // Its alpha is the text style's own unless one is given.
    fun sweep() = drawText(
        l, brush = Brush.horizontalGradient(listOf(lit, lit.copy(alpha = 0f)), startX = word.solid, endX = word.gone, tileMode = TileMode.Clamp),
        alpha = 1f, shadow = Shadow.None,
    )
    if (laid.mixed[sung.rows]) {
        if (word.first > word.start) clipPath(l.getPathForRange(word.start, word.first)) { drawText(l, color = lit, shadow = Shadow.None) }
        clipRect(minOf(word.from, word.to), top, maxOf(word.from, word.to), bottom) { sweep() }
    } else {
        clipRect(-side, top, size.width + side, bottom) { sweep() }
    }
}

/**
 * The [glow] around the letters that are sung. All of the text's is drawn, in a layer, and then taken away
 * where nothing is sung: softly after the word being sung, and under the last row with light in it. It has
 * room on every side for all of its blur. Under the letters themselves there is none, or those not sung yet,
 * which are see-through, would look lit by it.
 */
private fun DrawScope.drawGlow(laid: Laid, sung: Sung, lit: Color, glow: Shadow, soft: Float, layer: Paint, mask: Paint) {
    val l = laid.text
    val word = sung.word
    val rows = if (word != null) sung.rows + 1 else sung.rows
    if (rows == 0) return
    val room = ShadowBlur.room(glow.blurRadius).toFloat()
    val end = l.getLineBottom(rows - 1)
    val fade = (end - l.getLineTop(rows - 1)) * 0.2f
    val all = rows == l.lineCount
    val bounds = Rect(-room, -room, size.width + room, if (all) size.height + room else end + fade)
    val out = listOf(Color.Black, Color.Transparent)
    fun fill(brush: Brush, blendMode: BlendMode = BlendMode.SrcOver) = drawRect(brush, bounds.topLeft, bounds.size, blendMode = blendMode)
    /** Kept from [a] to [b], and less and less of it on to [before] and to [after]. */
    fun band(before: Float, a: Float, b: Float, after: Float, strength: Float) {
        val whole = after - before
        val keep = Color.Black.copy(alpha = strength)
        val first = ((a - before) / whole).coerceIn(0f, 1f)
        fill(Brush.horizontalGradient(0f to Color.Transparent, first to keep, ((b - before) / whole).coerceIn(first, 1f) to keep, 1f to Color.Transparent, startX = before, endX = after))
    }
    val canvas = drawContext.canvas
    clipRect(bounds.left, bounds.top, bounds.right, bounds.bottom) {
        canvas.withSaveLayer(bounds, layer) {
            drawText(l, color = lit, shadow = glow)
            drawText(l, color = Color.Black, shadow = Shadow.None, blendMode = BlendMode.DstOut)
            if (word != null) canvas.withSaveLayer(bounds, mask) {
                // The rows before it glow all along, and a little into this one.
                if (sung.rows > 0) l.getLineTop(sung.rows).let { fill(Brush.verticalGradient(out, startY = it, endY = it + fade)) }
                if (laid.mixed[sung.rows]) {
                    // What was sung in this row before the word can be on both sides of it, and apart.
                    val letters = (word.start until word.first).map { i -> l.getBoundingBox(i).let { it.left to it.right } }
                    for ((a, b) in LyricsTiming.joined(letters)) band(a - soft, a, b, b + soft, 1f)
                    band(if (word.to < word.from) word.from + soft else word.from - soft, word.from, word.solid, word.glowEnd, word.strength)
                } else {
                    fill(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = word.strength), Color.Transparent), startX = word.solid, endX = word.glowEnd))
                }
            }
            if (!all) fill(Brush.verticalGradient(out, startY = end, endY = end + fade), BlendMode.DstIn)
        }
    }
}
