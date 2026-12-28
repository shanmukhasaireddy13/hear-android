package io.github.grapedjuice.ytmrs.innertube

/** Whether it changes the direction of the text around it. Letters do that for themselves only: a right-to-left name needs none of these. */
private val Char.turnsText: Boolean
    get() = this == '\u061c' || this == '\u200e' || this == '\u200f' || this in '\u202a'..'\u202e' || this in '\u2066'..'\u2069'

/**
 * A name from somewhere else (a source, a computer, the network) fit to show among the app's own
 * text: no control characters, none that turn the text around it the other way, at most [most]
 * letters.
 */
fun shown(s: String, most: Int): String {
    val kept = s.filter { !it.isISOControl() && !it.turnsText }.trim()
    return if (kept.codePointCount(0, kept.length) <= most) kept else kept.substring(0, kept.offsetByCodePoints(0, most))
}
