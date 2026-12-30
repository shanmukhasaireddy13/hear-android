package io.github.grapedjuice.ytmrs.player

/**
 * Whether a Pause or Stop from outside the app goes on to the picked computer. A headset that is
 * connected to both can send one the moment sound starts there, which would end it at once: it
 * goes on only once that computer has sounded for a while. One that looks paused gets none
 * either, as the headset can be quicker than the computer's own word of the start. Main thread.
 */
internal class OutsidePauses(private val now: () -> Long) {
    private var of: String? = null
    private var since: Long? = null

    /** [computer] is the picked one, or null; [sounds] when it says that it plays and does not load. */
    fun tell(computer: String?, sounds: Boolean) {
        if (computer != of || !sounds) since = null
        of = computer
        if (sounds && since == null) since = now()
    }

    /** How long it has sounded without a break, or null while it isn't known to. */
    fun sounded(): Long? = since?.let { now() - it }

    fun passes(): Boolean = (sounded() ?: -1) >= SETTLE_MS

    private companion object {
        /** How long it has to sound first. */
        const val SETTLE_MS = 3_000L
    }
}
