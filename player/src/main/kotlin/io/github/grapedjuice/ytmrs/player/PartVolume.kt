package io.github.grapedjuice.ytmrs.player

/**
 * The volume the app's own parts set: loudness leveling, the fades between songs, on pause and of
 * the sleep timer. What was [asked] for times a fade's own [gain], for the phone's player alone
 * ([toPhone]).
 *
 * While the music plays on a speaker or TV ([elsewhere]) it goes nowhere: it is only remembered,
 * for when the music comes back. How loud that device is is up to the person, who turns it with the
 * volume keys or in the app's sheet, and it never passes through here.
 */
internal class PartVolume(private val toPhone: (Float) -> Unit) {
    var asked = 1f
        private set

    /** A fade's own factor, 1 with none. */
    var gain = 1f
        set(value) {
            field = value.coerceIn(0f, 1f)
            apply()
        }

    /** The music plays on a speaker or TV. */
    var elsewhere = false
        set(value) {
            field = value
            apply()
        }

    /** Asks for [volume]; false when that is what it was already. */
    fun ask(volume: Float): Boolean {
        val v = volume.coerceIn(0f, 1f)
        if (v == asked) return false
        asked = v
        apply()
        return true
    }

    private fun apply() {
        if (!elsewhere) toPhone(asked * gain)
    }
}
