package io.github.grapedjuice.ytmrs.ui.settings

/*
 * Reads THIRD_PARTY_NOTICES.md, which the build puts in the APK with the license texts it names.
 * Only what that file uses is understood (headings, bullets, links, code blocks); any other line
 * is shown as it stands.
 */

/** Some words, with what they link to when they are a link. */
internal data class NoticeSpan(val text: String, val link: String? = null)

/** One paragraph above a list, or one bullet of it. */
internal data class NoticeLine(val spans: List<NoticeSpan>, val bullet: Boolean)

/** A license text written out in the notices file, under its own heading. */
internal data class NoticeText(val title: String, val anchor: String, val body: String)

internal data class Notices(val lines: List<NoticeLine>, val texts: List<NoticeText>)

/** Where a link of the notices file leads. */
internal sealed interface NoticeLink {
    data class Web(val url: String) : NoticeLink
    /** A text in the APK: a file's name there, or "#" and the anchor of one written out in the notices. */
    data class Text(val id: String) : NoticeLink
}

internal const val NOTICES_FILE = "THIRD_PARTY_NOTICES.md"

/** The license files the notices link to, by their path in the repository, and their names in the APK's licenses folder. */
internal val noticeFiles: Map<String, String> = mapOf(
    "LICENSE" to "LICENSE",
    "licenses/Apache-2.0.txt" to "Apache-2.0.txt",
    "licenses/OFL-1.1.txt" to "OFL-1.1.txt",
    "solver/src/main/cpp/quickjs/LICENSE" to "QuickJS.txt",
)

/** The Unicode license, which the build takes out of QuickJS's table header. */
internal const val UNICODE_FILE = "Unicode-3.0.txt"

/** Null for a relative link to something that isn't in the APK: its words are then no link. */
internal fun noticeLink(link: String): NoticeLink? = when {
    link.startsWith("https://") || link.startsWith("http://") -> NoticeLink.Web(link)
    link.startsWith("#") -> NoticeLink.Text(link)
    else -> noticeFiles[link]?.let { NoticeLink.Text(it) }
}

private val LINK = Regex("""\[([^\]]*)]\(([^)\s]*)\)""")

private fun spans(line: String): List<NoticeSpan> {
    val out = mutableListOf<NoticeSpan>()
    fun plain(s: String) {
        if (s.isNotEmpty()) out += NoticeSpan(s.replace("`", ""))
    }
    var from = 0
    for (m in LINK.findAll(line)) {
        plain(line.substring(from, m.range.first))
        out += NoticeSpan(m.groupValues[1].replace("`", ""), m.groupValues[2])
        from = m.range.last + 1
    }
    plain(line.substring(from))
    return out
}

/** A heading's anchor, made the way GitHub makes it. */
private fun anchorOf(title: String): String =
    "#" + title.lowercase().filter { it.isLetterOrDigit() || it == ' ' || it == '-' }.replace(' ', '-')

internal fun parseNotices(markdown: String): Notices {
    val lines = mutableListOf<NoticeLine>()
    val texts = mutableListOf<NoticeText>()
    var inTexts = false
    var title: String? = null
    var code: MutableList<String>? = null
    fun endCode() {
        val body = code?.joinToString("\n")?.trim('\n').orEmpty()
        code = null
        if (body.isBlank()) return
        val t = title
        if (t != null) texts += NoticeText(t, anchorOf(t), body) else lines += NoticeLine(listOf(NoticeSpan(body)), bullet = false)
        title = null
    }
    for (raw in markdown.lines()) {
        val line = raw.trimEnd()
        val block = code
        when {
            line.startsWith("```") -> if (block == null) code = mutableListOf() else endCode()
            block != null -> block += line
            line.isBlank() -> {}
            line == "## License texts" -> inTexts = true
            // The file's own title: the page has one.
            line.startsWith("# ") -> {}
            inTexts -> if (line.startsWith("### ")) title = line.removePrefix("### ").trim()
            line.startsWith("- ") -> lines += NoticeLine(spans(line.substring(2)), bullet = true)
            else -> lines += NoticeLine(spans(line.trimStart('#', ' ')), bullet = false)
        }
    }
    endCode()
    return Notices(lines, texts)
}

/** A line this long was wrapped to fit a page, so the next one goes on from it. */
private const val WRAPPED = 55

/** Lines that stand on their own, however long the one before. */
private val OWN_LINE = Regex("""([*•-] |\d+\. |\(?[a-z]\) |Copyright ).*""")

/**
 * A license text as paragraphs a narrow screen can wrap: the fixed line breaks are taken out,
 * and the comment marks of a text copied from source code. The words stay as they are.
 */
internal fun licenseParagraphs(text: String): List<String> {
    var lines = text.lines().map { it.trim() }
    if (lines.all { it.isEmpty() || it.startsWith("//") }) lines = lines.map { it.removePrefix("//").trim() }
    val out = mutableListOf<String>()
    val paragraph = StringBuilder()
    var last = 0
    fun end() {
        if (paragraph.isNotEmpty()) out += paragraph.toString()
        paragraph.clear()
    }
    for (line in lines) {
        if (line.isEmpty()) {
            end()
            continue
        }
        if (paragraph.isNotEmpty()) paragraph.append(if (last >= WRAPPED && !OWN_LINE.matches(line)) ' ' else '\n')
        paragraph.append(line)
        last = line.length
    }
    end()
    return out
}
