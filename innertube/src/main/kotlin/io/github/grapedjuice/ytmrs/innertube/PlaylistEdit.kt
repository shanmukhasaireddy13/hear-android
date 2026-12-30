package io.github.grapedjuice.ytmrs.innertube

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** Who can see a playlist. */
enum class Privacy(val wire: String) { Public("PUBLIC"), Unlisted("UNLISTED"), Private("PRIVATE") }

/** What `browse/edit_playlist` does about songs the playlist already has. */
enum class Dedupe(val wire: String) {
    /** Adds none and says so when some are there already. */
    Check("DEDUPE_OPTION_CHECK"),

    /** Leaves the ones it has out. */
    Drop("DEDUPE_OPTION_DROP_DUPLICATE"),

    /** Adds them again (the option that skips the check, not the songs). */
    Add("DEDUPE_OPTION_SKIP"),
}

/** The requests that change one of the account's playlists, and how their answers are read. */
object PlaylistEdit {
    private fun id(playlistId: String) = playlistId.removePrefix("VL")

    private fun edit(playlistId: String, actions: List<JsonObject>) = buildJsonObject {
        put("playlistId", id(playlistId))
        put("actions", JsonArray(actions))
    }

    /** Adds [videoIds] to the playlist. */
    fun addBody(playlistId: String, videoIds: List<String>, dedupe: Dedupe): JsonObject = edit(
        playlistId,
        videoIds.map { v ->
            buildJsonObject {
                put("action", "ACTION_ADD_VIDEO")
                put("addedVideoId", v)
                put("dedupeOption", dedupe.wire)
            }
        },
    )

    /**
     * Whether an add that used [Dedupe.Check] was refused because the playlist has some of the
     * songs: the refusal offers the same add with the check skipped, in any language.
     */
    fun asksAboutDuplicates(answer: JsonElement?): Boolean =
        answer["status"].str?.contains("SUCCEEDED")?.not() == true && answer["actions"].toString().contains("DEDUPE_OPTION_SKIP")

    /** A new name and description, and a new [privacy] when given (the page does not say what it is now). */
    fun editBody(playlistId: String, title: String, description: String, privacy: Privacy?): JsonObject = edit(
        playlistId,
        listOfNotNull(
            buildJsonObject {
                put("action", "ACTION_SET_PLAYLIST_NAME")
                put("playlistName", title)
            },
            buildJsonObject {
                put("action", "ACTION_SET_PLAYLIST_DESCRIPTION")
                put("playlistDescription", description)
            },
            privacy?.let {
                buildJsonObject {
                    put("action", "ACTION_SET_PLAYLIST_PRIVACY")
                    put("playlistPrivacy", it.wire)
                }
            },
        ),
    )

    private const val COVER_TYPE = "PLAYLIST_IMAGE_TYPE_CUSTOM_THUMBNAIL"
    private const val COVER_NAME = "studio_square_thumbnail"

    /** Makes the uploaded picture [blob] the playlist's cover; without one, takes its own picture off. */
    fun coverBody(playlistId: String, blob: String?): JsonObject = edit(
        playlistId,
        listOf(
            buildJsonObject {
                if (blob != null) {
                    put("action", "ACTION_SET_CUSTOM_THUMBNAIL")
                    putJsonObject("addedCustomThumbnail") {
                        putJsonObject("imageKey") {
                            put("type", COVER_TYPE)
                            put("name", COVER_NAME)
                        }
                        put("playlistScottyEncryptedBlobId", blob)
                    }
                } else {
                    put("action", "ACTION_REMOVE_CUSTOM_THUMBNAIL")
                    putJsonObject("deletedCustomThumbnail") {
                        put("type", COVER_TYPE)
                        put("name", COVER_NAME)
                    }
                }
            },
        ),
    )

    /**
     * Takes entries out, `(videoId, setVideoId)` pairs, in one request. Without a setVideoId
     * (an empty one) the song goes wherever it is in the playlist.
     */
    fun removeBody(playlistId: String, items: List<Pair<String, String>>): JsonObject = edit(
        playlistId,
        items.map { (video, set) ->
            buildJsonObject {
                if (set.isEmpty()) {
                    put("action", "ACTION_REMOVE_VIDEO_BY_VIDEO_ID")
                    put("removedVideoId", video)
                } else {
                    put("action", "ACTION_REMOVE_VIDEO")
                    put("removedVideoId", video)
                    put("setVideoId", set)
                }
            }
        },
    )

    /** Moves the entry [setVideoId] to just before the entry [before], or to the end. */
    fun moveBody(playlistId: String, setVideoId: String, before: String?): JsonObject = edit(
        playlistId,
        listOf(
            buildJsonObject {
                put("action", "ACTION_MOVE_VIDEO_BEFORE")
                put("setVideoId", setVideoId)
                if (before != null) put("movedSetVideoIdSuccessor", before)
            },
        ),
    )

    fun deleteBody(playlistId: String): JsonObject = buildJsonObject { put("playlistId", id(playlistId)) }

    /** Whether the answer to a delete names the playlist as deleted. */
    fun deleted(answer: JsonElement?, playlistId: String): Boolean =
        answer["command"]["commandExecutorCommand"]["commands"].items.any { it["handlePlaylistDeletionCommand"]["playlistId"].str == id(playlistId) }

    /** Whether a change was confirmed outright (a move is not reloaded, so nothing else would notice it failing). */
    fun confirmed(answer: JsonElement?): Boolean = answer["status"].str?.contains("SUCCEEDED") == true

    /**
     * The request that saves a list to the library, or takes it out (`like/like`,
     * `like/removelike`). A podcast show's page id is "MPSP" and its playlist's id.
     */
    fun saveBody(listId: String): JsonObject = buildJsonObject {
        putJsonObject("target") { put("playlistId", listId.removePrefix("MPSP")) }
    }
}

/** What a [PlaylistEdit] add found out. */
enum class AddResult {
    Added,

    /** Nothing was added: the playlist has some of the songs (asked with [Dedupe.Check]). */
    HasDuplicates,
}
