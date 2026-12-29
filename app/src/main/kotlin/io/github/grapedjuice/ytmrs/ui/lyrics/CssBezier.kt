package io.github.grapedjuice.ytmrs.ui.lyrics

import kotlin.math.abs

/** A CSS `cubic-bezier(x1, y1, x2, y2)`: how far a motion is at a share of its time. */
internal class CssBezier(private val x1: Float, private val y1: Float, private val x2: Float, private val y2: Float) {
    /** Nothing before 0, all of it from 1 on. */
    fun at(x: Float): Float {
        if (x <= 0f) return 0f
        if (x >= 1f) return 1f
        var t = x
        for (i in 0 until 8) {
            val e = curve(t, x1, x2) - x
            if (abs(e) < NEAR) return curve(t, y1, y2)
            val d = slope(t, x1, x2)
            if (abs(d) < NEAR) break
            t = (t - e / d).coerceIn(0f, 1f)
        }
        // Too flat for that: halve the way there instead.
        var lo = 0f
        var hi = 1f
        t = x
        for (i in 0 until 40) {
            val v = curve(t, x1, x2)
            if (abs(v - x) < NEAR) break
            if (v < x) lo = t else hi = t
            t = (lo + hi) * 0.5f
        }
        return curve(t, y1, y2)
    }

    fun at(x: Double): Float = at(x.toFloat())

    private fun curve(t: Float, a: Float, b: Float): Float {
        val u = 1f - t
        return 3f * u * u * t * a + 3f * u * t * t * b + t * t * t
    }

    private fun slope(t: Float, a: Float, b: Float): Float {
        val u = 1f - t
        return 3f * u * u * a + 6f * u * t * (b - a) + 3f * t * t * (1f - b)
    }

    private companion object {
        const val NEAR = 1e-6f
    }
}

/** The curves the lyrics move by. */
internal object Curves {
    /** CSS `ease`. */
    val EASE = CssBezier(0.25f, 0.1f, 0.25f, 1f)
    val EASE_IN = CssBezier(0.42f, 0f, 1f, 1f)
    val EASE_OUT = CssBezier(0f, 0f, 0.58f, 1f)
    val EASE_IN_OUT = CssBezier(0.42f, 0f, 0.58f, 1f)

    /** Romanization and translation coming in, and the lines making room for them. */
    val DECO = CssBezier(0.25f, 1f, 0.5f, 1f)

    /** The page on its way to another line. */
    val SCROLL = CssBezier(0.86f, 0f, 0.2f, 1f)
}

/** [share] of the way between two numbers, not kept within them. */
internal fun mix(from: Float, to: Float, share: Float): Float = from + (to - from) * share
