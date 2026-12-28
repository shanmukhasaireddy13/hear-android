package io.github.grapedjuice.ytmrs.innertube

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Reads whether a song is liked off its queue page. */
object LikeStatus {
    /** Whether the page [v] says [videoId] is liked; null when it does not say. */
    fun of(v: JsonElement?, videoId: String): Boolean? {
        val button = v["playerOverlays"]["playerOverlayRenderer"]["actions"].items
            .map { it["likeButtonRenderer"] }
            .firstOrNull { it["target"]["videoId"].str == videoId }
        return button["likeStatus"].str?.let { it == "LIKE" }
    }
}

/** Whether the signed-in account likes the song [videoId]; null when YouTube Music does not say. */
suspend fun InnerTube.isLiked(videoId: String): Boolean? = LikeStatus.of(
    callSignedIn("next", buildJsonObject {
        put("videoId", videoId)
        put("isAudioOnly", true)
    }),
    videoId,
)
