package io.github.grapedjuice.ytmrs.player.link

/** How long to wait before trying to connect to a computer again. */
internal object LinkRetries {
    private val WAITS = longArrayOf(1_000, 2_000, 5_000, 10_000)

    /** The wait between tries for the computer in use, once the first ones came to nothing. */
    private const val LATER = 30_000L

    /**
     * The wait in ms after [tries] in a row that came to nothing. Null then: a computer that is
     * off is left alone until something changes (its list is looked at, the app comes back into
     * view, the network changes), but the one in use ([used]) is tried on and on.
     */
    fun after(tries: Int, used: Boolean): Long? = WAITS.getOrNull(tries) ?: LATER.takeIf { used }

    /** Whether the try that comes after [tries] looks for the computer on the network too: the late ones do, as it may have a new address. */
    fun looks(tries: Int): Boolean = tries >= WAITS.size
}
