package io.github.grapedjuice.ytmrs.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb

/** The colors of the [most] covers used last, by the cover itself. Any thread may ask. */
internal class CoverColorCache(private val most: Int) {
    private val kept = object : LinkedHashMap<Any, CoverColors>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Any, CoverColors>?): Boolean = size > most
    }

    // The cover that played last, which other pages' covers can't push out.
    private var pinned: LastCover? = null

    operator fun get(cover: Any): CoverColors? = synchronized(kept) { kept[cover] ?: pinned?.takeIf { it.cover == cover }?.colors }

    operator fun set(cover: Any, colors: CoverColors) {
        synchronized(kept) { kept[cover] = colors }
    }

    /** Has [last]'s colors found until the next one is pinned. */
    fun pin(last: LastCover) {
        synchronized(kept) { pinned = last }
    }
}

/** The colors worked out since the app started, so a screen that opens has a known cover's in its first frame. */
internal val coverColors = CoverColorCache(32)

/** The cover that played last and its colors, as kept on the disk for the next start. */
internal data class LastCover(val cover: String, val colors: CoverColors) {
    /** As one line, the cover last, as it may have anything in it. */
    fun encode(): String = "${colors.seed.toArgb()} ${colors.accent.toArgb()} ${colors.neutral} ${colors.brightness} $cover"

    companion object {
        /** What [encode] wrote; null for anything else. */
        fun decode(line: String?): LastCover? {
            val parts = line?.split(' ', limit = 5)?.takeIf { it.size == 5 } ?: return null
            val seed = parts[0].toIntOrNull() ?: return null
            val accent = parts[1].toIntOrNull() ?: return null
            val neutral = parts[2].toBooleanStrictOrNull() ?: return null
            val brightness = parts[3].toFloatOrNull()?.takeIf { it in 0f..1f } ?: return null
            if (parts[4].isBlank()) return null
            return LastCover(parts[4], CoverColors(Color(seed), Color(accent), neutral, brightness))
        }
    }
}

/** The cover the colors start in: the [playing] one, or else the [saved] one, which is left alone with covers [hidden]. */
internal fun startCover(playing: String?, saved: String?, hidden: Boolean): String? = playing ?: saved.takeUnless { hidden }
