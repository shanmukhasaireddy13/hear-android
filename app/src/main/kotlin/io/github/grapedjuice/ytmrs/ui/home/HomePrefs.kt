package io.github.grapedjuice.ytmrs.ui.home

import android.content.Context
import androidx.core.content.edit
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.ItemKind
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Thumb
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.TrackJson
import io.github.grapedjuice.ytmrs.innertube.get
import io.github.grapedjuice.ytmrs.innertube.items
import io.github.grapedjuice.ytmrs.innertube.long
import io.github.grapedjuice.ytmrs.innertube.str
import io.github.grapedjuice.ytmrs.ui.listKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** What the listener changed about Home. */
data class HomeSetup(
    /** The sections left out, by name, each with the title it had. */
    val hidden: List<Pair<String, String>> = emptyList(),
    /** Sections in the order they were put in by hand; empty until one is moved. */
    val order: List<String> = emptyList(),
    /** What is pinned to the speed dial, the first one pinned first. */
    val pins: List<Card> = emptyList(),
) {
    fun hides(name: String): Boolean = hidden.any { it.first == name }
}

/** Keeps [HomeSetup]. Changes are saved one after another, off the main thread. */
class HomePrefs(context: Context) {
    private val app = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val prefs by lazy { app.getSharedPreferences("home", Context.MODE_PRIVATE) }
    private val _setup = MutableStateFlow(HomeSetup())
    val setup: StateFlow<HomeSetup> = _setup.asStateFlow()

    private val _read = MutableStateFlow(false)

    /** What was saved is in [setup]. */
    val read: StateFlow<Boolean> = _read.asStateFlow()

    init {
        // Queued first, so no change comes before it.
        scope.launch {
            _setup.value = HomeSetup(
                HomeJson.readHidden(prefs.getString(HIDDEN, null)),
                HomeJson.readOrder(prefs.getString(ORDER, null)),
                HomeJson.readPins(prefs.getString(PINS, null)),
            )
            _read.value = true
        }
    }

    /** At once, so that a row that is let go of is where it was put; before what was saved is read, after that. */
    private fun change(f: (HomeSetup) -> HomeSetup) {
        val now = _read.value
        if (now) _setup.update(f)
        scope.launch {
            if (!now) _setup.update(f)
            val next = _setup.value
            prefs.edit {
                putString(HIDDEN, HomeJson.writeHidden(next.hidden))
                putString(ORDER, HomeJson.writeOrder(next.order))
                putString(PINS, HomeJson.writePins(next.pins))
            }
        }
    }

    /** Leaves out the section called [name], or shows it again. */
    fun hide(name: String, title: String, hide: Boolean) = change { s ->
        val others = s.hidden.filter { it.first != name }
        s.copy(hidden = if (hide) others + (name to title) else others)
    }

    fun setOrder(order: List<String>) = change { it.copy(order = order) }

    fun setPins(pins: List<Card>) = change { it.copy(pins = pins) }

    /** Every section, in the usual order; the pins stay. */
    fun reset() = change { it.copy(hidden = emptyList(), order = emptyList()) }

    /** Puts everything as it was [before], for Undo. */
    fun replace(before: HomeSetup) = change { before }

    private companion object {
        const val HIDDEN = "hidden"
        const val ORDER = "order"
        const val PINS = "pins"
    }
}

/** What is pinned to the speed dial. */
internal object DialPins {
    /** As many as the grid has tiles, next to Shuffle. */
    const val MAX = 8

    fun has(pins: List<Card>, t: Target): Boolean = t.listKey.let { k -> pins.any { it.target.listKey == k } }

    /** [pins] with [card] at the end, or without it when it was there; null when they are full. */
    fun toggle(pins: List<Card>, card: Card): List<Card>? = when {
        has(pins, card.target) -> card.target.listKey.let { k -> pins.filter { it.target.listKey != k } }
        pins.size >= MAX -> null
        else -> pins + card
    }

    /** The dial's tiles: the pins, then [songs] that are not pinned. */
    fun tiles(pins: List<Card>, songs: List<Track>): List<Card> = (pins + songs.map { it.asCard() }).distinctBy { it.target.listKey }.take(MAX)
}

/** [HomeSetup]'s parts as text. What does not read is passed over. */
internal object HomeJson {
    fun writeHidden(l: List<Pair<String, String>>): String = TrackJson.write(JsonArray(l.map { (n, t) -> JsonArray(listOf(JsonPrimitive(n), JsonPrimitive(t))) }))

    fun readHidden(text: String?): List<Pair<String, String>> = parse(text).items.mapNotNull { p ->
        val name = p[0].str ?: return@mapNotNull null
        name to (p[1].str ?: name)
    }

    fun writeOrder(l: List<String>): String = TrackJson.write(JsonArray(l.map { JsonPrimitive(it) }))

    fun readOrder(text: String?): List<String> = parse(text).items.mapNotNull { it.str }

    fun writePins(l: List<Card>): String = TrackJson.write(
        JsonArray(
            l.map { c ->
                buildJsonObject {
                    put("title", c.title)
                    put("detail", c.detail)
                    put("kind", c.kind.name)
                    when (val t = c.target) {
                        is Target.Song -> put("song", TrackJson.encode(t.track))
                        is Target.Album -> put("album", t.id)
                        is Target.Playlist -> put("playlist", t.id)
                        is Target.Artist -> put("artist", t.id)
                    }
                    put("thumbs", JsonArray(c.thumbs.map { th -> buildJsonObject { put("url", th.url); put("w", th.width); put("h", th.height) } }))
                }
            },
        ),
    )

    fun readPins(text: String?): List<Card> = parse(text).items.mapNotNull(::card).distinctBy { it.target.listKey }.take(DialPins.MAX)

    private fun card(v: JsonElement): Card? {
        val target: Target = TrackJson.decode(v["song"])?.let { Target.Song(it) }
            ?: v["album"].str?.let { Target.Album(it) }
            ?: v["playlist"].str?.let { Target.Playlist(it) }
            ?: v["artist"].str?.let { Target.Artist(it) }
            ?: return null
        val detail = v["detail"].str.orEmpty()
        val thumbs = v["thumbs"].items.mapNotNull { th ->
            Thumb(th["url"].str ?: return@mapNotNull null, th["w"].long?.toInt() ?: 0, th["h"].long?.toInt() ?: 0)
        }
        val kind = ItemKind.entries.firstOrNull { it.name == v["kind"].str } ?: ItemKind.Other
        return Card(v["title"].str.orEmpty(), detail, thumbs, target, round = target is Target.Artist, kind = kind, detail = detail)
    }

    private fun parse(text: String?): JsonElement? = text?.let(TrackJson::read)
}
