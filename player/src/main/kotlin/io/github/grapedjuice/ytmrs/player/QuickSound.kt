package io.github.grapedjuice.ytmrs.player

/** The speed sheet's one-tap sounds. */
enum class QuickSound(private val tempo: TempoSound) {
    SlowedReverb(TempoSound(speed = 0.85f, keepPitch = false, reverb = 40, room = RoomSize.Hall)),
    SpedUp(TempoSound(speed = 1.25f, keepPitch = false));

    /** What it makes of [now]. The room only matters to a sound with a reverb: else it stays. */
    fun over(now: TempoSound): TempoSound = if (tempo.reverb > 0) tempo else tempo.copy(room = now.room)

    fun isIn(now: TempoSound): Boolean = over(now) == now

    companion object {
        /** The one that is in, if any. */
        fun of(now: TempoSound): QuickSound? = entries.firstOrNull { it.isIn(now) }
    }
}
