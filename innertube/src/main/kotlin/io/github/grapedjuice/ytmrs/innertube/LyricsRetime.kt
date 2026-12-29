package io.github.grapedjuice.ytmrs.innertube

import kotlinx.serialization.json.JsonElement
import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.roundToInt

/** A slowed or sped up version of a song takes the original's lyrics, with their times scaled. Pure functions. */
object LyricsRetime {
    enum class Edit {
        Slowed,
        SpedUp,
        ;

        /** How many times the original's length a version is, when that agrees with its name. */
        fun ratio(duration: Double, original: Double): Double? =
            (duration / original).takeIf { it in if (this == Slowed) 1.02..2.0 else 0.5..0.98 }
    }

    private val SPACE = Regex("\\s+")

    /** A name for comparing: in one width and case, single spaced. */
    private fun plainName(name: String): String = Normalizer.normalize(name, Normalizer.Form.NFKC).lowercase().trim().replace(SPACE, " ")

    private fun edit(marker: String): Edit? {
        val m = plainName(marker.replace('-', ' '))
        val plus = m.indexOf('+')
        val speed = if (plus >= 0 && m.substring(plus + 1).trim() == "reverb") m.substring(0, plus) else m
        return when (speed.trim()) {
            "slowed down", "slowed", "super slowed", "daycore" -> Edit.Slowed
            "sped up", "speed up", "nightcore" -> Edit.SpedUp
            else -> null
        }
    }

    private const val OPEN = "([{<（［｛＜【「『〈《〔⟨"
    private const val CLOSE = ")]}>）］｝＞】」』〉》〕⟩"

    /** The original's title and the edit. The marker has its own brackets, or is set off at one end of the title. */
    fun originalTitle(title: String): Pair<String, Edit>? {
        for ((i, c) in title.withIndex()) {
            val b = OPEN.indexOf(c)
            if (b < 0) continue
            val end = title.indexOf(CLOSE[b], i + 1)
            if (end < 0) continue
            val edit = edit(title.substring(i + 1, end)) ?: continue
            val original = listOf(title.substring(0, i).trim(), title.substring(end + 1).trim()).filter { it.isNotEmpty() }.joinToString(" ")
            return if (original.isEmpty()) null else original to edit
        }
        for ((i, c) in title.withIndex()) {
            if (c != '-' && c != '–' && c != '—') continue
            val lead = title.substring(0, i).trim()
            val tail = title.substring(i + 1).trim()
            if (lead.isEmpty() || tail.isEmpty()) continue
            edit(lead)?.let { return tail to it }
            edit(tail)?.let { return lead to it }
        }
        return null
    }

    /**
     * The original to look for: only for a speed edit with no usable timed lyrics of its own.
     * YouTube Music's don't count: it can give an edit the original's times.
     */
    fun lookup(q: LyricsQuery, sources: List<Lyrics>): Pair<String, Edit>? {
        if ((q.duration ?: 0) <= 0 || q.mainArtist.isBlank()) return null
        if (sources.any { it.provider != LyricsProvider.YoutubeSynced && it.sync != LyricsSync.None && it.usable }) return null
        return originalTitle(q.bareSong)
    }

    /** The original's lyrics from lrclib.net's [hits], scaled to a version [duration] seconds long. */
    fun fromLrclib(hits: List<JsonElement>, title: String, artist: String, edit: Edit, duration: Double): Lyrics? {
        val t = plainName(title)
        val a = plainName(artist)
        val found = hits.mapNotNull { h ->
            if (h["instrumental"].bool == true || h["trackName"].str?.let(::plainName) != t || h["artistName"].str?.let(::plainName) != a) return@mapNotNull null
            val length = h["duration"].double?.takeIf { it > 0 } ?: return@mapNotNull null
            val text = h["syncedLyrics"].str ?: return@mapNotNull null
            val l = LyricsClient.make(LyricsProvider.OriginalRetimed, LyricsParse.lrc(text, (length * 1000).roundToInt()), null, LyricsParse.lrcSongwriters(text))
            if (l == null || l.sync == LyricsSync.None || !l.usable) null else length to l
        }
        // The length most uploads share (within a second), then the first lyrics of that length.
        fun near(x: Double, y: Double) = abs(x - y) <= 1.0
        val center = found.maxByOrNull { (len, _) -> found.count { near(len, it.first) } }?.first ?: return null
        val (length, lyrics) = found.first { near(center, it.first) }
        val ratio = edit.ratio(duration, length) ?: return null
        return lyrics.copy(lines = lyrics.lines.map { scaled(it, ratio) })
    }

    fun scaled(l: LyricLine, ratio: Double): LyricLine {
        fun s(ms: Int) = (ms * ratio).roundToInt()
        // Start and length scaled apart, so equal lengths stay equal.
        fun end(start: Int, end: Int) = s(start) + s(end - start)
        fun word(w: LyricWord) = w.copy(startMs = s(w.startMs), endMs = end(w.startMs, w.endMs))
        return l.copy(startMs = s(l.startMs), endMs = end(l.startMs, l.endMs), words = l.words.map(::word), romanWords = l.romanWords.map(::word))
    }
}
