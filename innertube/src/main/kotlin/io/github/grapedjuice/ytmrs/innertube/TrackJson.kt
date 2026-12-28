package io.github.grapedjuice.ytmrs.innertube

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A [Track] as JSON and back, for what the app keeps on the phone (likes, history, playlists). */
object TrackJson {
    fun encode(t: Track): JsonObject = buildJsonObject {
        put("id", t.id)
        put("title", t.title)
        if (t.artists.isNotEmpty()) put("artists", JsonArray(t.artists.map(::link)))
        t.album?.let { put("album", link(it)) }
        t.duration?.let { put("duration", it) }
        if (t.thumbs.isNotEmpty()) {
            put("thumbs", JsonArray(t.thumbs.map { th -> buildJsonObject { put("url", th.url); put("w", th.width); put("h", th.height) } }))
        }
        if (t.musicVideo) put("musicVideo", true)
        if (t.video) put("video", true)
        if (t.explicit) put("explicit", true)
        t.setVideoId?.let { put("setVideoId", it) }
        t.uploadEntity?.let { put("uploadEntity", it) }
    }

    fun decode(v: JsonElement?): Track? {
        val id = v["id"].str ?: return null
        return Track(
            id = id,
            title = v["title"].str.orEmpty(),
            artists = v["artists"].items.mapNotNull(::unlink),
            album = unlink(v["album"]),
            duration = v["duration"].long?.toInt(),
            thumbs = v["thumbs"].items.mapNotNull { th ->
                Thumb(th["url"].str ?: return@mapNotNull null, th["w"].long?.toInt() ?: 0, th["h"].long?.toInt() ?: 0)
            },
            musicVideo = v["musicVideo"].bool ?: false,
            video = v["video"].bool ?: false,
            explicit = v["explicit"].bool ?: false,
            setVideoId = v["setVideoId"].str,
            uploadEntity = v["uploadEntity"].str,
        )
    }

    private fun link(l: Link): JsonObject = buildJsonObject {
        put("name", l.name)
        l.id?.let { put("id", it) }
    }

    private fun unlink(v: JsonElement?): Link? = v["name"].str?.let { Link(it, v["id"].str) }

    fun encodeList(tracks: List<Track>): JsonArray = JsonArray(tracks.map(::encode))

    fun decodeList(v: JsonElement?): List<Track> = v.items.mapNotNull(::decode)

    /** Text for a file. */
    fun write(v: JsonElement): String = InnerTube.json.encodeToString(JsonElement.serializer(), v)

    /** A file's text, or null when it is not JSON. */
    fun read(text: String): JsonElement? = runCatching { InnerTube.json.parseToJsonElement(text) }.getOrNull()
}
