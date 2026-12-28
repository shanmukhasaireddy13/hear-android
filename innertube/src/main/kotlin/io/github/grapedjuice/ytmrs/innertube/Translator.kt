package io.github.grapedjuice.ytmrs.innertube

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/** What each line asked about got: its translation and its romanization, null where there is none. [whole] when every service that was asked answered. */
class LineExtras(val translation: List<String?>, val romanization: List<String?>, val whole: Boolean)

/**
 * Translates lyric lines into a language and writes them in Latin letters, as the desktop app
 * does: Unison's translate endpoint first, which answers both at once, then Google Translate's
 * keyless endpoints for what is still missing. Pure parsing lives in [TranslateParse] and is
 * tested; this class only asks.
 */
class Translator(
    private val http: OkHttpClient,
    private val unisonUrl: String = UNISON_TRANSLATE,
    private val googleUrls: List<Pair<String, String>> = GOOGLE,
) {
    /**
     * [lines] translated into [target] (a language code) with [translate], and romanized with
     * [romanize], the same size and order; null where nothing could be had or the answer is the
     * line itself. [from] is the lyrics' language when known. Songs in the target language are
     * not translated (unless a line is not Latin), and only lines that are not Latin are romanized.
     */
    suspend fun extras(lines: List<String>, target: String, from: String?, translate: Boolean, romanize: Boolean): LineExtras {
        // Distinct sung lines only: choruses repeat.
        val uniq = LinkedHashMap<String, Int>()
        for (l in lines) {
            val t = l.trim()
            if (t.isNotEmpty() && t != "♪" && t !in uniq) uniq[t] = uniq.size
        }
        if (uniq.isEmpty()) return LineExtras(lines.map { null }, lines.map { null }, whole = true)
        val texts = uniq.keys.toList()
        val out = arrayOfNulls<String>(texts.size)
        val roman = arrayOfNulls<String>(texts.size)
        var whole = true
        fun other(a: String?, i: Int) = a?.takeIf { !it.equals(texts[i], ignoreCase = true) }
        try {
            val v = unison(texts, from, target)
            val rows = TranslateParse.unison(v, texts.size)
            val latin = TranslateParse.unisonRoman(v, texts.size)
            for (i in texts.indices) {
                if (translate) out[i] = other(rows[i], i)
                if (romanize && TranslateParse.nonLatin(texts[i])) roman[i] = other(latin[i], i)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
        } catch (_: RuntimeException) {
            // Unison's answer was not what was asked for: Google gets all of it.
        }
        val bare = texts.indices.filter { romanize && roman[it] == null && TranslateParse.nonLatin(texts[it]) }
        if (bare.isNotEmpty()) {
            try {
                val got = romanized(bare.map { texts[it] }, from)
                for ((k, i) in bare.withIndex()) roman[i] = other(got.getOrNull(k), i)
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                whole = false
            } catch (_: RuntimeException) {
                whole = false
            }
        }
        val need = texts.indices.filter { translate && out[it] == null }
        val sameLanguage = from != null && TranslateParse.sameLanguage(from, target)
        if (need.isNotEmpty() && (!sameLanguage || need.any { TranslateParse.nonLatin(texts[it]) })) {
            // Non-Latin lines first, so one language leads the detection.
            val order = need.sortedBy { if (TranslateParse.nonLatin(texts[it])) 0 else 1 }
            try {
                val v = google(order.joinToString(TranslateParse.SEPARATOR) { texts[it] }, "auto", target, "t")
                val got = TranslateParse.google(v, order.size)
                for ((k, i) in order.withIndex()) out[i] = other(got.getOrNull(k), i)
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                whole = false
            } catch (_: RuntimeException) {
                whole = false
            }
        }
        fun pick(from: Array<String?>) = lines.map { l -> uniq[l.trim()]?.let { from[it] } }
        return LineExtras(pick(out), pick(roman), whole)
    }

    private suspend fun romanized(lines: List<String>, from: String?): List<String?> {
        val lang = TranslateParse.romanizeFrom(from, lines)
        val sep = TranslateParse.romanSeparator(lines)
        return TranslateParse.googleRoman(google(lines.joinToString(" $sep "), lang, "$lang-Latn", "t", "rm"), sep, lines.size)
    }

    private suspend fun unison(lines: List<String>, from: String?, target: String): JsonElement {
        val body = buildJsonObject {
            put("lines", buildJsonArray { lines.forEach { add(JsonPrimitive(it)) } })
            put("to", target)
            if (from != null) put("from", from)
        }
        val req = Request.Builder().url(unisonUrl)
            .post(InnerTube.json.encodeToString(JsonObject.serializer(), body).toRequestBody(JSON))
            .build()
        http.newCall(req).await(15_000).use { resp ->
            if (!resp.isSuccessful) throw ApiError(resp.code, "")
            return InnerTube.json.parseToJsonElement(resp.body.wholeText())
        }
    }

    /** Google Translate's answer for [text] from [from] into [to]: the parts named by [parts]. */
    private suspend fun google(text: String, from: String, to: String, vararg parts: String): JsonElement {
        var last: IOException? = null
        for ((base, client) in googleUrls) {
            val url = base.toHttpUrl().newBuilder()
                .addQueryParameter("client", client)
                .addQueryParameter("sl", from)
                .addQueryParameter("tl", to)
                .apply { for (p in parts) addQueryParameter("dt", p) }
                .build()
            val req = Request.Builder().url(url)
                .post(FormBody.Builder().add("q", text).build())
                .build()
            try {
                http.newCall(req).await(15_000).use { resp ->
                    if (!resp.isSuccessful) throw ApiError(resp.code, "")
                    return InnerTube.json.parseToJsonElement(resp.body.wholeText())
                }
            } catch (e: IOException) {
                last = e
            }
        }
        throw last ?: IOException("no translation endpoint")
    }

    companion object {
        const val UNISON_TRANSLATE = "https://unison.betterlyrics.org/translate"

        /** The same API under two client ids: when one is turned away for a while, the other still answers. */
        val GOOGLE = listOf(
            "https://translate.googleapis.com/translate_a/single" to "gtx",
            "https://clients5.google.com/translate_a/single" to "dict-chrome-ex",
        )
        private val JSON = "application/json".toMediaType()
    }
}

/** Reading the translation services' answers. */
object TranslateParse {
    /** Lines are joined with this for Google, which keeps it through translation. */
    const val SEPARATOR = "\n\n;\n\n"

    /** Unison's per-line translations, [n] of them; null where it says the line needs none or gave none. Throws when the answer has no [n] lines. */
    fun unison(v: JsonElement, n: Int): List<String?> {
        return unisonRows(v, n).map { r ->
            val o = r as? JsonObject
            val needs = o?.get("needsTranslation")?.let { runCatching { it.jsonPrimitive.boolean }.getOrNull() } ?: true
            o?.get("translation")?.takeIf { needs }?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        }
    }

    /** The same answer's romanizations. */
    fun unisonRoman(v: JsonElement, n: Int): List<String?> =
        unisonRows(v, n).map { r -> ((r as? JsonObject)?.get("romanization") as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } }

    private fun unisonRows(v: JsonElement, n: Int): JsonArray {
        val rows = (v as? JsonObject)?.get("lines") as? JsonArray ?: throw IOException("unison: no lines")
        if (rows.size != n) throw IOException("unison answered ${rows.size} lines for $n")
        return rows
    }

    /** A romanization comes back as one long string, so lines are joined with zeros, more of them than any line has in a row. */
    fun romanSeparator(lines: List<String>): String {
        var sep = "0000"
        while (lines.any { sep in it }) sep += "0"
        return sep
    }

    /** Google's romanization, cut back into [n] lines at [sep]. Throws when it does not come apart into as many. */
    fun googleRoman(v: JsonElement, sep: String, n: Int): List<String?> {
        val whole = StringBuilder()
        for (part in (v as? JsonArray)?.getOrNull(0) as? JsonArray ?: JsonArray(emptyList())) {
            val p = part as? JsonArray ?: continue
            fun text(i: Int) = (p.getOrNull(i) as? JsonPrimitive)?.takeIf { it.isString }?.content
            (text(3) ?: text(2))?.let { whole.append(it) }
        }
        val out = whole.split(sep).map { it.trim().ifEmpty { null } }
        if (out.size != n) throw IOException("romanization split into ${out.size} parts, expected $n")
        return out
    }

    /** The languages Google writes in Latin letters. */
    private val ROMANIZED = setOf(
        "ja", "ko", "zh", "ru", "hi", "ar", "th", "el", "he", "bn", "ta", "te", "ml", "kn", "gu", "pa", "si", "my", "ka", "km", "lo", "uk", "bg", "sr", "fa", "ur",
    )

    /** The scripts that point to a language, tried in this order: kana before the characters Japanese shares with Chinese. */
    private val SCRIPTS: List<Pair<String, List<IntRange>>> = listOf(
        "ja" to listOf(0x3040..0x309F, 0x30A0..0x30FF, 0x31F0..0x31FF, 0xFF66..0xFF9F),
        "ko" to listOf(0xAC00..0xD7AF, 0x1100..0x11FF, 0x3130..0x318F),
        "zh" to listOf(0x4E00..0x9FFF, 0x3400..0x4DBF, 0xF900..0xFAFF),
        "ru" to listOf(0x0400..0x052F),
        "hi" to listOf(0x0900..0x097F),
        "ar" to listOf(0x0600..0x06FF, 0x0750..0x077F),
        "th" to listOf(0x0E00..0x0E7F),
        "el" to listOf(0x0370..0x03FF),
        "he" to listOf(0x0590..0x05FF),
        "bn" to listOf(0x0980..0x09FF),
        "ta" to listOf(0x0B80..0x0BFF),
        "te" to listOf(0x0C00..0x0C7F),
        "ml" to listOf(0x0D00..0x0D7F),
        "kn" to listOf(0x0C80..0x0CFF),
        "gu" to listOf(0x0A80..0x0AFF),
        "pa" to listOf(0x0A00..0x0A7F),
        "si" to listOf(0x0D80..0x0DFF),
        "my" to listOf(0x1000..0x109F),
        "ka" to listOf(0x10A0..0x10FF),
        "km" to listOf(0x1780..0x17FF),
        "lo" to listOf(0x0E80..0x0EFF),
    )

    /** The language a line's script points to, or null. */
    fun scriptLanguage(s: String): String? = SCRIPTS.firstOrNull { (_, r) -> s.any { c -> r.any { c.code in it } } }?.first

    /** The language to romanize [lines] from: the lyrics' own when Google can, else the one most lines are written in. */
    fun romanizeFrom(lang: String?, lines: List<String>): String {
        if (lang != null && base(lang) in ROMANIZED) return lang
        return lines.mapNotNull { scriptLanguage(it) }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: "auto"
    }

    /** Google's answer: the pieces' texts joined, then cut back into [n] lines at the separator (or, failing that, at ';' or at line breaks). */
    fun google(v: JsonElement, n: Int): List<String?> {
        val text = StringBuilder()
        for (part in (v as? JsonArray)?.getOrNull(0)?.jsonArray.orEmpty()) {
            part.jsonArray.getOrNull(0)?.jsonPrimitive?.contentOrNull?.let { text.append(it) }
        }
        val whole = text.toString()
        var out = whole.split(SEPARATOR)
        if (out.size < n) {
            val semi = whole.split(';').filter { it.isNotBlank() }
            val nl = whole.lines().filter { it.isNotBlank() }
            when {
                semi.size == n -> out = semi
                nl.size == n -> out = nl
                out.size == 1 && n > 1 -> throw IOException("translation failed to split: expected $n, got 1")
            }
        }
        return List(n) { i -> out.getOrNull(i)?.trim()?.takeIf { it.isNotEmpty() } }
    }

    /** A language code without its region; Hebrew's older code is the same language. */
    fun base(s: String): String = s.trim().split('-', '_').first().lowercase().let { if (it == "iw") "he" else it }

    /** Whether two language codes are the same language, regions aside. */
    fun sameLanguage(a: String, b: String) = base(a) == base(b)

    /** Whether a line has letters outside the Latin script (kana, hangul, Cyrillic, ...). */
    fun nonLatin(s: String): Boolean = s.any { c ->
        c.isLetter() && c.code !in 0..0x024F && c.code !in 0x1E00..0x1EFF && c.code !in 0x2C60..0x2C7F && c.code !in 0xA720..0xA7FF && c.code !in 0xFF21..0xFF5A
    }
}
