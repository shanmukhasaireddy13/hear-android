/*
 * Copyright (C) 2026 InterTune
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * From InterTune (https://github.com/ItzSkyeYT/InterTune), changed for Aeri in December 2026.
 */

package io.github.grapedjuice.ytmrs.ui

/**
 * Copying and sharing lyrics: all of them as text, or a few lines picked for a picture
 * ([LyricsCard]). What goes out is the text the Lyrics screen shows, without its timing.
 * Pure, so it is tested.
 */
object LyricsShare {
    /** The most lines a picture takes: it is read at a glance, and more would have to be small. */
    const val MOST_LINES = 5

    /**
     * The lyrics as text, from the lines shown: no spaces after a line, one empty line where the
     * screen has a gap between verses however long it is, and none at the start or the end.
     */
    fun text(lines: List<String>): String {
        val out = ArrayList<String>(lines.size)
        for (line in lines.map { it.trimEnd() }) {
            if (line.isBlank() && (out.isEmpty() || out.last().isEmpty())) continue
            out += line
        }
        while (out.lastOrNull()?.isEmpty() == true) out.removeAt(out.lastIndex)
        return out.joinToString("\n")
    }

    /** What a tap on a line does while lines are being picked. */
    sealed interface Pick {
        /** The lines picked now, by their place in the lyrics, in the order they were picked. */
        data class Picked(val lines: List<Int>) : Pick

        /** As many are picked as fit, and the tap was on another. */
        data object Full : Pick

        /** The line is empty: a gap between verses, or a pause. */
        data object Empty : Pick
    }

    /** A tap on the line at [index] of [lines], with [picked] so far: picked if it was not, put back if it was. */
    fun toggle(picked: List<Int>, index: Int, lines: List<String>): Pick = when {
        index in picked -> Pick.Picked(picked - index)
        lines.getOrNull(index).isNullOrBlank() -> Pick.Empty
        picked.size >= MOST_LINES -> Pick.Full
        else -> Pick.Picked(picked + index)
    }

    /** The picked lines in the order the song has them, whatever order they were picked in. */
    fun pickedLines(lines: List<String>, picked: kotlin.collections.Collection<Int>): List<String> =
        picked.distinct().sorted().mapNotNull { lines.getOrNull(it)?.trim()?.takeIf(String::isNotEmpty) }

    /** A name for a file about [title], which some apps show beside it: nothing in it a file name could choke on. */
    fun fileName(title: String, extension: String): String {
        val kept = title.replace(Regex("[^\\p{L}\\p{M}\\p{N} .'’_-]"), " ").replace(Regex("\\s+"), " ").trim().trim('.').take(60).trim()
        return kept.ifEmpty { "lyrics" } + "." + extension
    }
}
