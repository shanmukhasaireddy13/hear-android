package io.github.grapedjuice.ytmrs.ui.settings

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.LyricsProvider
import io.github.grapedjuice.ytmrs.innertube.LyricsSources
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.LocalMotion
import io.github.grapedjuice.ytmrs.ui.PillButton
import io.github.grapedjuice.ytmrs.ui.SettingsPage
import io.github.grapedjuice.ytmrs.ui.Switch
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.family
import io.github.grapedjuice.ytmrs.ui.label
import io.github.grapedjuice.ytmrs.ui.tight
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Settings › Lyrics › Lyrics sources. */
internal val lyricsSourcesSection = SettingsSection(
    page = SettingsPage.LyricsSources,
    group = null,
    icon = Icons.ListMusic,
    title = R.string.lyrics_sources,
) { LyricsSourcesPage(it) }

/** Every source, in the order they are tried: drag one by its grip to move it, switch it off to skip it. */
@Composable
private fun LyricsSourcesPage(model: AppModel) {
    val saved by model.lyrics.sources.collectAsState()
    // The page's own copy, so a row dropped in its new place is there at once.
    var sources by remember { mutableStateOf(saved) }
    LaunchedEffect(saved) { sources = saved }
    fun set(change: (LyricsSources) -> LyricsSources) {
        sources = change(sources)
        val now = sources
        model.lyrics.setSources { now }
    }
    val motion = LocalMotion.current
    val scope = rememberCoroutineScope()
    // Which row is lifted, how far it has moved, and its way into its new place.
    var lifted by remember { mutableIntStateOf(-1) }
    var dy by remember { mutableFloatStateOf(0f) }
    var rowPx by remember { mutableFloatStateOf(0f) }
    val settle = remember { Animatable(0f) }
    val last by rememberUpdatedState(sources.list.lastIndex)
    fun target(): Int = if (lifted >= 0 && rowPx > 0f) (lifted + (dy / rowPx).roundToInt()).coerceIn(0, last) else lifted
    Column {
        Group(stringResource(R.string.grp_lyrics_order)) {
            sources.list.forEachIndexed { i, (provider, on) ->
                key(provider) {
                    val to = target()
                    val shift = when {
                        lifted < 0 || i == lifted -> 0f
                        to > lifted && i in (lifted + 1)..to -> -rowPx
                        to < lifted && i in to until lifted -> rowPx
                        else -> 0f
                    }
                    // At rest every row is where the list puts it, so nothing slides once a move is done.
                    val moved by animateFloatAsState(shift, if (lifted < 0) motion.moveTween(0) else motion.moveTween(220), label = "sourceShift")
                    SourceRow(
                        provider, on, lifted = i == lifted, first = i == 0, last = i == last,
                        modifier = Modifier.onSizeChanged { rowPx = it.height.toFloat() }.zIndex(if (i == lifted) 1f else 0f)
                            .graphicsLayer { translationY = if (i == lifted) dy + settle.value else if (lifted < 0) 0f else moved },
                        grip = Modifier.pointerInput(i) {
                            detectDragGestures(
                                onDragStart = {
                                    lifted = i
                                    dy = 0f
                                },
                                onDrag = { c, d ->
                                    c.consume()
                                    dy += d.y
                                },
                                onDragEnd = {
                                    val from = lifted
                                    val end = target()
                                    scope.launch {
                                        settle.animateTo((end - from) * rowPx - dy, motion.moveTween(220))
                                        lifted = -1
                                        dy = 0f
                                        set { it.move(from, end) }
                                        settle.snapTo(0f)
                                    }
                                },
                                onDragCancel = {
                                    lifted = -1
                                    dy = 0f
                                },
                            )
                        },
                        onMove = { by -> set { it.move(i, i + by) } },
                        onChange = { v -> set { it.set(provider, v) } },
                    )
                }
            }
        }
        Note(stringResource(R.string.lyrics_sources_note))
        Note(stringResource(R.string.lyrics_netease_note))
        if (sources != LyricsSources.DEFAULT) {
            Box(Modifier.padding(start = 16.dp, bottom = 18.dp)) {
                PillButton(stringResource(R.string.lyrics_sources_reset), onClick = { set { LyricsSources.DEFAULT } })
            }
        }
    }
}

@Composable
private fun SourceRow(
    provider: LyricsProvider,
    on: Boolean,
    lifted: Boolean,
    first: Boolean,
    last: Boolean,
    modifier: Modifier,
    grip: Modifier,
    onMove: (Int) -> Unit,
    onChange: (Boolean) -> Unit,
) {
    val name = stringResource(provider.family())
    val kind = stringResource(provider.sync.label(provider))
    val up = stringResource(R.string.lyrics_source_up)
    val down = stringResource(R.string.lyrics_source_down)
    Row(modifier.fillMaxWidth().heightIn(min = 54.dp).background(if (lifted) Ytm.menu else Color.Transparent).padding(end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        val drag = stringResource(R.string.drag_to_reorder)
        Box(
            grip.size(48.dp).semantics {
                contentDescription = "$drag, $name, $kind"
                customActions = buildList {
                    if (!first) add(CustomAccessibilityAction(up) { onMove(-1); true })
                    if (!last) add(CustomAccessibilityAction(down) { onMove(1); true })
                }
            },
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Grip, contentDescription = null, tint = Ytm.faint, modifier = Modifier.size(22.dp)) }
        Column(Modifier.weight(1f).graphicsLayer { alpha = if (on) 1f else 0.5f }) {
            Text(name, color = Ytm.text, style = tight(15.sp, FontWeight.SemiBold))
            Text(kind, color = Ytm.dim, style = tight(12.5.sp, FontWeight.Normal))
        }
        Switch(on, "$name, $kind", onChange)
    }
}
