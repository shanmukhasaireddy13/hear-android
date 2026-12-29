package io.github.grapedjuice.ytmrs.innertube

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * The lyrics on a song's own Lyrics tab in YouTube Music. The website's page has them as plain
 * text, the mobile app's with each line's time. Always asked signed out, so looking them up
 * leaves no trace in the account.
 */
object LyricsYoutube {
    /** The version of the mobile app the timed lines are asked for as. */
    private const val VERSION = "9.50.51"

    /** Only the lines: the whole answer is over 600 KB, nearly all of it the tab's layout. */
    private const val LINES =
        "contents/elementRenderer/newElement/type/componentType/model/timedLyricsModel/lyricsData/timedLyricsData(lyricLine,cueRange)"

    /** The page of [videoId]'s Lyrics tab (`MPLY...`); null when it has none. */
    suspend fun tab(api: InnerTube, videoId: String): String? =
        PageParse.tabIds(api.callSignedOut("next", buildJsonObject { put("videoId", videoId) })).firstOrNull { it.startsWith("MPLY") }

    /** The plain lyrics of the Lyrics tab [tab]. */
    suspend fun askPlain(api: InnerTube, tab: String): Lyrics? = plain(api.callSignedOut("browse", buildJsonObject { put("browseId", tab) }))

    /** The timed lyrics of the Lyrics tab [tab], for a song [songMs] long (0 when not known). */
    suspend fun askSynced(http: OkHttpClient, tab: String, songMs: Int): Lyrics? = synced(mobileTab(http, tab), songMs)

    /**
     * The tab as the mobile app gets it, which needs no sign-in. Null when YouTube no longer
     * answers this version of the app (400): that is an answer too, so the song's other lyrics
     * are still kept.
     */
    private suspend fun mobileTab(http: OkHttpClient, tab: String): JsonElement? {
        val body = buildJsonObject {
            putJsonObject("context") {
                putJsonObject("client") {
                    put("clientName", "ANDROID_MUSIC")
                    put("clientVersion", VERSION)
                    put("hl", YtLocale.ENGLISH.hl)
                    put("gl", YtLocale.ENGLISH.gl)
                }
            }
            put("browseId", tab)
        }
        val url = "${InnerTube.ORIGIN}/youtubei/v1/browse".toHttpUrl().newBuilder()
            .addQueryParameter("prettyPrint", "false").addQueryParameter("fields", LINES).build()
        val req = Request.Builder().url(url)
            .header("User-Agent", "com.google.android.apps.youtube.music/$VERSION (Linux; U; Android 14) gzip")
            .header("X-YouTube-Client-Name", "21")
            .header("X-YouTube-Client-Version", VERSION)
            .post(InnerTube.json.encodeToString(JsonObject.serializer(), body).toRequestBody("application/json".toMediaType()))
            .build()
        http.newCall(req).await(8_000).use { resp ->
            if (resp.code == 400) return null
            if (!resp.isSuccessful) throw ApiError(resp.code, "")
            return InnerTube.json.parseToJsonElement(resp.body.wholeText())
        }
    }

    /** The plain text of the website's [page], with its source line. */
    fun plain(page: JsonElement?): Lyrics? {
        val (text, source) = PageParse.lyricsTab(page) ?: return null
        return LyricsClient.make(LyricsProvider.YoutubePlain, LyricsParse.plain(text), null, emptyList())?.copy(source = source)
    }

    /** The lines of the mobile app's [tab], when every one has its time: a music video's mostly come without. */
    fun synced(tab: JsonElement?, songMs: Int): Lyrics? {
        val model = tab["contents"]["elementRenderer"]["newElement"]["type"]["componentType"]["model"]["timedLyricsModel"]
        fun ms(v: JsonElement?) = v.str?.toIntOrNull()
        val lines = model["lyricsData"]["timedLyricsData"].items.map { l ->
            val start = ms(l["cueRange"]["startTimeMilliseconds"]) ?: return null
            val end = ms(l["cueRange"]["endTimeMilliseconds"]) ?: return null
            val text = l["lyricLine"].str ?: return null
            LyricLine(start, end, text.trim())
        }
        // Times past the song's end are another version's, as some sped up songs have. The song's
        // length is in whole seconds.
        if (songMs != 0 && lines.any { it.startMs >= songMs + 1000 }) return null
        // A note stands for a stretch nobody sings over.
        val sung = lines.filter { it.text != "♪" }
        return LyricsClient.make(LyricsProvider.YoutubeSynced, LyricsParse.withInstrumentals(sung, songMs), null, emptyList())
    }
}
