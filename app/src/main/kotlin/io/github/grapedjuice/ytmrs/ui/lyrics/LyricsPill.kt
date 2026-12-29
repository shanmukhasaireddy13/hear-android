package io.github.grapedjuice.ytmrs.ui.lyrics

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke

/** The pill of a line's romanization, [dy] further down. [dp] is one dp in px, the width of its outline. */
internal fun DrawScope.drawPill(pill: LaidPill, ink: LyricsInk, dp: Float, opacity: Float, dy: Float) =
    drawPill(pill.x, pill.y + dy, pill.w, pill.h, pill.radius, ink, dp, opacity)

/**
 * An outline drawn inside the box, and a fainter fill inside that: they don't lie over each other, or the outline
 * would come out half as strong again. As strong on a light page as on a dark one: [LyricsInk.share] is for letters.
 */
internal fun DrawScope.drawPill(x: Float, y: Float, w: Float, h: Float, radius: Float, ink: LyricsInk, dp: Float, opacity: Float) {
    if (opacity <= 0f) return
    val color = Color(ink.text)
    drawRoundRect(
        color, Offset(x + dp, y + dp), Size(w - 2 * dp, h - 2 * dp), CornerRadius((radius - dp).coerceAtLeast(0f)),
        alpha = LyricAlpha.PILL_FILL * opacity,
    )
    val half = dp / 2f
    drawRoundRect(
        color, Offset(x + half, y + half), Size(w - dp, h - dp), CornerRadius((radius - half).coerceAtLeast(0f)),
        style = strokeOf(dp), alpha = LyricAlpha.PILL_LINE * opacity,
    )
}

/** The last two strokes used, for lines at rest and the one being sung: but while a line grows, a frame makes nothing new. */
private var kept = Stroke(1f)
private var other = Stroke(1f)

private fun strokeOf(width: Float): Stroke {
    if (kept.width != width) {
        val last = kept
        kept = if (other.width == width) other else Stroke(width)
        other = last
    }
    return kept
}
