package io.github.grapedjuice.ytmrs.player.releases

import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Thumb
import io.github.grapedjuice.ytmrs.innertube.get
import io.github.grapedjuice.ytmrs.innertube.items
import io.github.grapedjuice.ytmrs.innertube.long
import io.github.grapedjuice.ytmrs.innertube.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.ZoneOffset

/** An album, single or EP that came out, found at [at]. [detail] is the line YouTube has for it ("Single • 2026"). */
data class NewRelease(val id: String, val title: String, val artist: Link, val detail: String, val thumbs: List<Thumb>, val at: Long) {
    /** The line under its title: the artist, and what it is where YouTube says so. */
    val line: String get() = (listOf(artist.name) + detail.split(" • ").filter { it.isNotBlank() && ReleaseRules.year(it) == null }.take(1)).joinToString(" • ")
}

/** An artist's page as it was at [at]: every release ever seen on it. */
data class SeenArtist(val at: Long, val ids: List<String>)

/**
 * What the daily check knows: each artist's releases by channel id, and the new ones found
 * lately, newest first. [untold] are the ones no notification has been about yet, [told] the
 * ones the last notification was about.
 */
data class ReleaseLog(
    val artists: Map<String, SeenArtist> = emptyMap(),
    val found: List<NewRelease> = emptyList(),
    val untold: Set<String> = emptySet(),
    val told: Set<String> = emptySet(),
) {
    fun encode(): JsonElement = buildJsonObject {
        put("artists", JsonObject(artists.mapValues { (_, a) -> JsonArray(listOf(JsonPrimitive(a.at), ids(a.ids))) }))
        put(
            "found",
            JsonArray(
                found.map { r ->
                    buildJsonObject {
                        put("id", r.id)
                        put("title", r.title)
                        put("artist", r.artist.name)
                        r.artist.id?.let { put("artistId", it) }
                        put("detail", r.detail)
                        put("at", r.at)
                        put("thumbs", JsonArray(r.thumbs.map { t -> buildJsonObject { put("url", t.url); put("w", t.width); put("h", t.height) } }))
                    }
                },
            ),
        )
        put("untold", ids(untold))
        put("told", ids(told))
    }

    companion object {
        private fun ids(l: Collection<String>) = JsonArray(l.map(::JsonPrimitive))

        /** Reads what [encode] wrote; what does not read is left out. */
        fun decode(v: JsonElement?): ReleaseLog = ReleaseLog(
            artists = (v["artists"] as? JsonObject).orEmpty().mapNotNull { (id, a) ->
                a[0].long?.let { at -> id to SeenArtist(at, a[1].items.mapNotNull { it.str }) }
            }.toMap(),
            found = v["found"].items.mapNotNull { r ->
                NewRelease(
                    id = r["id"].str ?: return@mapNotNull null,
                    title = r["title"].str ?: return@mapNotNull null,
                    artist = Link(r["artist"].str ?: return@mapNotNull null, r["artistId"].str),
                    detail = r["detail"].str.orEmpty(),
                    thumbs = r["thumbs"].items.mapNotNull(::thumb),
                    at = r["at"].long ?: 0,
                )
            },
            untold = v["untold"].items.mapNotNull { it.str }.toSet(),
            told = v["told"].items.mapNotNull { it.str }.toSet(),
        )

        private fun thumb(t: JsonElement): Thumb? = t["url"].str?.let { Thumb(it, t["w"].long?.toInt() ?: 0, t["h"].long?.toInt() ?: 0) }
    }
}

/** What counts as new, and whose turn it is. */
object ReleaseRules {
    /** An artist looked at less than this long ago has had their turn; a daily job may come somewhat early. */
    private const val REST_MS = 18 * 60 * 60 * 1000L

    /** The most artists looked at in one go. Someone who follows more has them take turns. */
    const val A_GO = 100

    /** More than this many at once is a page that reads differently now, not an artist's busy day. */
    private const val FLOOD = 4

    /** How many found ones are kept to look at. */
    const val KEPT = 60

    /** A few days around New Year in which last year's releases still count as new. */
    private const val LATE_DAYS = 7L

    /** Those of [followed] (channel ids) whose turn it is, the ones looked at longest ago first. */
    fun due(followed: List<String>, log: ReleaseLog, now: Long): List<String> =
        followed.distinct().filter { id -> log.artists[id]?.let { now - it.at !in 0 until REST_MS } ?: true }.sortedBy { log.artists[it]?.at ?: 0L }.take(A_GO)

    /**
     * [log] after [artist]'s page showed [cards]. What was not on it before is new, except:
     * the first time, when all of it is only written down (and so after a page that was empty,
     * which may just not have read well); one from an earlier year, which YouTube has put back;
     * and one just like another found lately, or found on the page of someone else who is on it.
     */
    fun seen(log: ReleaseLog, artist: Link, cards: List<Card>, now: Long): ReleaseLog {
        val id = artist.id ?: return log
        val albums = cards.mapNotNull { c -> (c.target as? Target.Album)?.let { it.id to c } }.distinctBy { it.first }
        val before = log.artists[id]
        val artists = log.artists + (id to SeenArtist(now, (before?.ids.orEmpty() + albums.map { it.first }).distinct()))
        if (before == null || before.ids.isEmpty()) return log.copy(artists = artists)
        val since = Instant.ofEpochMilli(before.at).atZone(ZoneOffset.UTC).minusDays(LATE_DAYS).year
        val fresh = albums.filter { (album, c) ->
            album !in before.ids && (year(c.detail) ?: since) >= since &&
                log.found.none { it.id == album || (it.artist.id == id && it.title == c.title && it.detail == c.detail) }
        }.map { (album, c) -> NewRelease(album, c.title, artist, c.detail, c.thumbs, now) }
        if (fresh.isEmpty() || fresh.size > FLOOD) return log.copy(artists = artists)
        return log.copy(artists = artists, found = (fresh + log.found).take(KEPT), untold = log.untold + fresh.map { it.id })
    }

    /** The page of artist [id] did not read: their turn is over all the same, so the next ones get theirs. */
    fun missed(log: ReleaseLog, id: String, now: Long): ReleaseLog =
        log.copy(artists = log.artists + (id to SeenArtist(now, log.artists[id]?.ids.orEmpty())))

    /** The year in the line under a release, when there is one. */
    fun year(detail: String): Int? = YEAR.findAll(detail).lastOrNull()?.value?.toInt()

    private val YEAR = Regex("(?<![0-9])(?:19|20)[0-9]{2}(?![0-9])")
}
