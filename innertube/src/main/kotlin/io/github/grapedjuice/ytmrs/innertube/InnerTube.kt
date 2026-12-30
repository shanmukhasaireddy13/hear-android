package io.github.grapedjuice.ytmrs.innertube

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import java.io.IOException
import java.io.InterruptedIOException
import java.util.TimeZone

/** Where the scraped client version and visitor ID are kept between launches. */
interface WebCache {
    fun load(): String?
    fun save(value: String)
}

/** An InnerTube request was answered with an HTTP error. */
class ApiError(val status: Int, val msg: String) : IOException(if (msg.isEmpty()) "HTTP $status" else "HTTP $status: $msg")

/** A signed-in request without a session, or cookies YouTube does not see as signed in. */
class NotSignedIn : IOException("not signed in")

/** A request that only one account may make, when another one (or none) is signed in by now. Nothing was sent. */
class OtherAccount : IOException("another account is signed in")

/** Google has signed the session out (password change, "sign out everywhere", or a copy it took for stolen). */
class Revoked : IOException("Google signed this session out")

/** music.youtube.com answers with its "not available in your area" page. */
class Unavailable : IOException("YouTube Music isn't available in your region")

/**
 * The YouTube Music API as music.youtube.com itself calls it (the WEB_REMIX client),
 * signed out: request context, headers, visitor ID and client version, retries, and the
 * pages built on it (home, search, suggestions, radio).
 */
class InnerTube(
    val http: OkHttpClient = defaultHttpClient(),
    private val cache: WebCache? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** Language and country of the answers (not of the player, which is always English). */
    @Volatile var locale: YtLocale = YtLocale.ENGLISH

    /** Restricted Mode. */
    @Volatile var restricted: Boolean = false

    /**
     * The signed-in session, or null signed out. While there is one, every request here goes
     * signed in. The stream clients in [PlayerApi] stay anonymous, except to retry a song
     * they refused signed out ([StreamResolver]).
     */
    @Volatile var account: Session? = null

    /** Called with the session whenever Google replaced some of its cookies, so it can be saved. */
    @Volatile var onSessionUpdated: ((Session) -> Unit)? = null

    /** Set when a signed-in request was answered as signed out: Google may have revoked the session. */
    @Volatile var signedOutSeen: Boolean = false

    @Serializable
    private data class Web(val version: String, val visitorData: String, val at: Long)

    private val webLock = Mutex()
    private var web: Web? = null
    private var cacheRead = false
    private var failedAt = 0L
    @Volatile private var unavailable = false

    /** The cached client version and visitor ID, read from music.youtube.com when missing, a day old, or [fresh]. */
    private suspend fun web(fresh: Boolean): Web = webLock.withLock {
        if (!cacheRead) {
            cacheRead = true
            web = cache?.load()?.let { runCatching { json.decodeFromString<Web>(it) }.getOrNull() }
                ?.takeIf { it.version.fitsHeader() && it.visitorData.fitsHeader() }
        }
        val now = clock() / 1000
        val current = web
        val stale = current == null || fresh || now - current.at > REFRESH_S || current.visitorData.isEmpty()
        val backingOff = now - failedAt < 30
        if (stale && !backingOff) {
            try {
                val w = readWeb()
                web = w
                unavailable = false
                cache?.save(json.encodeToString(Web.serializer(), w))
            } catch (e: Unavailable) {
                unavailable = true
            } catch (e: IOException) {
                failedAt = now
            }
        }
        web ?: Web(FALLBACK_VERSION, "", 0)
    }

    private suspend fun readWeb(): Web {
        val req = Request.Builder()
            .url(ORIGIN)
            .header("User-Agent", WEB_UA)
            .header("Cookie", CONSENT)
            .build()
        val call = http.newCall(req)
        call.await(20_000).use { resp ->
            if (!resp.isSuccessful) throw ApiError(resp.code, "")
            // The visitor ID also arrives as a cookie; the page's ytcfg has it too.
            val cookie = resp.headers("Set-Cookie").firstNotNullOfOrNull { c ->
                c.takeIf { it.startsWith("__Secure-YEC=") }?.removePrefix("__Secure-YEC=")?.substringBefore(';')?.takeIf { it.isNotEmpty() && it.fitsHeader() }
            }
            val html = call.reading { resp.body.wholeText() }
            // The full page carries its region; the "not available" one is a short stub.
            if (!html.contains("\"INNERTUBE_CONTEXT_GL\"") && html.length < 100_000) throw Unavailable()
            val visitor = cookie ?: between(html, "\"VISITOR_DATA\":\"", "\"")?.takeIf { it.fitsHeader() } ?: throw IOException("no visitor data on the page")
            val version = (between(html, "\"INNERTUBE_CLIENT_VERSION\":\"", "\"")
                ?: between(html, "\"INNERTUBE_CONTEXT_CLIENT_VERSION\":\"", "\""))
                ?.takeIf { it.fitsHeader() } ?: FALLBACK_VERSION
            return Web(version, visitor, clock() / 1000)
        }
    }

    /** An anonymous visitor ID (the player clients need one too). */
    suspend fun visitorData(fresh: Boolean = false): String =
        web(fresh).visitorData.ifEmpty { throw IOException("couldn't get a YouTube visitor ID") }

    /**
     * POST [body] to `/youtubei/v1/<endpoint>` with the WEB_REMIX context. [hl] overrides the
     * language for this request only. Refused requests are sent again, as the website's are.
     */
    suspend fun call(endpoint: String, body: JsonObject, hl: String? = null): JsonObject = callAs(endpoint, body, hl, account)

    /** Like [call], but only signed in: fails with [NotSignedIn] when there is no session. */
    suspend fun callSignedIn(endpoint: String, body: JsonObject): JsonObject =
        callAs(endpoint, body, null, account ?: throw NotSignedIn())

    /** [callSignedIn] for a change that would be made twice if it was sent twice: sent again only when YouTube turned it down. */
    private suspend fun callOnlyOnce(endpoint: String, body: JsonObject): JsonObject =
        callAs(endpoint, body, null, account ?: throw NotSignedIn(), once = true)

    /** [callSignedIn], but only as [who]: with another account signed in by then, nothing is sent and it fails with [OtherAccount]. */
    internal suspend fun callAsWho(who: Who, endpoint: String, body: JsonObject): JsonObject =
        callAs(endpoint, body, null, account ?: throw NotSignedIn(), who = who)

    /**
     * [callAsWho] with one try, not another one even when YouTube turned it down. [once] also keeps
     * the connection from sending it again, for what others get to read.
     */
    internal suspend fun tryAsWho(who: Who, endpoint: String, body: JsonObject, once: Boolean): JsonObject =
        callOnce(endpoint, body, null, fresh = false, account ?: throw NotSignedIn(), once, who)

    /** Like [call], but as nobody: what the app looks up by itself leaves no trace in the account. */
    suspend fun callSignedOut(endpoint: String, body: JsonObject, hl: String? = null): JsonObject = callAs(endpoint, body, hl, null)

    private suspend fun callAs(endpoint: String, body: JsonObject, hl: String?, session: Session?, once: Boolean = false, who: Who? = null): JsonObject {
        try {
            return callOnce(endpoint, body, hl, fresh = false, session, once, who)
        } catch (e: IOException) {
            if (!retryable(e, once)) throw e
            var last: IOException = e
            for ((i, wait) in RETRY_WAITS.withIndex()) {
                // Re-read music.youtube.com only when the request looks stale (400), or for the last try.
                val fresh = (last as? ApiError)?.status == 400 || i == RETRY_WAITS.lastIndex
                delay(wait + clock() % 300)
                try {
                    return callOnce(endpoint, body, hl, fresh && session == null, session, once, who)
                } catch (e: IOException) {
                    if (!retryable(e, once)) throw e
                    last = e
                }
            }
            throw last
        }
    }

    private suspend fun callOnce(endpoint: String, body: JsonObject, hl: String?, fresh: Boolean, asked: Session?, once: Boolean, who: Who? = null): JsonObject {
        val w0 = web(fresh)
        if (unavailable) throw Unavailable()
        // The current cookies (another request may have taken new ones since), as the channel asked for.
        // Someone else may have signed in since: never with theirs.
        val now = account
        if (who != null && now?.who != who) throw OtherAccount()
        val session = if (who != null) now else asked?.let { a -> now?.takeIf { it.sessionIndex == a.sessionIndex && it.maySignInAs(a) }?.copy(pageId = a.pageId) ?: a }
        // Signed in, the account's own visitor ID, as the site sends.
        val w = session?.visitorData?.let { w0.copy(visitorData = it) } ?: w0
        val loc = locale
        val tz = TimeZone.getDefault()
        val payload = JsonObject(
            body + ("context" to buildJsonObject {
                putJsonObject("client") {
                    put("clientName", "WEB_REMIX")
                    put("clientVersion", w.version)
                    put("platform", "DESKTOP")
                    put("originalUrl", ORIGIN)
                    put("visitorData", w.visitorData)
                    put("hl", hl ?: loc.hl)
                    put("gl", loc.gl)
                    put("timeZone", tz.id)
                    put("utcOffsetMinutes", tz.getOffset(clock()) / 60_000)
                }
                putJsonObject("request") { put("useSsl", true) }
                putJsonObject("user") {
                    put("lockedSafetyMode", false)
                    if (restricted) put("enableSafetyMode", true)
                }
            }),
        )
        val req = Request.Builder()
            .url("$ORIGIN/youtubei/v1/$endpoint?prettyPrint=false")
            .header("User-Agent", WEB_UA)
            .header("Origin", ORIGIN)
            .header("X-Origin", ORIGIN)
            .header("Referer", ORIGIN)
            .header("X-YouTube-Client-Name", "67")
            .header("X-YouTube-Client-Version", w.version)
            .apply {
                if (w.visitorData.isNotEmpty()) header("X-Goog-Visitor-Id", w.visitorData)
                if (session == null) header("Cookie", CONSENT) else sign(this, session, ORIGIN)
            }
            .post(json.encodeToString(JsonObject.serializer(), payload).toRequestBody(JSON_TYPE).let { if (once) OneShot(it) else it })
            .build()
        val call = http.newCall(req)
        call.await(15_000).use { resp ->
            if (session != null) keep(resp.headers("Set-Cookie"), session)
            val text = call.reading { resp.body.wholeText() }
            if (!resp.isSuccessful) {
                val msg = runCatching { json.parseToJsonElement(text)["error"]["message"].str }.getOrNull()
                throw ApiError(resp.code, msg.orEmpty())
            }
            val v = json.parseToJsonElement(text).jsonObject
            if (session != null && AccountParse.loggedOut(v)) signedOutSeen = true
            return v
        }
    }

    private fun sign(b: Request.Builder, session: Session, origin: String) {
        for ((k, v) in session.headers(origin, clock() / 1000)) b.header(k, v)
    }

    /** What files are sent with ([uploadClient]). */
    internal val uploadHttp: OkHttpClient by lazy { uploadClient(http) }

    /**
     * The headers of a request as the signed-in website makes it, still without an address, and the
     * session it is signed with. Only as [who]: with another account signed in by then it fails
     * with [OtherAccount].
     */
    internal suspend fun requestAsWho(who: Who): Pair<Request.Builder, Session> {
        val w = web(fresh = false)
        if (unavailable) throw Unavailable()
        val session = account ?: throw NotSignedIn()
        if (session.who != who) throw OtherAccount()
        val visitor = session.visitorData ?: w.visitorData
        val req = Request.Builder()
            .header("User-Agent", WEB_UA)
            .header("Origin", ORIGIN)
            .header("X-Origin", ORIGIN)
            .header("Referer", "$ORIGIN/")
            .header("X-YouTube-Client-Name", "67")
            .header("X-YouTube-Client-Version", w.version)
        if (visitor.isNotEmpty()) req.header("X-Goog-Visitor-Id", visitor)
        sign(req, session, ORIGIN)
        return req to session
    }

    /** Takes in the cookies Google replaced while answering [from], and has the session saved. They don't go to another account. */
    internal fun keep(setCookies: List<String>, from: Session) {
        if (setCookies.isEmpty()) return
        synchronized(this) {
            val cur = account ?: return
            if (cur.who.account != from.who.account) return
            val year = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
            val next = cur.updated(setCookies, year) ?: return
            account = next
            onSessionUpdated?.invoke(next)
        }
    }

    // ------------------------------------------------------------------ the signed-in account

    /**
     * Checks [cookie] with YouTube and reads which account slot and channel it is for, and its
     * visitor ID. Throws [NotSignedIn] when YouTube does not see a signed-in session in it. Of its
     * cookies, one that can't be sent in a header is left out.
     */
    suspend fun sessionFromCookie(cookie: String): Session {
        val sent = cookie.split(';').map { it.trim() }.filter { it.isNotEmpty() && it.fitsHeader() }.joinToString("; ")
        if (sent.isEmpty()) throw NotSignedIn()
        val req = Request.Builder()
            .url("https://www.youtube.com/results?search_query=")
            .header("User-Agent", WEB_UA)
            .header("Cookie", sent)
            .build()
        http.newCall(req).await(15_000).use { resp ->
            if (!resp.isSuccessful) throw ApiError(resp.code, "")
            return Session.fromPage(sent, resp.body.wholeText()) ?: throw NotSignedIn()
        }
    }

    /** The account's (or its channel's) name, photo and handle. */
    suspend fun accountInfo(): AccountInfo =
        AccountParse.accountMenu(callSignedIn("account/account_menu", buildJsonObject {})) ?: throw IOException("no account header")

    /** The channels the app can act as, the Google account's own first, asked as that account. */
    suspend fun channels(): List<Channel> {
        val own = (account ?: throw NotSignedIn()).copy(pageId = null)
        return AccountParse.channels(callAs("account/accounts_list", buildJsonObject {}, null, own))
    }

    /**
     * Asks Google for fresh session cookies, as an open YouTube tab does every few minutes,
     * and keeps them. Throws [Revoked] when Google no longer knows the session.
     */
    suspend fun rotateCookies() {
        val s = account ?: return
        val req = Request.Builder()
            .url("https://accounts.youtube.com/RotateCookies")
            .header("User-Agent", WEB_UA)
            .header("Origin", "https://accounts.youtube.com")
            .header("Cookie", s.cookie)
            .post("[000,\"-0000000000000000000\"]".toRequestBody(JSON_TYPE))
            .build()
        http.newCall(req).await(15_000).use { resp ->
            if (resp.code == 401) throw Revoked()
            if (!resp.isSuccessful) throw ApiError(resp.code, "")
            keep(resp.headers("Set-Cookie"), s)
        }
    }

    // ------------------------------------------------------------------ plays and the account's queue

    /**
     * Tells YouTube the account played [videoId] (see [PlayReport]) and returns where the play's
     * listening-time reports go. [sts] is the player script's signature timestamp. Signed in only.
     */
    suspend fun reportPlay(videoId: String, sts: Int?): Watchtime {
        val player = callSignedIn("player", PlayReport.playBody(videoId, sts))
        val cpn = PlayReport.newCpn()
        val tracking = PlayReport.tracking(player, cpn) ?: throw NoTracking(PlayReport.refusal(player))
        getSignedIn(tracking.playUrl, PlayReport.playQuery(cpn))
        return tracking.watchtime
    }

    /** Reports the stretch [range] of the play [w] belongs to, [elapsed] seconds after it began. */
    suspend fun reportWatchtime(w: Watchtime, range: HeardRange, elapsed: Double) {
        val url = w.url ?: return
        getSignedIn(url, PlayReport.watchtimeQuery(w, range.from, range.to, elapsed, range.last))
    }

    /** A GET to [url] (a stats URL) with [query] added, as the signed-in web player sends it. */
    private suspend fun getSignedIn(url: String, query: List<Pair<String, String>>) {
        val session = account ?: throw NotSignedIn()
        val target = url.toHttpUrlOrNull()?.newBuilder()?.apply { for ((k, v) in query) addQueryParameter(k, v) }?.build()
            ?: throw IOException("bad stats URL")
        val req = Request.Builder()
            .url(target)
            .header("User-Agent", WEB_UA)
            .header("Origin", ORIGIN)
            .header("X-Origin", ORIGIN)
            .header("Referer", ORIGIN)
            .apply { sign(this, session, ORIGIN) }
            .build()
        http.newCall(req).await(15_000).use { resp ->
            keep(resp.headers("Set-Cookie"), session)
            if (!resp.isSuccessful) throw ApiError(resp.code, "")
        }
    }

    /**
     * Whether [session]'s account has Premium: YouTube Premium, which youtube.com's logo shows, or
     * YouTube Music Premium, which the logo doesn't show for an account with that alone and
     * YouTube Music's account menu does. Both are asked at once and the first yes is enough.
     * Fails with an [IOException] when neither said yes and one of the two couldn't be asked
     * or read.
     */
    suspend fun isPremium(session: Session): Boolean = coroutineScope {
        suspend fun answer(ask: suspend () -> Boolean) = runCatching { ask() }.onFailure { if (it is CancellationException) throw it }
        val asks = listOf(async { answer { logoSaysPremium(session) } }, async { answer { menuSaysPremium(session) } })
        var waiting = asks
        var failure: Throwable? = null
        while (waiting.isNotEmpty()) {
            val (done, said) = select { waiting.forEach { ask -> ask.onAwait { ask to it } } }
            if (said.getOrNull() == true) {
                asks.forEach { it.cancel() }
                return@coroutineScope true
            }
            failure = failure ?: said.exceptionOrNull()
            waiting = waiting - done
        }
        failure?.let { throw IOException("couldn't tell whether the account has Premium", it) }
        false
    }

    /**
     * Whether YouTube Music's account menu, asked in English, is a Music Premium member's. Asked
     * once, without the usual retries: a song that is starting waits for this.
     */
    private suspend fun menuSaysPremium(session: Session): Boolean =
        AccountParse.musicPremium(callOnce("account/account_menu", buildJsonObject {}, YtLocale.ENGLISH.hl, fresh = false, session, once = false))
            ?: throw IOException("no account menu")

    /**
     * Whether youtube.com shows its Premium logo (or says Premium in the logo's tooltip) in the
     * page header, as it does for an account with YouTube Premium.
     */
    private suspend fun logoSaysPremium(session: Session): Boolean {
        val body = buildJsonObject {
            putJsonObject("context") {
                putJsonObject("client") {
                    put("clientName", "WEB")
                    put("clientVersion", PREMIUM_CLIENT_VERSION)
                    // English: the logo's tooltip is matched as English text below.
                    put("hl", YtLocale.ENGLISH.hl)
                    put("gl", YtLocale.ENGLISH.gl)
                }
            }
            put("browseId", "FEwhat_to_watch")
        }
        val origin = PlayerApi.ORIGIN
        val req = Request.Builder()
            .url("$origin/youtubei/v1/browse?prettyPrint=false")
            .header("User-Agent", WEB_UA)
            .header("Origin", origin)
            .header("X-Origin", origin)
            .header("Referer", "$origin/")
            .header("X-YouTube-Client-Name", "1")
            .header("X-YouTube-Client-Version", PREMIUM_CLIENT_VERSION)
            .apply { sign(this, session, origin) }
            .post(json.encodeToString(JsonObject.serializer(), body).toRequestBody(JSON_TYPE))
            .build()
        val call = http.newCall(req)
        call.await(15_000).use { resp ->
            keep(resp.headers("Set-Cookie"), session)
            val text = call.reading { resp.body.wholeText() }
            if (!resp.isSuccessful) throw ApiError(resp.code, "")
            val logo = json.parseToJsonElement(text)["topbar"]["desktopTopbarRenderer"]["logo"]["topbarLogoRenderer"]
            val tooltip = logo["tooltipText"].toString().lowercase()
            // Premium Lite doesn't come with the 256 kbps streams.
            if (tooltip.contains("premium lite")) return false
            return logo["iconImage"]["iconType"].str == "YOUTUBE_PREMIUM_LOGO" || tooltip.contains("premium")
        }
    }

    /** The queue YouTube Music keeps for the account across devices; null when it has none (Premium only). */
    suspend fun serverQueue(): ServerQueue? = ServerQueueParse.parse(callSignedIn("next", ServerQueueParse.body()))

    // ------------------------------------------------------------------ library (signed in)

    internal suspend fun allCards(first: CardPage, more: suspend (String) -> CardPage): List<Card> {
        val cards = first.cards.toMutableList()
        var token = first.continuation
        var pages = 0
        while (token != null && pages < MAX_CARD_PAGES) {
            pages++
            // A later page failing keeps the pages already loaded.
            val page = try { more(token) } catch (e: IOException) { break }
            if (page.cards.isEmpty()) break
            cards += page.cards
            token = page.continuation
        }
        return cards
    }

    private suspend fun saved(token: String): List<Card> = allCards(AccountParse.savedFirst(callSignedIn("browse", buildJsonObject { put("continuation", token) }))) { t ->
        AccountParse.gridMore(callSignedIn("browse", buildJsonObject { put("continuation", t) }))
    }

    /** The playlists saved to the library, most recently active first. */
    suspend fun savedPlaylists(): List<Card> = saved("4qmFsgIrEhdGRW11c2ljX2xpa2VkX3BsYXlsaXN0cxoQZ2dNR0tnUUlBQkFCb0FZQg%3D%3D")

    /** The albums saved to the library. */
    suspend fun savedAlbums(): List<Card> = saved("4qmFsgIoEhRGRW11c2ljX2xpa2VkX2FsYnVtcxoQZ2dNR0tnUUlBQkFCb0FZQg%3D%3D")

    /** The artists the account subscribes to. */
    suspend fun subscribedArtists(): List<Card> =
        allCards(AccountParse.artistsFirst(callSignedIn("browse", buildJsonObject { put("browseId", "FEmusic_library_corpus_artists") }))) { t ->
            AccountParse.shelfMore(callSignedIn("browse", buildJsonObject { put("continuation", t) }))
        }

    /** Recently played on the account, newest first. */
    suspend fun history(): List<HistoryShelf> = AccountParse.history(
        callSignedIn("browse", buildJsonObject {
            put("browseId", "FEmusic_history")
            put("params", "oggECgIIAQ%3D%3D")
        }),
    )

    /** The songs the account uploaded (Library › Uploads), every page of them. */
    suspend fun uploads(): List<Track> {
        val v = callSignedIn("browse", buildJsonObject { put("browseId", Uploads.TRACKS) })
        val shelf = Uploads.shelf(v) ?: return emptyList()
        return Uploads.rows(shelf) + moreUploads(Parse.continuation(shelf))
    }

    /** The songs after [first] on a page of uploads, up to [Uploads.MAX_PAGES] pages more. */
    private suspend fun moreUploads(first: String?): List<Track> {
        val tracks = mutableListOf<Track>()
        var token = first
        var pages = 0
        while (token != null && pages < Uploads.MAX_PAGES) {
            pages++
            val page = Uploads.more(callSignedIn("browse", buildJsonObject { put("continuation", token) }))
            tracks += page.tracks
            token = page.continuation.takeIf { it != token }
        }
        return tracks
    }

    /**
     * Deletes an upload from [who]'s account, by its [Track.uploadEntity]; whether YouTube Music took
     * it. With another account signed in by then, nothing is sent and it fails with [OtherAccount].
     */
    suspend fun deleteUpload(who: Who, entityId: String): Boolean =
        AccountParse.succeeded(callAsWho(who, "music/delete_privately_owned_entity", Uploads.deleteBody(entityId)))

    /** One of your uploaded albums: only the account sees it, so it is asked for as the account. */
    private suspend fun uploadedAlbum(id: String): AlbumPage {
        val (a, token) = Uploads.album(callSignedIn("browse", buildJsonObject { put("browseId", id) }), id)
            ?: throw IOException("YouTube Music returned an empty album")
        val self = Link(a.title, id)
        val tracks = a.tracks + moreUploads(token).map { Uploads.albumSong(it, a.thumbs, a.artists, self) }
        return a.copy(tracks = tracks, durationSec = tracks.sumOf { it.duration ?: 0 })
    }

    /** One of your uploads' artists: your songs by them. */
    private suspend fun uploadedArtist(id: String): ArtistPage {
        val (page, token) = Uploads.artist(callSignedIn("browse", buildJsonObject { put("browseId", id) }), id)
            ?: throw IOException("YouTube Music returned an empty artist page")
        return page.copy(topSongs = page.topSongs + moreUploads(token))
    }

    // ------------------------------------------------------------------ changes (signed in)

    /** Makes a change. Sent again after a timeout, so only [once] for one that would then be made twice. */
    private suspend fun write(endpoint: String, body: JsonObject, once: Boolean = false): JsonObject {
        val v = if (once) callOnlyOnce(endpoint, body) else callSignedIn(endpoint, body)
        if (!AccountParse.succeeded(v)) throw IOException("YouTube Music rejected the change")
        return v
    }

    private fun videoTarget(videoId: String) = buildJsonObject { putJsonObject("target") { put("videoId", videoId) } }

    /** Likes a song, or takes the like (or a dislike) away. */
    suspend fun setLike(videoId: String, like: Boolean) {
        write(if (like) "like/like" else "like/removelike", videoTarget(videoId))
    }

    suspend fun dislike(videoId: String) {
        write("like/dislike", videoTarget(videoId))
    }

    /** A new private playlist named [title], holding [videoIds]: its id. Asked for once: after a timeout there may be one all the same. */
    suspend fun createPlaylist(title: String, videoIds: List<String> = emptyList()): String {
        // YouTube Music errors out on titles containing these.
        val clean = title.filter { it != '<' && it != '>' }
        val v = write("playlist/create", buildJsonObject {
            put("title", clean)
            put("description", "")
            put("privacyStatus", "PRIVATE")
            if (videoIds.isNotEmpty()) put("videoIds", JsonArray(videoIds.map { JsonPrimitive(it) }))
        }, once = true)
        return AccountParse.createdPlaylist(v) ?: throw IOException("YouTube Music did not return a playlist")
    }

    /** Adds songs to a playlist, leaving out the ones it has already. */
    suspend fun addToPlaylist(playlistId: String, videoIds: List<String>) {
        write("browse/edit_playlist", PlaylistEdit.addBody(playlistId, videoIds, Dedupe.Drop))
    }

    /**
     * Adds songs to a playlist in one request. With [Dedupe.Check] none go in when the playlist
     * has some already, and [AddResult.HasDuplicates] says so (the listener is asked).
     */
    suspend fun addToPlaylist(playlistId: String, videoIds: List<String>, dedupe: Dedupe): AddResult {
        val body = PlaylistEdit.addBody(playlistId, videoIds, dedupe)
        // Sent twice, a song would go in twice, or be asked about as a duplicate of itself; only leaving out what is there makes that safe.
        val v = if (dedupe == Dedupe.Drop) callSignedIn("browse/edit_playlist", body) else callOnlyOnce("browse/edit_playlist", body)
        if (dedupe == Dedupe.Check && PlaylistEdit.asksAboutDuplicates(v)) return AddResult.HasDuplicates
        if (!AccountParse.succeeded(v)) throw IOException("YouTube Music rejected the change")
        return AddResult.Added
    }

    /** A new name and description for one of the account's playlists, and who can see it when [privacy] is given. */
    suspend fun editPlaylist(playlistId: String, title: String, description: String, privacy: Privacy?) {
        write("browse/edit_playlist", PlaylistEdit.editBody(playlistId, title.filter { it != '<' && it != '>' }, description, privacy))
    }

    /** Makes [jpeg], a square picture, the cover of one of the account's playlists; null goes back to YouTube Music's own. */
    suspend fun setPlaylistCover(playlistId: String, jpeg: ByteArray?) {
        // The picture is only known to the account that uploaded it: both go to the same one.
        val who = account?.who ?: throw NotSignedIn()
        val blob = jpeg?.let { uploadPlaylistCover(who, playlistId, it) }
        val v = callAsWho(who, "browse/edit_playlist", PlaylistEdit.coverBody(playlistId, blob))
        if (!AccountParse.succeeded(v)) throw IOException("YouTube Music rejected the picture")
    }

    /** Takes entries out of a playlist, `(videoId, setVideoId)` pairs, in one request. */
    suspend fun removeFromPlaylist(playlistId: String, items: List<Pair<String, String>>) {
        write("browse/edit_playlist", PlaylistEdit.removeBody(playlistId, items))
    }

    /** Moves a playlist's entry [setVideoId] to just before the entry [before], or to the end. */
    suspend fun moveInPlaylist(playlistId: String, setVideoId: String, before: String?) {
        val v = write("browse/edit_playlist", PlaylistEdit.moveBody(playlistId, setVideoId, before))
        // No reload follows, so nothing else would notice a move that did not happen.
        if (!PlaylistEdit.confirmed(v)) throw IOException("YouTube Music did not confirm the move")
    }

    suspend fun deletePlaylist(playlistId: String) {
        val v = write("playlist/delete", PlaylistEdit.deleteBody(playlistId))
        if (!PlaylistEdit.deleted(v, playlistId)) throw IOException("YouTube Music did not confirm the playlist's deletion")
    }

    /** Saves a playlist (or an album's playlist, `OLAK...`) to the library, or takes it out. */
    suspend fun saveToLibrary(listId: String, save: Boolean) {
        write(if (save) "like/like" else "like/removelike", PlaylistEdit.saveBody(listId))
    }

    /** Subscribes to an artist's channel, or unsubscribes. */
    suspend fun setSubscribed(channelId: String, on: Boolean) {
        write(if (on) "subscription/subscribe" else "subscription/unsubscribe", buildJsonObject {
            put("channelIds", JsonArray(listOf(JsonPrimitive(channelId))))
        })
    }

    // ------------------------------------------------------------------ pages

    /** Home, or with [params] the feed of one of its mood chips. */
    suspend fun home(params: String? = null): HomePage = Parse.home(
        call("browse", buildJsonObject {
            put("browseId", "FEmusic_home")
            if (params != null) put("params", params)
        }),
    )

    suspend fun homeMore(token: String): HomePage = Parse.homeMore(call("browse", buildJsonObject { put("continuation", token) }))

    /**
     * Search terms for [input], and the songs, artists and albums it most likely means. Signed in, the
     * account's matching past searches come first, and an empty [input] gives just those.
     */
    suspend fun searchSuggestions(input: String): Pair<List<Suggestion>, List<Card>> {
        val v = call("music/get_search_suggestions", buildJsonObject { put("input", input) })
        return Parse.suggestions(v) to Parse.suggestedHits(v)
    }

    /** Removes a past search from the account's history, by its [Suggestion.forget] token. */
    suspend fun forgetSearch(token: String) {
        val v = callSignedIn("feedback", buildJsonObject { put("feedbackTokens", JsonArray(listOf(JsonPrimitive(token)))) })
        if (v["feedbackResponses"][0]["isProcessed"].bool != true) throw IOException("YouTube Music didn't remove it")
    }

    enum class Filter(val params: String) {
        Songs("EgWKAQIIAWoQEAMQBBAJEAoQBRAREBAQFQ%3D%3D"),
        Albums("EgWKAQIYAWoQEAMQBBAJEAoQBRAREBAQFQ%3D%3D"),
        Artists("EgWKAQIgAWoQEAMQBBAJEAoQBRAREBAQFQ%3D%3D"),
        /** Playlists made by YouTube Music. */
        Playlists("EgeKAQQoADgBahIQAxAEEAkQDhAKEAUQERAQEBU%3D"),
        /** Playlists made by its listeners, which the site keeps on a shelf of their own. */
        Community("EgeKAQQoAEABahIQAxAEEAkQDhAKEAUQERAQEBU%3D"),
        Videos("EgWKAQIQAWoQEAMQBBAJEAoQBRAREBAQFQ%3D%3D"),
        Podcasts("EgWKAQJQAWoQEAMQBBAJEAoQBRAREBAQFQ%3D%3D"),
        Episodes("EgWKAQJIAWoQEAMQBBAJEAoQBRAREBAQFQ%3D%3D"),
    }

    private suspend fun search(query: String, filter: Filter): JsonObject = call("search", buildJsonObject {
        put("query", query)
        put("params", filter.params)
    })

    suspend fun searchSongs(query: String): SearchPage = Parse.trackPage(search(query, Filter.Songs))

    suspend fun searchVideos(query: String): SearchPage = Parse.trackPage(search(query, Filter.Videos))

    /** The page after [token] of a song or video search. */
    suspend fun searchMore(token: String): SearchPage = Parse.trackPage(call("search", buildJsonObject { put("continuation", token) }))

    /** The page after [token] of a search for episodes. */
    suspend fun searchEpisodesMore(token: String): SearchPage = Podcasts.episodePage(call("search", buildJsonObject { put("continuation", token) }))

    /** Albums, artists or playlists for [query]. */
    suspend fun searchCards(query: String, filter: Filter): List<Card> = Parse.cardRows(search(query, filter))

    /** The unfiltered search for [query], for what leads it. */
    suspend fun searchLead(query: String): SearchLead = Parse.lead(call("search", buildJsonObject { put("query", query) }))

    /** What [ask] finds, or [fallback] when it fails; a cancelled search stays cancelled. */
    internal suspend fun <T> otherwise(fallback: T, ask: suspend () -> T): T = try {
        ask()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        fallback
    }

    /**
     * Songs, videos, albums, artists and playlists for [query], asked at once (podcast shows and episodes too
     * when those are shown), with the Top result and spelling of the search's own answer. Only the songs must arrive.
     */
    suspend fun search(query: String): SearchResults = coroutineScope {
        // The songs and the search's own answer are sent first.
        val songs = async(start = CoroutineStart.UNDISPATCHED) { searchSongs(query) }
        val lead = async(start = CoroutineStart.UNDISPATCHED) { otherwise<SearchLead?>(null) { searchLead(query) } }
        val videos = async { otherwise(emptyList()) { searchVideos(query).tracks } }
        val albums = async { otherwise(emptyList()) { searchCards(query, Filter.Albums) } }
        val artists = async { otherwise(emptyList()) { searchCards(query, Filter.Artists) } }
        val playlists = async { otherwise(emptyList()) { searchCards(query, Filter.Playlists) } }
        val community = async { otherwise(emptyList()) { searchCards(query, Filter.Community) } }
        val shown = Podcasts.shown
        val podcasts = async { if (shown) otherwise(emptyList()) { searchCards(query, Filter.Podcasts) } else emptyList<Card>() }
        val episodes = async { if (shown) otherwise(emptyList()) { searchTracks(query, Filter.Episodes).tracks } else emptyList<Track>() }
        val page = songs.await()
        val answer = lead.await()
        val ranked = answer ?: SearchLead()
        // A shelf is what the search's own answer ranked of its kind; where it ranked none, the search of that kind.
        SearchResults(
            query = query,
            songs = page.tracks,
            albums = ranked.albums.ifEmpty { albums.await() },
            artists = ranked.artists.ifEmpty { artists.await() },
            playlists = ranked.playlists.ifEmpty { playlists.await() },
            videos = videos.await(),
            podcasts = podcasts.await(),
            episodes = episodes.await(),
            spelling = if (answer == null) page.spelling else answer.spelling,
            lead = ranked.top,
            // Only playlists, should the answer carry another kind of shelf too.
            community = if (ranked.playlists.isEmpty()) community.await().filter { it.target is Target.Playlist } else emptyList(),
            answered = answer != null,
        )
    }

    /**
     * [search] of only your library or only your uploads, as the account (so the query goes into its search
     * history, as on the website). [SearchScope.Everywhere] is [search] itself.
     */
    suspend fun searchIn(query: String, scope: SearchScope): SearchResults {
        val params = when (scope) {
            SearchScope.Everywhere -> return search(query)
            SearchScope.Library -> "agIYBA%3D%3D"
            SearchScope.Uploads -> "agIYAw%3D%3D"
        }
        val v = callSignedIn("search", buildJsonObject {
            put("query", query)
            put("params", params)
        })
        return Parse.scoped(v, query, scope)
    }

    /** A song's radio, as YouTube Music's own autoplay continues it: at least [limit] songs when it has them. */
    suspend fun radio(videoId: String, limit: Int = 25): List<Track> {
        val v = call("next", buildJsonObject {
            put("playlistId", "RDAMVM$videoId")
            put("params", "wAEB8gECeAE%3D")
            put("enablePersistentPlaylistPanel", true)
            put("isAudioOnly", true)
            put("tunerSettingValue", "AUTOMIX_SETTING_NORMAL")
        })
        val (first, firstToken) = Parse.panelPage(Parse.watchNextPanel(v))
        val items = first.toMutableList()
        var token = firstToken
        var pages = 0
        // A radio never ends; stop after a few pages even when it holds fewer than [limit] songs.
        while (Parse.radioTracks(items).size < limit && pages < MAX_RADIO_PAGES) {
            pages++
            val t = token ?: break
            val more = call("next", buildJsonObject {
                put("continuation", t)
                put("enablePersistentPlaylistPanel", true)
                put("isAudioOnly", true)
            })
            val (page, next) = Parse.panelPage(more["continuationContents"]["playlistPanelContinuation"])
            if (page.isEmpty()) break
            items += page
            token = next
        }
        return Parse.radioTracks(items)
    }

    /**
     * A playlist or mix as the player queues it (`next` with its id): up to [limit] songs.
     * Mixes ("RD...") are endless; they take the list-mix parameters.
     */
    suspend fun queue(playlistId: String, limit: Int = 100): List<Track> {
        val v = call("next", buildJsonObject {
            put("playlistId", playlistId)
            if (playlistId.startsWith("RD")) put("params", "wAEB")
            put("enablePersistentPlaylistPanel", true)
            put("isAudioOnly", true)
        })
        val (first, firstToken) = Parse.panelPage(Parse.watchNextPanel(v))
        val items = first.toMutableList()
        var token = firstToken
        while (items.size < limit) {
            val t = token ?: break
            val more = call("next", buildJsonObject {
                put("continuation", t)
                put("enablePersistentPlaylistPanel", true)
                put("isAudioOnly", true)
            })
            val (page, next) = Parse.panelPage(more["continuationContents"]["playlistPanelContinuation"])
            if (page.isEmpty()) break
            items += page
            token = next
        }
        return items.take(limit).map { it.first }
    }

    // ------------------------------------------------------------------ search, by kind

    /** One page of songs, videos or episodes for [query], with the token for the next. */
    suspend fun searchTracks(query: String, filter: Filter): SearchPage {
        require(filter == Filter.Songs || filter == Filter.Videos || filter == Filter.Episodes) { "$filter is not a list of tracks" }
        val v = search(query, filter)
        return if (filter == Filter.Episodes) Podcasts.episodePage(v) else Parse.trackPage(v)
    }

    /** The first page of albums, artists or playlists for [query], with the token for the next. */
    suspend fun searchCardPage(query: String, filter: Filter): CardPage {
        val v = search(query, filter)
        val (rows, token) = Parse.searchPageRows(v)
        return CardPage(rows.mapNotNull { Parse.listCard(it["musicResponsiveListItemRenderer"]) }, token)
    }

    /** The page after [token] of an albums, artists or playlists search. */
    suspend fun searchCardsMore(token: String): CardPage {
        val (rows, next) = Parse.searchPageRows(call("search", buildJsonObject { put("continuation", token) }))
        return CardPage(rows.mapNotNull { Parse.listCard(it["musicResponsiveListItemRenderer"]) }, next)
    }

    // ------------------------------------------------------------------ album, playlist, artist

    /** An album, single or EP by its `MPRE...` browse id. */
    suspend fun album(browseId: String): AlbumPage =
        if (Uploads.isAlbum(browseId)) uploadedAlbum(browseId) else PageParse.album(call("browse", buildJsonObject { put("browseId", browseId) }), browseId)
            ?: throw IOException("YouTube Music returned an empty album")

    /** The first page of a playlist (an `RD...` mix too); more with [playlistMore]. */
    suspend fun playlistStart(id: String): PlaylistPage {
        if (isLibraryArtist(id)) {
            return PageParse.libraryArtist(callSignedIn("browse", buildJsonObject { put("browseId", id) }), id)
                ?: throw IOException("YouTube Music returned an empty library page")
        }
        val plain = id.removePrefix("VL")
        // Podcast shows ("MPSP...") are browsed by their own id.
        val browseId = if (id.startsWith("MPSP")) id else "VL$plain"
        return PageParse.playlist(call("browse", buildJsonObject { put("browseId", browseId) }), plain)
            ?: throw IOException("YouTube Music returned an empty playlist")
    }

    /** The page of a playlist after [token]. */
    suspend fun playlistMore(token: String): TrackPage =
        PageParse.playlistMore(call("browse", buildJsonObject { put("continuation", token) }))

    /**
     * A playlist with all its tracks: pages are loaded until none is left, up to [MAX_PLAYLIST_PAGES]
     * pages, or for an endless mix until the header's count or 500 tracks. Any other list is not
     * ended by its count: a header can give the first page's alone.
     */
    suspend fun playlist(id: String): PlaylistPage {
        val first = playlistStart(id)
        val cap = if (isEndlessMix(first.id)) minOf(first.count ?: 500L, 500L).toInt() else Int.MAX_VALUE
        val tracks = first.tracks.toMutableList()
        var token = first.continuation
        var pages = 0
        val seen = tracks.mapTo(HashSet()) { PlaylistPaging.key(it) }
        val asked = HashSet<String>()
        while (token != null && tracks.size < cap && pages < MAX_PLAYLIST_PAGES) {
            pages++
            asked += token
            val page = playlistMore(token)
            val fresh = PlaylistPaging.fresh(page.tracks, seen)
            // Songs, and none of them new (the list again from the top), ends it. A page of songs
            // that can't be played has none at all, and the list goes on past it.
            if (fresh.isEmpty() && page.tracks.isNotEmpty()) {
                token = null
                break
            }
            tracks += fresh
            token = page.continuation?.takeIf { it !in asked }
        }
        return first.copy(
            tracks = tracks,
            durationSec = tracks.sumOf { it.duration ?: 0 },
            count = maxOf(first.count ?: 0L, tracks.size.toLong()),
            continuation = token,
        )
    }

    /** An artist's page by channel id (`UC...`). */
    suspend fun artist(channelId: String): ArtistPage =
        if (Uploads.isArtist(channelId)) uploadedArtist(channelId) else PageParse.artist(call("browse", buildJsonObject { put("browseId", channelId) }), channelId)
            ?: throw IOException("YouTube Music returned an empty artist page")

    /** The albums behind an artist shelf's "More" ([BrowseRef] from [ArtistShelf.more]); [token] asks for a later page. */
    suspend fun artistReleases(more: BrowseRef, artist: Link? = null, token: String? = null): CardPage =
        PageParse.releases(
            call("browse", buildJsonObject {
                put("browseId", more.browseId)
                more.params?.let { put("params", it) }
                if (token != null) put("continuation", token)
            }),
            artist,
        )

    // ------------------------------------------------------------------ up next, lyrics

    /**
     * The queue page of a song: [videoId] alone is the song and its autoplay; with [playlistId]
     * (an album, a playlist or a radio) and its [params] it is that list from the song on.
     */
    suspend fun next(videoId: String, playlistId: String? = null, params: String? = null): UpNext =
        PageParse.upNext(
            call("next", buildJsonObject {
                put("videoId", videoId)
                if (playlistId != null) put("playlistId", playlistId)
                if (params != null) put("params", params)
                put("isAudioOnly", true)
                put("enablePersistentPlaylistPanel", true)
            }),
        )

    /** More of a queue: the token of [UpNext.continuation] or [UpNextPage.continuation]. */
    suspend fun nextMore(token: String): UpNextPage =
        PageParse.upNextMore(
            call("next", buildJsonObject {
                put("continuation", token)
                put("enablePersistentPlaylistPanel", true)
                put("isAudioOnly", true)
            }),
        )

    /**
     * What YouTube Music's own Lyrics tab shows for [videoId]: plain text, licensed, with its
     * source line. [lyricsId] is [UpNext.lyricsId] when the caller has it already. Null: none.
     */
    suspend fun youtubeLyrics(videoId: String, lyricsId: String? = null): Lyrics? {
        val id = lyricsId
            ?: PageParse.tabIds(call("next", buildJsonObject { put("videoId", videoId) })).firstOrNull { it.startsWith("MPLY") }
            ?: return null
        val (text, source) = PageParse.lyricsTab(call("browse", buildJsonObject { put("browseId", id) })) ?: return null
        return Lyrics(LyricsParse.plain(text), LyricsSync.None, LyricsProvider.YoutubePlain, source = source)
    }

    // ------------------------------------------------------------------ browse

    /** A song or video by its id alone, as the queue lists it; null when there is no such thing. */
    suspend fun song(videoId: String): Track? = next(videoId).tracks.firstOrNull { it.id == videoId }

    /** The page a music.youtube.com address stands for (an artist's `@handle`, an album's list); null when it is none. */
    suspend fun resolveUrl(url: String): Target? =
        call("navigation/resolve_url", buildJsonObject { put("url", url) })["endpoint"]["browseEndpoint"]["browseId"].str?.let { YtLinks.page(it) }

    /** A song's credits, as YouTube Music's "View song credits" shows them. Empty when it has none: videos and uploads do not. */
    suspend fun credits(videoId: String): List<Credit> = try {
        CreditsParse.parse(call("browse", buildJsonObject { put("browseId", CreditsParse.browseId(videoId)) }))
    } catch (e: ApiError) {
        // What it has no credits page for, YouTube Music says is not there.
        if (e.status == 404) emptyList() else throw e
    }

    /** Related songs, playlists and artists for a song, from its Related tab; empty when it has none. */
    suspend fun related(videoId: String): BrowsePage {
        val id = next(videoId).relatedId ?: return BrowsePage(null, emptyList(), null)
        return browse(id)
    }

    /** Any browse page by id and params: a shelf's "More", Related, a mood's page. */
    suspend fun browse(browseId: String, params: String? = null): BrowsePage =
        PageParse.browsePage(
            call("browse", buildJsonObject {
                put("browseId", browseId)
                if (params != null) put("params", params)
            }),
        )

    /** The page of shelves after [token]. */
    suspend fun browseMore(token: String): BrowsePage =
        PageParse.browsePage(call("browse", buildJsonObject { put("continuation", token) }))

    /** Moods & genres: its groups of mood buttons. */
    suspend fun moods(): List<MoodGroup> =
        PageParse.moods(call("browse", buildJsonObject { put("browseId", "FEmusic_moods_and_genres") }))

    /** A mood's or genre's page, by the [Mood.params] of its button. */
    suspend fun mood(params: String): BrowsePage =
        PageParse.browsePage(
            call("browse", buildJsonObject {
                put("browseId", "FEmusic_moods_and_genres_category")
                put("params", params)
            }),
        )

    /** The charts of [country] (a `gl` code; the locale's by default), or the global ones where it has none. */
    suspend fun charts(country: String? = null): Charts = PageParse.charts(
        call("browse", buildJsonObject {
            put("browseId", "FEmusic_charts")
            put("params", "sgYPRkVtdXNpY19leHBsb3Jl")
            putJsonObject("formData") { put("selectedValues", JsonArray(listOf(JsonPrimitive(country ?: locale.gl)))) }
        }),
    )

    /** New albums and singles. */
    suspend fun newReleases(): List<Card> =
        PageParse.gridPage(call("browse", buildJsonObject { put("browseId", "FEmusic_new_releases_albums") })).cards

    companion object {
        const val BASE_URL = "https://music.youtube.com/youtubei/v1/"
        const val ORIGIN = "https://music.youtube.com"

        /** The youtube.com web client's version the Premium check asks as. */
        const val PREMIUM_CLIENT_VERSION = "2.20260708.00.00"
        const val WEB_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"

        /** Accepts YouTube's cookie consent, so anonymous requests get content, not a consent page. */
        const val CONSENT = "SOCS=CAISAiAD"

        /** Used until the live version is read from music.youtube.com. */
        const val FALLBACK_VERSION = "1.20261006.10.00"

        /** The most continuation pages [radio] asks for. */
        const val MAX_RADIO_PAGES = 5

        /** The most continuation pages a list of cards is read for. */
        const val MAX_CARD_PAGES = 50

        /**
         * The most continuation pages [playlist] loads, of up to 100 songs each: a list that never
         * ends would otherwise never stop. A playlist of 5,000 songs takes 49.
         */
        const val MAX_PLAYLIST_PAGES = 200

        private const val REFRESH_S = 24 * 3600L
        private val RETRY_WAITS = listOf(500L, 1_500L, 3_000L)
        private val JSON_TYPE = "application/json".toMediaType()

        /** Responses carry far more fields than we read, so unknown keys are skipped. */
        val json: Json = Json {
            ignoreUnknownKeys = true
            explicitNulls = false
        }

        /**
         * Refusals YouTube takes back a moment later, and timeouts. Other connection failures are not
         * retried. What may be done only [once] is not either after a timeout or a failure on
         * YouTube's side: it may have been done all the same.
         */
        fun retryable(e: IOException, once: Boolean = false): Boolean = when (e) {
            is ApiError -> e.status == 400 || e.status == 403 || e.status == 429 || (e.status >= 500 && !once)
            is InterruptedIOException -> !once
            else -> false
        }
    }
}

/** [body] sent one time at most: OkHttp by itself sends a request again when its connection breaks before the answer. */
private class OneShot(private val body: RequestBody) : RequestBody() {
    override fun contentType() = body.contentType()
    override fun contentLength() = body.contentLength()
    override fun isOneShot() = true
    override fun writeTo(sink: BufferedSink) = body.writeTo(sink)
}
