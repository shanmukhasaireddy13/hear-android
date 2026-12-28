package io.github.grapedjuice.ytmrs.player

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Curves made with other filters than the equalizer's own, turned into its ten sliders. A
 * headphone's correction is a list of filters whose gains are each filter's own, and neighbors
 * add up; the sliders are where the finished curve should be at each band. So: the curve all the
 * filters make together, read off at the bands. [EqMath.fit] then finds the app's own filters
 * for it, which are wider.
 */
object EqCurves {
    enum class Kind { Peak, LowShelf, HighShelf }

    data class Filter(val kind: Kind, val hz: Double, val db: Double, val q: Double)

    /** What the curves are worked out at. It hardly matters below 10 kHz. */
    private const val RATE = 48_000.0

    private val FILTER = Regex("""^Filter\s*\d*:\s*ON\s+(PK|PEQ|LSC?|HSC?)(?:\s+\d+\s*dB)?\s+Fc\s+([\d.,]+)\s*Hz\s+Gain\s+([-+\u2212]?[\d.]+)\s*dB(?:\s+Q\s+([\d.]+))?""", RegexOption.IGNORE_CASE)

    /** The filters in [text], one to a line as Equalizer APO writes them; what is no filter, or is switched off, is skipped. */
    fun filters(text: String): List<Filter> = text.lineSequence().mapNotNull { line ->
        val (kind, hz, db, q) = FILTER.find(line.trim())?.destructured ?: return@mapNotNull null
        Filter(
            when (kind.uppercase().take(2)) {
                "LS" -> Kind.LowShelf
                "HS" -> Kind.HighShelf
                else -> Kind.Peak
            },
            hz.replace(",", "").toDoubleOrNull()?.takeIf { it > 0.0 && it < RATE / 2 } ?: return@mapNotNull null,
            db.replace('\u2212', '-').toDoubleOrNull()?.coerceIn(-40.0, 40.0) ?: return@mapNotNull null,
            q.toDoubleOrNull()?.takeIf { it > 0.0 } ?: (1.0 / sqrt(2.0)),
        )
    }.toList()

    /** The Audio EQ Cookbook's filter. */
    internal fun coefs(f: Filter, rate: Double = RATE): EqMath.Coefs {
        val a = 10.0.pow(f.db / 40.0)
        val w0 = 2.0 * PI * f.hz / rate
        val c = cos(w0)
        val alpha = sin(w0) / (2.0 * f.q)
        if (f.kind == Kind.Peak) {
            val a0 = 1.0 + alpha / a
            return EqMath.Coefs((1.0 + alpha * a) / a0, -2.0 * c / a0, (1.0 - alpha * a) / a0, -2.0 * c / a0, (1.0 - alpha / a) / a0)
        }
        // A high shelf is a low one with its ends swapped.
        val s = if (f.kind == Kind.LowShelf) 1.0 else -1.0
        val r = 2.0 * sqrt(a) * alpha
        val a0 = (a + 1.0) + s * (a - 1.0) * c + r
        return EqMath.Coefs(
            a * ((a + 1.0) - s * (a - 1.0) * c + r) / a0,
            s * 2.0 * a * ((a - 1.0) - s * (a + 1.0) * c) / a0,
            a * ((a + 1.0) - s * (a - 1.0) * c - r) / a0,
            -s * 2.0 * ((a - 1.0) + s * (a + 1.0) * c) / a0,
            ((a + 1.0) + s * (a - 1.0) * c - r) / a0,
        )
    }

    /** The curve [filters] make together, in dB by frequency. */
    fun response(filters: List<Filter>): (Double) -> Double {
        val all = filters.map { coefs(it) }
        return { hz ->
            val phi = EqMath.phi(hz, RATE)
            all.sumOf { 10.0 * log10(it.power(phi)) }
        }
    }

    /** Where the sliders go to make the curve of [filters]: within their reach, and to a tenth of a dB. */
    fun sliders(filters: List<Filter>): List<Float> {
        val curve = response(filters)
        return EqMath.BANDS.map { tenth(curve(it.toDouble())) }
    }

    internal fun tenth(db: Double): Float = ((db * 10.0).roundToInt() / 10f).coerceIn(-EqMath.MAX_DB, EqMath.MAX_DB)
}
