package io.github.grapedjuice.ytmrs.ui.recognize

import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.TrackJson
import io.github.grapedjuice.ytmrs.innertube.get
import io.github.grapedjuice.ytmrs.innertube.items
import io.github.grapedjuice.ytmrs.innertube.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A song that was recognized: its names as Shazam has them, and [track] when YouTube Music surely has it. */
data class Recognized(val title: String, val artist: String, val track: Track? = null) {
    fun sameSong(other: Recognized): Boolean =
        (title.equals(other.title, ignoreCase = true) && artist.equals(other.artist, ignoreCase = true)) ||
            (track != null && track.id == other.track?.id)
}

/** The songs recognized on this phone, the last one first, each once. */
object RecognizedSongs {
    const val MAX = 20

    fun add(list: List<Recognized>, song: Recognized): List<Recognized> =
        (listOf(song) + list.filter { !it.sameSong(song) }).take(MAX)

    fun encode(list: List<Recognized>): JsonArray = JsonArray(
        list.map { r ->
            buildJsonObject {
                put("title", r.title)
                put("artist", r.artist)
                r.track?.let { put("track", TrackJson.encode(it)) }
            }
        },
    )

    fun decode(v: JsonElement?): List<Recognized> = v.items.mapNotNull { r ->
        val title = r["title"].str ?: return@mapNotNull null
        Recognized(title, r["artist"].str.orEmpty(), TrackJson.decode(r["track"]))
    }.take(MAX)
}
