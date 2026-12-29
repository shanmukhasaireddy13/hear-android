package io.github.grapedjuice.ytmrs.player

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings of how songs are played, in a file of their own. Read from disk once, off the main
 * thread; until then each is at its default.
 */
class PlayingPrefs(context: Context) {
    private val app = context.applicationContext
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + disk)
    private val prefs by lazy { app.getSharedPreferences("playing", Context.MODE_PRIVATE) }

    /** Done once the saved settings are read. */
    val loaded = kotlinx.coroutines.CompletableDeferred<Unit>()

    private val _songCacheMb = MutableStateFlow(SongCacheSize.DEFAULT_MB)

    /** The most space played songs are kept in, in MB: one of [SongCacheSize.CHOICES], 0 to keep none. */
    val songCacheMb: StateFlow<Int> = _songCacheMb.asStateFlow()

    private val _skipParts = MutableStateFlow(false)

    /** Skip the parts of music videos that aren't music ([PartSkips]). */
    val skipParts: StateFlow<Boolean> = _skipParts.asStateFlow()

    private val _between = MutableStateFlow(Between.Off)

    /** How one song runs into the next. */
    val between: StateFlow<Between> = _between.asStateFlow()

    private val _fadeSecs = MutableStateFlow(Fades.DEFAULT_SECS)

    /** How long that takes, in seconds: [Fades.MIN_SECS] to [Fades.MAX_SECS]. */
    val fadeSecs: StateFlow<Int> = _fadeSecs.asStateFlow()

    private val _fadeStyle = MutableStateFlow(FadeStyle.Linear)
    val fadeStyle: StateFlow<FadeStyle> = _fadeStyle.asStateFlow()

    private val _fadeSkips = MutableStateFlow(false)

    /** Crossfade when skipping ahead too, not only when a song ends. */
    val fadeSkips: StateFlow<Boolean> = _fadeSkips.asStateFlow()

    private val _gapless = MutableStateFlow(true)

    /** Consecutive songs play without a pause between them. */
    val gapless: StateFlow<Boolean> = _gapless.asStateFlow()

    private val _pauseUnplugged = MutableStateFlow(true)

    /** Pause when the headphones come out (or a Bluetooth one is gone), instead of going on out loud. */
    val pauseUnplugged: StateFlow<Boolean> = _pauseUnplugged.asStateFlow()

    private val _resumePlugged = MutableStateFlow(false)

    /** Play again when headphones are back soon after that stopped the music ([PlugResume]). */
    val resumePlugged: StateFlow<Boolean> = _resumePlugged.asStateFlow()

    private val _timeLeft = MutableStateFlow(false)

    /** The time at the seek bar's right is what is left of the song, in place of its length. */
    val timeLeft: StateFlow<Boolean> = _timeLeft.asStateFlow()

    init {
        scope.launch {
            try {
                _songCacheMb.value = SongCacheSize.nearest(prefs.getInt(SONG_CACHE_MB, SongCacheSize.DEFAULT_MB))
                _skipParts.value = prefs.getBoolean(SKIP_PARTS, false)
                _between.value = Between.entries.firstOrNull { it.name == prefs.getString(BETWEEN, null) } ?: Between.Off
                _fadeSecs.value = prefs.getInt(FADE_SECS, Fades.DEFAULT_SECS).coerceIn(Fades.MIN_SECS, Fades.MAX_SECS)
                _fadeStyle.value = FadeStyle.entries.firstOrNull { it.name == prefs.getString(FADE_STYLE, null) } ?: FadeStyle.Linear
                _fadeSkips.value = prefs.getBoolean(FADE_SKIPS, false)
                _gapless.value = prefs.getBoolean(GAPLESS, true)
                _pauseUnplugged.value = prefs.getBoolean(PAUSE_UNPLUGGED, true)
                _resumePlugged.value = prefs.getBoolean(RESUME_PLUGGED, false)
                _timeLeft.value = prefs.getBoolean(TIME_LEFT, false)
            } finally {
                loaded.complete(Unit)
            }
        }
    }

    fun setSongCacheMb(mb: Int) {
        _songCacheMb.value = mb
        scope.launch { prefs.edit { putInt(SONG_CACHE_MB, mb) } }
    }

    fun setSkipParts(on: Boolean) {
        _skipParts.value = on
        scope.launch { prefs.edit { putBoolean(SKIP_PARTS, on) } }
    }

    fun setBetween(between: Between) {
        _between.value = between
        scope.launch { prefs.edit { putString(BETWEEN, between.name) } }
    }

    fun setFadeSecs(secs: Int) {
        val s = secs.coerceIn(Fades.MIN_SECS, Fades.MAX_SECS)
        if (s == _fadeSecs.value) return
        _fadeSecs.value = s
        scope.launch { prefs.edit { putInt(FADE_SECS, s) } }
    }

    fun setFadeStyle(style: FadeStyle) {
        _fadeStyle.value = style
        scope.launch { prefs.edit { putString(FADE_STYLE, style.name) } }
    }

    fun setFadeSkips(on: Boolean) {
        _fadeSkips.value = on
        scope.launch { prefs.edit { putBoolean(FADE_SKIPS, on) } }
    }

    fun setGapless(on: Boolean) {
        _gapless.value = on
        scope.launch { prefs.edit { putBoolean(GAPLESS, on) } }
    }

    fun setPauseUnplugged(on: Boolean) {
        _pauseUnplugged.value = on
        scope.launch { prefs.edit { putBoolean(PAUSE_UNPLUGGED, on) } }
    }

    fun setResumePlugged(on: Boolean) {
        _resumePlugged.value = on
        scope.launch { prefs.edit { putBoolean(RESUME_PLUGGED, on) } }
    }

    fun setTimeLeft(on: Boolean) {
        _timeLeft.value = on
        scope.launch { prefs.edit { putBoolean(TIME_LEFT, on) } }
    }

    /** Has what was changed on the disk before it returns. False when it could not be saved. */
    internal suspend fun flush(): Boolean = withContext(disk) { prefs.edit().commit() }

    private companion object {
        const val SONG_CACHE_MB = "song_cache_mb"
        const val SKIP_PARTS = "skip_parts"
        const val BETWEEN = "between_songs"
        const val FADE_SECS = "fade_secs"
        const val FADE_STYLE = "fade_style"
        const val FADE_SKIPS = "fade_skips"
        const val GAPLESS = "gapless"
        const val PAUSE_UNPLUGGED = "pause_unplugged"
        const val RESUME_PLUGGED = "resume_plugged"
        const val TIME_LEFT = "time_left"
    }
}
