package io.github.grapedjuice.ytmrs.cast

/**
 * What a device on the network [said] it is called, fit to show among the others: anybody there
 * can announce one. No control characters, and none that change the direction of the text around
 * it, which a right-to-left name doesn't need. Null when nothing is left. The app's other names
 * go through `shown` in :innertube, which this module does without.
 */
internal fun shownName(said: String?): String? = said
    ?.filter { c -> !c.isISOControl() && c != '\u061c' && c != '\u200e' && c != '\u200f' && c !in '\u202a'..'\u202e' && c !in '\u2066'..'\u2069' }
    ?.trim()?.ifEmpty { null }
