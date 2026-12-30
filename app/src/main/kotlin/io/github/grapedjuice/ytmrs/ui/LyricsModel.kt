package io.github.grapedjuice.ytmrs.ui

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.core.content.edit
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.InnerTube
import io.github.grapedjuice.ytmrs.innertube.LineExtras
import io.github.grapedjuice.ytmrs.innertube.Lyrics
import io.github.grapedjuice.ytmrs.innertube.LyricsClient
import io.github.grapedjuice.ytmrs.innertube.LyricsFile
import io.github.grapedjuice.ytmrs.innertube.LyricsParse
import io.github.grapedjuice.ytmrs.innertube.LyricsProvider
import io.github.grapedjuice.ytmrs.innertube.LyricsSet
import io.github.grapedjuice.ytmrs.innertube.LyricsSources
import io.github.grapedjuice.ytmrs.innertube.LyricsSync
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.Translator
import io.github.grapedjuice.ytmrs.lyricsAccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.Buffer
import okio.source
import java.io.File
import java.io.IOException

/** The Lyrics options that hold for every song. */
data class LyricsOptions(
    /** 0 to 4: 0.8, 0.9, 1, 1.12 or 1.25 times the base size. */
    val size: Int = 2,
    val wordSync: Boolean = true,
    val align: LyricsAlign = LyricsAlign.Left,
    /** A place in [LyricsLook.WEIGHTS]. */
    val weight: Int = 2,
    /** A place in [LyricsLook.SPACINGS]. */
    val spacing: Int = 1,
    val motion: LyricsMotion = LyricsMotion.Glide,
    /** Lines further from the sung one are dimmer. */
    val dimFar: Boolean = false,
    /** The controls go after a while without a touch. */
    val hideControls: Boolean = true,
    val romanization: Boolean = true,
    val translation: Boolean = false,
    /** The language to translate into (a code from [TRANSLATE_LANGUAGES]); null: English. */
    val translationLang: String? = null,
    /** The language for lyrics already in [target]; null: they are not translated. */
    val fallbackLang: String? = null,
    /** Lyrics in these languages (codes without a region) are not translated. */
    val leaveLangs: Set<String> = emptySet(),
    /** The romanization takes the place of a line instead of going under it. */
    val romanizedOnly: Boolean = false,
    val keepScreenOn: Boolean = false,
    /** The line being sung shows on Now Playing, above the seek bar. */
    val nowPlayingLine: Boolean = true,
    /** Added to every song's own timing offset, in ms (Settings > Lyrics > Timing offset). */
    val globalOffsetMs: Int = 0,
) {
    /** The language lines are translated into. */
    val target: String get() = translationLang ?: DEFAULT_TARGET

    val scale: Float get() = SIZES[size.coerceIn(0, SIZES.lastIndex)]

    companion object {
        val SIZES = listOf(0.8f, 0.9f, 1f, 1.12f, 1.25f)
        const val DEFAULT_TARGET = "en"

        /** The languages to translate into, as the desktop app lists them. */
        val TRANSLATE_LANGUAGES = listOf(
            "en", "es", "de", "ja", "fr", "pt", "pt-PT", "ru", "it", "nl", "pl", "uk", "tr", "ar", "he", "hi", "id", "vi", "th", "ko", "zh-CN", "zh-TW",
        )
    }
}

/**
 * A song's own lyrics settings: the source picked for it, and the timing offset of each source's
 * lyrics ([anyOffsetMs] for a source without one, from before they were kept apart).
 */
data class SongLyricsPrefs(val anyOffsetMs: Int = 0, val source: LyricsProvider? = null, val offsets: Map<LyricsProvider, Int> = emptyMap()) {
    /** How much [provider]'s lyrics are shifted for this song, in ms. */
    fun offsetFor(provider: LyricsProvider?): Int = offsets[provider] ?: anyOffsetMs

    companion object {
        /** Reads the songs' settings out of the preferences: `ofs:<id>`, `ofs:<id>|<source>` and `src:<id>`. */
        fun read(all: Map<String, *>): Map<String, SongLyricsPrefs> {
            val songs = HashMap<String, SongLyricsPrefs>()
            fun change(id: String, how: (SongLyricsPrefs) -> SongLyricsPrefs) {
                songs[id] = how(songs[id] ?: SongLyricsPrefs())
            }
            for ((k, v) in all) {
                when {
                    k.startsWith(OFS) && v is Int -> {
                        val id = k.removePrefix(OFS).substringBefore('|')
                        if ('|' !in k) {
                            change(id) { it.copy(anyOffsetMs = v) }
                        } else {
                            LyricsProvider.fromKey(k.substringAfter('|'))?.let { p -> change(id) { it.copy(offsets = it.offsets + (p to v)) } }
                        }
                    }
                    k.startsWith(SRC) && v is String -> LyricsProvider.entries.firstOrNull { it.name == v }?.let { p -> change(k.removePrefix(SRC)) { it.copy(source = p) } }
                }
            }
            return songs
        }

        const val OFS = "ofs:"
        const val SRC = "src:"
    }
}

/**
 * Lyrics for the songs that play: fetched off the main thread from every source at once,
 * remembered on disk, and the options (global and per song), saved as preferences.
 */
class LyricsModel(private val context: Context, api: InnerTube, private val scope: CoroutineScope) {
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val diskCache = DiskLyricsCache({ File(context.cacheDir, "lyrics") }, shown = { id, set -> pick(set, id) })
    private val own = OwnLyrics({ File(context.filesDir, "lyrics") })
    private val _sources = MutableStateFlow(LyricsSources.DEFAULT)

    /** The sources in the person's own order, some of them off. */
    val sources: StateFlow<LyricsSources> = _sources.asStateFlow()
    private val client = LyricsClient(api, cache = diskCache, access = lyricsAccess(), netease = { _sources.value.netease })
    private val translator = Translator(api.http)

    /** Machine translations and romanizations kept for the session, by song, lines and language (a failed answer is not kept). */
    private val machine = object : LinkedHashMap<String, LineExtras>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, LineExtras>?): Boolean = size > 24
    }
    private val prefs by lazy { context.getSharedPreferences("lyrics", Context.MODE_PRIVATE) }

    /** A song's lyrics so far, the lookup that is on, and when the last one began (ms). */
    private class Song {
        val load = MutableStateFlow<Load<LyricsSet>>(Load.Loading)
        var job: Job? = null
        var askedAt = 0L

        /** Every source answered and there are lyrics. */
        val done: Boolean get() = (load.value as? Load.Ready)?.value?.let { !it.incomplete && it.sources.isNotEmpty() } == true
    }

    private val sets = object : LinkedHashMap<String, Song>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Song>?): Boolean = size > 8
    }

    private val _options = MutableStateFlow(LyricsOptions())
    val options: StateFlow<LyricsOptions> = _options.asStateFlow()

    private val _again = MutableStateFlow(0)

    /** Goes up when the lyrics shown have to be looked up again. */
    val again: StateFlow<Int> = _again.asStateFlow()

    private val _songs = MutableStateFlow<Map<String, SongLyricsPrefs>>(emptyMap())
    val songs: StateFlow<Map<String, SongLyricsPrefs>> = _songs.asStateFlow()

    init {
        scope.launch {
            val (o, s, from) = withContext(disk) {
                val o = LyricsOptions(
                    size = prefs.getInt(SIZE, 2).coerceIn(0, LyricsOptions.SIZES.lastIndex),
                    wordSync = prefs.getBoolean(WORD, true),
                    // Centered was a switch of its own before there were three.
                    align = LyricsAlign.entries.getOrElse(prefs.getInt(ALIGN, if (prefs.getBoolean(CENTER, false)) 1 else 0)) { LyricsAlign.Left },
                    weight = prefs.getInt(WEIGHT, 2).coerceIn(0, LyricsLook.WEIGHTS.lastIndex),
                    spacing = prefs.getInt(SPACING, 1).coerceIn(0, LyricsLook.SPACINGS.lastIndex),
                    motion = LyricsMotion.entries.getOrElse(prefs.getInt(MOTION, 0)) { LyricsMotion.Glide },
                    dimFar = prefs.getBoolean(DIM_FAR, false),
                    hideControls = prefs.getBoolean(HIDE, true),
                    romanization = prefs.getBoolean(ROMAN, true),
                    translation = prefs.getBoolean(TRANS, false),
                    translationLang = prefs.getString(TRANS_LANG, null),
                    fallbackLang = prefs.getString(FALLBACK_LANG, null),
                    leaveLangs = prefs.getString(LEAVE_LANGS, null).orEmpty().split(',').filter { it.isNotBlank() }.toSet(),
                    romanizedOnly = prefs.getBoolean(ROMAN_ONLY, false),
                    keepScreenOn = prefs.getBoolean(KEEP, false),
                    nowPlayingLine = prefs.getBoolean(NP_LINE, true),
                    globalOffsetMs = prefs.getInt(GLOBAL_OFS, 0).coerceIn(-LyricsTiming.MAX_OFFSET_MS, LyricsTiming.MAX_OFFSET_MS),
                )
                Triple(o, SongLyricsPrefs.read(prefs.all), LyricsSources.parse(prefs.getString(SOURCES, null)))
            }
            _options.value = o
            _sources.value = from
            // Changes made while this loaded win.
            _songs.value = s + _songs.value
        }
    }

    /** What the lyrics cache takes on disk, in bytes. */
    suspend fun cacheBytes(): Long = withContext(disk) { diskCache.bytes() }

    /** Empties the lyrics cache: songs fetch their lyrics again. */
    suspend fun clearCache() {
        withContext(disk) { diskCache.clear() }
        lookAgain()
    }

    private fun lookAgain() {
        sets.values.forEach { it.job?.cancel() }
        sets.clear()
        _again.value++
    }

    private fun song(id: String): Song = sets.getOrPut(id) { Song() }

    /** [track]'s lyrics as they come; [look] gets them. */
    fun forSong(track: Track): StateFlow<Load<LyricsSet>> = song(track.id).load

    /**
     * Gets [track]'s lyrics: the kept ones at once, else from every source after [settled]
     * returns. Cancelled before that (the song was skipped), nobody is asked. A song that had
     * none, or where a source did not answer, is looked up again when it is wanted again, but
     * not within a minute; what is shown of it stays meanwhile. [length] finds the song's
     * length in seconds when the track does not say.
     */
    suspend fun look(track: Track, settled: suspend () -> Unit, length: suspend () -> Int?) {
        val s = song(track.id)
        if (s.job?.isActive == true || s.done) return
        if (s.askedAt != 0L && s.load.value is Load.Ready && SystemClock.elapsedRealtime() - s.askedAt < ASK_AGAIN_MS) return
        withContext(disk) { own.get(track.id) ?: client.cached(track.id) }?.let {
            s.load.value = Load.Ready(it)
            return
        }
        // What an older version of the app kept shows until there is something newer.
        val old = withContext(disk) { diskCache.older(track.id) }
        if (old != null && s.load.value !is Load.Ready) s.load.value = Load.Ready(old.copy(incomplete = true))
        settled()
        if (s.job?.isActive == true) return
        s.askedAt = SystemClock.elapsedRealtime()
        s.job = scope.launch {
            val had = (s.load.value as? Load.Ready)?.value?.takeIf { it.best != null }
            if (had == null) s.load.value = Load.Loading
            s.load.value = try {
                val set = withContext(Dispatchers.IO) {
                    client.fetch(track, track.duration ?: length()) { part -> if (had == null && isActive) s.load.value = Load.Ready(part) }
                }
                // With a source missing, the others' can be less than what is shown already.
                fun timing(of: LyricsSet) = pick(of, track.id)?.sync ?: LyricsSync.None
                Load.Ready(if (had != null && (set.best == null || set.incomplete && timing(set) < timing(had))) had else set)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Load.Failed(AppModel.messageFor(e))
            }
        }
    }

    /**
     * Gets a downloaded [track]'s lyrics into the cache, to be there with no network. Nobody is asked
     * when they are kept already or being looked up, or when the song's length, which finding timed
     * ones takes, isn't known.
     */
    internal suspend fun keep(track: Track): LyricsGot {
        if (track.duration == null || sets[track.id]?.job?.isActive == true) return LyricsGot.Kept
        if (withContext(disk) { own.get(track.id) ?: client.cached(track.id) } != null) return LyricsGot.Kept
        return try {
            if (withContext(Dispatchers.IO) { client.fetch(track) }.incomplete) LyricsGot.Partly else LyricsGot.Whole
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            LyricsGot.Partly
        }
    }

    /**
     * [lyrics] with its lines translated into [target] (null: not translated), and with
     * [romanize] the ones not in Latin letters romanized. What the lyrics ship (for a
     * translation, that language or its base language) is used as it is, and the lines without
     * are asked of Unison, or Google when it can't (as the desktop app does). The lyrics as they
     * are when nothing could be had.
     */
    suspend fun withExtras(lyrics: Lyrics, videoId: String, target: String?, romanize: Boolean): Lyrics {
        val bare = if (romanize) LyricsTranslation.unromanized(lyrics) else emptyList()
        val need = (target?.let { LyricsTranslation.missing(lyrics, it) }.orEmpty() + bare).distinct().sorted()
        if (need.isEmpty()) return LyricsTranslation.apply(lyrics, target, emptyMap())
        val texts = need.map { lyrics.lines[it].text }
        // By the words too: a file or a pick by hand can take the place of a source's lyrics.
        val key = "$videoId|${texts.hashCode()}|$target|${bare.isNotEmpty()}"
        val got = synchronized(machine) { machine[key] } ?: withContext(Dispatchers.IO) {
            // Lines of kanji alone look Chinese; the rest of the song says they are Japanese.
            val japanese = LyricsParse.japaneseLines(lyrics.language, lyrics.lines.map { it.text })
            val from = if (bare.isNotEmpty() && bare.all { japanese[it] }) "ja" else lyrics.language
            translator.extras(texts, target ?: LyricsOptions.DEFAULT_TARGET, from, translate = target != null, romanize = bare.isNotEmpty())
        }.also { r ->
            // Only a whole answer is kept: a failure is asked again next time.
            if (r.whole) synchronized(machine) { machine[key] = r }
        }
        return LyricsTranslation.apply(lyrics, target, need.zip(got.translation).toMap(), need.zip(got.romanization).toMap())
    }

    /** The lyrics to show from [set] for [videoId]: the source picked for it if it has any, else the first in the person's order. */
    fun pick(set: LyricsSet, videoId: String): Lyrics? = _sources.value.choose(set, _songs.value[videoId]?.source)

    fun setSources(change: (LyricsSources) -> LyricsSources) {
        val before = _sources.value
        val now = change(before)
        if (now == before) return
        _sources.value = now
        scope.launch(disk) { prefs.edit { putString(SOURCES, now.save()) } }
        // Songs looked up without NetEase are asked for again with it.
        if (now.netease && !before.netease) lookAgain()
    }

    /** Lyrics for the song [videoId] by a typed title and artist, from every source, best first. Throws when no source answered. */
    suspend fun search(videoId: String, title: String, artist: String, album: String?, durationSec: Int?): List<Lyrics> =
        withContext(Dispatchers.IO) { client.search(videoId, title, artist, album, durationSec) }

    /** Reads the lyrics file at [uri] for a song [songMs] long (0 when not known); null when the file cannot be opened. */
    suspend fun readFile(uri: Uri, songMs: Int): LyricsFile.Result? = withContext(Dispatchers.IO) {
        try {
            context.contentResolver.openInputStream(uri)?.use { from ->
                // One byte over the limit is enough to know it is too large.
                val b = Buffer()
                val source = from.source()
                while (b.size <= LyricsFile.MAX_BYTES && source.read(b, 64L * 1024) >= 0) Unit
                LyricsFile.read(b.readByteArray(), songMs)
            }
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }

    /** From now on [videoId] shows [lyrics], picked by hand or read from a file. Gives back what undoes it. */
    fun use(videoId: String, lyrics: Lyrics): () -> Unit = replace(videoId, LyricsSet(listOf(lyrics), chosen = true))

    /** [videoId] goes back to the lyrics the sources have. Gives back what undoes it. */
    fun useSources(videoId: String): () -> Unit = replace(videoId, null)

    private fun replace(videoId: String, set: LyricsSet?): () -> Unit {
        val s = song(videoId)
        val before = (s.load.value as? Load.Ready)?.value?.takeIf { it.chosen }
        s.job?.cancel()
        s.askedAt = 0
        s.load.value = if (set == null) Load.Loading else Load.Ready(set)
        scope.launch {
            val kept = withContext(disk) { if (set == null) true.also { own.remove(videoId) } else own.put(videoId, set) }
            // Shown all the same, but only until the app is closed.
            if (!kept) AppModel.get(context).notices.emit(Notice(R.string.lyrics_not_saved))
            if (set == null) _again.value++
        }
        return { replace(videoId, before) }
    }

    fun setOptions(change: (LyricsOptions) -> LyricsOptions) {
        val o = change(_options.value)
        _options.value = o
        scope.launch(disk) {
            prefs.edit {
                putInt(SIZE, o.size)
                putBoolean(WORD, o.wordSync)
                putInt(ALIGN, o.align.ordinal)
                putInt(WEIGHT, o.weight)
                putInt(SPACING, o.spacing)
                putInt(MOTION, o.motion.ordinal)
                putBoolean(DIM_FAR, o.dimFar)
                putBoolean(HIDE, o.hideControls)
                putBoolean(ROMAN, o.romanization)
                putBoolean(TRANS, o.translation)
                putString(TRANS_LANG, o.translationLang)
                putString(FALLBACK_LANG, o.fallbackLang)
                putString(LEAVE_LANGS, o.leaveLangs.sorted().joinToString(","))
                putBoolean(ROMAN_ONLY, o.romanizedOnly)
                putBoolean(KEEP, o.keepScreenOn)
                putBoolean(NP_LINE, o.nowPlayingLine)
                putInt(GLOBAL_OFS, o.globalOffsetMs)
            }
        }
    }

    /** The timing of [provider]'s lyrics for one song. */
    fun setOffset(videoId: String, provider: LyricsProvider, ms: Int) {
        val now = _songs.value[videoId] ?: SongLyricsPrefs()
        val none = ms == 0 && now.anyOffsetMs == 0
        _songs.value = _songs.value + (videoId to now.copy(offsets = if (none) now.offsets - provider else now.offsets + (provider to ms)))
        val key = "${SongLyricsPrefs.OFS}$videoId|${provider.key}"
        scope.launch(disk) { prefs.edit { if (none) remove(key) else putInt(key, ms) } }
    }

    /** Picks [provider] for one song. The first in the person's own order needs no pick, so it goes on following that order. */
    fun setSource(videoId: String, provider: LyricsProvider) {
        val now = _songs.value[videoId] ?: SongLyricsPrefs()
        val set = (sets[videoId]?.load?.value as? Load.Ready)?.value
        val pin = provider.takeIf { set == null || _sources.value.available(set).firstOrNull()?.provider != it }
        _songs.value = _songs.value + (videoId to now.copy(source = pin))
        val key = SongLyricsPrefs.SRC + videoId
        scope.launch(disk) { prefs.edit { if (pin == null) remove(key) else putString(key, pin.name) } }
    }

    private companion object {
        const val ASK_AGAIN_MS = 60_000L
        const val SIZE = "size"
        const val WORD = "wordSync"
        const val CENTER = "center"
        const val ALIGN = "align"
        const val WEIGHT = "weight"
        const val SPACING = "spacing"
        const val MOTION = "motion"
        const val DIM_FAR = "dimFar"
        const val HIDE = "hideControls"
        const val ROMAN = "romanization"
        const val TRANS = "translation"
        const val TRANS_LANG = "translationLang"
        const val FALLBACK_LANG = "fallbackLang"
        const val LEAVE_LANGS = "leaveLangs"
        const val ROMAN_ONLY = "romanizedOnly"
        const val KEEP = "keepScreenOn"
        const val NP_LINE = "nowPlayingLine"
        const val GLOBAL_OFS = "globalOffset"
        const val SOURCES = "sources"
    }
}
