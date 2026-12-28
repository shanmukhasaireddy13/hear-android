package io.github.grapedjuice.ytmrs.innertube

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.IOException

/**
 * The song of the music video [video]: the album recording, without the video's intros and skits.
 * A [premium] account is told YouTube's own pairs; for everyone else it is a signed-out search,
 * and only a sure match counts ([SongMatch.sameSong]). With [clean], never an explicit one. Null
 * when it has none, or none that is sure.
 */
suspend fun InnerTube.songOf(video: Track, premium: Boolean, clean: Boolean): Track? {
    if (premium) {
        try {
            val v = callSignedIn("next", buildJsonObject {
                put("videoId", video.id)
                put("isAudioOnly", true)
                put("enablePersistentPlaylistPanel", true)
            })
            val paired = SongPairs.song(v, video.id)
            // YouTube pairs every music video that has a song: when it says none, there is none.
            if (paired == null || !(clean && paired.explicit)) return paired
            // Paired with its explicit version: a search may find the clean one.
        } catch (_: IOException) {
            // Searched for instead.
        }
    }
    val query = SongMatch.query(video) ?: return null
    return songsNamed(query).take(5).firstOrNull { SongMatch.sameSong(video, it) && !(clean && it.explicit) }
}

/**
 * Songs for [query] in English, asked signed out: what the app looks up by itself stays out of
 * the account's search history, and titles come as other services write them.
 */
suspend fun InnerTube.songsNamed(query: String): List<Track> = Parse.trackPage(quietSearch(query, InnerTube.Filter.Songs)).tracks

/** The song Shazam calls [title] by [artist]: only one that is surely it ([SongMatch.heardAs]), or null. */
suspend fun InnerTube.songHeard(title: String, artist: String): Track? =
    songsNamed("$title $artist".trim()).take(5).firstOrNull { SongMatch.heardAs(title, artist, it) }

/** Albums for [query], asked the same way. */
suspend fun InnerTube.albumsNamed(query: String): List<Card> = Parse.cardRows(quietSearch(query, InnerTube.Filter.Albums))

/** Videos for [query], asked the same way. */
suspend fun InnerTube.videosNamed(query: String): List<Track> = Parse.trackPage(quietSearch(query, InnerTube.Filter.Videos)).tracks

/** Songs for [query] in English, asked as the account: signed out, some releases are left out. */
suspend fun InnerTube.songsNamedAsAccount(query: String): List<Track> = Parse.trackPage(
    call("search", buildJsonObject {
        put("query", query)
        put("params", InnerTube.Filter.Songs.params)
    }, hl = YtLocale.ENGLISH.hl),
).tracks

/**
 * The songs with these [ids], asked signed out. One that is gone and the whole request fails,
 * with a 404 ([ApiError]).
 */
suspend fun InnerTube.songsWithIds(ids: List<String>): List<Track> =
    SongPairs.queued(callSignedOut("music/get_queue", buildJsonObject { put("videoIds", JsonArray(ids.map { JsonPrimitive(it) })) }))

private suspend fun InnerTube.quietSearch(query: String, filter: InnerTube.Filter): JsonElement =
    callSignedOut("search", buildJsonObject {
        put("query", query)
        put("params", filter.params)
    }, hl = YtLocale.ENGLISH.hl)

/** What a Premium account's queue pairs a music video with. */
internal object SongPairs {
    /** The songs of a `music/get_queue` answer. */
    fun queued(v: JsonElement?): List<Track> = v["queueDatas"].items.mapNotNull { q ->
        val c = q["content"]
        val paired = c["playlistPanelVideoWrapperRenderer"]["primaryRenderer"]["playlistPanelVideoRenderer"]
        Parse.panelItem(if (paired.isNull) c["playlistPanelVideoRenderer"] else paired)
    }

    /** The song of the music video [videoId] in a `next` answer. */
    fun song(v: JsonElement?, videoId: String): Track? =
        Parse.watchNextPanel(v)["contents"].items
            .map { it["playlistPanelVideoWrapperRenderer"] }
            .filter { it["primaryRenderer"]["playlistPanelVideoRenderer"]["videoId"].str == videoId }
            .flatMap { it["counterpart"].items }
            .map { it["counterpartRenderer"]["playlistPanelVideoRenderer"] }
            .firstOrNull { Parse.videoType(listOf(it["navigationEndpoint"])) == "MUSIC_VIDEO_TYPE_ATV" }
            ?.let { Parse.panelItem(it) }
}
