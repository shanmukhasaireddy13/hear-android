/*
 * Copyright (C) 2026 InterTune
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * From InterTune (https://github.com/ItzSkyeYT/InterTune), changed for Aeri in December 2026.
 */

package io.github.grapedjuice.ytmrs.cast

/**
 * One song in the form a receiver is sent it: the server's [offer], what the song is as the app
 * has it ([mimeType]), and how that was arrived at. With [noAac] there turned out to be no AAC
 * copy of it, so a receiver that fails it has nothing else to be sent.
 */
class SongForm(val offer: CastOffer, val mimeType: String, val choice: FormatChoice, val noAac: Boolean = false) {
    companion object {
        /**
         * The form of one song for a receiver with [support] that has [refused] some types before
         * (CastFormats.choose). [prepare] readies the song as it is, or as AAC, and throws
         * [CastUnavailableException] when it can't be had so.
         *
         * A receiver that is going to get AAC anyway is asked nothing else for: the song as it is
         * would be one more lookup for every song. Where that AAC can't be had, a receiver that
         * never said what it plays is given the song as it is, since it may well play it.
         */
        fun of(support: FormatSupport, refused: Set<String>, prepare: (aac: Boolean) -> CastOffer): SongForm {
            var why: CastUnavailableException? = null
            fun aac(): SongForm? = try {
                prepare(true).let { SongForm(it, it.mimeType, FormatChoice.Aac) }
            } catch (e: CastUnavailableException) {
                why = e
                null
            }
            if (CastFormats.aacFirst(support)) aac()?.let { return it }
            val asIs = prepare(false)
            fun plain() = SongForm(asIs, asIs.mimeType, FormatChoice.AsIs, noAac = why != null)
            return when (val choice = CastFormats.choose(support, asIs.mimeType, canFetchAac = why == null, refused = refused)) {
                FormatChoice.AsIs -> plain()
                FormatChoice.Aac -> aac()?.let { SongForm(it.offer, asIs.mimeType, FormatChoice.Aac) }
                    ?: if (support == FormatSupport.Unknown) plain() else throw why!!
                is FormatChoice.Unplayable -> throw CastUnavailableException(unplayable(support, choice), why)
            }
        }

        /** What it listed goes in the message, so a report says what this receiver does play. */
        private fun unplayable(support: FormatSupport, choice: FormatChoice.Unplayable): String {
            val listed = (support as? FormatSupport.Listed)?.mimeTypes?.sorted()?.take(8)?.joinToString()
            return "It does not play ${choice.mimeType}" + (listed?.let { " (it lists $it)" } ?: "")
        }
    }
}

/** What happens when a song has played to its end on the receiver. */
enum class AfterSong {
    /** The next song is sent. */
    GO_ON,

    /** The next song is sent, held paused at its start: the sleep timer stops here. */
    GO_ON_PAUSED,

    /** There is no next song. */
    END;

    companion object {
        fun of(hasNext: Boolean, stopsHere: Boolean): AfterSong = when {
            !hasNext -> END
            stopsHere -> GO_ON_PAUSED
            else -> GO_ON
        }
    }
}

/** The receiver's volume, 0 to 1, as the whole steps a phone's volume keys and slider work in. */
object CastVolume {
    const val MAX = 100

    /** A press of a volume key: a twentieth. */
    const val KEY_STEP = 5

    fun toSteps(level: Float): Int = Math.round(level.coerceIn(0f, 1f) * MAX)

    fun toLevel(steps: Int): Float = steps.coerceIn(0, MAX) / MAX.toFloat()
}
