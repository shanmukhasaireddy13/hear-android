package io.github.grapedjuice.ytmrs.player.link

import io.github.grapedjuice.ytmrs.innertube.get
import io.github.grapedjuice.ytmrs.innertube.shown
import io.github.grapedjuice.ytmrs.innertube.str
import io.github.grapedjuice.ytmrs.jam.JamWire
import io.github.grapedjuice.ytmrs.link.LinkCaps
import io.github.grapedjuice.ytmrs.link.LinkKind
import io.github.grapedjuice.ytmrs.link.SavedAs
import io.github.grapedjuice.ytmrs.link.SyncItem
import io.github.grapedjuice.ytmrs.link.Taken
import io.github.grapedjuice.ytmrs.player.EqMath
import io.github.grapedjuice.ytmrs.player.EqSound
import io.github.grapedjuice.ytmrs.player.Hidden
import io.github.grapedjuice.ytmrs.player.HiddenArtist
import io.github.grapedjuice.ytmrs.player.Normalization
import io.github.grapedjuice.ytmrs.player.PlaybackPrefs
import io.github.grapedjuice.ytmrs.player.SoundMemory
import io.github.grapedjuice.ytmrs.player.YtmServices
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Everything that syncs with a computer. [arrived] hears how many sources came from one. */
internal fun linkKinds(services: YtmServices, arrived: (Int) -> Unit): List<LinkKind> = listOf(
    SoundKind(services.playbackPrefs) { services.soundMemory },
    HiddenKind(
        services.hidden.state, { services.hidden.loaded.await() }, { services.hidden.change(it) },
        { services.hidden.keep(it) }, { services.hidden.number() },
    ),
    SourcesKind(services.sources.list, { services.sources.check(it) }, arrived),
    PlaysKind(services.listening.keep, services.listening.changes, { services.listening.plays() }, { services.listening.mergeLinked(it) }),
    SettingsKind(services.playbackPrefs, services.playingPrefs, services.queueSettings, services.lists),
)

/** The sound's settings, each under its name in the computer's settings and written as it is there. */
internal object SoundValues {
    const val EQ = "eq"
    const val GAINS = "eq_gains"
    const val NO_CLIP = "eq_no_clip"
    const val NORMALIZE = "normalize"

    private val levels = mapOf(Normalization.Off to "0", Normalization.Normal to "1", Normalization.Quiet to "quiet")

    fun of(eq: EqSound, noClip: Boolean, level: Normalization): Map<String, String> = mapOf(
        EQ to switch(eq.on),
        // A whole number without its ".0".
        GAINS to eq.gains.joinToString(",") { if (it == it.toInt().toFloat()) it.toInt().toString() else it.toString() },
        NO_CLIP to switch(noClip),
        NORMALIZE to levels.getValue(level),
    )

    private fun switch(on: Boolean): String = if (on) "1" else "0"

    fun switch(text: String): Boolean? = when (text) {
        "1" -> true
        "0" -> false
        else -> null
    }

    /** Null for one the phone does not have (the computer's "loud"). */
    fun level(text: String): Normalization? = levels.entries.firstOrNull { it.value == text }?.key
}

/** The usual equalizer and the volume leveling. A song's own sound, or an output's, stays the phone's. */
internal class SoundKind(private val playback: PlaybackPrefs, private val memory: () -> SoundMemory) : LinkKind {
    override val name = LinkCaps.SOUND
    override val deletions = false
    override val settles = true

    /** Also when a song is given a sound of its own: the usual one goes back to what it was before that song, and nothing else tells. */
    override val changes: Flow<Any?> = flow {
        val own = withContext(Dispatchers.Main) { memory().own }
        emitAll(merge(playback.eqOn.drop(1), playback.eqGains.drop(1), playback.eqNoClip.drop(1), playback.normalization.drop(1), own.drop(1)))
    }

    /** Once what is saved is read. On the main thread. */
    private suspend fun sounds(): SoundMemory = memory().also { it.loaded.await() }

    override suspend fun items(): Map<String, String> = withContext(Dispatchers.Main) {
        SoundValues.of(sounds().usual.eq, playback.eqNoClip.value, playback.normalization.value)
    }

    override suspend fun data(id: String): JsonElement? = items()[id]?.let { JsonPrimitive(it) }

    /** Heard at once. The first time, the computer's stands. */
    override suspend fun take(id: String, data: JsonElement?, first: Boolean): Taken = withContext(Dispatchers.Main) {
        val text = data.str.orEmpty()
        val memory = sounds()
        val usual = memory.usual.eq
        val taken = when (id) {
            SoundValues.EQ -> SoundValues.switch(text)?.let { memory.setUsualEq(usual.copy(on = it)) }
            SoundValues.GAINS -> EqMath.parseGains(text)?.let { memory.setUsualEq(usual.copy(gains = it)) }
            SoundValues.NO_CLIP -> SoundValues.switch(text)?.let { playback.setEqNoClip(it) }
            SoundValues.NORMALIZE -> SoundValues.level(text)?.let { playback.setNormalization(it) }
            else -> null
        }
        if (taken == null) Taken.Unusable else Taken.Yes
    }

    override suspend fun keep(stamp: Long): Boolean {
        // A band that is still held isn't saved yet, and a sound of the song's own may be in.
        withContext(Dispatchers.Main) { playback.saveUsual(sounds().usual.eq, keepPitch = null) }
        return playback.keep(stamp)
    }

    override suspend fun savedAs(stamp: Long): SavedAs = SavedAs.of(playback.number(), stamp)
}

/** Hidden songs (`s:` and the video's id) and artists (`a:` and the channel's). */
internal class HiddenKind(
    private val state: StateFlow<Hidden>,
    private val loaded: suspend () -> Unit,
    private val change: ((Hidden) -> Hidden) -> Unit,
    private val keep: suspend (Long) -> Boolean = { true },
    private val number: suspend () -> Long = { 0 },
) : LinkKind {
    override val name = LinkCaps.HIDDEN
    override val deletions = true

    // Hidden on both is hidden: there is nothing to pick.
    override val settles = false
    override val changes: Flow<Any?> = state.drop(1)

    /** What came in this message, by id: null for one that is shown again. */
    private val came = LinkedHashMap<String, JsonElement?>()

    override suspend fun items(): Map<String, String> {
        loaded()
        val now = state.value
        val items = LinkedHashMap<String, String>()
        // A title is only for the list in Settings: one that reads differently is no change.
        for (id in now.songs) if (JamWire.isVideoId(id)) items[SONG + id] = ""
        for ((id, a) in now.artists) if (ARTIST_ID.matches(id)) items[ARTIST + id] = a.main + "\n" + a.name
        return items
    }

    override suspend fun data(id: String): JsonElement? {
        loaded()
        val now = state.value
        val key = id.drop(SONG.length)
        return when {
            id.startsWith(SONG) && now.song(key) -> buildJsonObject { put("title", now.titles[key].orEmpty()) }
            id.startsWith(ARTIST) -> now.artists[key]?.let { a ->
                buildJsonObject {
                    put("name", a.name)
                    put("main", a.main)
                }
            }
            else -> null
        }
    }

    override suspend fun prepare(items: List<SyncItem>) = came.clear()

    override suspend fun take(id: String, data: JsonElement?, first: Boolean): Taken {
        val key = id.drop(SONG.length)
        val known = (id.startsWith(SONG) && JamWire.isVideoId(key)) || (id.startsWith(ARTIST) && ARTIST_ID.matches(key))
        if (!known) return Taken.Unusable
        came[id] = data
        return Taken.Yes
    }

    override suspend fun done(): Boolean {
        val these = LinkedHashMap(came)
        change { it.taking(these) }
        return true
    }

    override suspend fun keep(stamp: Long): Boolean = keep.invoke(stamp)
    override suspend fun savedAs(stamp: Long): SavedAs = SavedAs.of(number(), stamp)
}

private const val SONG = "s:"
private const val ARTIST = "a:"
private const val TEXT_MAX = 200
private val ARTIST_ID = Regex("[A-Za-z0-9_-]{1,64}")

/** This list with each of [items] hidden with its data, or shown again (null). */
internal fun Hidden.taking(items: Map<String, JsonElement?>): Hidden {
    val songs = songs.toMutableSet()
    val titles = titles.toMutableMap()
    val artists = artists.toMutableMap()
    for ((id, data) in items) {
        val key = id.drop(SONG.length)
        when {
            id.startsWith(SONG) && data == null -> {
                songs.remove(key)
                titles.remove(key)
            }
            id.startsWith(SONG) -> {
                songs.add(key)
                val title = text(data["title"])
                if (title.isNotEmpty()) titles[key] = title
            }
            // Only this id: the others the artist goes by are items of their own.
            data == null -> artists.remove(key)
            else -> artists[key] = HiddenArtist(text(data["name"]), data["main"].str?.takeIf { ARTIST_ID.matches(it) } ?: key)
        }
    }
    return Hidden(songs, titles, artists)
}

private fun text(v: JsonElement?): String = shown(v.str.orEmpty(), TEXT_MAX)
