package io.github.grapedjuice.ytmrs.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.GlassHeader
import io.github.grapedjuice.ytmrs.ui.LocalMotion
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.PageTitle
import io.github.grapedjuice.ytmrs.ui.SettingsPage
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.glass.underGlass
import io.github.grapedjuice.ytmrs.ui.headerScroll
import io.github.grapedjuice.ytmrs.ui.pageEndPadding
import io.github.grapedjuice.ytmrs.ui.statusTop

/** Settings and its pages, each a list under a header with Back. */
@Composable
fun SettingsScreen(page: SettingsPage, model: AppModel) {
    val ui = LocalUi.current
    val list = rememberLazyListState()
    val scrolled by remember { derivedStateOf { list.headerScroll() > 6f } }
    val collapsed by remember { derivedStateOf { list.headerScroll() > 60f } }
    val section = sectionOf(page)
    val title = stringResource(section?.title ?: R.string.settings)
    // Opened for one setting that a search found.
    val found = remember { model.settingFound?.takeIf { it.page == page } }
    val motion = LocalMotion.current
    LaunchedEffect(found) {
        if (found == null) return@LaunchedEffect
        model.settingFound = null
        found.show(list, motion)
    }
    Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalFoundSetting provides found) {
            LazyColumn(state = list, modifier = Modifier.underGlass().fillMaxSize().imePadding(), contentPadding = pageEndPadding()) {
                item(key = "title") {
                    Box(Modifier.padding(top = statusTop() + 60.dp)) { PageTitle(title) }
                }
                if (page == SettingsPage.Root) rootItems(model) else section?.let { s -> item(key = page.name) { s.content(model) } }
            }
        }
        GlassHeader(title, scrolled, collapsed, onBack = { ui.nav.pop() }, onMore = null)
    }
}

private fun LazyListScope.rootItems(model: AppModel) {
    item(key = "root") {
        val find = rememberTextFieldState()
        val q = find.text.toString().trim()
        Column {
            SearchBox(find, R.string.search_settings)
            if (q.isEmpty()) Pages(model) else Hits(model, q)
        }
    }
}

/** A tip when there is one, the account, and the pages under their headings. */
@Composable
private fun Pages(model: AppModel) {
    val ui = LocalUi.current
    TipCard(model)
    AccountCard(model) { accountSection.open(ui) }
    for ((group, rows) in sections.filter { it.shown(model) }.groupBy { it.group }) {
        if (group == null) continue
        Group(stringResource(group)) {
            rows.forEachIndexed { i, s ->
                if (i > 0) Divider()
                NavRow(s.icon, stringResource(s.title), null, hint = s.hint(model)) { s.open(ui) }
            }
        }
    }
}

/** What a search in Settings found: single settings, each with the page it is on, and whole pages. */
@Composable
private fun Hits(model: AppModel, q: String) {
    val ui = LocalUi.current
    val details = sections.filter { it.shown(model) }.associateWith { it.detail(model) }
    val finder = remember(details) { SettingsFinder(details.keys.toList(), settingEntries.filter { it.shown(model) }, { ui.string(it) }) { details[it].orEmpty() } }
    val hits = remember(finder, q) { finder.find(q) }
    if (hits.isEmpty()) {
        Text(stringResource(R.string.no_settings_match), color = Ytm.dim, fontSize = 14.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(30.dp))
        return
    }
    Panel(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 18.dp)) {
        hits.forEachIndexed { i, hit ->
            if (i > 0) Divider()
            val entry = hit.entry
            if (entry == null) {
                NavRow(hit.section.icon, stringResource(hit.section.title), details[hit.section]) { hit.section.open(ui) }
            } else {
                // A page's own name says nothing about where it is.
                val place = if (entry.isFor(hit.section)) details[hit.section] else listOfNotNull(sectionOf(entry.on)?.title, entry.under).map { stringResource(it) }.joinToString(" · ")
                NavRow(hit.section.icon, stringResource(entry.title), place) {
                    model.settingFound = FoundSetting(entry.page, listOfNotNull(entry.title, entry.or).map { ui.string(it) })
                    hit.section.open(ui)
                }
            }
        }
    }
}
