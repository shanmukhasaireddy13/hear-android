/*
 * Copyright (C) 2026 InterTune
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * From InterTune (https://github.com/ItzSkyeYT/InterTune), changed for Aeri in December 2026.
 */

package io.github.grapedjuice.ytmrs.player

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * The names backups are written under, which old ones make room for new ones, and when the next
 * one is due. The time is in the name, not read from the file: a folder picked in Android's
 * picker does not promise the time a file was written, and a copy moved elsewhere and back is
 * still as old as it says.
 */
object BackupNames {
    /** How many automatic backups are kept. */
    const val KEEP = 5
    const val DAY_MS = 24 * 60 * 60 * 1000L
    const val WEEK_MS = 7 * DAY_MS

    private val stamp: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
    private const val PARTIAL = ".partial"
    private val automatic = Regex("""aeri-backup-(\d{8}-\d{6})-auto\.zip""")

    /** With the " (1)" Android puts in a name that is taken. */
    private val ours = Regex("""aeri-backup-\d{8}-\d{6}(?:-auto)?(?: \(\d+\))?\.zip""")
    private val unfinished = Regex("""aeri-backup-(\d{8}-\d{6})(?:-auto)?\.zip(?: \(\d+\))?\.partial""")

    fun name(at: LocalDateTime, auto: Boolean): String = "aeri-backup-${at.format(stamp)}${if (auto) "-auto" else ""}.zip"

    /** What [name] is written as until it is whole: a file left by a backup cut off is then never taken for one. */
    fun partial(name: String): String = name + PARTIAL

    fun isBackup(name: String): Boolean = ours.matches(name)

    /**
     * Of the files [names] in the folder, the automatic backups past the newest [keep]. Only by
     * the exact name they are given: one made by hand, or a copy somebody made, is theirs, and is
     * neither counted nor deleted.
     */
    fun toDelete(names: List<String>, keep: Int = KEEP): List<String> = names.mapNotNull { automatic.matchEntire(it) }
        // Digits of one length: the order of the text is the order of the times.
        .sortedBy { it.groupValues[1] }
        .dropLast(keep.coerceAtLeast(1))
        .map { it.value }

    /**
     * Files left behind by a backup that was cut off. An hour old at least by their name: a
     * younger one may be another phone's, still being written to the same folder.
     */
    fun leftovers(names: List<String>, now: LocalDateTime): List<String> {
        val before = now.minusHours(1).format(stamp)
        return names.filter { n -> unfinished.matchEntire(n)?.let { it.groupValues[1] < before } == true }
    }

    /**
     * How long until the next automatic backup: a week after the last one that worked, and a day
     * after one that did not. A last one in the future means the clock was set back: it counts as old.
     */
    fun waitMs(lastMs: Long, triedMs: Long, now: Long): Long {
        val due = if (lastMs in 1..now) lastMs + WEEK_MS else now
        val again = if (triedMs in 1..now && triedMs > lastMs) triedMs + DAY_MS else now
        return (maxOf(due, again) - now).coerceIn(0, WEEK_MS)
    }
}
