package io.github.grapedjuice.ytmrs.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The licenses page shows everything the notices file says: this reads the repository's own. */
class NoticesTest {
    private val markdown = File("../$NOTICES_FILE").readText().replace("\r\n", "\n")
    private val notices = parseNotices(markdown)
    private val bullets = notices.lines.filter { it.bullet }
    private val links = notices.lines.flatMap { it.spans }.mapNotNull { it.link }

    @Test
    fun everyProjectIsThere() {
        val inFile = markdown.substringBefore("\n## License texts").lines().filter { it.startsWith("- ") }
        assertEquals(inFile.size, bullets.size)
        val web = Regex("""]\((https?://[^)\s]+)\)""").findAll(markdown).map { it.groupValues[1] }.toList()
        assertEquals(web, links.filter { noticeLink(it) is NoticeLink.Web })
    }

    @Test
    fun everyBulletHasANameAndALicense() {
        val license = Regex("GPL-3\\.0|Apache-2\\.0|BSD-3-Clause|MIT|ISC|OFL|Unlicense|MPL-2\\.0|CC BY")
        for (b in bullets) {
            val words = b.spans.joinToString("") { it.text }
            assertTrue(words, b.spans.any { s -> s.link?.let(::noticeLink) is NoticeLink.Web && s.text.isNotBlank() })
            assertTrue(words, license.containsMatchIn(words))
        }
    }

    @Test
    fun everyLinkToATextLeadsToOneInTheApp() {
        val inApp = noticeFiles.values.toSet() + notices.texts.map { it.anchor }
        for (link in links) {
            val to = noticeLink(link)
            assertTrue(link, to is NoticeLink.Web || (to is NoticeLink.Text && to.id in inApp))
        }
    }

    @Test
    fun noTextIsEmpty() {
        val headings = markdown.lines().count { it.startsWith("### ") }
        assertEquals(headings, notices.texts.size)
        for (t in notices.texts) assertTrue(t.title, licenseParagraphs(t.body).isNotEmpty())
        for (path in noticeFiles.keys) assertTrue(path, licenseParagraphs(File("../$path").readText()).isNotEmpty())
        assertTrue(File("../solver/src/main/cpp/quickjs/libunicode-table.h").readText().contains("UNICODE LICENSE V3"))
    }

    @Test
    fun theBuildCopiesEveryFile() {
        val build = File("build.gradle.kts").readText()
        for ((path, name) in noticeFiles) assertTrue(path, "\"$path\"" in build && "\"$name\"" in build)
        assertTrue("\"$NOTICES_FILE\"" in build && "\"$UNICODE_FILE\"" in build)
    }

    @Test
    fun unwrappingKeepsTheWords() {
        fun words(s: String) = s.split(Regex("\\s+")).filter { it.isNotEmpty() && it != "//" }
        for (body in notices.texts.map { it.body } + noticeFiles.keys.map { File("../$it").readText() }) {
            assertEquals(words(body), words(licenseParagraphs(body).joinToString("\n")))
        }
        assertEquals(
            listOf("A line long enough that it was wrapped to fit the page, so it goes on.\nShort.\nAlone."),
            licenseParagraphs("// A line long enough that it was wrapped to fit the page,\n// so it goes on.\n// Short.\n// Alone."),
        )
    }

    @Test
    fun badInputShowsAsPlainText() {
        assertEquals(Notices(emptyList(), emptyList()), parseNotices(""))
        val odd = parseNotices("> a quote\n#### deep\n[broken](\n- [x]\n```\nloose")
        assertEquals(listOf("> a quote", "deep", "[broken](", "[x]", "loose"), odd.lines.map { l -> l.spans.joinToString("") { it.text } })
        val unclosed = parseNotices("## License texts\n### A (B)\nstray\n```\nwords")
        assertEquals(listOf(NoticeText("A (B)", "#a-b", "words")), unclosed.texts)
        assertNull(noticeLink("docs/elsewhere.md"))
        assertNull(noticeLink(""))
    }
}
