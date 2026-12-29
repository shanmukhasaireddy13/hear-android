package io.github.grapedjuice.ytmrs.ui.lyrics

import kotlin.math.max

/*
 * How a word lights and how its letters move, from the time alone: right at once after a seek, still in a pause.
 */

/** What is lit of [word] now. */
internal fun wordLook(word: LaidWord, light: LineLight, out: WordLook) {
    if (light.leaving) {
        // What was sung fades; words not started by the line's end never lit.
        if (light.exitAt < word.start) unlit(out) else allLit(exitLight(light.exitFor), out)
        return
    }
    val e = light.t - word.start
    if (!light.live || e < 0.0) {
        unlit(out)
        return
    }
    if (word.whole) {
        allLit(Curves.EASE.at(e / LyricSeconds.LINE_FADE), out)
        out.glow = glowRadius(e, LyricSeconds.GLOW_LEAST, LyricEm.GLOW)
    } else {
        out.opacity = 1f
        sweep(e, word.dur, out)
        out.glow = glowRadius(e, max(word.dur * LyricShare.GLOW_LENGTH, LyricSeconds.GLOW_LEAST), LyricEm.GLOW)
    }
}

private fun unlit(out: WordLook) {
    out.opacity = 0f
    out.start = LyricShare.EDGE_START_FROM
    out.end = LyricShare.EDGE_END_FROM
    out.glow = 0f
}

private fun allLit(opacity: Float, out: WordLook) {
    out.opacity = opacity
    out.start = LyricShare.EDGE_START_TO
    out.end = LyricShare.EDGE_END_TO
    out.glow = 0f
}

/** Where the soft edge is [e] seconds into a word [dur] long: only the start and end of [out]. */
internal fun sweep(e: Double, dur: Double, out: WordLook) {
    val d = max(dur, 0.0)
    val whole = d * LyricShare.SWEEP_LENGTH
    val p = if (whole <= 0.0) 1f else ((e + d * LyricShare.SWEEP_LEAD) / whole).coerceIn(0.0, 1.0).toFloat()
    out.start = mix(LyricShare.EDGE_START_FROM, LyricShare.EDGE_START_TO, p)
    out.end = mix(LyricShare.EDGE_END_FROM, LyricShare.EDGE_END_TO, p)
}

/** The glow's radius [e] seconds in, shrinking over [dur] from [from], in whatever unit that is. */
internal fun glowRadius(e: Double, dur: Double, from: Float): Float =
    if (e < 0.0 || e >= dur) 0f else from * (1f - Curves.EASE.at(e / dur))

/**
 * When each of a word's [count] letters floats, in a word [dur] long: two numbers a letter, the start in seconds
 * from the word's (it can be before it) and how long it takes. A letter is at its crest just as it is all lit.
 */
internal fun letterWaves(count: Int, dur: Double): DoubleArray {
    val out = DoubleArray(count * 2)
    val whole = dur * LyricShare.SWEEP_LENGTH
    val lead = dur * LyricShare.SWEEP_LEAD
    val rise = LyricSeconds.FLOAT * CREST
    for (i in 0 until count) {
        if (whole <= 0.0) {
            out[2 * i + 1] = LyricSeconds.FLOAT
            continue
        }
        // When the edge's end comes to the letter, and when its start has left it.
        val begin = (whole * (i.toDouble() / count - END_FROM) / (END_TO - END_FROM)).coerceIn(0.0, whole)
        val finish = (whole * ((i + 1).toDouble() / count - START_FROM) / (START_TO - START_FROM)).coerceIn(0.0, whole)
        val takes = max(finish - begin, 0.001)
        val touched = begin - lead
        val lit = touched + takes
        if (lit - rise > touched) {
            out[2 * i] = touched
            out[2 * i + 1] = takes / CREST
        } else {
            out[2 * i] = lit - rise
            out[2 * i + 1] = LyricSeconds.FLOAT
        }
    }
    return out
}

private const val CREST = 0.4
private const val START_FROM = -0.2
private const val START_TO = 1.4
private const val END_FROM = -0.1
private const val END_TO = 1.5

/** A letter [e] seconds after its word's start, with its [delay] and [length] from [letterWaves]. One of a [long] word swells. */
internal fun letterFloat(e: Double, delay: Double, length: Double, long: Boolean, out: LetterPose) {
    val q = (e - delay) / length
    if (q < 0.0) {
        out.lift = 0f
        out.scale = 1f
        return
    }
    val p = q.coerceAtMost(1.0).toFloat()
    val peak = if (long) LyricShare.SWELL else 1f
    if (p < LyricShare.CREST) {
        val k = Curves.EASE_IN_OUT.at(p / LyricShare.CREST)
        out.lift = LyricEm.LIFT * k
        out.scale = mix(1f, peak, k)
    } else {
        val k = Curves.EASE_OUT.at((p - LyricShare.CREST) / (1f - LyricShare.CREST))
        out.lift = mix(LyricEm.LIFT, LyricEm.SETTLE, k)
        out.scale = mix(peak, 1f, k)
    }
}

/** A group [e] seconds after its first word's start: a quick pop to the right and wider, and back. */
internal fun groupPop(e: Double, out: GroupPop) {
    out.shift = 0f
    out.width = 1f
    if (e < 0.0 || e >= LyricSeconds.POP) return
    // Eased as a whole, and the way back once more.
    val p = Curves.EASE.at(e / LyricSeconds.POP)
    if (p < LyricShare.POP_UP) {
        val k = p / LyricShare.POP_UP
        out.shift = LyricEm.POP * k
        out.width = mix(1f, LyricShare.POP_WIDTH, k)
    } else if (p < LyricShare.POP_DOWN) {
        val k = Curves.EASE_IN_OUT.at((p - LyricShare.POP_UP) / (LyricShare.POP_DOWN - LyricShare.POP_UP))
        out.shift = mix(LyricEm.POP, 0f, k)
        out.width = mix(LyricShare.POP_WIDTH, 1f, k)
    }
}

/** What is left of the lit words [since] seconds after their line was over. */
internal fun exitLight(since: Double): Float = 1f - Curves.EASE.at(since / LyricSeconds.EXIT)

/** Whether [word] changes by itself at [t]: from a little before it until its letters are settled and its glow is gone. */
internal fun wordBusy(word: WordTime, t: Double): Boolean {
    val d = max(word.dur, 0.0)
    return t >= word.start - WORD_EARLY &&
        t < word.start + d * LyricShare.SWEEP_LENGTH + max(LyricSeconds.GLOW_LEAST, d * LyricShare.GLOW_LENGTH) + 1.0
}

/** A word can change this long before its start: its first letters are on their way up by then. */
internal const val WORD_EARLY = 0.5
