/*
 * Copyright (C) 2026 InterTune
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * From InterTune (https://github.com/ItzSkyeYT/InterTune), changed for Aeri in December 2026.
 */

package io.github.grapedjuice.ytmrs.player.transfer

/** M3U playlists: a line about each song, then where it is. */
object M3u {
    private const val HEADER = "#EXTM3U"
    private const val SONG = "#EXTINF:"
    private const val NAME = "#PLAYLIST:"
    private val AUDIO = Regex("""\.(mp3|m4a|aac|flac|ogg|opus|wav|wma|aiff?|alac)$""", RegexOption.IGNORE_CASE)

    /** The number a file's name starts with ("03 - ", "1. ", "07 "), but not a title's own ("99 Problems"). */
    private val NUMBER = Regex("""^(\d{1,3}\s*[-.]\s*|0\d{1,2}\s+)(?=\D)""")

    /** With its header, or a plain list of music files. */
    fun looksLike(text: String): Boolean {
        val first = text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: return false
        return first.startsWith(HEADER, ignoreCase = true) || first.startsWith(SONG, ignoreCase = true) || AUDIO.containsMatchIn(first)
    }

    /**
     * The songs, by the line about each ("#EXTINF:215,Artist - Title") or, with none, by its file's
     * name. A link to YouTube Music says exactly which song it is.
     */
    fun read(text: String, fileName: String): ReadLists {
        val songs = ArrayList<WantedSong>()
        var name = fileName
        var skipped = 0
        var about: String? = null
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            when {
                line.isEmpty() -> {}
                line.startsWith(NAME, ignoreCase = true) -> line.substring(NAME.length).trim().ifEmpty { null }?.let { name = it }
                line.startsWith(SONG, ignoreCase = true) -> about = line.substring(SONG.length).take(ImportFile.LONGEST)
                line.startsWith("#") -> {}
                else -> {
                    val song = song(about, line.take(ImportFile.LONGEST))
                    if (song == null) skipped++ else songs += song
                    if (songs.size > ImportFile.MOST_SONGS) throw ImportError(ImportProblem.TooBig)
                    about = null
                }
            }
        }
        if (songs.isEmpty()) throw ImportError(ImportProblem.NoSongs)
        return ReadLists(listOf(WantedList(name, songs)), skipped)
    }

    private fun song(about: String?, place: String): WantedSong? {
        val id = ImportFile.videoId(place).takeIf { "://" in place }
        // "215,Artist - Title", with settings of the player's before the comma now and then.
        val words = about?.substringAfter(',', "")?.trim()?.ifEmpty { null }
        val length = about?.substringBefore(',')?.trim()?.substringBefore(' ')?.toDoubleOrNull()?.toInt()?.takeIf { it > 0 }
        val label = words ?: if ("://" in place) null else place.substringAfterLast('/').substringAfterLast('\\').replace(AUDIO, "").replace(NUMBER, "").trim().ifEmpty { null }
        if (label == null) return id?.let { WantedSong("", videoId = it) }
        val cut = label.indexOf(" - ")
        val artists = if (cut > 0) ImportFile.splitArtists(label.substring(0, cut), ImportFile.Joined.Guess) else emptyList()
        return WantedSong(if (cut > 0) label.substring(cut + 3).trim() else label, artists, duration = length, videoId = id)
    }

    /** One line without breaks, as every line here must be. */
    fun line(s: String): String = s.replace(Regex("\\s+"), " ").trim()

    fun write(name: String, songs: List<ExportSong>): String = buildString {
        append(HEADER).append('\n').append(NAME).append(line(name)).append('\n')
        for (s in songs) {
            append(SONG).append(s.duration ?: -1).append(',')
            if (s.artists.isNotEmpty()) append(line(s.artists)).append(" - ")
            append(line(s.title)).append('\n').append(s.url).append('\n')
        }
    }
}
