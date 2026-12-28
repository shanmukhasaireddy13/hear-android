package io.github.grapedjuice.ytmrs.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow

/**
 * The one line under a row's title, whose links ([linkedText]) open with a tap on their own
 * words. A finger anywhere else on it is the row's, and so is one that stays for a long press:
 * a row that can't tell by itself, once a link has the finger, gives [onHold].
 *
 * A text the framework finds links in is laid out twice, and has a box, a clickable and a
 * coroutine for every link: too much for each row that scrolls into view. This one draws plain
 * text and looks where the finger is. A screen reader is told of the links as before.
 */
@Composable
internal fun LinkLine(line: AnnotatedString, color: Color, style: TextStyle, onHold: (() -> Unit)? = null) {
    val links = remember(line) { line.getLinkAnnotations(0, line.length) }
    // The link under the finger, or -1.
    var held by remember(line) { mutableIntStateOf(-1) }
    val laid = remember { arrayOfNulls<TextLayoutResult>(1) }
    val hold by rememberUpdatedState(onHold)
    val haptics = LocalHapticFeedback.current
    val words = remember(line, held) {
        buildAnnotatedString {
            append(line.text)
            val link = links.getOrNull(held)
            val pressed = link?.item?.styles?.pressedStyle
            if (link != null && pressed != null) addStyle(pressed, link.start, link.end)
        }
    }
    val touch = if (links.isEmpty()) Modifier else Modifier.clearAndSetSemantics { text = line }.pointerInput(line) {
        awaitEachGesture {
            val down = awaitFirstDown()
            val at = laid[0]?.linkAt(down.position, links) ?: -1
            if (at < 0) return@awaitEachGesture
            down.consume()
            try {
                var over = false
                var up = withTimeoutOrNull(PRESS_SHOWS_MS) { waitForUpOrCancellation().also { over = true } }
                if (!over) {
                    held = at
                    up = withTimeoutOrNull(minOf(LONG_PRESS_MS, viewConfiguration.longPressTimeoutMillis) - PRESS_SHOWS_MS) { waitForUpOrCancellation().also { over = true } }
                }
                if (up != null) {
                    up.consume()
                    val link = links[at].item
                    link.linkInteractionListener?.onClick(link)
                } else if (!over) {
                    held = -1
                    val menu = hold ?: return@awaitEachGesture
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    menu()
                    // The rest of this touch belongs to the long press.
                    do {
                        val e = awaitPointerEvent()
                        e.changes.forEach { it.consume() }
                    } while (e.changes.any { it.pressed })
                }
            } finally {
                held = -1
            }
        }
    }
    Text(words, modifier = touch, color = color, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis, onTextLayout = { laid[0] = it })
}

/** A finger has to stay this long for its link to light up: one that lands to scroll the list is gone by then. */
private const val PRESS_SHOWS_MS = 100L

/** Which of [links] has the words at [at], or -1; what the line cut off at its end isn't there. */
private fun TextLayoutResult.linkAt(at: Offset, links: List<AnnotatedString.Range<LinkAnnotation>>): Int {
    if (at.y < 0f || at.y > size.height) return -1
    val end = getLineEnd(0, visibleEnd = true)
    return links.indexOfFirst { l ->
        if (l.start >= end) return@indexOfFirst false
        val a = getHorizontalPosition(l.start, usePrimaryDirection = true)
        val b = getHorizontalPosition(minOf(l.end, end), usePrimaryDirection = true)
        at.x >= minOf(a, b) && at.x <= maxOf(a, b)
    }
}
