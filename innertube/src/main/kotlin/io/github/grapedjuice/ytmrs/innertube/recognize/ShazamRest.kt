/*
 * Copyright (C) 2026 InterTune
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * From InterTune (https://github.com/ItzSkyeYT/InterTune), changed for Aeri in December 2026.
 */

package io.github.grapedjuice.ytmrs.innertube.recognize

import java.time.DateTimeException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * How long Shazam is left alone once it turns a request away: as long as it asks for, or else 12
 * seconds, then 24, 48, 96 and at most two minutes, and never under a minute when it says there
 * were too many. Asking again right away is what keeps it refusing. Its next real answer, a match
 * or none, ends that. Times are in ms of any clock that only goes forward.
 */
internal class ShazamRest {
    private var refusals = 0
    private var until = 0L

    /** How long to wait still, at [now]; 0 when it may be asked. */
    @Synchronized
    fun left(now: Long): Long = if (refusals == 0) 0 else (until - now).coerceAtLeast(0)

    /** It gave no answer at [now]: with "too many requests" ([tooMany]), and asking for [asked] ms of rest if it said. */
    @Synchronized
    fun refused(now: Long, tooMany: Boolean, asked: Long?) {
        refusals++
        val own = (FIRST_MS shl (refusals - 1).coerceAtMost(4)).coerceAtMost(LONGEST_MS)
        until = now + (asked ?: if (tooMany) maxOf(own, TOO_MANY_MS) else own)
    }

    @Synchronized
    fun answered() {
        refusals = 0
    }

    companion object {
        private const val FIRST_MS = 12_000L
        private const val LONGEST_MS = 120_000L
        private const val TOO_MANY_MS = 60_000L

        /** The most of a Retry-After that is believed. */
        private const val MOST_ASKED_MS = 3_600_000L

        /** What a Retry-After header asks for, in ms: a number of seconds, or a date ([wallMs] is now). Null when there is none to read. */
        fun asked(header: String?, wallMs: Long): Long? {
            val value = header?.trim()?.ifEmpty { null } ?: return null
            val ms = value.toLongOrNull()?.let { if (it < 0) return null else it.coerceAtMost(MOST_ASKED_MS / 1000) * 1000 }
                ?: try {
                    ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() - wallMs
                } catch (_: DateTimeException) {
                    return null
                }
            return ms.coerceIn(0, MOST_ASKED_MS)
        }
    }
}
