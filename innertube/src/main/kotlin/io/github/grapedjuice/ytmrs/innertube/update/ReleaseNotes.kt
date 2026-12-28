package io.github.grapedjuice.ytmrs.innertube.update

/** A release's notes, written in Markdown, as plain lines to read in the app. */
object ReleaseNotes {
    private val COMMENT = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
    private val RULE = Regex("([-*_=])(\\s*\\1){2,}")
    private val HEADING = Regex("#{1,6}\\s+(.*?)\\s*#*")
    private val QUOTE = Regex("^(>\\s?)+")
    private val BULLET = Regex("[-*+]\\s+(\\[[ xX]\\]\\s+)?(.*)")
    private val CHANGELOG = Regex("\\W*Full Changelog\\W.*", RegexOption.IGNORE_CASE)

    /** What GitHub adds to each line of the notes it writes itself. */
    private val PULL = Regex("( by @[\\w-]+)? in https://github\\.com/\\S+/pull/\\d+$")
    private val IMAGE = Regex("!\\[[^\\]]*\\]\\([^)]*\\)")
    private val LINK = Regex("\\[([^\\]]+)\\]\\([^)]*\\)")
    private val ADDRESS = Regex("<(https?://[^>]+)>")
    private val TAG = Regex("</?[A-Za-z][^>]*>")
    private val STRONG = Regex("(\\*\\*|__|~~)(?=\\S)(.+?)(?<=\\S)\\1")
    private val STAR = Regex("\\*(?=\\S)([^*]+?)(?<=\\S)\\*")

    // Not inside a word: snake_case_names keep theirs.
    private val UNDERSCORE = Regex("(?<!\\w)_(?=\\S)([^_]+?)(?<=\\S)_(?!\\w)")
    private val ESCAPE = Regex("\\\\([\\\\`*_\\{\\}\\[\\]()#+.!~<>\\-])")

    // Where escaped characters wait, out of the other patterns' way (Unicode's private area).
    private const val ASIDE = 0xE000
    private val PUT_ASIDE = Regex("[\uE000-\uE07F]")
    private val BLANKS = Regex("\n{3,}")

    fun plain(markdown: String): String {
        var code = false
        val out = StringBuilder()
        for (raw in markdown.replace("\r\n", "\n").replace(COMMENT, "").split('\n')) {
            val line = raw.trim()
            if (line.startsWith("```") || line.startsWith("~~~")) {
                code = !code
                continue
            }
            if (code) {
                out.append(raw.trimEnd()).append('\n')
                continue
            }
            if (CHANGELOG.matches(line)) continue
            val text = line.replace(QUOTE, "")
            val heading = HEADING.matchEntire(text)
            val bullet = BULLET.matchEntire(text)
            when {
                RULE.matches(text) -> out.append('\n')
                heading != null -> out.append('\n').append(inline(heading.groupValues[1])).append('\n')
                bullet != null -> out.append("• ").append(inline(bullet.groupValues[2])).append('\n')
                else -> out.append(inline(text)).append('\n')
            }
        }
        return out.toString().replace(BLANKS, "\n\n").trim()
    }

    private fun inline(text: String): String = text
        .replace(ESCAPE) { (ASIDE + it.groupValues[1][0].code).toChar().toString() }
        .replace(PULL, "")
        .replace(IMAGE, "")
        .replace(LINK, "$1")
        .replace(ADDRESS, "$1")
        .replace(TAG, "")
        .replace(STRONG, "$2")
        .replace(STAR, "$1")
        .replace(UNDERSCORE, "$1")
        .replace("`", "")
        .replace(PUT_ASIDE) { (it.value[0].code - ASIDE).toChar().toString() }
        .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&")
        .trim()
}
