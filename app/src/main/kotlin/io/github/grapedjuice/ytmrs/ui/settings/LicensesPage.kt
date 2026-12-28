package io.github.grapedjuice.ytmrs.ui.settings

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.ui.GlassHeader
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.PageTitle
import io.github.grapedjuice.ytmrs.ui.Route
import io.github.grapedjuice.ytmrs.ui.SettingsPage
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.glass.underGlass
import io.github.grapedjuice.ytmrs.ui.headerScroll
import io.github.grapedjuice.ytmrs.ui.openInBrowser
import io.github.grapedjuice.ytmrs.ui.pageEndPadding
import io.github.grapedjuice.ytmrs.ui.statusTop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Settings › About › Licenses. */
internal val licensesSection = SettingsSection(
    page = SettingsPage.Licenses,
    group = null,
    icon = Icons.Shield,
    title = R.string.licenses,
) { LicensesPage() }

/** A file of the APK's licenses folder, or null when it can't be read. */
private fun licenseFile(context: Context, name: String): String? =
    runCatching { context.assets.open("licenses/$name").bufferedReader().use { it.readText() } }.getOrNull()

/** Who the app has code from and what it uses, then the license texts. */
@Composable
private fun LicensesPage() {
    val context = LocalContext.current
    val ui = LocalUi.current
    val notices by produceState<Notices?>(null) {
        value = withContext(Dispatchers.IO) { parseNotices(licenseFile(context, NOTICES_FILE).orEmpty()) }
    }
    val read = notices ?: return
    // The files' texts, and among them those the notices file writes out.
    val texts = listOf(
        stringResource(R.string.license_name) to "LICENSE",
        stringResource(R.string.license_apache) to "Apache-2.0.txt",
        stringResource(R.string.license_ofl) to "OFL-1.1.txt",
    ) + read.texts.map { it.title to it.anchor } + listOf(
        stringResource(R.string.license_quickjs) to "QuickJS.txt",
        stringResource(R.string.license_unicode) to UNICODE_FILE,
    )
    fun open(id: String) {
        val title = texts.firstOrNull { it.second == id }?.first ?: return
        ui.go(Route.LicenseText(id, title))
    }
    Column {
        var i = 0
        while (i < read.lines.size) {
            if (read.lines[i].bullet) {
                val from = i
                while (i < read.lines.size && read.lines[i].bullet) i++
                Panel(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 18.dp)) {
                    for (n in from until i) {
                        if (n > from) Divider()
                        NoticeWords(read.lines[n], Modifier.fillMaxWidth().padding(14.dp), ::open)
                    }
                }
            } else {
                NoticeWords(read.lines[i], Modifier.padding(start = 22.dp, end = 22.dp, bottom = 10.dp), ::open)
                i++
            }
        }
        Group(stringResource(R.string.license_texts)) {
            texts.forEachIndexed { n, (title, id) ->
                if (n > 0) Divider()
                NavRow(Icons.Shield, title, null) { open(id) }
            }
        }
    }
}

/** A line of the notices with its links: a web page opens in the browser, a license text in the app. */
@Composable
private fun NoticeWords(line: NoticeLine, modifier: Modifier, open: (String) -> Unit) {
    val context = LocalContext.current
    val styles = TextLinkStyles(SpanStyle(color = Ytm.accentText, textDecoration = TextDecoration.Underline))
    val words = buildAnnotatedString {
        for (span in line.spans) {
            val link = span.link?.let(::noticeLink)
            if (link == null) {
                append(span.text)
                continue
            }
            val tap = LinkAnnotation.Clickable(span.link, styles) {
                when (link) {
                    is NoticeLink.Web -> openInBrowser(context, link.url)
                    is NoticeLink.Text -> open(link.id)
                }
            }
            withLink(tap) { append(span.text) }
        }
    }
    Text(words, color = if (line.bullet) Ytm.text else Ytm.dim, fontSize = 13.5.sp, lineHeight = 1.5.em, modifier = modifier)
}

/** One license text in full, a paragraph at a time: the long ones run to many screens. */
@Composable
internal fun LicenseTextPage(page: Route.LicenseText) {
    val context = LocalContext.current
    val ui = LocalUi.current
    val list = rememberLazyListState()
    val scrolled by remember { derivedStateOf { list.headerScroll() > 6f } }
    val collapsed by remember { derivedStateOf { list.headerScroll() > 60f } }
    val failed = stringResource(R.string.license_text_failed)
    val paragraphs by produceState(emptyList<String>(), page.id) {
        value = withContext(Dispatchers.IO) {
            val text = if (page.id.startsWith("#")) {
                licenseFile(context, NOTICES_FILE)?.let { md -> parseNotices(md).texts.firstOrNull { it.anchor == page.id }?.body }
            } else {
                licenseFile(context, page.id)
            }
            text?.let(::licenseParagraphs) ?: listOf(failed)
        }
    }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(state = list, modifier = Modifier.underGlass().fillMaxSize(), contentPadding = pageEndPadding()) {
            item(key = "title") {
                Box(Modifier.padding(top = statusTop() + 60.dp)) { PageTitle(page.title) }
            }
            items(paragraphs) { p ->
                SelectionContainer {
                    Text(p, color = Ytm.text, fontSize = 13.5.sp, lineHeight = 1.5.em, modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp))
                }
            }
        }
        GlassHeader(page.title, scrolled, collapsed, onBack = { ui.nav.pop() }, onMore = null)
    }
}
