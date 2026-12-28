package io.github.grapedjuice.ytmrs.player

/** What happens where one song ends and the next begins. */
enum class Between {
    /** Nothing: the next song follows the last one. */
    Off,

    /** The end of a song is turned down and the start of the next one up, one after the other. */
    Fade,

    /** The two are heard at once, one coming up as the other goes down. */
    Crossfade,
}

/** How a fade moves from silence to full volume. */
enum class FadeStyle { Linear, Smooth }

/** One of the two songs a fade is between, as far as the rules go. */
internal data class FadeSide(
    /** Its place in the queue. */
    val index: Int,
    val album: String? = null,
    /** 0 when it is not known. */
    val durationMs: Long = 0,
    /** Autoplay added it. */
    val auto: Boolean = false,
)

/** Where one song is to run into the next: all that decides whether they fade, and for how long. */
internal data class SongJoin(
    val secs: Int,
    val current: FadeSide,
    /** What plays when the current song ends, or null when nothing does. */
    val next: FadeSide?,
    val speed: Float = 1f,
    val shuffled: Boolean = false,
    val repeatOne: Boolean = false,
    /** The sleep timer stops the music where the song ends. */
    val stopsAtEnd: Boolean = false,
    val autoplay: Boolean = true,
    val jam: Boolean = false,
    /** A part of the song is on repeat, so its end never comes. */
    val looping: Boolean = false,
)

/** When songs fade into one another, and how loud each is meanwhile: the desktop app's rules and curves. */
internal object Fades {
    const val MIN_SECS = 1
    const val MAX_SECS = 12
    const val DEFAULT_SECS = 5

    /** The volume of a song coming in, [x] (0 to 1) of the way through its fade. One going out is at [curve] of what is left. */
    fun curve(style: FadeStyle, x: Float): Float {
        val t = x.coerceIn(0f, 1f)
        return when (style) {
            FadeStyle.Linear -> t
            FadeStyle.Smooth -> t * t * (3f - 2f * t)
        }
    }

    /** A fade of [secs] as the listener counts them, in the song's own time: a faster song gets through more of itself. */
    fun lengthMs(secs: Int, speed: Float): Long = (secs.coerceIn(0, MAX_SECS) * 1000L * speed.toDouble()).toLong()

    /**
     * How long the fade at [join] is, in the song's own time, or 0 for none: not where the
     * music stops anyway, not into the same song again, not between two songs of an album
     * played in order (they may be meant to run together), and not when either song is so
     * short that the fade would be most of it.
     */
    fun length(join: SongJoin): Long {
        val next = join.next ?: return 0
        val now = join.current
        val length = lengthMs(join.secs, join.speed)
        if (length <= 0 || join.jam || join.stopsAtEnd || join.repeatOne || join.looping || next.index == now.index) return 0
        if (next.auto && !join.autoplay) return 0
        if (!join.shuffled && next.index == now.index + 1 && now.album != null && now.album == next.album) return 0
        if (now.durationMs <= 2 * length) return 0
        if (next.durationMs in 1..2 * length) return 0
        return length
    }

    /**
     * The volume of a song at [at] when it fades by itself: up over its first [fadeIn], down
     * over its last [fadeOut] (either can be 0). All in milliseconds of the song.
     */
    fun alone(style: FadeStyle, at: Long, duration: Long, fadeIn: Long, fadeOut: Long): Float {
        val up = if (fadeIn > 0 && at < fadeIn) curve(style, at.toFloat() / fadeIn) else 1f
        val down = if (fadeOut > 0 && duration > 0 && at > duration - fadeOut) curve(style, (duration - at).toFloat() / fadeOut) else 1f
        return minOf(up, down)
    }
}
