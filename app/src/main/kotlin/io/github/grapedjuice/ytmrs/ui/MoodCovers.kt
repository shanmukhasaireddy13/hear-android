package io.github.grapedjuice.ytmrs.ui

import android.content.Context
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import io.github.grapedjuice.ytmrs.innertube.BrowsePage
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.Mood
import io.github.grapedjuice.ytmrs.innertube.Shelf
import io.github.grapedjuice.ytmrs.innertube.ShelfKind
import io.github.grapedjuice.ytmrs.innertube.Thumb
import io.github.grapedjuice.ytmrs.innertube.pickThumb
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * The covers on the mood tiles. YouTube Music sends a mood's name and color only, and asking for
 * each mood's page would be a request a tile, so the covers come from what the app has anyway: a
 * mood's own page once it was opened (kept, unless the listening history is off), else Home, the
 * charts and the new releases. A tile keeps what it got while the app runs. [scope] is the main thread's.
 */
internal class MoodCovers(context: Context, private val keep: StateFlow<Boolean>, private val scope: CoroutineScope) {
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val prefs by lazy { context.getSharedPreferences("search", Context.MODE_PRIVATE) }

    private val _tiles = MutableStateFlow<Map<String, List<Thumb>>>(emptyMap())

    /** Each mood's covers, by the mood's params. */
    val tiles: StateFlow<Map<String, List<Thumb>>> = _tiles.asStateFlow()

    /** The ones that are the moods' own. On the main thread only. */
    private var own: Map<String, List<Thumb>> = emptyMap()

    private val ready = scope.launch {
        own = withContext(disk) { MoodRules.read(prefs.getString(OWN, null)) }
        _tiles.value = own
    }

    /** Gives the [moods] that have no covers yet two each, out of [shelves] and [cards]. */
    suspend fun fill(moods: List<Mood>, shelves: List<Shelf>, cards: List<Card>) {
        ready.join()
        val now = _tiles.value
        val without = moods.filter { it.params !in now }
        if (without.isEmpty()) return
        val picked = withContext(Dispatchers.Default) { MoodRules.pick(without, shelves, cards) }
        _tiles.value = picked + _tiles.value
    }

    /** A mood's page was opened: its tile takes the first covers of the page. */
    suspend fun learn(params: String, page: StateFlow<Load<Paged<BrowsePage, Shelf>>>) {
        val p = (page.first { it is Load.Ready } as Load.Ready).value
        val covers = MoodRules.covers(p.items.flatMap { it.cards }).take(2)
        ready.join()
        if (covers.size < 2 || own[params] == covers) return
        _tiles.value += params to covers
        if (!keep.value) return
        own = own + (params to covers)
        val text = MoodRules.write(own)
        scope.launch(disk) { prefs.edit { putString(OWN, text) } }
    }

    private companion object {
        const val OWN = "mood_covers"
    }
}

private val Shelf.cards: List<Card> get() = (kind as? ShelfKind.Cards)?.cards.orEmpty()

/** Which covers go on which tile. */
internal object MoodRules {
    /** The size asked for is the one Home's cards have, so a cover there is already on the phone. */
    private const val COVER_PX = 544

    fun covers(cards: List<Card>): List<Thumb> = cards.filter { !it.round }.mapNotNull { pickThumb(it.thumbs, COVER_PX) }.distinctBy { it.url }

    /**
     * Two covers for each of [moods]: from a row or lists named after the mood where there are, else
     * the next ones in line. None shows twice while there are enough. Empty with fewer than two covers.
     */
    fun pick(moods: List<Mood>, shelves: List<Shelf>, cards: List<Card>): Map<String, List<Thumb>> {
        val all = shelves.flatMap { it.cards } + cards
        val covers = covers(all)
        if (covers.size < 2) return emptyMap()
        val out = LinkedHashMap<String, List<Thumb>>()
        val used = HashSet<Thumb>()
        for (m in moods) {
            val named = shelves.filter { names(it.title, m.title) }.flatMap { it.cards } + all.filter { names(it.title, m.title) }
            val two = covers(named).filter { it !in used }.take(2)
            if (two.size < 2) continue
            out[m.params] = two
            used += two
        }
        val line = covers.filter { it !in used }.takeIf { it.size >= 2 } ?: covers
        var at = 0
        for (m in moods) if (m.params !in out) out[m.params] = List(2) { line[at++ % line.size] }
        return out
    }

    /** Whether [title] has [mood] in it as words of its own ("Late night chill" has Chill, "Popular" has no Pop). */
    fun names(title: String, mood: String): Boolean {
        if (mood.isBlank()) return false
        var at = title.indexOf(mood, ignoreCase = true)
        while (at >= 0) {
            val end = at + mood.length
            if ((at == 0 || !title[at - 1].isLetter()) && (end == title.length || !title[end].isLetter())) return true
            at = title.indexOf(mood, at + 1, ignoreCase = true)
        }
        return false
    }

    fun write(own: Map<String, List<Thumb>>): String = buildJsonObject {
        for ((params, covers) in own) put(params, buildJsonArray {
            for (c in covers) add(buildJsonArray { add(c.url); add(c.width); add(c.height) })
        })
    }.toString()

    fun read(text: String?): Map<String, List<Thumb>> = runCatching {
        Json.parseToJsonElement(text.orEmpty()).jsonObject.mapValues { (_, covers) ->
            covers.jsonArray.map { c -> (c as JsonArray).let { Thumb(it[0].jsonPrimitive.content, it[1].jsonPrimitive.int, it[2].jsonPrimitive.int) } }
        }
    }.getOrDefault(emptyMap())
}

/** The two covers in a mood tile's lower right corner, tilted and partly past its edges. */
@Composable
internal fun BoxScope.TiltedCovers(covers: List<Thumb>) {
    if (covers.size < 2 || LocalHideCovers.current) return
    TiltedCover(covers[1], 44.dp, -24f, Modifier.align(Alignment.BottomEnd).offset(x = (-34).dp))
    TiltedCover(covers[0], 48.dp, -6f, Modifier.align(Alignment.BottomEnd).offset(x = 4.dp, y = (-2).dp))
}

@Composable
private fun TiltedCover(cover: Thumb, size: Dp, tilt: Float, modifier: Modifier) {
    val shape = Ytm.corners.thumb(8)
    // Asked for as large as the cards it comes from have it, so it is drawn from memory.
    CoverPx(
        listOf(cover), coverPx(144.dp),
        modifier.size(size).graphicsLayer { rotationZ = tilt }
            .dropShadow(shape, Shadow(radius = 14.dp, spread = (-4).dp, color = Ytm.shadow(0.6f), offset = DpOffset(0.dp, 6.dp))),
        shape,
    )
}
