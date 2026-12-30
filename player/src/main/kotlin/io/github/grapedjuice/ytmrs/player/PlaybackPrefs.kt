package io.github.grapedjuice.ytmrs.player

import android.content.Context
import androidx.core.content.edit
import io.github.grapedjuice.ytmrs.innertube.Want
import io.github.grapedjuice.ytmrs.innertube.Who
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.pow

/** How loud songs play against each other. */
enum class Normalization {
    /** As loud as they were made. */
    Off,

    /** Loud songs turned down to YouTube's level, and quiet ones up to it as far as [MAX_UP_DB] goes. */
    Normal,

    /** The same, to a level 5 dB lower. */
    Quiet;

    /** How far a song [loudnessDb] over -14 LUFS is turned up (over 0) or down (under it), in dB. */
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
    /** The quality in force: the one [picked], else High for an account with [premium] and Standard for any other. */
    fun effective(picked: Quality?, premium: Boolean): Quality = picked ?: if (premium) Quality.High else Quality.Standard

    /** The quality to stream in: the mobile-data choice on a metered network when there is one, else the Wi-Fi one. */
    fun streaming(wifi: Quality, mobile: Quality?, metered: Boolean): Quality = if (metered && mobile != null) mobile else wifi

    /**
     * The quality asked of YouTube: the one [picked], and High until one is, as the account's check
     * may not be back yet. Standard in place of High for an account that can't get it (signed
     * out, or known to be without Premium), so what was kept of its songs still does.
     */
    fun asked(picked: Quality?, mayHavePremium: Boolean): Quality {
        val q = picked ?: Quality.High
        return if (q == Quality.High && !mayHavePremium) Quality.Standard else q
    }

    /**
     * Whether the signed-in account may have Premium: [notRuledOut] by this launch's check, and
     * no earlier one [saved] a no, unless the listener said it has it ([byHand]).
     */
    fun mayHavePremium(notRuledOut: Boolean, byHand: Boolean, saved: Boolean?): Boolean = notRuledOut && (byHand || saved != false)

    /**
     * Whether a network Android calls [metered] counts as mobile data. It calls most VPNs metered,
     * so one over Wi-Fi or a cable, with no mobile data under it, does not when the network under
     * it is not metered itself ([unmeteredUnder], asked only then).
     */
    fun mobileData(metered: Boolean, vpn: Boolean, wifi: Boolean, ethernet: Boolean, cellular: Boolean, unmeteredUnder: () -> Boolean): Boolean =
        metered && !(vpn && (wifi || ethernet) && !cellular && unmeteredUnder())

    /** Whether a network can be the unmetered one under a VPN: Wi-Fi or a cable, and no VPN itself. */
    fun unmeteredBase(vpn: Boolean, wifi: Boolean, ethernet: Boolean, notMetered: Boolean): Boolean =
        !vpn && (wifi || ethernet) && notMetered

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

    /** What is said or known of the account's Premium: stays on this phone ([PREMIUM_FILE]). */
    private val premiumPrefs by lazy { app.getSharedPreferences(PREMIUM_FILE, Context.MODE_PRIVATE) }

    /** The last answer of the Premium check for each account and channel ([premiumKey]). */
    private val premiumAnswers = ConcurrentHashMap<String, Boolean>()

    private val picked = PickedQuality()

    /** The quality in force: with none picked, it follows the account ([setPremium]). */
    val quality: StateFlow<Quality> = picked.quality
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
    private val _downloadQuality = MutableStateFlow(Quality.High)

    /** The quality downloads are fetched in. */
    val downloadQuality: StateFlow<Quality> = _downloadQuality.asStateFlow()
    private val _musicPremium = MutableStateFlow(false)

    /** The account counts as having YouTube Music Premium without being asked, for when the check misses it. */
    val musicPremium: StateFlow<Boolean> = _musicPremium.asStateFlow()
    private val _downloadLiked = MutableStateFlow(false)

    /** Liked songs are downloaded as they are liked (signed in). */
    val downloadLiked: StateFlow<Boolean> = _downloadLiked.asStateFlow()
    private val _smartDownloads = MutableStateFlow(false)

    /** The songs played most are kept downloaded ([SmartDownloads]). */
    val smartDownloads: StateFlow<Boolean> = _smartDownloads.asStateFlow()
    private val _smartDownloadsCount = MutableStateFlow(SmartDownloads.DEFAULT_COUNT)

    /** How many songs Smart downloads keeps. */
    val smartDownloadsCount: StateFlow<Int> = _smartDownloadsCount.asStateFlow()
    private val _fadePause = MutableStateFlow(true)

    /** The music fades out on pause and back in on play. */
    val fadeWhenPausing: StateFlow<Boolean> = _fadePause.asStateFlow()
    private val _resumeOnOpen = MutableStateFlow(false)

    /** The last song plays on when the app opens. */
    val resumeOnOpen: StateFlow<Boolean> = _resumeOnOpen.asStateFlow()
    private val _stopWhenClosed = MutableStateFlow(false)

    /** Swiping the app away in recent apps stops the music. */
    val stopWhenClosed: StateFlow<Boolean> = _stopWhenClosed.asStateFlow()
    private val _backgroundPlay = MutableStateFlow(true)

    /** Keep playing audio-only in low-power mode when Hear is cleared from recent apps. */
    val backgroundPlay: StateFlow<Boolean> = _backgroundPlay.asStateFlow()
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
    fun streamQuality(metered: Boolean): Quality = QualityRules.streaming(quality.value, _mobileQuality.value, metered)

    /** [streamQuality] as YouTube is asked for it ([QualityRules.asked]). */
    internal fun askedQuality(metered: Boolean, mayHavePremium: Boolean): Quality = QualityRules.streaming(
        QualityRules.asked(picked.choice, mayHavePremium),
        _mobileQuality.value?.let { QualityRules.asked(it, mayHavePremium) },
        metered,
    )

    /** Whether High is what is asked for on this network: then the player script is wanted ahead of the first song. */
    internal fun asksHigh(metered: Boolean, mayHavePremium: Boolean): Boolean = askedQuality(metered, mayHavePremium) == Quality.High

    /** What the Premium check last answered for [who]; null when it never did. Read with the settings ([loaded]). */
    internal fun savedPremium(who: Who): Boolean? = premiumAnswers[premiumKey(who)]

    /** Keeps the Premium check's answer for [who], for the next launch. */
    internal fun savePremium(who: Who, has: Boolean) {
        val key = premiumKey(who)
        if (premiumAnswers.put(key, has) != has) scope.launch { premiumPrefs.edit { putBoolean(key, has) } }
    }

    /** Drops a saved no for [who], to be asked about anew; a yes stays. */
    internal fun forgetSavedNo(who: Who) {
        val key = premiumKey(who)
        if (premiumAnswers.remove(key, false)) scope.launch { premiumPrefs.edit { remove(key) } }
    }

    /** Drops every saved answer. */
    internal fun forgetSavedPremium() {
        premiumAnswers.clear()
        scope.launch {
            premiumPrefs.edit { for (key in premiumPrefs.all.keys.toList()) if (key != MUSIC_PREMIUM) remove(key) }
        }
    }

    /** A hash of the account and channel: the IDs themselves are not written here. */
    private fun premiumKey(who: Who): String = MessageDigest.getInstance("SHA-256")
        .digest("${who.account}|${who.pageId.orEmpty()}".toByteArray())
        .take(8)
        .joinToString("") { "%02x".format(it) }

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
            picked.read(prefs, QUALITY)
            _skipSilence.value = prefs.getBoolean(SKIP_SILENCE, false)
            _normalization.value = Normalization.entries.getOrNull(prefs.getInt(NORMALIZE, 1)) ?: Normalization.Normal
            _hideExplicit.value = prefs.getBoolean(HIDE_EXPLICIT, false)
            _downloadFormat.value = DownloadFormat.entries.getOrNull(prefs.getInt(DOWNLOAD_FORMAT, 0)) ?: DownloadFormat.Aac
            _wifiOnly.value = prefs.getBoolean(WIFI_ONLY, true)
            _mobileQuality.value = Quality.entries.getOrNull(prefs.getInt(MOBILE_QUALITY, -1))
            // Never picked: High, which an account without Premium gets as Standard.
            _downloadQuality.value = Quality.entries.getOrNull(prefs.getInt(DOWNLOAD_QUALITY, -1)) ?: Quality.High
            _musicPremium.value = premiumPrefs.getBoolean(MUSIC_PREMIUM, false)
            for ((key, v) in premiumPrefs.all) if (key != MUSIC_PREMIUM && v is Boolean) premiumAnswers[key] = v
            _downloadLiked.value = prefs.getBoolean(DOWNLOAD_LIKED, false)
            // The number first: once it is on, the songs are picked.
            _smartDownloadsCount.value = SmartDownloads.nearest(prefs.getInt(SMART_DOWNLOADS_COUNT, SmartDownloads.DEFAULT_COUNT))
            _smartDownloads.value = prefs.getBoolean(SMART_DOWNLOADS, false)
            _fadePause.value = prefs.getBoolean(FADE_PAUSE, true)
            _resumeOnOpen.value = prefs.getBoolean(RESUME_ON_OPEN, false)
            _stopWhenClosed.value = prefs.getBoolean(STOP_WHEN_CLOSED, false)
            _backgroundPlay.value = prefs.getBoolean(BACKGROUND_PLAY, true)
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

    /** Has what was changed on the disk before it returns. False when it could not be saved. */
    internal suspend fun flush(): Boolean = withContext(disk) { prefs.edit().commit() }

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

    fun setMusicPremium(on: Boolean) {
        _musicPremium.value = on
        scope.launch { premiumPrefs.edit { putBoolean(MUSIC_PREMIUM, on) } }
    }

    fun setDownloadLiked(on: Boolean) {
        _downloadLiked.value = on
        scope.launch { prefs.edit { putBoolean(DOWNLOAD_LIKED, on) } }
    }

    fun setSmartDownloads(on: Boolean) {
        _smartDownloads.value = on
        scope.launch { prefs.edit { putBoolean(SMART_DOWNLOADS, on) } }
    }

    fun setSmartDownloadsCount(n: Int) {
        _smartDownloadsCount.value = n
        scope.launch { prefs.edit { putInt(SMART_DOWNLOADS_COUNT, n) } }
    }

    fun setFadeWhenPausing(on: Boolean) {
        _fadePause.value = on
        scope.launch { prefs.edit { putBoolean(FADE_PAUSE, on) } }
    }

    fun setResumeOnOpen(on: Boolean) {
        _resumeOnOpen.value = on
        scope.launch { prefs.edit { putBoolean(RESUME_ON_OPEN, on) } }
    }

    fun setStopWhenClosed(on: Boolean) {
        _stopWhenClosed.value = on
        scope.launch { prefs.edit { putBoolean(STOP_WHEN_CLOSED, on) } }
    }

    fun setBackgroundPlay(on: Boolean) {
        _backgroundPlay.value = on
        scope.launch { prefs.edit { putBoolean(BACKGROUND_PLAY, on) } }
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

    /** Whether no quality was ever picked: then the account decides it. */
    internal val qualityNeverPicked: Boolean get() = picked.neverPicked

    /** Whether the signed-in account is known to have Premium; not saved. */
    internal fun setPremium(has: Boolean) = picked.premium(has)

    fun setQuality(q: Quality) {
        picked.pick(q)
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

    internal companion object {
        /**
         * A file of its own, whose name ([BackupParts.settings] takes no hyphen) keeps it out of
         * backups: a restored one could say Premium of another account.
         */
        const val PREMIUM_FILE = "this-phone"

        private const val QUALITY = "quality"
        private const val SKIP_SILENCE = "skipSilence"
        private const val NORMALIZE = "normalize"
        private const val HIDE_EXPLICIT = "hideExplicit"
        private const val DOWNLOAD_FORMAT = "downloadFormat"
        private const val WIFI_ONLY = "downloadWifiOnly"
        private const val MOBILE_QUALITY = "mobileQuality"
        private const val DOWNLOAD_QUALITY = "downloadQuality"
        private const val DOWNLOAD_LIKED = "downloadLiked"
        private const val SMART_DOWNLOADS = "smartDownloads"
        private const val SMART_DOWNLOADS_COUNT = "smartDownloadsCount"
        private const val MUSIC_PREMIUM = "musicPremium"
        private const val FADE_PAUSE = "fadeWhenPausing"
        private const val RESUME_ON_OPEN = "resumeOnOpen"
        private const val STOP_WHEN_CLOSED = "stopWhenClosed"
        private const val BACKGROUND_PLAY = "backgroundPlay"
        private const val PICK_UP_QUEUE = "pickUpQueue"
        private const val SKIP_ON_DISLIKE = "skipOnDislike"
        private const val YOUTUBE_LINKS = "youtubeLinks"
        private const val LISTENED_AT = "listenedAt"
        private const val EQ = "eq"
        private const val EQ_GAINS = "eqGains"
        private const val EQ_NO_CLIP = "eqNoClip"
        private const val TEMPO = "tempo"
        private const val KEEP_PITCH = "keepPitch"
        private const val SHUFFLE_UNPLAYED_ALBUMS = "shuffleUnplayedAlbums"
        private const val SMART_SHUFFLE = "smartShuffle"
    }
}
