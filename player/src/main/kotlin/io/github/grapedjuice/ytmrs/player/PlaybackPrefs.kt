package io.github.grapedjuice.ytmrs.player

import android.content.Context
import androidx.core.content.edit
import io.github.grapedjuice.ytmrs.innertube.Want
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.pow

/** How loud songs play against each other. */
enum class Normalization {
    /** As loud as they were made. */
    Off,

    /** Loud songs turned down to YouTube's level, and quiet ones up to it as far as [MAX_UP_DB] goes. */
    Normal,

    /** The same, to a level 5 dB lower. */
    Quiet;

    /** How far a song [loudnessDb] above YouTube's target is turned up (over 0) or down (under it), in dB. */
    fun db(loudnessDb: Float?): Float {
        if (this == Off) return 0f
        return (-(loudnessDb ?: 0f) - if (this == Quiet) QUIET_DB else 0f).coerceAtMost(MAX_UP_DB)
    }

    /** The player volume (0 to 1) for such a song. The player can only turn songs down: [raise] does the rest. */
    fun gain(loudnessDb: Float?): Float = 10.0.pow(db(loudnessDb).coerceAtMost(0f) / 20.0).toFloat()

    /** What such a song is turned up by (a factor, 1 or more), before the limiter. */
    fun raise(loudnessDb: Float?): Float = 10.0.pow(db(loudnessDb).coerceAtLeast(0f) / 20.0).toFloat()

    companion object {
        private const val QUIET_DB = 5f

        /** A quiet song is turned up no further: past that its peaks would only be held down again. */
        const val MAX_UP_DB = 6f
    }
}

/**
 * The audio quality: what the stream is picked in. [High] is Premium's 256 kbps (an account
 * without it plays [Standard]); [Saver] is the smallest. Saved by position, so new ones go last.
 */
enum class Quality { Standard, Saver, High }

/** Which format each setting asks for, and on which network: pure, so the rules are tested. */
object QualityRules {
    /** The quality to stream in: the mobile-data choice on a metered network when there is one, else the Wi-Fi one. */
    fun streaming(wifi: Quality, mobile: Quality?, metered: Boolean): Quality = if (metered && mobile != null) mobile else wifi

    /** What a stream of quality [q] is picked in. */
    fun want(q: Quality): Want = when (q) {
        Quality.Standard -> Want.Play
        Quality.Saver -> Want.Saver
        Quality.High -> Want.High
    }

    /**
     * What a download of quality [q] is picked in, kept as [format]: AAC asks for AAC at that
     * bitrate; Opus for Opus where the song has it (the account's 256 kbps one for High).
     */
    fun download(q: Quality, format: DownloadFormat): Want = when (format) {
        DownloadFormat.Aac -> when (q) {
            Quality.Standard -> Want.Aac
            Quality.Saver -> Want.AacSaver
            Quality.High -> Want.HighAac
        }
        DownloadFormat.Opus -> when (q) {
            Quality.Standard -> Want.Play
            Quality.Saver -> Want.Saver
            Quality.High -> Want.HighOpus
        }
    }
}

/** What downloads are kept as: AAC (in MP4), or Opus (in WebM) where the song has it. */
enum class DownloadFormat { Aac, Opus }

/**
 * What a settings file with something in it that syncs with a computer has the number of the last
 * sync's ledger under: a ledger with a later one was saved after what is in the file. Restored
 * from a backup, it has none a ledger can have.
 */
internal const val LINK_STAMP = "link_stamp"

/**
 * Playback settings shared by the UI and the playback service (one process). Read from disk
 * once, off the main thread; until then the defaults hold.
 */
class PlaybackPrefs(context: Context) {
    private val app = context.applicationContext
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + disk)
    private val prefs by lazy { app.getSharedPreferences("playback", Context.MODE_PRIVATE) }

    private val _quality = MutableStateFlow(Quality.Standard)
    val quality: StateFlow<Quality> = _quality.asStateFlow()
    private val _skipSilence = MutableStateFlow(false)
    val skipSilence: StateFlow<Boolean> = _skipSilence.asStateFlow()
    private val _normalization = MutableStateFlow(Normalization.Normal)
    val normalization: StateFlow<Normalization> = _normalization.asStateFlow()
    private val _hideExplicit = MutableStateFlow(false)
    val hideExplicit: StateFlow<Boolean> = _hideExplicit.asStateFlow()
    private val _downloadFormat = MutableStateFlow(DownloadFormat.Aac)
    val downloadFormat: StateFlow<DownloadFormat> = _downloadFormat.asStateFlow()
    private val _wifiOnly = MutableStateFlow(true)

    /** Downloads wait for Wi-Fi (an unmetered network). */
    val wifiOnly: StateFlow<Boolean> = _wifiOnly.asStateFlow()
    private val _mobileQuality = MutableStateFlow<Quality?>(null)

    /** The quality to stream in on mobile data (a metered network); null: the same as on Wi-Fi. */
    val mobileQuality: StateFlow<Quality?> = _mobileQuality.asStateFlow()
    private val _downloadQuality = MutableStateFlow(Quality.Standard)

    /** The quality downloads are fetched in. */
    val downloadQuality: StateFlow<Quality> = _downloadQuality.asStateFlow()
    private val _downloadLiked = MutableStateFlow(false)

    /** Liked songs are downloaded as they are liked (signed in). */
    val downloadLiked: StateFlow<Boolean> = _downloadLiked.asStateFlow()
    private val _fadePause = MutableStateFlow(true)

    /** The music fades out on pause and back in on play. */
    val fadeWhenPausing: StateFlow<Boolean> = _fadePause.asStateFlow()
    private val _resumeOnOpen = MutableStateFlow(false)

    /** The last song plays on when the app opens. */
    val resumeOnOpen: StateFlow<Boolean> = _resumeOnOpen.asStateFlow()
    private val _skipOnDislike = MutableStateFlow(false)

    /** Dislike goes on to the next song once the dislike is kept (off, as on the desktop). */
    val skipOnDislike: StateFlow<Boolean> = _skipOnDislike.asStateFlow()
    private val _pickUpQueue = MutableStateFlow(true)

    /** The queue last played on another device is brought in when nothing plays here (Premium). */
    val pickUpQueue: StateFlow<Boolean> = _pickUpQueue.asStateFlow()
    private val _youtubeLinks = MutableStateFlow(false)

    /** Copied and shared links point at youtube.com rather than music.youtube.com. */
    val youtubeLinks: StateFlow<Boolean> = _youtubeLinks.asStateFlow()

    private val _eqOn = MutableStateFlow(false)

    /** The equalizer: whether it is on, its bands (dB, in band order) and whether it keeps clear of clipping. */
    val eqOn: StateFlow<Boolean> = _eqOn.asStateFlow()
    private val _eqGains = MutableStateFlow(List(EqMath.COUNT) { 0f })
    val eqGains: StateFlow<List<Float>> = _eqGains.asStateFlow()
    private val _eqNoClip = MutableStateFlow(true)
    val eqNoClip: StateFlow<Boolean> = _eqNoClip.asStateFlow()

    /** The equalizer's settings as the playback thread reads them. */
    val eqParams = EqParams()
    private val _tempoOn = MutableStateFlow(false)

    /** Speed and effects: whether it is on (saved), which also puts it in Now Playing's menu. */
    val tempoOn: StateFlow<Boolean> = _tempoOn.asStateFlow()
    private val _speed = MutableStateFlow(1f)

    /** The playback speed (not saved: 1× each time the app starts). */
    val speed: StateFlow<Float> = _speed.asStateFlow()
    private val _keepPitch = MutableStateFlow(true)

    /** The speed changes the tempo only, not the pitch (saved; on unless switched off). */
    val keepPitch: StateFlow<Boolean> = _keepPitch.asStateFlow()

    /** Keep the pitch as it is saved, whatever is in. */
    @Volatile internal var savedKeepPitch = true
        private set
    private val _transpose = MutableStateFlow(0)

    /** Transpose, in semitones (not saved: 0 each time the app starts, like the speed). */
    val transpose: StateFlow<Int> = _transpose.asStateFlow()
    private val _shuffleUnplayedAlbums = MutableStateFlow(false)

    /** Shuffle switched on during an album shuffles only the tracks not played yet in this queue. */
    val shuffleUnplayedAlbums: StateFlow<Boolean> = _shuffleUnplayedAlbums.asStateFlow()
    private val _smartShuffle = MutableStateFlow(false)

    /** While shuffling, songs like the one playing are mixed in. */
    val smartShuffle: StateFlow<Boolean> = _smartShuffle.asStateFlow()

    /** The quality to stream in right now: [metered] says whether the phone is on a metered network. */
    fun streamQuality(metered: Boolean): Quality = QualityRules.streaming(_quality.value, _mobileQuality.value, metered)

    /** When something last played here, in unix seconds (0: never): what another device's play is judged against. */
    @Volatile var listenedAt: Long = 0L
        private set

    /**
     * Completes once the saved settings are read: what waits on a setting waits for this.
     * Declared above the block that reads them: that work can finish on another thread before
     * the constructor gets any further.
     */
    val loaded = kotlinx.coroutines.CompletableDeferred<Unit>()

    init {
        scope.launch {
            _quality.value = Quality.entries.getOrNull(prefs.getInt(QUALITY, 0)) ?: Quality.Standard
            _skipSilence.value = prefs.getBoolean(SKIP_SILENCE, false)
            _normalization.value = Normalization.entries.getOrNull(prefs.getInt(NORMALIZE, 1)) ?: Normalization.Normal
            _hideExplicit.value = prefs.getBoolean(HIDE_EXPLICIT, false)
            _downloadFormat.value = DownloadFormat.entries.getOrNull(prefs.getInt(DOWNLOAD_FORMAT, 0)) ?: DownloadFormat.Aac
            _wifiOnly.value = prefs.getBoolean(WIFI_ONLY, true)
            _mobileQuality.value = Quality.entries.getOrNull(prefs.getInt(MOBILE_QUALITY, -1))
            _downloadQuality.value = Quality.entries.getOrNull(prefs.getInt(DOWNLOAD_QUALITY, 0)) ?: Quality.Standard
            _downloadLiked.value = prefs.getBoolean(DOWNLOAD_LIKED, false)
            _fadePause.value = prefs.getBoolean(FADE_PAUSE, true)
            _resumeOnOpen.value = prefs.getBoolean(RESUME_ON_OPEN, false)
            _pickUpQueue.value = prefs.getBoolean(PICK_UP_QUEUE, true)
            _skipOnDislike.value = prefs.getBoolean(SKIP_ON_DISLIKE, false)
            _youtubeLinks.value = prefs.getBoolean(YOUTUBE_LINKS, false)
            listenedAt = maxOf(listenedAt, prefs.getLong(LISTENED_AT, 0L))
            _eqOn.value = prefs.getBoolean(EQ, false)
            _eqGains.value = EqMath.parseGains(prefs.getString(EQ_GAINS, null)) ?: _eqGains.value
            _eqNoClip.value = prefs.getBoolean(EQ_NO_CLIP, true)
            applyEq()
            _tempoOn.value = prefs.getBoolean(TEMPO, false)
            savedKeepPitch = prefs.getBoolean(KEEP_PITCH, true)
            _keepPitch.value = savedKeepPitch
            _shuffleUnplayedAlbums.value = prefs.getBoolean(SHUFFLE_UNPLAYED_ALBUMS, false)
            _smartShuffle.value = prefs.getBoolean(SMART_SHUFFLE, false)
            loaded.complete(Unit)
        }
    }

    /** Whether Keep the pitch, and the equalizer, are saved as they are changed: not while another than the usual one is in ([SoundMemory]). */
    internal var saving = true
    internal var savingEq = true

    /** Puts another sound in: heard and shown, not saved. */
    internal fun put(eq: EqSound, tempo: TempoSound) {
        _eqOn.value = eq.on
        _eqGains.value = eq.gains
        applyEq()
        _speed.value = tempo.speed
        _keepPitch.value = tempo.keepPitch
        _transpose.value = tempo.transpose
    }

    /** Saves the usual sound, whatever is in; [keepPitch] null leaves that one as it is saved. */
    internal fun saveUsual(eq: EqSound, keepPitch: Boolean?) {
        if (keepPitch != null) savedKeepPitch = keepPitch
        scope.launch {
            prefs.edit {
                putBoolean(EQ, eq.on)
                putString(EQ_GAINS, eq.gains.joinToString(","))
                if (keepPitch != null) putBoolean(KEEP_PITCH, keepPitch)
            }
        }
    }

    /** Has every setting there is on the disk before it returns, with [stamp] beside them ([LINK_STAMP]). False when they could not be saved. */
    internal suspend fun keep(stamp: Long): Boolean = withContext(disk) { prefs.edit().putLong(LINK_STAMP, stamp).commit() }

    /** The number that is beside them. */
    internal suspend fun number(): Long = withContext(disk) { prefs.getLong(LINK_STAMP, 0) }

    private fun applyEq() = eqParams.set(_eqOn.value, _eqGains.value.toFloatArray(), _eqNoClip.value)

    fun setEqOn(on: Boolean) {
        _eqOn.value = on
        applyEq()
        if (savingEq) scope.launch { prefs.edit { putBoolean(EQ, on) } }
    }

    /** The bands in dB, in band order; saved once the finger lets go ([save]), heard at once. */
    fun setEqGains(gains: List<Float>, save: Boolean = true) {
        val g = List(EqMath.COUNT) { (gains.getOrNull(it) ?: 0f).coerceIn(-EqMath.MAX_DB, EqMath.MAX_DB) }
        _eqGains.value = g
        applyEq()
        if (save && savingEq) scope.launch { prefs.edit { putString(EQ_GAINS, g.joinToString(",")) } }
    }

    fun setEqNoClip(on: Boolean) {
        _eqNoClip.value = on
        applyEq()
        scope.launch { prefs.edit { putBoolean(EQ_NO_CLIP, on) } }
    }

    fun setTempoOn(on: Boolean) {
        _tempoOn.value = on
        scope.launch { prefs.edit { putBoolean(TEMPO, on) } }
    }

    fun setSpeed(v: Float) {
        _speed.value = Tempo.speed(v)
        // Fast with the pitch kept, the transpose can only go so low: what is shown is what is heard.
        _transpose.value = _transpose.value.coerceAtLeast(Tempo.lowestSemitones(_speed.value, _keepPitch.value))
    }

    fun setKeepPitch(on: Boolean) {
        _keepPitch.value = on
        _transpose.value = _transpose.value.coerceAtLeast(Tempo.lowestSemitones(_speed.value, on))
        if (saving) {
            savedKeepPitch = on
            scope.launch { prefs.edit { putBoolean(KEEP_PITCH, on) } }
        }
    }

    fun setTranspose(semitones: Int) {
        _transpose.value = semitones.coerceIn(Tempo.lowestSemitones(_speed.value, _keepPitch.value), Tempo.MAX_SEMITONES)
    }

    fun setShuffleUnplayedAlbums(on: Boolean) {
        _shuffleUnplayedAlbums.value = on
        scope.launch { prefs.edit { putBoolean(SHUFFLE_UNPLAYED_ALBUMS, on) } }
    }

    fun setSmartShuffle(on: Boolean) {
        _smartShuffle.value = on
        scope.launch { prefs.edit { putBoolean(SMART_SHUFFLE, on) } }
    }

    fun setMobileQuality(q: Quality?) {
        _mobileQuality.value = q
        scope.launch { prefs.edit { putInt(MOBILE_QUALITY, q?.ordinal ?: -1) } }
    }

    fun setDownloadQuality(q: Quality) {
        _downloadQuality.value = q
        scope.launch { prefs.edit { putInt(DOWNLOAD_QUALITY, q.ordinal) } }
    }

    fun setDownloadLiked(on: Boolean) {
        _downloadLiked.value = on
        scope.launch { prefs.edit { putBoolean(DOWNLOAD_LIKED, on) } }
    }

    fun setFadeWhenPausing(on: Boolean) {
        _fadePause.value = on
        scope.launch { prefs.edit { putBoolean(FADE_PAUSE, on) } }
    }

    fun setResumeOnOpen(on: Boolean) {
        _resumeOnOpen.value = on
        scope.launch { prefs.edit { putBoolean(RESUME_ON_OPEN, on) } }
    }

    fun setSkipOnDislike(on: Boolean) {
        _skipOnDislike.value = on
        scope.launch { prefs.edit { putBoolean(SKIP_ON_DISLIKE, on) } }
    }

    fun setPickUpQueue(on: Boolean) {
        _pickUpQueue.value = on
        scope.launch { prefs.edit { putBoolean(PICK_UP_QUEUE, on) } }
    }

    fun setYoutubeLinks(on: Boolean) {
        _youtubeLinks.value = on
        scope.launch { prefs.edit { putBoolean(YOUTUBE_LINKS, on) } }
    }

    /** Something played here at [unixSec]; kept, so a later start still knows. */
    fun noteListened(unixSec: Long) {
        listenedAt = unixSec
        scope.launch { prefs.edit { putLong(LISTENED_AT, unixSec) } }
    }

    fun setQuality(q: Quality) {
        _quality.value = q
        scope.launch { prefs.edit { putInt(QUALITY, q.ordinal) } }
    }

    fun setSkipSilence(on: Boolean) {
        _skipSilence.value = on
        scope.launch { prefs.edit { putBoolean(SKIP_SILENCE, on) } }
    }

    fun setNormalization(n: Normalization) {
        _normalization.value = n
        scope.launch { prefs.edit { putInt(NORMALIZE, n.ordinal) } }
    }

    fun setHideExplicit(on: Boolean) {
        _hideExplicit.value = on
        scope.launch { prefs.edit { putBoolean(HIDE_EXPLICIT, on) } }
    }

    fun setDownloadFormat(f: DownloadFormat) {
        _downloadFormat.value = f
        scope.launch { prefs.edit { putInt(DOWNLOAD_FORMAT, f.ordinal) } }
    }

    fun setWifiOnly(on: Boolean) {
        _wifiOnly.value = on
        scope.launch { prefs.edit { putBoolean(WIFI_ONLY, on) } }
    }

    private companion object {
        const val QUALITY = "quality"
        const val SKIP_SILENCE = "skipSilence"
        const val NORMALIZE = "normalize"
        const val HIDE_EXPLICIT = "hideExplicit"
        const val DOWNLOAD_FORMAT = "downloadFormat"
        const val WIFI_ONLY = "downloadWifiOnly"
        const val MOBILE_QUALITY = "mobileQuality"
        const val DOWNLOAD_QUALITY = "downloadQuality"
        const val DOWNLOAD_LIKED = "downloadLiked"
        const val FADE_PAUSE = "fadeWhenPausing"
        const val RESUME_ON_OPEN = "resumeOnOpen"
        const val PICK_UP_QUEUE = "pickUpQueue"
        const val SKIP_ON_DISLIKE = "skipOnDislike"
        const val YOUTUBE_LINKS = "youtubeLinks"
        const val LISTENED_AT = "listenedAt"
        const val EQ = "eq"
        const val EQ_GAINS = "eqGains"
        const val EQ_NO_CLIP = "eqNoClip"
        const val TEMPO = "tempo"
        const val KEEP_PITCH = "keepPitch"
        const val SHUFFLE_UNPLAYED_ALBUMS = "shuffleUnplayedAlbums"
        const val SMART_SHUFFLE = "smartShuffle"
    }
}
