package io.github.grapedjuice.ytmrs.innertube

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.security.MessageDigest

/**
 * The signed-in Google session: the youtube.com cookies the sign-in page left, which
 * account slot they are for ([sessionIndex], X-Goog-AuthUser), the brand channel to act as
 * ([pageId], X-Goog-PageId; null for the account's own), and the signed-in browser's
 * visitor ID, which signed-in requests carry instead of an anonymous one.
 */
data class Session(
    val cookie: String,
    val sessionIndex: Int = 0,
    val pageId: String? = null,
    val visitorData: String? = null,
    /**
     * The Google account's own ID (from `datasyncId`), the same across sign-ins: what the
     * listening history tells accounts apart by. Null for sessions saved before it was kept.
     */
    val user: String? = null,
) {
    /**
     * Which account and channel the listening history files plays under: a short hash, never
     * the IDs themselves (the desktop app makes the same one). Null until the account's ID is known.
     */
    fun historyKey(): String? {
        val hash = MessageDigest.getInstance("SHA-256").digest("${user ?: return null}|${pageId.orEmpty()}".toByteArray())
        return hash.take(8).joinToString("") { "%02x".format(it) }
    }

    /** The account and channel this acts as. */
    val who: Who get() = Who(user ?: sha1Hex("$sessionIndex ${cookieValue(SESSION_COOKIE)}"), pageId)

    /** Whether this and [other] can be the same Google account: not when both know theirs, and they differ. */
    internal fun maySignInAs(other: Session): Boolean = user == null || other.user == null || user == other.user

    /** A cookie's value, or null when the session has no such cookie. */
    fun cookieValue(name: String): String? = cookie.split(';').firstNotNullOfOrNull { kv ->
        val t = kv.trim()
        if (t.startsWith("$name=")) t.substring(name.length + 1) else null
    }

    /**
     * The `Authorization` header the web clients send for [origin] at [nowSec]: a
     * `SAPISIDHASH` and, when the cookies are there, its `SAPISID1PHASH` and `SAPISID3PHASH`
     * siblings, each `<ts>_<sha1("<ts> <cookie> <origin>")>`. Null without a SAPISID cookie.
     */
    fun authorization(origin: String, nowSec: Long): String? {
        val parts = SCHEMES.mapNotNull { (scheme, name) ->
            val sid = cookieValue(name) ?: return@mapNotNull null
            "$scheme ${nowSec}_${sha1Hex("$nowSec $sid $origin")}"
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" ")
    }

    /** The headers that make a request to [origin] signed in. */
    fun headers(origin: String, nowSec: Long): List<Pair<String, String>> = buildList {
        add("Cookie" to cookie)
        authorization(origin, nowSec)?.let { add("Authorization" to it) }
        add("X-Goog-AuthUser" to sessionIndex.toString())
        pageId?.let { add("X-Goog-PageId" to it) }
    }

    /**
     * Google keeps a session alive by replacing its cookies as it is used, and treats a copy
     * that never takes the new ones as stolen. This session with [setCookies] (`Set-Cookie`
     * lines) applied, or null when they change nothing. Only youtube.com-wide cookies count;
     * deletions are left out (a revoked session shows in signed-out answers instead).
     * [year] is this year, for telling expired cookies apart.
     */
    fun updated(setCookies: List<String>, year: Int): Session? {
        val jar = cookie.split(';').mapNotNull { kv ->
            val t = kv.trim()
            val i = t.indexOf('=')
            if (i <= 0) null else t.substring(0, i) to t.substring(i + 1)
        }.toMutableList()
        var changed = false
        for (line in setCookies) {
            val parts = line.split(';')
            val first = parts.firstOrNull()?.trim() ?: continue
            val eq = first.indexOf('=')
            if (eq <= 0) continue
            val name = first.substring(0, eq)
            val value = first.substring(eq + 1)
            fun attr(key: String): String? = parts.drop(1).firstNotNullOfOrNull { a ->
                val t = a.trim()
                val i = t.indexOf('=')
                if (i > 0 && t.substring(0, i).equals(key, ignoreCase = true)) t.substring(i + 1).trim() else null
            }
            val wide = attr("domain")?.trimStart('.')?.equals("youtube.com", ignoreCase = true) == true
            val gone = value.isEmpty() ||
                attr("max-age")?.toLongOrNull()?.let { it <= 0 } == true ||
                attr("expires")?.split(Regex("[^0-9]+"))?.firstOrNull { it.length == 4 }?.toIntOrNull()?.let { it < year } == true
            if (!wide || gone || !first.fitsHeader()) continue
            val i = jar.indexOfFirst { it.first == name }
            when {
                i < 0 -> {
                    jar += name to value
                    changed = true
                }
                jar[i].second != value -> {
                    jar[i] = name to value
                    changed = true
                }
            }
        }
        return if (changed) copy(cookie = jar.joinToString("; ") { "${it.first}=${it.second}" }) else null
    }

    fun toJson(): String = InnerTube.json.encodeToString(
        JsonObject.serializer(),
        buildJsonObject {
            put("cookie", cookie)
            put("sessionIndex", sessionIndex)
            pageId?.let { put("pageId", it) }
            visitorData?.let { put("visitorData", it) }
            user?.let { put("user", it) }
        },
    )

    /**
     * This session if it can be sent at all: a cookie or channel that doesn't fit in a header, from a
     * damaged file or a made-up backup, is no session. A visitor ID that doesn't is left out.
     */
    private fun sendable(): Session? = when {
        !cookie.fitsHeader() || pageId?.fitsHeader() == false -> null
        visitorData?.fitsHeader() == false -> copy(visitorData = null)
        else -> this
    }

    /** For logs: never the cookies. */
    override fun toString(): String = "Session(index=$sessionIndex, channel=${pageId != null})"

    companion object {
        private val SCHEMES = listOf("SAPISIDHASH" to "SAPISID", "SAPISID1PHASH" to "__Secure-1PAPISID", "SAPISID3PHASH" to "__Secure-3PAPISID")

        /** The cookie only a signed-in session has. */
        const val SESSION_COOKIE = "SAPISID"

        /** The session saved as [text]. Null, which counts as signed out, when it can't be read or sent. */
        fun fromJson(text: String): Session? = runCatching {
            val o = InnerTube.json.parseToJsonElement(text).jsonObject
            Session(
                cookie = o["cookie"].str ?: return null,
                sessionIndex = o["sessionIndex"].long?.toInt() ?: 0,
                pageId = o["pageId"].str,
                visitorData = o["visitorData"].str,
                user = o["user"].str,
            ).sendable()
        }.getOrNull()

        /**
         * The session youtube.com shows signed in for [cookie] (its page [html]): which account
         * slot, which channel, and its visitor ID. Null when the page is signed out.
         */
        fun fromPage(cookie: String, html: String): Session? {
            if (!html.contains("\"USER_SESSION_ID\":\"")) return null
            // `datasyncId` is "<page>||<user>" for a brand channel and "<user>||" for the account's own.
            val datasync = between(html, "\"datasyncId\":\"", "\"")?.let { d ->
                val i = d.indexOf("||")
                if (i < 0) null else d.substring(0, i) to d.substring(i + 2)
            }
            val pageId = datasync?.let { (page, user) -> page.takeIf { user.isNotEmpty() } }
            val user = datasync?.let { (page, user) -> user.ifEmpty { page } }?.takeIf { it.isNotEmpty() }
            val index = between(html, "\"SESSION_INDEX\":\"", "\"")?.toIntOrNull() ?: 0
            val visitor = between(html, "\"VISITOR_DATA\":\"", "\"")?.takeIf { it.isNotEmpty() }
            return Session(cookie, index, pageId, visitor, user).sendable()
        }

        fun sha1Hex(s: String): String =
            MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}

/**
 * An account and the channel it acts as, to tell whether it is still the one signed in. [account]
 * is its ID, or a hash that stands for the session where that isn't known.
 */
data class Who(val account: String, val pageId: String?) {
    /** For logs: never the IDs. */
    override fun toString(): String = "Who(channel=${pageId != null})"
}

/** The signed-in account as its account menu shows it (a brand channel's, when acting as one). */
data class AccountInfo(val name: String?, val photo: String?, val handle: String?)

/** One of the signed-in Google account's channels: its own (no [pageId]) or a brand channel it manages. */
data class Channel(val name: String, val handle: String?, val hasChannel: Boolean, val pageId: String?)

/** A group of the account's play history, under YouTube Music's own words for when (Today, Last week). */
data class HistoryShelf(val title: String, val tracks: List<Track>)

/** Readers of the signed-in answers. */
object AccountParse {
    /** Whether YouTube answered a signed-in request as signed out. */
    fun loggedOut(v: JsonElement?): Boolean = v["responseContext"]["serviceTrackingParams"].items.any { s ->
        s["params"].items.any { it["key"].str == "logged_in" && it["value"].str == "0" }
    }

    /** The first value under [key], anywhere in [v]. */
    fun findKey(v: JsonElement?, key: String): JsonElement? = when (v) {
        is JsonObject -> v[key] ?: v.values.firstNotNullOfOrNull { findKey(it, key) }
        is kotlinx.serialization.json.JsonArray -> v.firstNotNullOfOrNull { findKey(it, key) }
        else -> null
    }

    /** Every value under [key], anywhere in [v]. */
    private fun findAll(v: JsonElement?, key: String): List<JsonElement> = when (v) {
        is JsonObject -> v.flatMap { (k, y) -> if (k == key) listOf(y) + findAll(y, key) else findAll(y, key) }
        is kotlinx.serialization.json.JsonArray -> v.flatMap { findAll(it, key) }
        else -> emptyList()
    }

    /**
     * Whether `account/account_menu` is a Music Premium member's: signed in, with "Paid
     * memberships" (icon `MONETIZATION_ON`, browse id `SPmemberships`, `/paid_memberships`) and no
     * "Get Music Premium" offer (icon `UNLIMITED`, browse id `SPunlimited`, `/music_premium`).
     * Told by ids and icons, never by the translated titles. Both count: a country without Music
     * Premium has no offer either. Null when [v] isn't an account menu at all.
     */
    fun musicPremium(v: JsonElement?): Boolean? {
        if (findKey(v, "multiPageMenuRenderer") == null) return null
        if (findKey(v, "activeAccountHeaderRenderer") == null) return false
        val icons = findAll(v, "compactLinkRenderer").map { it["icon"]["iconType"].str }
        val browse = findAll(v, "browseEndpoint")
        val urls = findAll(v, "url").mapNotNull { it.str }
        fun links(id: String, path: String) =
            browse.any { it["browseId"].str == id || it["canonicalBaseUrl"].str?.startsWith(path) == true } || urls.any { path in it }
        val offer = "UNLIMITED" in icons || links("SPunlimited", "/music_premium")
        val member = "MONETIZATION_ON" in icons || links("SPmemberships", "/paid_memberships")
        return member && !offer
    }

    private fun plain(v: JsonElement?): String? =
        (v["simpleText"].str ?: Parse.text(v))?.trim()?.takeIf { it.isNotEmpty() }

    /** `account/account_menu`: the active account's name, photo and handle. */
    fun accountMenu(v: JsonElement?): AccountInfo? {
        val h = findKey(v, "activeAccountHeaderRenderer") ?: return null
        val photo = h["accountPhoto"]["thumbnails"].items.lastOrNull()?.get("url").str
        val handle = plain(h["channelHandle"])?.takeIf { it.startsWith("@") }
        return AccountInfo(plain(h["accountName"]), photo, handle)
    }

    /**
     * `account/accounts_list`, asked as the Google account's own channel: that channel first,
     * then the brand channels it manages. Other Google accounts signed in alongside are left
     * out (a page id cannot act as them). Empty when the selected account is not listed.
     */
    fun channels(v: JsonElement?): List<Channel> {
        val found = mutableListOf<JsonElement>()
        fun walk(x: JsonElement?) {
            when (x) {
                is JsonObject -> x.forEach { (k, y) -> if (k == "accountItem") found += y else walk(y) }
                is kotlinx.serialization.json.JsonArray -> x.forEach { walk(it) }
                else -> {}
            }
        }
        walk(v)
        class Listed(val selected: Boolean, val login: String?, val channel: Channel)
        val listed = found.mapNotNull { i ->
            val tokens = i["serviceEndpoint"]["selectActiveIdentityEndpoint"]["supportedTokens"].items
            val datasync = tokens.firstNotNullOfOrNull { it["datasyncIdToken"]["datasyncIdToken"].str }?.let { d ->
                val k = d.indexOf("||")
                if (k < 0) null else d.substring(0, k) to d.substring(k + 2)
            }
            val pageId = tokens.firstNotNullOfOrNull { it["pageIdToken"]["pageId"].str }
            if (pageId?.fitsHeader() == false) return@mapNotNull null
            val login = datasync?.let { (a, b) -> if (b.isEmpty()) a else b }?.takeIf { it.isNotEmpty() }
            val handle = plain(i["channelHandle"]) ?: plain(i["accountByline"])?.takeIf { it.startsWith("@") }
            val has = i["hasChannel"].bool ?: tokens.firstNotNullOfOrNull { it["accountStateToken"]["hasChannel"].bool } ?: true
            val name = plain(i["accountName"]) ?: return@mapNotNull null
            Listed(i["isSelected"].bool ?: false, login, Channel(name, handle, has, pageId))
        }
        val own = listed.indexOfFirst { it.selected && it.channel.pageId == null }
        if (own < 0) return emptyList()
        val login = listed[own].login
        val alone = listed.count { it.channel.pageId == null } == 1
        val out = mutableListOf(listed[own].channel)
        for (l in listed) {
            val theirs = if (login != null && l.login != null) login == l.login else alone
            if (l.channel.pageId != null && theirs && out.none { it.pageId == l.channel.pageId }) out += l.channel
        }
        return out
    }

    // ------------------------------------------------------------------ library

    private fun tabSections(v: JsonElement?): List<JsonElement> =
        v["contents"]["singleColumnBrowseResultsRenderer"]["tabs"][0]["tabRenderer"]["content"]["sectionListRenderer"]["contents"].items

    private fun gridNext(grid: JsonElement?): String? = Parse.continuation(grid) ?: Parse.itemToken(grid["items"].items)

    /** A saved-playlists or saved-albums page, opened by its fixed continuation token. */
    fun savedFirst(v: JsonElement?): CardPage {
        val sections = v["continuationContents"]["sectionListContinuation"]["contents"].items
        val cards = sections.flatMap { s -> s["gridRenderer"]["items"].items.mapNotNull { Parse.twoRow(it["musicTwoRowItemRenderer"]) } }
        return CardPage(cards, sections.firstNotNullOfOrNull { gridNext(it["gridRenderer"]) })
    }

    /** A grid's next page. */
    fun gridMore(v: JsonElement?): CardPage {
        val appended = v["onResponseReceivedActions"][0]["appendContinuationItemsAction"]["continuationItems"]
        if (appended != null) {
            val items = appended.items
            return CardPage(items.mapNotNull { Parse.twoRow(it["musicTwoRowItemRenderer"]) }, Parse.itemToken(items))
        }
        val grid = v["continuationContents"]["gridContinuation"]
        return CardPage(grid["items"].items.mapNotNull { Parse.twoRow(it["musicTwoRowItemRenderer"]) }, gridNext(grid))
    }

    /** Library › Artists: the subscribed artists' rows. */
    fun artistsFirst(v: JsonElement?): CardPage {
        val shelf = tabSections(v).map { it["musicShelfRenderer"] }.firstOrNull { !it.isNull } ?: return CardPage(emptyList(), null)
        val rows = shelf["contents"].items
        return CardPage(rows.mapNotNull { Parse.listCard(it["musicResponsiveListItemRenderer"]) }, Parse.continuation(shelf) ?: Parse.itemToken(rows))
    }

    /** A list shelf's next page. */
    fun shelfMore(v: JsonElement?): CardPage {
        val appended = v["onResponseReceivedActions"][0]["appendContinuationItemsAction"]["continuationItems"].items
        if (appended.isNotEmpty()) return CardPage(appended.mapNotNull { Parse.listCard(it["musicResponsiveListItemRenderer"]) }, Parse.itemToken(appended))
        val more = v["continuationContents"]["musicShelfContinuation"]
        return CardPage(more["contents"].items.mapNotNull { Parse.listCard(it["musicResponsiveListItemRenderer"]) }, Parse.continuation(more))
    }

    /** Recently played, newest first, in YouTube Music's own groups (Today, Yesterday, a month), each song once in each. */
    fun history(v: JsonElement?): List<HistoryShelf> = tabSections(v).map { it["musicShelfRenderer"] }.mapNotNull { shelf ->
        val tracks = shelf["contents"].items.mapNotNull { Parse.listItem(it["musicResponsiveListItemRenderer"]) }.distinctBy { it.id }
        if (tracks.isEmpty()) null else HistoryShelf(Parse.text(shelf["title"]).orEmpty(), tracks)
    }

    /** Whether a write was taken (`status` is missing or says it succeeded). */
    fun succeeded(v: JsonElement?): Boolean = v["status"].str?.contains("SUCCEEDED") ?: true

    /** The id `playlist/create` answers with. */
    fun createdPlaylist(v: JsonElement?): String? = v["playlistId"].str
}
