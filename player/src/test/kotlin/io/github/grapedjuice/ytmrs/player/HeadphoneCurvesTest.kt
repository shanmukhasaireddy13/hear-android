package io.github.grapedjuice.ytmrs.player

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class HeadphoneCurvesTest {
    // Three headphones' curves, word for word as they are published.
    private val hd650 = curve(7.0, 2.6, -1.2, -2.2, 0.5, -1.0, 0.7, -1.2, 5.1, -3.6, preamp = -7.4)
    private val xm4 = curve(-4.3, -1.8, -5.8, -1.4, 0.5, -0.6, 6.0, -0.8, 1.0, -2.2, preamp = -5.8)
    private val airpods = curve(2.9, 1.7, 1.8, 0.3, -4.7, -0.8, -1.5, 2.3, 5.3, 0.4, preamp = -5.5)
    private val all = mapOf("HD 650" to hd650, "WH-1000XM4" to xm4, "AirPods Pro" to airpods)

    private fun curve(vararg gains: Double, preamp: Double): String {
        val hz = listOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)
        return "Preamp: $preamp dB\n" + hz.indices.joinToString("\n") { "Filter ${it + 1}: ON PK Fc ${hz[it]} Hz Gain ${gains[it]} dB Q 1.41" }
    }

    /** From the first band to the last, evenly spaced to the ear. */
    private val grid = List(300) { 31.25 * 512.0.pow(it / 299.0) }

    private fun rms(errors: List<Double>) = sqrt(errors.sumOf { it * it } / errors.size)

    @Test
    fun theAppsCurveIsTheHeadphonesCurve() {
        for ((name, text) in all) {
            val filters = EqCurves.filters(text)
            assertEquals(10, filters.size)
            val want = EqCurves.response(filters)
            for (rate in listOf(44_100.0, 48_000.0)) {
                fun error(sliders: List<Float>, at: List<Double>): List<Double> {
                    val coefs = EqMath.designAll(EqMath.fit(sliders.toFloatArray(), rate), rate)
                    return at.map { EqMath.curveDb(coefs, it, rate) - want(it) }
                }
                val sliders = EqCurves.sliders(filters)
                // At the bands themselves, to the rounding of a slider.
                val bands = EqMath.BANDS.map { it.toDouble() }
                val atBands = error(sliders, bands).maxOf { abs(it) }
                assertTrue(atBands < 0.1, "$name at $rate: $atBands dB off at a band")
                // Between them the app's wider filters cannot follow every turn, but stay close.
                val between = error(sliders, grid)
                assertTrue(rms(between) < 0.45, "$name at $rate: ${rms(between)} dB off")
                assertTrue(between.maxOf { abs(it) } < 1.3, "$name at $rate: up to ${between.maxOf { abs(it) }} dB off")
                // The filters' own gains as they stand would be a dB or more off at some band.
                val copied = error(filters.map { it.db.toFloat() }, bands).maxOf { abs(it) }
                assertTrue(copied > 0.9, "$name at $rate: only $copied dB off when copied")
            }
        }
    }

    /** The same through the equalizer itself: a tone at each band comes out as much louder as the headphones need. */
    @Test
    fun aToneComesOutAsLoudAsTheHeadphonesNeed() {
        val rate = 48_000
        for ((name, text) in all) {
            val filters = EqCurves.filters(text)
            val want = EqCurves.response(filters)
            val params = EqParams().apply { set(true, EqCurves.sliders(filters).toFloatArray(), false) }
            for (hz in listOf(62.5, 125.0, 500.0, 2000.0, 8000.0)) {
                val eq = Eq(params, rate, 1)
                var sum = 0.0
                for (i in 0 until rate) {
                    val y = eq.process((0.1 * sin(2.0 * PI * hz * i / rate)).toFloat(), 0).toDouble()
                    if (i >= rate / 2) sum += y * y
                }
                val db = 10.0 * log10(sum / (rate / 2) / 0.005)
                assertTrue(abs(db - want(hz)) < 0.2, "$name at $hz Hz: $db dB, wanted ${want(hz)}")
            }
        }
    }

    @Test
    fun shelvesAreReadToo() {
        val filters = EqCurves.filters(
            """
            Preamp: -6.1 dB
            Filter 1: ON LSC Fc 105 Hz Gain 5.5 dB Q 0.70
            Filter 2: ON PK Fc 1,250 Hz Gain -2.0 dB Q 2.00
            Filter 3: OFF PK Fc 3000 Hz Gain 9.0 dB Q 1.00
            Filter 4: ON HSC Fc 10000 Hz Gain -4.0 dB Q 0.70
            """.trimIndent(),
        )
        assertEquals(listOf(EqCurves.Kind.LowShelf, EqCurves.Kind.Peak, EqCurves.Kind.HighShelf), filters.map { it.kind })
        val at = EqCurves.response(filters)
        assertTrue(abs(at(10.0) - 5.5) < 0.1, "${at(10.0)}")
        assertTrue(abs(at(105.0) - 2.75) < 0.1, "${at(105.0)}")
        assertTrue(abs(at(1250.0) + 2.0) < 0.1, "${at(1250.0)}")
        assertTrue(abs(at(10_000.0) + 2.0) < 0.1, "${at(10_000.0)}")
        assertTrue(abs(at(23_000.0) + 4.0) < 0.1, "${at(23_000.0)}")
        assertTrue(EqCurves.filters("nothing of the kind\nFilter 1: ON PK Fc 0 Hz Gain 1 dB Q 1").isEmpty())
    }

    private val index = """
        # Index
        This is a list of all equalization profiles.

        - [Sennheiser HD 650](./oratory1990/over-ear/Sennheiser%20HD%20650) by oratory1990
        - [Sony WH-1000XM4](./oratory1990/over-ear/Sony%20WH-1000XM4) by oratory1990
        - [Sony WH-1000XM4 (ANC Off)](./HypetheSonics/over-ear/Sony%20WH-1000XM4%20(ANC%20Off)) by HypetheSonics
        - [Not the Sony WH-1000XM4](./crinacle/GRAS%2043AG-7%20over-ear/Not) by crinacle on GRAS 43AG-7
    """.trimIndent()

    @Test
    fun theListIsReadAndSearched() {
        val all = HeadphoneCurves.parseIndex(index)
        assertEquals(4, all.size)
        assertEquals("crinacle on GRAS 43AG-7", all[3].by)
        assertEquals(
            "https://raw.githubusercontent.com/jaakkopasanen/AutoEq/master/results/HypetheSonics/over-ear/Sony%20WH-1000XM4%20(ANC%20Off)/Sony%20WH-1000XM4%20(ANC%20Off)%20FixedBandEQ.txt",
            HeadphoneCurves.curveUrl(all[2]),
        )
        assertEquals(listOf("Sony WH-1000XM4", "Sony WH-1000XM4 (ANC Off)", "Not the Sony WH-1000XM4"), HeadphoneCurves.search(all, "sony wh1000xm4").map { it.name })
        assertEquals("Sony WH-1000XM4", assertNotNull(HeadphoneCurves.search(all, HeadphoneCurves.modelIn("LE_WH-1000XM4")).firstOrNull()).name)
        assertEquals(listOf("Sennheiser HD 650"), HeadphoneCurves.search(all, " hd650 ").map { it.name })
        assertTrue(HeadphoneCurves.search(all, " - ").isEmpty())
        assertEquals(1, HeadphoneCurves.search(all, "sony", limit = 1).size)
    }
}
