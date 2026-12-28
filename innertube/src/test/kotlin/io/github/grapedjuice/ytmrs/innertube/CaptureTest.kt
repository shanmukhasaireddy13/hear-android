package io.github.grapedjuice.ytmrs.innertube

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assume.assumeTrue
import org.junit.Before
import java.io.File
import kotlin.test.Test

/**
 * Records small fixtures from the real service into `src/test/resources/fixtures`. Skipped
 * unless run with `-Dytm.live=true -Dytm.capture=true`; the offline parser tests read what
 * it wrote.
 */
class CaptureTest {
    private val api = InnerTube()
    private val dir = File("src/test/resources/fixtures")

    @Before
    fun onlyWhenAsked() = assumeTrue(System.getProperty("ytm.live") == "true" && System.getProperty("ytm.capture") == "true")

    private val dropKeys = setOf(
        "responseContext", "trackingParams", "clickTrackingParams", "loggingContext", "accessibility", "accessibilityData",
        "serviceEndpoint", "feedbackEndpoint", "toggledServiceEndpoint", "defaultServiceEndpoint", "frameworkUpdates",
        "loggingDirectives", "visibilityTracking", "impressionEndpoints", "adaptiveSections", "watchEndpointMusicSupportedConfigs_",
        "shareEntityEndpoint", "likeEndpoint", "toggledAccessibility", "defaultAccessibility", "targetId", "overlayPosition",
    )
    private val sectionKeys = setOf(
        "musicCarouselShelfRenderer", "musicShelfRenderer", "gridRenderer", "musicDescriptionShelfRenderer", "musicPlaylistShelfRenderer",
        "musicResponsiveHeaderRenderer", "tabRenderer", "musicCardShelfRenderer", "chipCloudChipRenderer", "musicNavigationButtonRenderer",
        "searchSuggestionsSectionRenderer",
    )

    private fun trim(v: JsonElement, key: String = ""): JsonElement? = when (v) {
        is JsonObject -> {
            val out = LinkedHashMap<String, JsonElement>()
            for ((k, x) in v) {
                if (k in dropKeys) continue
                trim(x, k)?.let { out[k] = it }
            }
            JsonObject(out)
        }
        is JsonArray -> {
            val sections = v.any { e -> e is JsonObject && e.keys.any { it in sectionKeys } }
            val lastIsToken = v.lastOrNull().let { it is JsonObject && "continuationItemRenderer" in it }
            val kept: List<JsonElement> = when {
                key == "thumbnails" -> if (v.size > 3) listOf(v[0], v[1], v.last()) else v.toList()
                key == "runs" || key == "flexColumns" || key == "fixedColumns" || key == "badges" || key == "buttons" || key == "tabs" -> v.toList()
                key == "continuations" -> v.toList()
                else -> {
                    val limit = if (sections) 10 else 4
                    if (v.size <= limit) v.toList() else v.take(limit) + (if (lastIsToken) listOf(v.last()) else emptyList())
                }
            }
            JsonArray(kept.mapNotNull { trim(it, key) })
        }
        JsonNull -> null
        else -> v
    }

    private fun save(name: String, v: JsonElement) {
        dir.mkdirs()
        val text = InnerTube.json.encodeToString(JsonElement.serializer(), trim(v)!!)
        File(dir, "$name.json").writeText(text)
        println("captured $name: ${text.length} chars")
    }

    private suspend fun browse(name: String, build: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit): JsonObject =
        api.call("browse", buildJsonObject(build)).also { save(name, it) }

    @Test
    fun capture(): Unit = runBlocking {
        // Search: one filtered page with its continuation, albums, artists, playlists, videos.
        val songs = api.call("search", buildJsonObject { put("query", "daft punk"); put("params", InnerTube.Filter.Songs.params) })
        save("search_songs", songs)
        val token = Parse.trackPage(songs).continuation
        if (token != null) save("search_songs_more", api.call("search", buildJsonObject { put("continuation", token) }))
        val albums = api.call("search", buildJsonObject { put("query", "after hours the weeknd"); put("params", InnerTube.Filter.Albums.params) })
        save("search_albums", albums)
        val artists = api.call("search", buildJsonObject { put("query", "the weeknd"); put("params", InnerTube.Filter.Artists.params) })
        save("search_artists", artists)
        val playlists = api.call("search", buildJsonObject { put("query", "chill hits"); put("params", InnerTube.Filter.Playlists.params) })
        save("search_playlists", playlists)
        save("search_videos", api.call("search", buildJsonObject { put("query", "daft punk"); put("params", InnerTube.Filter.Videos.params) }))

        // Album, artist, playlist.
        val albumId = Parse.cardRows(albums).map { it.target }.filterIsInstance<Target.Album>().first().id
        browse("album") { put("browseId", albumId) }
        val artistId = Parse.cardRows(artists).map { it.target }.filterIsInstance<Target.Artist>().first().id
        val artist = browse("artist") { put("browseId", artistId) }
        println("artist id $artistId")
        // A "more" page of the artist's releases, from the first shelf that has one.
        val more = artist.toString().let { Regex("\"moreContentButton\".{0,400}?\"browseId\":\"([^\"]+)\",\"params\":\"([^\"]+)\"").find(it) }
        if (more != null) {
            browse("artist_releases") { put("browseId", more.groupValues[1]); put("params", more.groupValues[2]) }
        }
        val pl = Parse.cardRows(playlists).map { it.target }.filterIsInstance<Target.Playlist>().first().id
        browse("playlist") { put("browseId", "VL$pl") }
        println("playlist id $pl")
        // A long list that continues.
        loop@ for (q in listOf("100 greatest songs of all time", "top 100 songs ever", "best of 2000s hits")) {
            val res = api.call("search", buildJsonObject { put("query", q); put("params", InnerTube.Filter.Playlists.params) })
            for (c in Parse.cardRows(res).map { it.target }.filterIsInstance<Target.Playlist>().take(6)) {
                val big = api.call("browse", buildJsonObject { put("browseId", "VL" + c.id) })
                val shelf = big["contents"]["twoColumnBrowseResultsRenderer"]["secondaryContents"]["sectionListRenderer"]["contents"][0]
                val items = shelf["musicPlaylistShelfRenderer"].let { s -> if (s.isNull) shelf["musicShelfRenderer"] else s }["contents"].items
                val bigToken = Parse.itemToken(items)
                if (bigToken != null) {
                    save("playlist_big", big)
                    save("playlist_more", api.call("browse", buildJsonObject { put("continuation", bigToken) }))
                    println("big playlist ${c.id}")
                    break@loop
                }
            }
        }

        // Up next, lyrics, related.
        val videoId = "JhulBGMA7G4"
        val next = api.call("next", buildJsonObject {
            put("videoId", videoId); put("isAudioOnly", true); put("enablePersistentPlaylistPanel", true)
        })
        save("next", next)
        val radio = api.call("next", buildJsonObject {
            put("playlistId", "RDAMVM$videoId"); put("params", "wAEB8gECeAE%3D"); put("enablePersistentPlaylistPanel", true)
            put("isAudioOnly", true); put("tunerSettingValue", "AUTOMIX_SETTING_NORMAL")
        })
        save("next_radio", radio)
        val rt = Parse.panelPage(Parse.watchNextPanel(radio)).second
        if (rt != null) {
            save("next_more", api.call("next", buildJsonObject { put("continuation", rt); put("enablePersistentPlaylistPanel", true); put("isAudioOnly", true) }))
        }
        val tabs = next["contents"]["singleColumnMusicWatchNextResultsRenderer"]["tabbedRenderer"]["watchNextTabbedResultsRenderer"]["tabs"].items
        val ids = tabs.mapNotNull { it["tabRenderer"]["endpoint"]["browseEndpoint"]["browseId"].str }
        // Lyrics are not captured: the lyrics fixtures hold invented text on purpose.
        ids.firstOrNull { it.startsWith("MPTR") }?.let { id -> browse("related") { put("browseId", id) } }
        // An album's queue: next with the album's playlist.
        val saveId = Regex("\"playlistId\":\"(OLAK5uy_[^\"]+)\"").find(File(dir, "album.json").readText())?.groupValues?.get(1)
        if (saveId != null) {
            save("next_album", api.call("next", buildJsonObject {
                put("playlistId", saveId); put("enablePersistentPlaylistPanel", true); put("isAudioOnly", true)
            }))
        }

        // Browse pages.
        browse("moods") { put("browseId", "FEmusic_moods_and_genres") }
        val moods = File(dir, "moods.json").readText()
        val params = Regex("\"browseId\":\"FEmusic_moods_and_genres_category\",\"params\":\"([^\"]+)\"").find(moods)?.groupValues?.get(1)
        if (params != null) browse("mood") { put("browseId", "FEmusic_moods_and_genres_category"); put("params", params) }
        browse("charts") {
            put("browseId", "FEmusic_charts"); put("params", "sgYPRkVtdXNpY19leHBsb3Jl")
            put("formData", buildJsonObject { put("selectedValues", JsonArray(listOf(kotlinx.serialization.json.JsonPrimitive("US")))) })
        }
        api.call("browse", buildJsonObject {
            put("browseId", "FEmusic_charts"); put("params", "sgYPRkVtdXNpY19leHBsb3Jl")
            put("formData", buildJsonObject { put("selectedValues", JsonArray(listOf(kotlinx.serialization.json.JsonPrimitive("DE")))) })
        }).also { save("charts_de", it) }
        browse("new_releases") { put("browseId", "FEmusic_new_releases_albums") }
    }
}
