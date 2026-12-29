package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.innertube.LyricLine
import io.github.grapedjuice.ytmrs.innertube.LyricWord
import io.github.grapedjuice.ytmrs.innertube.Lyrics
import io.github.grapedjuice.ytmrs.innertube.TranslateParse

/** Which lyric lines need a machine translation or romanization, and putting them in. Pure, so it is tested. */
object LyricsTranslation {
    /**
     * The language to translate lyrics in [language] into: [target], or [fallback] when they are
     * already in that one; null when they are in one of the languages to [leave] alone (base
     * codes). Lyrics whose source does not say their language are translated into [target].
     */
    fun into(language: String?, target: String, fallback: String?, leave: Set<String>): String? {
        val from = language?.let { TranslateParse.base(it) }?.takeIf { it.isNotEmpty() } ?: return target
        return when {
            from in leave -> null
            fallback != null && from == TranslateParse.base(target) && TranslateParse.base(fallback) != from -> fallback
            else -> target
        }
    }

    /** The indices of the sung lines not in Latin letters and without a romanization. */
    fun unromanized(lyrics: Lyrics): List<Int> =
        lyrics.lines.indices.filter { i ->
            val l = lyrics.lines[i]
            !l.instrumental && l.romanization.isNullOrBlank() && TranslateParse.nonLatin(l.text)
        }

    /**
     * [lyrics] with the romanization in place of each line that has one; the others stay, and so does
     * one that says the same, with its own times. Words
     * keep the source's own timing for them, or share the line's by their length.
     */
    fun romanized(lyrics: Lyrics): Lyrics = lyrics.copy(
        lines = lyrics.lines.map { l ->
            val text = l.romanization?.trim()
            when {
                l.instrumental || text.isNullOrEmpty() || text.equals(l.text.trim(), ignoreCase = true) -> l
                else -> l.copy(
                    text = text,
                    words = l.romanWords.ifEmpty { if (l.words.isEmpty()) emptyList() else spread(text, l.startMs, l.endMs) },
                    romanization = null,
                    romanWords = emptyList(),
                )
            }
        },
    )

    /** [text]'s words, sharing the time from [startMs] to [endMs] by their length. Spaces take none: they go with the word before them. */
    fun spread(text: String, startMs: Int, endMs: Int): List<LyricWord> {
        val words = Regex("\\S+\\s*").findAll(text.trimStart()).map { it.value }.toList()
        val total = words.sumOf { it.trim().length }.coerceAtLeast(1)
        val len = (endMs - startMs).coerceAtLeast(0).toLong()
        var done = 0
        return words.map { w ->
            val from = startMs + (len * done / total).toInt()
            done += w.trim().length
            LyricWord(from, startMs + (len * done / total).toInt(), w)
        }
    }

    /** The translation the line ships in [target], or in its base language ("pt" for "pt-PT"); null when it has none. */
    fun shipped(line: LyricLine, target: String): String? {
        val exact = line.translations[target]?.takeIf { it.isNotBlank() }
        if (exact != null) return exact
        return line.translations.entries.firstOrNull { TranslateParse.sameLanguage(it.key, target) && it.value.isNotBlank() }?.value
    }

    /** The indices of the sung lines with no shipped translation into [target]: what is asked for. */
    fun missing(lyrics: Lyrics, target: String): List<Int> =
        lyrics.lines.indices.filter { i ->
            val l = lyrics.lines[i]
            !l.instrumental && l.text.isNotBlank() && l.text.trim() != "\u266a" && shipped(l, target) == null
        }

    /**
     * [lyrics] with each line's translation into [target] (null: none) stored under it, the
     * shipped one or else [machine]'s, and [roman]'s romanization for a line without one. Both by line index.
     */
    fun apply(lyrics: Lyrics, target: String?, machine: Map<Int, String?>, roman: Map<Int, String?> = emptyMap()): Lyrics =
        lyrics.copy(
            lines = lyrics.lines.mapIndexed { i, l ->
                val t = target?.let { shipped(l, it) ?: machine[i]?.takeIf { m -> m.isNotBlank() } }
                val r = if (l.romanization.isNullOrBlank()) roman[i]?.takeIf { it.isNotBlank() } else null
                if (t == null && r == null) {
                    l
                } else {
                    l.copy(translations = if (t == null) l.translations else l.translations + (target to t), romanization = r ?: l.romanization)
                }
            },
        )
}

/** What a line shows, as it is copied and shared: its text, and nothing for a pause. */
internal fun shownText(line: LyricLine): String = if (line.instrumental) "" else LyricsTiming.lineText(line).trim()

/** The line's translation in [lang]. */
fun translationOf(line: LyricLine, lang: String?): String? =
    (lang?.let { line.translations[it] } ?: line.translations.values.firstOrNull())?.takeIf { it.isNotBlank() }
