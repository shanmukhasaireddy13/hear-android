package io.github.grapedjuice.ytmrs.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import io.github.grapedjuice.ytmrs.innertube.BrowseRef
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Thumb
import io.github.grapedjuice.ytmrs.innertube.isLibraryArtist
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** A page a tab shows. Each tab's first page is its [Root]. */
sealed interface Route {
    data class Root(val tab: Tab) : Route
    /** An album, single or EP; [title] and [thumbs] show at once, before the page loads. */
    data class Album(val id: String, val title: String? = null, val thumbs: List<Thumb> = emptyList()) : Route
    /** A playlist, mix or podcast; with an [artist] all of their songs, opened from their page. */
    data class Playlist(val id: String, val title: String? = null, val thumbs: List<Thumb> = emptyList(), val artist: Link? = null) : Route
    /** An artist; [thumbs] (the tapped card's photo) show while the page's own photo loads. */
    data class Artist(val id: String, val name: String? = null, val thumbs: List<Thumb> = emptyList()) : Route
    /** A mood's or genre's page, tinted with its color (0xAARRGGBB). */
    data class Mood(val params: String, val title: String, val color: Long) : Route
    /** Any page of shelves behind a "More". */
    data class Browse(val ref: BrowseRef, val title: String) : Route
    /** An artist's albums or singles, as a grid. */
    data class Releases(val ref: BrowseRef, val artist: Link?, val title: String) : Route
    /** Cards already loaded, shown as a grid (New releases' "More"). */
    data class Cards(val title: String, val cards: List<Card>) : Route
    data object Charts : Route
    /** The liked songs: the phone's, or the account's while signed in. */
    data object Liked : Route
    /** Every downloaded song, as a playlist. */
    data object Downloads : Route
    /** What was played lately. */
    data object History : Route
    /** The listening statistics, and a look back on one year of them. */
    data object Stats : Route
    data class Recap(val year: Int) : Route
    /** Songs heard a lot some time ago and hardly since. */
    data object Forgotten : Route
    /** What came out lately from the artists the account follows, as the daily check found it. */
    data object FollowedReleases : Route
    /** Bringing playlists in from other services. */
    data object Import : Route
    /** A playlist kept on the phone. */
    data class LocalPlaylist(val id: String) : Route
    data class Settings(val page: SettingsPage = SettingsPage.Root) : Route
    /** One license text in full; [id] is what a link of the notices file calls it. */
    data class LicenseText(val id: String, val title: String) : Route
}

/** The Settings screens. */
enum class SettingsPage {
    Root, Account,
    AudioQuality, Equalizer, Headphones, Speed, SongSounds, Playback, Lyrics, LyricsSources,
    Storage, Sources, History, Backup,
    HomeSections, Hidden, Content,
    Theme, CommunityThemes, Motion,
    Computer, Connections,
    Updates, About, Licenses;

    companion object {
        /** The pages there were before, and where most of what was on each is now. */
        private val moved = mapOf("Sound" to Speed, "Appearance" to Theme, "Data" to History)

        /** The page saved as [name], also by another version of the app: Settings itself when there is no such page. */
        fun named(name: String): SettingsPage = entries.firstOrNull { it.name == name } ?: moved[name] ?: Root
    }
}

/** Where a page was opened from: the tapped cover, so it can fly into the page's header. */
class Origin(val bounds: Rect, val url: String?, val radiusDp: Float)

/** One page in a back stack. [key] keeps its scroll and other state while it is buried. */
class Entry(val key: Long, val route: Route, val origin: Origin? = null)

/** A tab's pages, its root first. It never gets empty. */
class BackStack<T>(root: T) {
    private val list = mutableListOf(root)

    /** The pages under the root, in order (the root itself stays). */
    fun replaceAbove(items: List<T>) {
        while (list.size > 1) list.removeAt(list.lastIndex)
        list += items
    }
    val entries: List<T> get() = list
    val top: T get() = list.last()
    val size: Int get() = list.size
    /** The page under the top one, or null at the root. */
    val under: T? get() = list.getOrNull(list.size - 2)
    val canPop: Boolean get() = list.size > 1

    fun push(item: T) {
        list += item
    }

    /** Takes the top page off; null at the root, which stays. */
    fun pop(): T? = if (list.size > 1) list.removeAt(list.lastIndex) else null

    /** Back to the root: the pages taken off, top first. */
    fun popToRoot(): List<T> {
        val gone = list.drop(1).reversed()
        while (list.size > 1) list.removeAt(list.lastIndex)
        return gone
    }
}

/** How the shown page last changed, for the page transition to pick its motion. */
enum class NavChange { None, Push, Pop, Tab, Gesture }

/**
 * The tabs and their back stacks. Each tab keeps its own stack, so switching tabs and back
 * comes back to the same page. Kept for the whole process, like the rest of [AppModel].
 */
@Stable
class Nav {
    private var keys = 0L
    private val stacks: Map<Tab, BackStack<Entry>> = Tab.entries.associateWith { BackStack(Entry(keys++, Route.Root(it))) }
    private var version by mutableIntStateOf(0)

    var tab by mutableStateOf(Tab.Home)
        private set

    /** How the page last changed. */
    var change = NavChange.None
        private set

    private val stack: BackStack<Entry> get() = stacks.getValue(tab)

    val top: Entry get() = version.let { stack.top }
    val under: Entry? get() = version.let { stack.under }
    val canPop: Boolean get() = version.let { stack.canPop }

    /** Told of each page as it opens. */
    internal var opened: ((Route) -> Unit)? = null

    /** Whether [key] is still on some stack (its saved state is kept while it is). */
    fun alive(key: Long): Boolean = stacks.values.any { s -> s.entries.any { it.key == key } }

    fun push(route: Route, origin: Origin? = null) {
        stack.push(Entry(keys++, route, origin))
        change = NavChange.Push
        version++
        opened?.invoke(route)
    }

    /** Back one page; [gesture] when a predictive back gesture already showed it going. */
    fun pop(gesture: Boolean = false): Boolean {
        if (stack.pop() == null) return false
        change = if (gesture) NavChange.Gesture else NavChange.Pop
        version++
        return true
    }

    /** Nothing opened and no tab picked yet: what a fresh process starts with. */
    val pristine: Boolean get() = tab == Tab.Home && stacks.values.all { it.size == 1 }

    /**
     * The tab and each tab's pages as text, to keep through the process being ended in the
     * background. A page that can't be written down (a grid of cards) ends its stack there.
     */
    fun save(): String = buildJsonObject {
        put("tab", tab.name)
        put("stacks", buildJsonObject {
            for ((t, s) in stacks) {
                put(t.name, buildJsonArray {
                    for (e in s.entries.drop(1)) {
                        val r = RouteCodec.encode(e.route) ?: break
                        add(buildJsonObject {
                            put("key", e.key)
                            put("route", r)
                        })
                    }
                })
            }
        })
    }.toString()

    /**
     * Puts back what [save] wrote, unless something was opened since (the process lived on).
     * Pages that no longer read end their stack there. False when nothing was put back.
     */
    fun restore(saved: String): Boolean {
        if (!pristine) return false
        val o = runCatching { Json.parseToJsonElement(saved).jsonObject }.getOrNull() ?: return false
        val stacksJson = o["stacks"] as? JsonObject ?: return false
        var maxKey = keys - 1
        for (t in Tab.entries) {
            val list = stacksJson[t.name] as? JsonArray ?: continue
            val restored = mutableListOf<Entry>()
            for (item in list) {
                val obj = item as? JsonObject ?: break
                val key = (obj["key"] as? JsonPrimitive)?.longOrNull ?: break
                val route = (obj["route"] as? JsonObject)?.let(RouteCodec::decode) ?: break
                // Keys stay the same, so the pages' own saved state (scroll and such) finds them.
                if (key < Tab.entries.size || restored.any { it.key == key }) break
                restored += Entry(key, route)
                maxKey = maxOf(maxKey, key)
            }
            stacks.getValue(t).replaceAbove(restored)
        }
        keys = maxKey + 1
        tab = (o["tab"] as? JsonPrimitive)?.contentOrNull?.let { n -> Tab.entries.firstOrNull { it.name == n } } ?: Tab.Home
        change = NavChange.None
        version++
        return true
    }

    /**
     * Picks a tab. Picking the tab already shown goes back to its root; true when it was
     * at its root already (the caller scrolls it to the top).
     */
    fun select(t: Tab): Boolean {
        if (t == tab) {
            if (stack.popToRoot().isEmpty()) return true
            change = NavChange.Pop
            version++
            return false
        }
        tab = t
        change = NavChange.Tab
        version++
        return false
    }
}

/** The page a card opens, or null for a song (which plays). */
fun routeFor(card: Card): Route? = when (val t = card.target) {
    is Target.Song -> null
    is Target.Album -> Route.Album(t.id, card.title, card.thumbs)
    is Target.Playlist -> Route.Playlist(t.id, card.title, card.thumbs)
    is Target.Artist -> Route.Artist(t.id, card.title, card.thumbs)
}

/** The page a linked name opens (an artist's channel, an album, a playlist), or null. */
fun routeFor(link: Link): Route? {
    val id = link.id ?: return null
    return when {
        id.startsWith("MPRE") -> Route.Album(id, link.name)
        // An uploaded album's or artist's own page.
        io.github.grapedjuice.ytmrs.innertube.Uploads.isAlbum(id) -> Route.Album(id, link.name)
        io.github.grapedjuice.ytmrs.innertube.Uploads.isArtist(id) -> Route.Artist(id, link.name)
        id.startsWith("UC") -> Route.Artist(id, link.name)
        id.startsWith("VL") -> Route.Playlist(id.removePrefix("VL"), link.name)
        // An episode's show.
        io.github.grapedjuice.ytmrs.innertube.Podcasts.isShow(id) -> Route.Playlist(id, link.name)
        id.startsWith("PL") || id.startsWith("OLAK") || id.startsWith("RD") -> Route.Playlist(id, link.name)
        else -> null
    }
}

/** YouTube Music's pages that are one grid of cards going on as it is scrolled. */
private val GRIDS = setOf("FEmusic_listen_again", "FEmusic_mixed_for_you", "FEmusic_new_releases_albums")

/** Where a shelf's "More" goes: a playlist, a release grid, an artist or album it is about, or a page of shelves. */
fun routeForMore(ref: BrowseRef, title: String, artist: Link?): Route = when {
    ref.browseId in GRIDS -> Route.Releases(ref, null, title)
    ref.browseId.startsWith("UC") && ref.params == null -> Route.Artist(ref.browseId, title)
    ref.browseId.startsWith("MPRE") -> Route.Album(ref.browseId, title)
    isLibraryArtist(ref.browseId) -> Route.Playlist(ref.browseId, title, artist = artist)
    ref.browseId.startsWith("VL") || ref.pageType == "MUSIC_PAGE_TYPE_PLAYLIST" -> Route.Playlist(ref.browseId.removePrefix("VL"), title, artist = artist)
    ref.browseId.startsWith("MPAD") || ref.pageType == "MUSIC_PAGE_TYPE_ARTIST_DISCOGRAPHY" -> Route.Releases(ref, artist, title)
    else -> Route.Browse(ref, title)
}

/**
 * Routes written as JSON, to keep the page stacks through the process being ended in the
 * background. A grid of already loaded cards isn't kept (it would mean writing the cards out).
 */
internal object RouteCodec {
    fun encode(r: Route): JsonObject? = when (r) {
        is Route.Root -> obj("root") { put("tab", r.tab.name) }
        is Route.Album -> obj("album") { put("id", r.id); putOpt("title", r.title); put("thumbs", thumbs(r.thumbs)) }
        is Route.Playlist -> obj("playlist") { put("id", r.id); putOpt("title", r.title); put("thumbs", thumbs(r.thumbs)); putArtist(r.artist) }
        is Route.Artist -> obj("artist") { put("id", r.id); putOpt("name", r.name); put("thumbs", thumbs(r.thumbs)) }
        is Route.Mood -> obj("mood") { put("params", r.params); put("title", r.title); put("color", r.color) }
        is Route.Browse -> obj("browse") { put("ref", ref(r.ref)); put("title", r.title) }
        is Route.Releases -> obj("releases") {
            put("ref", ref(r.ref))
            putArtist(r.artist)
            put("title", r.title)
        }
        is Route.Cards -> null
        Route.Charts -> obj("charts") {}
        Route.Liked -> obj("liked") {}
        Route.Downloads -> obj("downloads") {}
        Route.History -> obj("history") {}
        Route.Stats -> obj("stats") {}
        Route.Forgotten -> obj("forgotten") {}
        Route.FollowedReleases -> obj("followed-releases") {}
        is Route.Recap -> obj("recap") { put("year", r.year) }
        Route.Import -> obj("import") {}
        is Route.LocalPlaylist -> obj("local") { put("id", r.id) }
        is Route.Settings -> obj("settings") { put("page", r.page.name) }
        is Route.LicenseText -> obj("license") { put("id", r.id); put("title", r.title) }
    }

    /** The route [encode] wrote, or null when it doesn't read (a newer or broken save). */
    fun decode(o: JsonObject): Route? = runCatching {
        when (o.str("k")) {
            "root" -> Route.Root(Tab.valueOf(o.str("tab")!!))
            "album" -> Route.Album(o.str("id")!!, o.str("title"), thumbs(o["thumbs"]))
            "playlist" -> Route.Playlist(o.str("id")!!, o.str("title"), thumbs(o["thumbs"]), artist(o["artist"]))
            "artist" -> Route.Artist(o.str("id")!!, o.str("name"), thumbs(o["thumbs"]))
            "mood" -> Route.Mood(o.str("params")!!, o.str("title")!!, o["color"]!!.jsonPrimitive.long)
            "browse" -> Route.Browse(ref(o["ref"]!!.jsonObject), o.str("title")!!)
            "releases" -> Route.Releases(
                ref(o["ref"]!!.jsonObject),
                artist(o["artist"]),
                o.str("title")!!,
            )
            "charts" -> Route.Charts
            "liked" -> Route.Liked
            "downloads" -> Route.Downloads
            "history" -> Route.History
            "stats" -> Route.Stats
            "forgotten" -> Route.Forgotten
            "followed-releases" -> Route.FollowedReleases
            "recap" -> Route.Recap(o["year"]!!.jsonPrimitive.int)
            "import" -> Route.Import
            "local" -> Route.LocalPlaylist(o.str("id")!!)
            "settings" -> Route.Settings(SettingsPage.named(o.str("page")!!))
            "license" -> Route.LicenseText(o.str("id")!!, o.str("title")!!)
            else -> null
        }
    }.getOrNull()

    private inline fun obj(kind: String, body: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) =
        buildJsonObject { put("k", kind); body() }

    private fun kotlinx.serialization.json.JsonObjectBuilder.putOpt(key: String, value: String?) {
        if (value != null) put(key, value)
    }

    private fun kotlinx.serialization.json.JsonObjectBuilder.putArtist(a: Link?) {
        if (a != null) put("artist", buildJsonObject { put("name", a.name); putOpt("id", a.id) })
    }

    private fun artist(o: JsonElement?): Link? = (o as? JsonObject)?.let { Link(it.str("name")!!, it.str("id")) }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private fun thumbs(list: List<Thumb>): JsonArray = buildJsonArray {
        for (t in list) add(buildJsonObject { put("url", t.url); put("w", t.width); put("h", t.height) })
    }

    private fun thumbs(e: JsonElement?): List<Thumb> = (e as? JsonArray)?.mapNotNull { item ->
        val o = item as? JsonObject ?: return@mapNotNull null
        val url = o.str("url") ?: return@mapNotNull null
        Thumb(url, (o["w"] as? JsonPrimitive)?.intOrNull ?: 0, (o["h"] as? JsonPrimitive)?.intOrNull ?: 0)
    } ?: emptyList()

    private fun ref(r: BrowseRef): JsonObject = buildJsonObject {
        put("id", r.browseId)
        putOpt("params", r.params)
        putOpt("type", r.pageType)
    }

    private fun ref(o: JsonObject) = BrowseRef(o.str("id")!!, o.str("params"), o.str("type"))
}
