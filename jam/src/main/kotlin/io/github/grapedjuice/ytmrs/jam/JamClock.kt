package io.github.grapedjuice.ytmrs.jam

/**
 * The relay's clock against ours. Right after joining, the server's `now` is a first guess;
 * then a few pings answer, and the one with the quickest round trip sets the offset.
 */
class JamClock {
    /** Server clock minus ours, in ms. */
    @Volatile var offset: Long = 0
        private set
    private var bestRtt = Long.MAX_VALUE

    /** Joined: [serverNow] was the server's time as it welcomed us, at our wall time [localNow]. */
    fun welcome(serverNow: Long, localNow: Long) {
        offset = serverNow - localNow
        bestRtt = Long.MAX_VALUE
    }

    /** A ping sent at our wall time [c] came back at [localNow], stamped [s] by the server. */
    fun pong(c: Long, s: Long, localNow: Long) {
        val rtt = localNow - c
        if (rtt in 0 until bestRtt) {
            bestRtt = rtt
            offset = s - (c + rtt / 2)
        }
    }

    /** How long ago (ms, 0 to a minute) the server time [ts] was, at our wall time [localNow]. */
    fun age(ts: Long, localNow: Long): Long = (localNow + offset - ts).coerceIn(0, MAX_AGE)

    companion object {
        const val MAX_AGE = 60_000L
    }
}
