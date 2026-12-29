package io.github.grapedjuice.ytmrs.player

/**
 * How often a song that fails is tried again, and how many songs may be skipped for failing
 * before playback stops. One that breaks off partway counts like one that never starts: on a
 * network that cuts every song off, the whole queue would else go by a minute at a time.
 */
internal class FailedSongs {
    /** Tries per song after a stream error, each re-resolving its stream. */
    private val tries = HashMap<String, Int>()

    /** Songs skipped in a row because they failed. */
    private var skipped = 0

    /** A failed song was skipped and none has loaded since: song changes are that skip, and hidden songs passed over after it. */
    private var skipping = false

    /**
     * The song [id] failed: whether it is tried again, [most] times in all. [otherStream]: its
     * stream was refused for the first time, so the next try is of another one. That doesn't
     * count, and there are only so many streams.
     */
    fun again(id: String, otherStream: Boolean, most: Int): Boolean {
        if (otherStream) return true
        val n = (tries[id] ?: 0) + 1
        tries[id] = n
        return n <= most
    }

    /** The song [id] loaded, or is to be tried as if it had never failed. */
    fun loaded(id: String) {
        tries.remove(id)
        skipping = false
    }

    /** A song is given up: whether to go on past it, or to stop here. [next]: there is a song after it. */
    fun skip(next: Boolean): Boolean {
        skipped++
        if (skipped >= MAX_SKIPS) {
            stopped()
            return false
        }
        skipping = next
        return true
    }

    /** Another song's turn. Unless a failed one was skipped for it, the songs before it count no more. */
    fun songChanged() {
        if (!skipping) skipped = 0
    }

    /** Playback stopped: Play starts the count over. */
    fun stopped() {
        skipped = 0
        skipping = false
    }

    companion object {
        /** Songs that may fail one after another before playback stops instead of skipping on. */
        const val MAX_SKIPS = 3
    }
}
