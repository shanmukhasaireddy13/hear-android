package io.github.grapedjuice.ytmrs.innertube

/**
 * The person's own order of lyrics sources, some of them switched off. Kept as text the way the
 * desktop app keeps it: the sources' keys in order, with `d_` before one that is off.
 */
data class LyricsSources(val list: List<Pair<LyricsProvider, Boolean>>) {
    fun save(): String = list.joinToString(",") { (p, on) -> if (on) p.key else OFF + p.key }

    fun set(provider: LyricsProvider, on: Boolean): LyricsSources = LyricsSources(list.map { if (it.first == provider) provider to on else it })

    /** With the source at [from] moved to [to]. */
    fun move(from: Int, to: Int): LyricsSources {
        if (from !in list.indices || to !in list.indices || from == to) return this
        return LyricsSources(list.toMutableList().apply { add(to, removeAt(from)) })
    }

    /** NetEase is asked: one of its sources is on. */
    val netease: Boolean get() = list.any { (p, on) -> on && p.netease }

    /** The sources that have lyrics in [set], best first: the switched-on ones in order, then a file from the phone. */
    fun available(set: LyricsSet): List<Lyrics> {
        // Lyrics picked by hand show whatever is off here.
        if (set.chosen) return set.sources.filter { it.usable }
        return (list.filter { it.second }.map { it.first } + LOCAL).mapNotNull { p -> set.sources.firstOrNull { it.provider == p && it.usable } }
    }

    /** The lyrics to show from [set]: [pin]'s, the source picked for the song, when it has some; else the first there are. */
    fun choose(set: LyricsSet, pin: LyricsProvider? = null): Lyrics? {
        val there = available(set)
        return there.firstOrNull { it.provider == pin } ?: there.firstOrNull()
    }

    companion object {
        private const val OFF = "d_"
        private val LOCAL = LyricsProvider.entries.filter { it.local }

        /** What it is before anything is changed: every source but NetEase, in the app's own order. */
        val DEFAULT = LyricsSources(LyricsProvider.ORDER.map { it to !it.netease })

        /** Reads what [save] wrote. A source it does not name (a new one) goes in next to its neighbor in the app's own order. */
        fun parse(saved: String?): LyricsSources {
            val list = ArrayList<Pair<LyricsProvider, Boolean>>()
            for (k in saved.orEmpty().split(',')) {
                val key = k.trim()
                val p = LyricsProvider.fromKey(key.removePrefix(OFF)) ?: continue
                if (!p.local && list.none { it.first == p }) list += p to !key.startsWith(OFF)
            }
            if (list.isEmpty()) return DEFAULT
            val order = LyricsProvider.ORDER
            fun at(p: LyricsProvider) = list.indexOfFirst { it.first == p }
            for ((i, p) in order.withIndex()) {
                if (at(p) >= 0) continue
                val to = when {
                    // Before the first that is not timed.
                    p == LyricsProvider.OriginalRetimed -> list.indexOfFirst { it.first.sync == LyricsSync.None }.takeIf { it >= 0 }
                    // After every other timed one, wherever those are. But whoever moved YouTube Music's plain
                    // lyrics up wants its lyrics first: then the timed ones go in ahead of them.
                    p == LyricsProvider.YoutubeSynced -> {
                        val timed = list.indexOfLast { it.first.sync != LyricsSync.None } + 1
                        val plain = list.indexOf(LyricsProvider.YoutubePlain to true)
                        if (plain >= 0) minOf(timed, plain) else timed
                    }
                    else -> order.take(i).asReversed().map(::at).firstOrNull { it >= 0 }?.plus(1)
                        ?: order.drop(i + 1).map(::at).firstOrNull { it >= 0 }
                }
                list.add(to ?: list.size, p to !p.netease)
            }
            return LyricsSources(list)
        }
    }
}
