package io.github.grapedjuice.ytmrs.ui.glass

import android.app.ActivityManager
import android.os.Build
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import io.github.grapedjuice.ytmrs.ui.LocalSpec
import io.github.grapedjuice.ytmrs.ui.LookStyle

/*
 * What glass shows of the screen under it: parts of the screen that are kept once more as they are
 * drawn, for the glass over them to draw again, blurred. One rule: a part never has glass in it that
 * shows the same part, or the phone would draw in circles until the app dies. So glass asks [LocalGlass],
 * which is right wherever it is asked, and what floats over a page's own list asks [glassOverPage].
 *
 * All of it is there only in the Liquid Glass look, on Android 12 and later.
 */

/** The screen's kept parts: [behind] is the background, [pages] all pages on it, [all] everything under the sheets. */
@Stable
internal class GlassLayers(
    val behind: LayerBackdrop,
    val pages: LayerBackdrop,
    val all: LayerBackdrop,
    /** The first two, one on the other. */
    val underDock: Backdrop,
)

/**
 * What glass at this place has under it, or null where there is none to show:
 * - over the pages (the dock): the pages and their background;
 * - in a page: the background alone. For what floats over the page's list there is [glassOverPage];
 * - in a sheet or a toast: everything under the sheets.
 *
 * Now Playing has a background of its own: it gives its parts that one ([GlassOver] with a layer that
 * [glassSource] fills).
 */
internal val LocalGlass = compositionLocalOf<Backdrop?> { null }

/** The background behind the pages, for what is in them. */
internal val LocalGlassBehind = compositionLocalOf<LayerBackdrop?> { null }
private val LocalPageLayer = compositionLocalOf<LayerBackdrop?> { null }

/** The screen's parts for the Liquid Glass look, or null in the other two and where the phone can't blur: then nothing is kept. */
@Composable
internal fun rememberGlassLayers(): GlassLayers? {
    val view = LocalView.current
    val able = remember(view) { canBlur(view) }
    if (LocalSpec.current.style != LookStyle.Glass || !able) return null
    val behind = rememberLayerBackdrop()
    val pages = rememberLayerBackdrop()
    val all = rememberLayerBackdrop()
    val underDock = rememberCombinedBackdrop(behind, pages)
    return remember(behind, pages, all, underDock) { GlassLayers(behind, pages, all, underDock) }
}

/** One more part to keep, for glass over something with a background of its own; null as [rememberGlassLayers] is. */
@Composable
internal fun rememberGlassLayer(): LayerBackdrop? {
    val view = LocalView.current
    val able = remember(view) { canBlur(view) }
    return if (LocalSpec.current.style == LookStyle.Glass && able) rememberLayerBackdrop() else null
}

/** Blurring what is behind takes Android 12, a window drawn by the graphics chip, and some memory. */
private fun canBlur(view: View): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !view.isInEditMode && view.isHardwareAccelerated &&
        view.context.getSystemService(ActivityManager::class.java)?.isLowRamDevice != true

/** Keeps what this node draws in [layer]. Nothing in it may be glass that shows [layer]. */
internal fun Modifier.glassSource(layer: LayerBackdrop?): Modifier = if (layer == null) this else layerBackdrop(layer)

/** Glass in [content] has [under] behind it. */
@Composable
internal fun GlassOver(under: Backdrop?, content: @Composable () -> Unit) = CompositionLocalProvider(LocalGlass provides under, content = content)

/** The background behind the pages, kept in [layers]. */
@Composable
internal fun GlassBehind(layers: GlassLayers?, content: @Composable () -> Unit) {
    if (layers == null) content() else Box(Modifier.fillMaxSize().glassSource(layers.behind)) { content() }
}

/** One page: glass in it shows the background, and glass over its list ([glassOverPage]) the list too. */
@Composable
internal fun GlassPage(content: @Composable () -> Unit) {
    val behind = LocalGlassBehind.current
    // In one place whatever the look is, so that picking another one leaves the page where it was.
    val page = if (behind == null) null else rememberLayerBackdrop()
    CompositionLocalProvider(LocalGlass provides behind, LocalPageLayer provides page, content = content)
}

/** For a page's list: what floats over it as glass (the header, Play, the bar for picked songs) shows it. */
@Composable
internal fun Modifier.underGlass(): Modifier = glassSource(LocalPageLayer.current)

/** What is under glass that floats over a page's list, beside the list and never in it: the list ([underGlass]) and the background. */
@Composable
internal fun glassOverPage(): Backdrop? {
    val behind = LocalGlassBehind.current ?: return null
    val page = LocalPageLayer.current ?: return LocalGlass.current
    return rememberCombinedBackdrop(behind, page)
}
