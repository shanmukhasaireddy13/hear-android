package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.wholeText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException

/** One measured pair of headphones. [path] is its folder in the list, percent-encoded; [by] who measured it. */
data class Headphones(val name: String, val path: String, val by: String)

/**
 * Equalizer curves that make headphones sound even, by model: AutoEq's, for some 8,800 of them.
 * Nothing is fetched until the page of them is opened. Then it is the list (about 850 kB), and a
 * model's curve (under 1 kB) when it is picked, both kept in the cache for a month.
 */
class HeadphoneCurves(private val http: OkHttpClient, private val dir: () -> File) {
    /** Every model there is a curve for, or null when the list cannot be had: offline, the first time. */
    suspend fun all(): List<Headphones>? = withContext(Dispatchers.IO) {
        get(BASE + "INDEX.md", "index.md")?.let(::parseIndex)?.takeIf { it.isNotEmpty() }
    }

    /** Where the sliders go for [h], or null when its curve cannot be had. */
    suspend fun sliders(h: Headphones): List<Float>? = withContext(Dispatchers.IO) {
        get(curveUrl(h), "curve-" + Integer.toHexString(h.path.hashCode()) + ".txt")?.let { EqCurves.filters(it) }?.takeIf { it.isNotEmpty() }?.let { EqCurves.sliders(it) }
    }

    /** From the cache while it is fresh, else fetched, else the old copy. */
    private fun get(url: String, name: String): String? {
        val file = File(dir(), name)
        fun read() = try {
            file.readText().takeIf { it.isNotEmpty() }
        } catch (_: IOException) {
            null
        }
        if (System.currentTimeMillis() - file.lastModified() < KEEP_MS) read()?.let { return it }
        return fetch(url)?.also { text ->
            try {
                file.parentFile?.mkdirs()
                file.writeText(text)
            } catch (_: IOException) {
                // Fetched again the next time.
            }
        } ?: read()
    }

    private fun fetch(url: String): String? = try {
        http.newCall(Request.Builder().url(url).build()).execute().use { if (it.isSuccessful) it.body.wholeText() else null }
    } catch (_: IOException) {
        null
    }

    companion object {
        private const val BASE = "https://raw.githubusercontent.com/jaakkopasanen/AutoEq/master/results/"
        private const val KEEP_MS = 30L * 24 * 60 * 60 * 1000

        // "- [Name](./who/kind/Name) by who", and " on <rig>" when they measured with more than one.
        private val LINE = Regex("""^- \[(.+)]\(\./(.+)\) by (.+)$""")

        internal fun parseIndex(markdown: String): List<Headphones> = markdown.lineSequence().mapNotNull { line ->
            LINE.find(line.trim())?.let { Headphones(it.groupValues[1], it.groupValues[2], it.groupValues[3]) }
        }.toList()

        /** The ten-filter curve's file: in the model's folder, named after it. */
        internal fun curveUrl(h: Headphones): String = BASE + h.path + "/" + h.path.substringAfterLast('/') + "%20FixedBandEQ.txt"

        private fun plain(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

        /** The models whose name has every word of [query], those that start with it first, and [limit] at most. */
        fun search(all: List<Headphones>, query: String, limit: Int = 60): List<Headphones> {
            val words = query.split(' ', '-', '_').map(::plain).filter { it.isNotEmpty() }
            if (words.isEmpty()) return emptyList()
            val start = words.joinToString("")
            return all.asSequence().map { it to plain(it.name) }.filter { (_, name) -> words.all { it in name } }
                .sortedBy { (_, name) -> if (name == start) 0 else if (name.startsWith(start)) 1 else 2 }
                .take(limit).map { it.first }.toList()
        }

        /** What to look for when a device called [name] is connected: its Bluetooth name without what the phone adds. */
        fun modelIn(name: String): String = name.removePrefix("LE_").removePrefix("LE-").trim()
    }
}
