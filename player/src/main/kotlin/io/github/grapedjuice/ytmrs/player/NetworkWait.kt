package io.github.grapedjuice.ytmrs.player

/**
 * Music that stopped for want of a network, and starts again by itself when there is one. That
 * is only for music somebody is waiting for: it was playing when the song failed to load, or was
 * asked for since. A song that fails while paused stays paused, and whoever pauses, swipes the
 * notification away, pulls the headphones out or takes the music elsewhere ends the wait ([over]).
 */
internal class NetworkWait(private val changed: () -> Unit) {
    /** The music has stopped, and starts again with the network. */
    var on = false
        private set(v) {
            field = v
            changed()
        }

    /** The song at hand failed to load. [playing]: it played, or was to. */
    fun failed(playing: Boolean) {
        on = playing
    }

    /** Nobody waits for it any more, or it loaded after all. */
    fun over() {
        on = false
    }

    /** There is a network: whether the music is to start. [asked]: Play is on, though the player has stopped trying. */
    fun back(asked: Boolean): Boolean {
        val starts = on || asked
        on = false
        return starts
    }
}
