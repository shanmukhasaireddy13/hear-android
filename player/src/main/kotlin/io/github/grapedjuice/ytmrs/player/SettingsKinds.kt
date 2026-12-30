package io.github.grapedjuice.ytmrs.player

import android.content.SharedPreferences

/**
 * One of the app's settings files, [of], where a value of another kind than the one asked for counts as
 * not set. Only a made-up backup leaves one there, and Android would end the app for it, at each start.
 * Every file the app opens is one of these: YtmApp hands them out.
 */
class SafeSettings(private val of: SharedPreferences) : SharedPreferences by of {
    override fun getString(key: String?, defValue: String?): String? = or(defValue) { of.getString(key, defValue) }

    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = or(defValues) { of.getStringSet(key, defValues) }

    override fun getInt(key: String?, defValue: Int): Int = or(defValue) { of.getInt(key, defValue) }

    override fun getLong(key: String?, defValue: Long): Long = or(defValue) { of.getLong(key, defValue) }

    override fun getFloat(key: String?, defValue: Float): Float = or(defValue) { of.getFloat(key, defValue).takeIf { it.isFinite() } ?: defValue }

    override fun getBoolean(key: String?, defValue: Boolean): Boolean = or(defValue) { of.getBoolean(key, defValue) }

    private inline fun <T> or(default: T, read: () -> T): T = try {
        read()
    } catch (_: ClassCastException) {
        default
    }
}

/**
 * What kind of value the app reads for each setting that goes in a backup, by its file and name. One
 * that isn't listed is let through: reading it is safe all the same ([SafeSettings]).
 */
internal object SettingsKinds {
    private enum class Kind { Switch, Number, Time, Fraction, Text, Texts }

    private val KNOWN: Map<String, Map<String, Kind>> = mapOf(
        "content" to keys(Kind.Text to "language country", Kind.Switch to "restricted podcasts"),
        "first_steps" to keys(Kind.Text to "left"),
        "hidden" to keys(Kind.Text to "hidden_tracks hidden_song_titles hidden_artists"),
        "history" to keys(Kind.Switch to "keep"),
        "home" to keys(Kind.Text to "hidden order pins"),
        "jam" to keys(Kind.Text to "jam_name"),
        "library" to keys(Kind.Texts to "liked disliked"),
        "library_view" to keys(Kind.Text to "chip", Kind.Switch to "grid"),
        "lists" to keys(Kind.Switch to "hide_videos hide_shorts dim_disliked play_songs"),
        "look" to keys(
            Kind.Text to "mode style accent rounding text background",
            Kind.Switch to "theme_motion dim_bright hide_covers animated_covers animated_covers_wifi",
        ),
        "lyrics" to keys(
            Kind.Number to "size align weight spacing motion globalOffset",
            Kind.Switch to "wordSync center dimFar hideControls romanization translation romanizedOnly keepScreenOn nowPlayingLine",
            Kind.Text to "translationLang fallbackLang leaveLangs sources",
        ),
        "motion" to keys(Kind.Fraction to "durationScale", Kind.Switch to "reduceMotion", Kind.Number to "effects"),
        "notification" to keys(Kind.Text to "buttons"),
        "playback" to keys(
            Kind.Number to "quality normalize downloadFormat mobileQuality downloadQuality smartDownloadsCount",
            Kind.Switch to "skipSilence hideExplicit downloadWifiOnly downloadLiked smartDownloads fadeWhenPausing resumeOnOpen stopWhenClosed pickUpQueue skipOnDislike " +
                "youtubeLinks eq eqNoClip tempo keepPitch shuffleUnplayedAlbums smartShuffle",
            Kind.Time to "listenedAt",
            Kind.Text to "eqGains",
        ),
        "playing" to keys(
            Kind.Number to "song_cache_mb fade_secs",
            Kind.Switch to "skip_parts fade_skips gapless pause_unplugged resume_plugged time_left",
            Kind.Text to "between_songs fade_style",
        ),
        "queue" to keys(Kind.Switch to "autoplay", Kind.Texts to "banned"),
        "releases" to keys(Kind.Switch to "on"),
        "search" to keys(Kind.Text to "recent opened mood_covers", Kind.Texts to "artists_left_out"),
        "settings_tips" to keys(Kind.Texts to "closed"),
        "sorts" to keys(Kind.Text to "sorts"),
        "sound" to keys(
            Kind.Text to "reverb_room crossfeed headphones eq_presets eq_outputs",
            Kind.Switch to "mono night sleep_fade sleep_finish",
            Kind.Number to "balance",
        ),
        "sources" to keys(Kind.Switch to "downloads mobile_data"),
    )

    private fun keys(vararg of: Pair<Kind, String>): Map<String, Kind> = of.flatMap { (kind, names) -> names.split(' ').map { it to kind } }.toMap()

    private fun of(value: Any): Kind? = when (value) {
        is Boolean -> Kind.Switch
        is Int -> Kind.Number
        is Long -> Kind.Time
        is Float -> Kind.Fraction
        is String -> Kind.Text
        is Set<*> -> Kind.Texts
        else -> null
    }

    /** Whether [value] is what the app reads as [key] in the settings file [file]. A setting that isn't known here has to be of the kind this phone has it as ([here]). */
    fun fits(file: String, key: String, value: Any, here: Any?): Boolean {
        val kind = KNOWN[file]?.get(key) ?: here?.let(::of) ?: return true
        return of(value) == kind
    }
}
