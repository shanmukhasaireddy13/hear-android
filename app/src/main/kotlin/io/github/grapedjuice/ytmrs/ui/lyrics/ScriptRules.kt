package io.github.grapedjuice.ytmrs.ui.lyrics

import java.text.Bidi
import java.text.BreakIterator
import java.util.Locale

/*
 * What a script asks of the lyrics: which way it reads, and whether its letters can be drawn one by one. Pure.
 */

private const val ZWJ = 0x200D

private inline fun CharSequence.anyCodePoint(test: (Int) -> Boolean): Boolean {
    var i = 0
    while (i < length) {
        val c = Character.codePointAt(this, i)
        if (test(c)) return true
        i += Character.charCount(c)
    }
    return false
}

private fun rtlLetter(c: Int) = c in 0x0590..0x08FF || c in 0xFB1D..0xFDFF || c in 0xFE70..0xFEFF || c in 0x10800..0x10FFF || c in 0x1E800..0x1EFFF

/** Digits read from the left in right-to-left scripts too. */
private fun digit(c: Int) = when (Character.getDirectionality(c)) {
    Character.DIRECTIONALITY_EUROPEAN_NUMBER, Character.DIRECTIONALITY_ARABIC_NUMBER -> true
    else -> false
}

/** Whether there are letters of a right-to-left script in [text]. */
internal fun hasRtl(text: CharSequence): Boolean = text.anyCodePoint(::rtlLetter)

/** Whether a word is shaped, and swept, from the right: [hasRtl], but not for digits alone. */
internal fun readsRtl(word: CharSequence): Boolean = word.anyCodePoint { rtlLetter(it) && !digit(it) }

/** Whether a line reads from the right: its first letter with a direction does. */
internal fun rtlBase(text: CharSequence): Boolean =
    hasRtl(text) && !Bidi(text.toString(), Bidi.DIRECTION_DEFAULT_LEFT_TO_RIGHT).baseIsLeftToRight()

/** Whether letters in [text] join to their neighbors, as in Arabic and its kin. */
internal fun joiningScript(text: CharSequence): Boolean = text.anyCodePoint {
    it in 0x0600..0x06FF || it in 0x0700..0x074F || it in 0x0750..0x077F || it in 0x0780..0x07BF || it in 0x0840..0x085F ||
        it in 0x08A0..0x08FF || it in 0x1800..0x18AF || it in 0xFB50..0xFDFF || it in 0xFE70..0xFEFF
}

/** Whether a line along the top holds the letters together (Hindi, Bengali, Punjabi): it would break as they float. */
internal fun joinedOnTop(text: CharSequence): Boolean = text.anyCodePoint { it in 0x0900..0x0A7F || it in 0xA8E0..0xA8FF }

/** Whether the letters of a group of words can move one by one. */
internal fun movesByLetter(group: CharSequence): Boolean = !hasRtl(group) && !joiningScript(group) && !joinedOnTop(group)

/** [text] in letters as they are read: with their accents, and an emoji in one piece. */
internal fun graphemes(text: String): List<String> {
    // Nothing up to here joins what is before it.
    if (text.all { it.code in 0x20..0x2FF }) return text.map { it.toString() }
    val out = ArrayList<String>()
    val at = BreakIterator.getCharacterInstance(Locale.ROOT)
    at.setText(text)
    var from = at.first()
    var until = at.next()
    while (until != BreakIterator.DONE) {
        val piece = text.substring(from, until)
        // Older systems take joined emoji and flags apart.
        if (out.isNotEmpty() && sticks(out.last(), piece)) out[out.lastIndex] += piece else out += piece
        from = until
        until = at.next()
    }
    return out
}

private fun sticks(before: String, piece: String): Boolean {
    val c = piece.codePointAt(0)
    return before.codePointBefore(before.length) == ZWJ || c == ZWJ || c == 0x20E3 || c in 0xFE00..0xFE0F || c in 0x1F3FB..0x1F3FF || c in 0xE0020..0xE007F ||
        flagLetter(c) && flagLetter(before.codePointAt(0)) && before.length == 2
}

private fun flagLetter(c: Int) = c in 0x1F1E6..0x1F1FF

/**
 * A word cut where it turns from right-to-left letters to others or to digits, or back: each piece is shaped
 * one way. What has no direction, a hyphen say, stays with the piece that reads as the line does ([rtl]), and is
 * a piece of its own at the ends of a right-to-left word in a line from the left: a comma after it goes on its right.
 */
internal fun directions(word: String, rtl: Boolean): List<String> {
    if (!hasRtl(word)) return listOf(word)
    val out = ArrayList<String>()
    var from = 0
    var last: Boolean? = null
    var lastEnd = 0
    var i = 0
    while (i < word.length) {
        val c = word.codePointAt(i)
        val end = i + Character.charCount(c)
        val turn = when {
            digit(c) || Character.getDirectionality(c) == Character.DIRECTIONALITY_LEFT_TO_RIGHT -> false
            rtlLetter(c) -> true
            else -> null
        }
        if (turn != null) {
            val cut = when {
                last == null -> if (turn && !rtl) i else from
                last == turn -> from
                last == rtl -> i
                else -> lastEnd
            }
            if (cut > from) out += word.substring(from, cut)
            from = cut
            last = turn
            lastEnd = end
        } else if (Character.getType(c) == Character.NON_SPACING_MARK.toInt() || Character.getType(c) == Character.FORMAT.toInt()) {
            lastEnd = end
        }
        i = end
    }
    if (last == true && !rtl && lastEnd < word.length) {
        out += word.substring(from, lastEnd)
        from = lastEnd
    }
    out += word.substring(from)
    return out
}
