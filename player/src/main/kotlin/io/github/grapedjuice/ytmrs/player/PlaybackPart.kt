package io.github.grapedjuice.ytmrs.player

import kotlinx.coroutines.CoroutineScope

/**
 * Something that runs beside the player for as long as the playback service is up: it listens
 * to the player, follows a setting, or both. The service attaches its parts in the order of its
 * list, and that is the order they hear the player's events in. Both calls come on the main
 * thread, once each. The player stays the same one throughout, though what plays inside it can
 * change ([SwapPlayer]).
 */
internal interface PlaybackPart {
    /** The player is made, still empty. What [scope] launches is cancelled when the service ends. */
    fun attach(player: SwapPlayer, scope: CoroutineScope)

    /** The service ends, the player not yet released: listeners, callbacks and hooks go. */
    fun detach()
}
