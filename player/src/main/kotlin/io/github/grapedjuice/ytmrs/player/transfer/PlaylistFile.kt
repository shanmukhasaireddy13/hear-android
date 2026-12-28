package io.github.grapedjuice.ytmrs.player.transfer

import io.github.grapedjuice.ytmrs.innertube.Track

/** The kinds of file a playlist can be saved as. */
enum class ExportFormat(val ending: String, val mime: String) {
    /** For other players. ".m3u8" says that it is UTF-8; the kind is one Android adds no ending of its own for. */
    M3u("m3u8", "application/octet-stream"),

    /** For spreadsheets, and the tools that move playlists between services. */
    Csv("csv", "text/csv"),
}

/** One song of a saved playlist. */
class ExportSong(val title: String, val artists: String, val album: String, val duration: Int?, val id: String) {
    val url: String get() = "https://music.youtube.com/watch?v=$id"
}

/** Playlists as files. Each names its songs in words and links to them, so any tool finds them by one or the other. */
object PlaylistFile {
    /** What neither Android nor an SD card takes in a file's name. */
    private val ILLEGAL = Regex("""[\\/:*?"<>|\p{Cntrl}]""")

    /** A file name for the playlist [name]. */
    fun nameFor(name: String, format: ExportFormat, fallback: String): String {
        val base = name.replace(ILLEGAL, " ").replace(Regex(" +"), " ").trim().trimEnd('.').take(100).trim().ifEmpty { fallback }
        return "$base.${format.ending}"
    }

    fun write(name: String, tracks: List<Track>, format: ExportFormat): String {
        val songs = tracks.map { ExportSong(it.title, it.artistLine, it.album?.name.orEmpty(), it.duration, it.id) }
        return if (format == ExportFormat.M3u) M3u.write(name, songs) else csv(name, songs)
    }

    /** With the mark at the start by which a spreadsheet knows that it is UTF-8. */
    private fun csv(name: String, songs: List<ExportSong>): String = buildString {
        append('\uFEFF').append("Title,Artist,Album,Duration (ms),Playlist name,Video ID,URL\r\n")
        for (s in songs) {
            listOf(s.title, s.artists, s.album, s.duration?.let { it * 1000L }?.toString().orEmpty(), name, s.id, s.url).joinTo(this, ",") { cell(it) }
            append("\r\n")
        }
    }

    private fun cell(s: String): String = if (s.any { it == '"' || it == ',' || it == '\n' || it == '\r' }) "\"" + s.replace("\"", "\"\"") + "\"" else s
}
