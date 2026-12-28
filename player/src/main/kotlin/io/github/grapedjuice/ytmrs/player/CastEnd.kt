package io.github.grapedjuice.ytmrs.player

/** Why a cast is over, which decides what the phone does with the music it gets back. */
internal enum class CastEnd {
    /** The person asked for the music on the phone, or closed the player. */
    ASKED,

    /** The speaker or the Wi-Fi went away. */
    LOST,

    /** Nothing had played for a while. */
    IDLE,

    /** It moves on to another speaker. */
    MOVED,

    /** The playback service ends. */
    SHUT;

    /**
     * Whether the phone plays on, when the speaker was [playing]. Only for someone who asked for
     * it: when a speaker drops out, the phone must not start up out loud wherever it lies.
     */
    fun playsOn(playing: Boolean): Boolean = this == ASKED && playing

    /** Whether the phone gets the song ready to play. */
    val loads: Boolean get() = this != MOVED && this != SHUT
}
