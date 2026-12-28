package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.items
import io.github.grapedjuice.ytmrs.innertube.double
import io.github.grapedjuice.ytmrs.innertube.get
import io.github.grapedjuice.ytmrs.innertube.str
import kotlin.math.ln
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** An equalizer preset of one's own: its bands in dB, in band order. */
data class EqPreset(val name: String, val gains: List<Float>)

/** The list of one's own presets: how it is changed, saved, and written as text for someone else. */
object EqPresets {
    const val MAX = 100
    private const val MAX_NAME = 60

    /** [preset] put in [list]: over the one of the same name, else at the end. */
    fun save(list: List<EqPreset>, preset: EqPreset): List<EqPreset> {
        val p = preset.copy(name = tidy(preset.name))
        if (p.name.isEmpty()) return list
        val i = list.indexOfFirst { it.name.equals(p.name, ignoreCase = true) }
        return if (i >= 0) list.toMutableList().also { it[i] = p } else (list + p).takeLast(MAX)
    }

    /** The preset called [from] called [to]; as it was when another one has that name. */
    fun rename(list: List<EqPreset>, from: String, to: String): List<EqPreset> {
        val name = tidy(to)
        if (name.isEmpty() || list.any { it.name != from && it.name.equals(name, ignoreCase = true) }) return list
        return list.map { if (it.name == from) it.copy(name = name) else it }
    }

    fun remove(list: List<EqPreset>, name: String): List<EqPreset> = list.filter { it.name != name }

    private fun tidy(s: String): String = s.replace(Regex("\\s+"), " ").trim().take(MAX_NAME).trim()

    fun encode(list: List<EqPreset>): String = buildJsonArray {
        for (p in list) addJsonObject {
            put("name", p.name)
            putJsonArray("gains") { p.gains.forEach { add(it) } }
        }
    }.toString()

    fun decode(text: String?): List<EqPreset> {
        val saved = try {
            Json.parseToJsonElement(text ?: return emptyList())
        } catch (_: IllegalArgumentException) {
            return emptyList()
        }
        return saved.items.mapNotNull { e ->
            val gains = e["gains"].items.mapNotNull { it.double?.toFloat()?.takeIf(Float::isFinite) }
            val name = tidy(e["name"].str.orEmpty())
            if (name.isEmpty() || gains.size != EqMath.COUNT) null else EqPreset(name, gains.map { it.coerceIn(-EqMath.MAX_DB, EqMath.MAX_DB) })
        }
    }

    /** [preset] as text: its name, and its bands the way other equalizers read them too. */
    fun write(preset: EqPreset): String =
        preset.name + "\n" + GRAPHIC + " " + preset.gains.indices.joinToString("; ") { "${number(EqMath.BANDS[it])} ${number(preset.gains[it])}" }

    private fun number(v: Float): String = if (v % 1f == 0f) v.toInt().toString() else v.toString()

    /**
     * The preset in [text]: what [write] makes; a "GraphicEQ:" line of any number of points; a
     * list of filters ([EqCurves.filters]); or just ten numbers. Null when there is none in it.
     * Its name is the first line that is none of those, or empty.
     */
    fun read(text: String): EqPreset? {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val filters = EqCurves.filters(text)
        val gains = when {
            filters.isNotEmpty() -> EqCurves.sliders(filters)
            else -> lines.firstNotNullOfOrNull(::graphic) ?: lines.firstNotNullOfOrNull { EqMath.parseGains(it) } ?: return null
        }
        val name = lines.firstOrNull { !it.startsWith("Filter", true) && !it.startsWith(GRAPHIC, true) && !it.startsWith("Preamp", true) && EqMath.parseGains(it) == null }
        return EqPreset(tidy(name.orEmpty()), gains)
    }

    private const val GRAPHIC = "GraphicEQ:"

    /** A line of "frequency gain" pairs, read off at the bands: straight between two points, as the ear hears frequency. */
    private fun graphic(line: String): List<Float>? {
        if (!line.startsWith(GRAPHIC, ignoreCase = true)) return null
        val points = line.substring(GRAPHIC.length).split(';').mapNotNull { pair ->
            val (hz, db) = pair.trim().split(Regex("\\s+")).takeIf { it.size == 2 } ?: return@mapNotNull null
            val f = hz.toDoubleOrNull()?.takeIf { it > 0.0 && it.isFinite() } ?: return@mapNotNull null
            val g = db.toDoubleOrNull()?.takeIf { it.isFinite() } ?: return@mapNotNull null
            f to g
        }.sortedBy { it.first }
        if (points.isEmpty()) return null
        return EqMath.BANDS.map { band ->
            val hz = band.toDouble()
            val above = points.indexOfFirst { it.first >= hz }
            val db = when (above) {
                -1 -> points.last().second
                0 -> points.first().second
                else -> {
                    val (f0, g0) = points[above - 1]
                    val (f1, g1) = points[above]
                    g0 + (g1 - g0) * ln(hz / f0) / ln(f1 / f0)
                }
            }
            EqCurves.tenth(db.coerceIn(-100.0, 100.0))
        }
    }
}
