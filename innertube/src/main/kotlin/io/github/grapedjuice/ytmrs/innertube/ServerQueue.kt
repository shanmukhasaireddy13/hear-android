package io.github.grapedjuice.ytmrs.innertube

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The queue YouTube Music keeps for the account across devices: what the phone (or the web
 * player) last played, the way music.youtube.com picks it up when it opens. Only Premium
 * accounts have one.
 */
data class ServerQueue(
    val tracks: List<Track>,
    /** The song that was playing. */
    val index: Int,
    /** When it was last listened to, in unix seconds (0 when YouTube did not say). */
    val watchedAt: Long,
)

object ServerQueueParse {
    /** The `next` request that asks for the account's queue. */
    fun body(): JsonObject = buildJsonObject {
        put("watchNextType", "WATCH_NEXT_TYPE_GET_QUEUE")
        put("queueContextParams", "")
        put("enablePersistentPlaylistPanel", true)
        put("isAudioOnly", true)
    }

    /** The queue in a `next` answer, or null when it has none (no Premium, or nothing selected). */
    fun parse(v: JsonElement?): ServerQueue? {
        val queue = v["contents"]["singleColumnMusicWatchNextResultsRenderer"]["tabbedRenderer"]["watchNextTabbedResultsRenderer"]["tabs"][0]["tabRenderer"]["content"]["musicQueueRenderer"]
        val tracks = ArrayList<Track>()
        var index: Int? = null
        for (i in queue["content"]["playlistPanelRenderer"]["contents"].items) {
            val wrapped = i["playlistPanelVideoWrapperRenderer"]["primaryRenderer"]["playlistPanelVideoRenderer"]
            val r = if (wrapped.isNull) i["playlistPanelVideoRenderer"] else wrapped
            val t = Parse.panelItem(r) ?: continue
            if (r["selected"].bool == true) index = tracks.size
            tracks += t
        }
        val watched = queue["musicQueueConfig"]["musicQueueRestorationInfo"]["lastWatchTimestamp"]["seconds"].str?.toLongOrNull() ?: 0L
        return ServerQueue(tracks, index ?: return null, watched)
    }
}
