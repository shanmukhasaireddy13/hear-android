package io.github.grapedjuice.ytmrs.ui

import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.modifiers.TextAutoSizeLayoutScope
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import kotlin.math.ceil

/** As small as the tabs' names get to fit where there is little room: 12 sp as the phone shows it at the normal text size, however large its text is set. */
internal val LEAST_TEXT = 12.dp

/** [LEAST_TEXT] for a page's title, which can end in "…" instead. */
internal val LEAST_TITLE = 14.dp

/**
 * One line of text at its size, [full], where it fits. Where it would end in "…" it gets smaller, by whole dp
 * down to [LEAST_TITLE], and is cut only if that is still too long.
 */
internal data class FitLine(val full: TextUnit) : TextAutoSize {
    override fun TextAutoSizeLayoutScope.getFontSize(constraints: Constraints, text: AnnotatedString): TextUnit {
        fun TextLayoutResult.cut(): Boolean = isLineEllipsized(lineCount - 1)
        val whole = performLayout(constraints, text, full)
        // Text set small is under the least already.
        if (!whole.cut() || full.toPx() <= LEAST_TITLE.toPx()) return full
        val width = whole.multiParagraph.maxIntrinsicWidth
        return fittingSize(full.toPx(), LEAST_TITLE.toPx(), 1.dp.toPx(), width, constraints.maxWidth.toFloat()) {
            performLayout(constraints, text, it.toSp()).cut()
        }.toSp()
    }
}

/**
 * The largest size a whole number of [step]s under [full] at which a line is not [cut], or [least] if there is
 * none above that. Asking [cut] lays the text out, so the first size asked about is the one that should fit by
 * the line's [width] at its full size and the [room] there is; from there it is rarely more than a step.
 */
internal fun fittingSize(full: Float, least: Float, step: Float, width: Float, room: Float, cut: (Float) -> Boolean): Float {
    // How many steps down is still above the least.
    val last = ceil((full - least) / step).toInt() - 1
    if (last < 1) return minOf(full, least)
    fun size(down: Int) = full - down * step
    var down = ceil((full - full * room / width) / step).toInt().coerceIn(1, last)
    if (cut(size(down))) {
        while (down < last) if (!cut(size(++down))) return size(down)
        return least
    }
    while (down > 1 && !cut(size(down - 1))) down--
    return size(down)
}
