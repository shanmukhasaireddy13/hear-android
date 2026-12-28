package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.bool
import io.github.grapedjuice.ytmrs.innertube.double
import io.github.grapedjuice.ytmrs.innertube.get
import io.github.grapedjuice.ytmrs.innertube.items
import io.github.grapedjuice.ytmrs.innertube.long
import io.github.grapedjuice.ytmrs.innertube.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** The equalizer: whether it is on, and its bands in dB. */
data class EqSound(val on: Boolean = false, val gains: List<Float> = List(EqMath.COUNT) { 0f })

internal fun EqSound.json(): JsonElement = buildJsonObject {
    put("on", on)
    putJsonArray("gains") { gains.forEach { add(it) } }
}

/** [v] as [json] made it, within what the sliders allow, or null when it is not that. */
internal fun eqSoundOf(v: JsonElement?): EqSound? {
    val on = v["on"].bool ?: return null
    val gains = v["gains"].items.map { it.double?.toFloat()?.takeIf(Float::isFinite) ?: return null }
    if (gains.size != EqMath.COUNT) return null
    return EqSound(on, gains.map { it.coerceIn(-EqMath.MAX_DB, EqMath.MAX_DB) })
}

/** What the speed sheet sets. */
data class TempoSound(
    val speed: Float = 1f,
    val keepPitch: Boolean = true,
    val transpose: Int = 0,
    val reverb: Int = 0,
    val room: RoomSize = RoomSize.Room,
)

/** How songs are set to sound. */
data class SoundSet(val eq: EqSound = EqSound(), val tempo: TempoSound = TempoSound())

/**
 * A song remembered with a sound of its own. [tempo] is null when it was saved with the speed
 * and effects out of use (switched off, or in a jam): it plays with the usual ones.
 */
data class SongSound(val id: String, val title: String, val artist: String, val eq: EqSound, val tempo: TempoSound?)

/** The remembered songs, the one saved longest ago first, as `song_sounds.json` holds them: the desktop app's file. */
object SongSounds {
    /** How many are remembered; the one saved longest ago goes first. */
    const val MAX = 2000

    fun add(list: List<SongSound>, song: SongSound): List<SongSound> = (list.filter { it.id != song.id } + song).takeLast(MAX)

    /** [list] without the songs [ids], and those with the places they had. */
    fun remove(list: List<SongSound>, ids: Set<String>): Pair<List<SongSound>, List<IndexedValue<SongSound>>> =
        list.filter { it.id !in ids } to list.withIndex().filter { it.value.id in ids }

    /** Songs forgotten come back where they were, but for one remembered anew since. */
    fun putBack(list: List<SongSound>, gone: List<IndexedValue<SongSound>>): List<SongSound> {
        val out = list.toMutableList()
        for ((at, song) in gone) if (out.none { it.id == song.id }) out.add(at.coerceAtMost(out.size), song)
        return out.takeLast(MAX)
    }

    fun encode(list: List<SongSound>): JsonElement = JsonArray(
        list.map { s ->
            buildJsonObject {
                put("id", s.id)
                put("title", s.title)
                put("artist", s.artist)
                put("eq", s.eq.json())
                s.tempo?.let { t ->
                    putJsonObject("tempo") {
                        put("speed", t.speed)
                        put("keep_pitch", t.keepPitch)
                        put("transpose", t.transpose)
                        put("reverb", t.reverb)
                        put("room", t.room.key)
                    }
                }
            }
        },
    )

    /** What the file holds, within what the sliders allow. A song that does not read costs only itself. */
    fun decode(v: JsonElement?): List<SongSound> = v.items.mapNotNull { e ->
        val id = e["id"].str?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        val t = e["tempo"]
        SongSound(
            id = id,
            title = e["title"].str.orEmpty(),
            artist = e["artist"].str.orEmpty(),
            eq = eqSoundOf(e["eq"]) ?: return@mapNotNull null,
            tempo = t["speed"].double?.toFloat()?.takeIf(Float::isFinite)?.let { speed ->
                TempoSound(
                    speed = Tempo.speed(speed),
                    keepPitch = t["keep_pitch"].bool ?: true,
                    transpose = (t["transpose"].long ?: 0).coerceIn(-Tempo.MAX_SEMITONES.toLong(), Tempo.MAX_SEMITONES.toLong()).toInt(),
                    reverb = (t["reverb"].long ?: 0).coerceIn(0, 100).toInt(),
                    room = RoomSize.fromKey(t["room"].str),
                )
            },
        )
    }.distinctBy { it.id }.takeLast(MAX)
}

/**
 * Which sound is in: the usual one, or that of the remembered song that plays. What the
 * controls show is always what is heard ([live]): while a remembered song plays that is its own
 * sound, and changing it changes the song's; the usual one waits aside meanwhile, and comes back
 * with the next song that has none. The equalizer has a layer in between: the speaker or the
 * headphones in use can keep one, which goes before the usual one and behind a song's own.
 * Plain data, no Android.
 */
class SoundLayers {
    /** The sound of songs and outputs without one of their own: what the settings save. */
    var usual = SoundSet()

    /** The remembered songs, the one saved longest ago first. */
    var songs: List<SongSound> = emptyList()

    /** The outputs with an equalizer of their own. */
    var outputs: List<OutputEq> = emptyList()

    /** Where the music comes out. */
    var output: Output? = null
        private set

    /** The song that plays, or the show of the episode that does ([soundKey]). */
    var song: String? = null
        private set

    /** The name of that show. */
    private var show: String? = null

    /** The sound of songs without one of their own when the song that plays came on. */
    private var cameIn = SoundSet()

    /** The remembered song that plays. */
    val own: SongSound? get() = song?.let { id -> songs.firstOrNull { it.id == id } }

    /** The output in use, if it has an equalizer of its own. */
    val ownOutput: OutputEq? get() = output?.let { o -> outputs.firstOrNull { it.output.key == o.key } }

    /** The sound here of songs without one of their own. */
    private val here: SoundSet get() = ownOutput?.let { usual.copy(eq = it.eq) } ?: usual

    /** The sound to put in now. */
    val live: SoundSet get() = own?.let { SoundSet(it.eq, it.tempo ?: usual.tempo) } ?: here

    /** Song [id] plays now, or an episode of the show [id], called [show]. */
    fun play(id: String?, show: String? = null) {
        this.show = show
        if (id == song) return
        song = id
        cameIn = here
    }

    /** The music comes out at [to] now. */
    fun at(to: Output?) {
        output = to
        eqMoved()
    }

    /** Another equalizer is the one of songs without their own. */
    private fun eqMoved() {
        cameIn = cameIn.copy(eq = here.eq)
    }

    /** Sets the usual equalizer. */
    fun setUsualEq(eq: EqSound) {
        usual = usual.copy(eq = eq)
        eqMoved()
    }

    /** The output in use keeps the equalizer songs have on it now. */
    fun keepForOutput() {
        val o = output ?: return
        if (ownOutput == null) outputs = outputs + OutputEq(o, here.eq)
    }

    /** The output [key] goes back to the usual equalizer. What it had, for [putBackOutput]. */
    fun forgetOutput(key: String): OutputEq? {
        val gone = outputs.firstOrNull { it.output.key == key } ?: return null
        outputs = outputs - gone
        eqMoved()
        return gone
    }

    fun putBackOutput(gone: OutputEq) {
        if (outputs.none { it.output.key == gone.output.key }) outputs = outputs + gone
        eqMoved()
    }

    /** Songs without a sound of their own have [to] here from now on. */
    private fun setHere(to: SoundSet) {
        val o = ownOutput
        if (o == null) {
            usual = to
            return
        }
        usual = usual.copy(tempo = to.tempo)
        if (o.eq != to.eq) outputs = outputs.map { if (it.output.key == o.output.key) it.copy(eq = to.eq) else it }
    }

    /**
     * The controls were changed to [to]: the remembered song that plays keeps it, else the output
     * does, else it is the usual sound now. A show keeps the speed it is played at without being
     * asked to: the next songs go on as before it.
     */
    fun change(to: SoundSet) {
        val s = own
        if (s == null) {
            val before = usual.tempo
            setHere(to)
            val id = song
            val name = show
            if (id != null && name != null && to.tempo != before) {
                songs = SongSounds.add(songs, SongSound(id, name, "", to.eq, to.tempo))
                usual = usual.copy(tempo = cameIn.tempo)
            }
            return
        }
        val tempo = if (s.tempo != null || to.tempo != usual.tempo) to.tempo else null
        if (s.eq != to.eq || s.tempo != tempo) songs = songs.map { if (it.id == s.id) it.copy(eq = to.eq, tempo = tempo) else it }
    }

    /**
     * Remembers the song that plays with the sound that is in. What it was changed to while this
     * song played was for this song: the next ones go on as before it. [tempoInUse]: the speed
     * and effects are heard now; when they are not they are not remembered, and stay as they are.
     */
    fun remember(title: String, artist: String, tempoInUse: Boolean) {
        val id = song ?: return
        val now = live
        songs = SongSounds.add(songs, SongSound(id, title, artist, now.eq, if (tempoInUse) now.tempo else null))
        setHere(SoundSet(cameIn.eq, if (tempoInUse) cameIn.tempo else now.tempo))
    }

    /** Forgets the songs [ids]; the one that plays goes back to the usual sound. What was forgotten, for [putBack]. */
    fun forget(ids: Set<String>): List<IndexedValue<SongSound>> {
        val (left, gone) = SongSounds.remove(songs, ids)
        songs = left
        return gone
    }

    fun putBack(gone: List<IndexedValue<SongSound>>) {
        songs = SongSounds.putBack(songs, gone)
    }
}
