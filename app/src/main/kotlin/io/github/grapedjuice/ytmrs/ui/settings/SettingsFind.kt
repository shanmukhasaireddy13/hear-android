package io.github.grapedjuice.ytmrs.ui.settings

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOut
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.grapedjuice.ytmrs.ui.Fuzzy
import io.github.grapedjuice.ytmrs.ui.Motion
import io.github.grapedjuice.ytmrs.ui.SettingsPage
import io.github.grapedjuice.ytmrs.ui.Ytm
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/** Something a search in Settings found: one setting, or a whole page ([entry] is null, or the one named like the page). */
internal class SettingHit(val section: SettingsSection, val entry: SettingEntry?)

/** Looks for settings on [pages] by what they are called, what else they go by and the page they are on. The texts are read once, as it is made. */
internal class SettingsFinder(pages: List<SettingsSection>, entries: List<SettingEntry>, text: (Int) -> String, detail: (SettingsSection) -> String) {
    private class Thing(val hit: SettingHit, val fields: List<Fuzzy.Field>, val everything: Fuzzy.Field?)

    private val things: List<Thing> = buildList {
        for (s in pages) {
            // A page without a row in the list has an entry of its own.
            if (s.group == null && s !== accountSection) continue
            // The setting or entry with the page's own name is found as the page: they would be two rows that say the same.
            val own = entries.firstOrNull { it.isFor(s) }
            add(Thing(SettingHit(s, own), listOfNotNull(field(text(s.title), 3), field(detail(s), 1), own?.let { field(it.words, 2) }), field(s.words, 1)))
        }
        for (e in entries) {
            val section = sectionOf(e.page) ?: continue
            if (e.isFor(section)) continue
            val fields = listOfNotNull(
                field(text(e.title), 3), field(e.words, 2), sectionOf(e.on)?.let { field(text(it.title), 1) }, e.under?.let { field(text(it), 1) },
            )
            add(Thing(SettingHit(section, e), fields, null))
        }
    }

    /**
     * The best matches for [query] first. A page is found by its name before by what is on it,
     * and slips of the finger are only looked past when nothing matches as it was typed.
     */
    fun find(query: String): List<SettingHit> {
        for (loose in listOf(false, true)) {
            for (everything in listOf(false, true)) {
                val hits = things.mapNotNull { t ->
                    Fuzzy.score(query, if (everything) t.fields + listOfNotNull(t.everything) else t.fields, loose)?.let { t.hit to it }
                }
                if (hits.isNotEmpty()) return hits.sortedByDescending { it.second }.take(MAX_HITS).map { it.first }
            }
        }
        return emptyList()
    }

    private fun field(text: String, weight: Int) = Fuzzy.Field(Fuzzy.plain(text), weight)

    private companion object {
        const val MAX_HITS = 20
    }
}

internal fun sectionOf(page: SettingsPage): SettingsSection? = sections.firstOrNull { it.page == page }

/** The setting a search opened [page] for: the first of [titles] that has a row there is brought up the page and ringed for a moment. */
@Stable
internal class FoundSetting(val page: SettingsPage, private val titles: List<String>) {
    internal class Row(val title: String) {
        var top = 0f
        var height = 0
    }

    private val rows = mutableSetOf<Row>()

    /** The row with the ring. */
    internal var lit by mutableStateOf<Row?>(null)
        private set
    internal val glow = Animatable(0f)

    internal fun wants(title: String) = title in titles

    internal fun add(row: Row) {
        rows += row
    }

    internal fun remove(row: Row) {
        rows -= row
    }

    /** Of a group and a row in it with the same name, the row; of two rows, the upper one. */
    private fun best(): Row? = rows.filter { it.height > 0 }.minWithOrNull(compareBy({ titles.indexOf(it.title) }, { it.height }, { it.top }))

    /** Scrolls [list] to the row, then shows the ring once the page has slid in. */
    suspend fun show(list: LazyListState, motion: Motion) {
        // The rows are laid out a frame or so after the page opens.
        val row = withTimeoutOrNull(1_000) {
            var r: Row? = null
            while (r == null) {
                withFrameNanos {}
                r = best()
            }
            r
        } ?: return
        val line = list.layoutInfo.viewportSize.height * 0.3f
        if (row.top > line) list.scrollBy(row.top - line)
        delay(motion.move(400).toLong())
        lit = row
        glow.animateTo(1f, motion.fadeTween(220, EaseOut))
        delay(900)
        glow.animateTo(0f, motion.fadeTween(800, EaseOut))
        lit = null
    }
}

/** What the Settings page around it was opened to show; null when it was just opened. */
internal val LocalFoundSetting = staticCompositionLocalOf<FoundSetting?> { null }

/** Makes this the row of the setting called [title]: when a search opened the page for it, it gets the ring. */
@Composable
internal fun Modifier.found(title: String): Modifier {
    val found = LocalFoundSetting.current ?: return this
    if (!found.wants(title)) return this
    val row = remember(found, title) { FoundSetting.Row(title) }
    DisposableEffect(row) {
        found.add(row)
        onDispose { found.remove(row) }
    }
    val accent = Ytm.accent
    val soft = Ytm.accentSoft
    val inner = Ytm.corners.panel(15)
    val outer = Ytm.corners.panel(16)
    return onGloballyPositioned {
        row.top = it.positionInRoot().y
        row.height = it.size.height
    }.drawWithContent {
        drawContent()
        if (found.lit !== row) return@drawWithContent
        fun ring(shape: Shape, inset: Dp, width: Dp, color: Color) {
            val by = inset.toPx()
            val outline = shape.createOutline(Size(size.width - 2 * by, size.height - 2 * by), layoutDirection, this)
            translate(by, by) { drawOutline(outline, color, alpha = found.glow.value, style = Stroke(width.toPx())) }
        }
        // The soft edge up to the row's own, and the ring in it.
        ring(outer, 1.5.dp, 3.dp, soft)
        ring(inner, 2.dp, 2.dp, accent)
    }
}
