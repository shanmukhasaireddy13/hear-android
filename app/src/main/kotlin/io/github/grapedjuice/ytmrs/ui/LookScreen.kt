package io.github.grapedjuice.ytmrs.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.core.view.WindowCompat
import io.github.grapedjuice.ytmrs.ui.material.withWallpaper

/** The choices in use, for the settings that show them; what is drawn reads [LocalSpec]. */
val LocalLook = staticCompositionLocalOf { Look() }

/** "Hide covers": a plain tile in the place of every cover, and none is fetched. */
val LocalHideCovers = staticCompositionLocalOf { false }

/**
 * Everything on the screen in the look picked in Settings: the spec the colors are made with, the
 * text size and whether covers show. Nothing is drawn until the look is read, so the app never
 * opens in one look and jumps to another.
 */
@Composable
fun WithLook(prefs: LookPrefs, content: @Composable () -> Unit) {
    val look = prefs.look.collectAsState().value ?: return
    val systemDark = isSystemInDarkTheme()
    val spec = withWallpaper(remember(look, systemDark) { specOf(look, systemDark) }, own = look.accent == null)
    val density = LocalDensity.current
    val sized = remember(density, look.text) { if (look.text.times == 1f) density else TextSized(density, look.text.times) }
    CompositionLocalProvider(
        LocalLook provides look, LocalSpec provides spec, LocalDensity provides sized, LocalHideCovers provides look.hideCovers,
        content = content,
    )
}

/** [base] with text [times] as big: over the phone's own font size, however that one grows. */
private class TextSized(private val base: Density, private val times: Float) : Density {
    override val density: Float get() = base.density
    override val fontScale: Float get() = base.fontScale * times
    override fun TextUnit.toDp(): Dp = with(base) { this@toDp.toDp() } * times
    override fun Dp.toSp(): TextUnit = with(base) { (this@toSp / times).toSp() }
}

/** The status and navigation bars' icons, dark while what is under them is [light]; [top] is the status bar's alone, where something else is under that one. */
@Composable
fun SystemBarIcons(light: Boolean, top: Boolean = light) {
    val view = LocalView.current
    val window = LocalActivity.current?.window ?: return
    DisposableEffect(window, view, light, top) {
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = top
            isAppearanceLightNavigationBars = light
        }
        onDispose { }
    }
}

/**
 * Another look, or light for dark: the old page color covers everything for a moment and fades
 * out over 450 ms, so no page is seen half in one look and half in the other.
 */
@Composable
fun LookVeil(theme: Theme) {
    val key = LocalSpec.current.style to LocalSpec.current.tone
    val last = remember { Shown(key, theme.to.bg) }
    val motion = LocalMotion.current
    // Made with the first frame of the new look, so that one is covered already.
    val veil = remember(key) { Animatable(if (last.key == key || motion.fm == 0f) 0f else 1f) }
    val from = remember(key) { last.bg }
    last.key = key
    last.bg = theme.to.bg
    LaunchedEffect(veil) { if (veil.value > 0f) veil.animateTo(0f, motion.fadeTween(450)) }
    Box(Modifier.fillMaxSize().drawBehind { if (veil.value > 0f) drawRect(from, alpha = veil.value) })
}

/** The look last drawn, and its page color. */
private class Shown(var key: Pair<LookStyle, Tone>, var bg: Color)

/** What shows in the place of a cover while they are hidden. */
@Composable
fun HiddenCover(modifier: Modifier, shape: Shape) {
    Box(modifier.clip(shape).background(Ytm.placeholder), contentAlignment = Alignment.Center) {
        Icon(Icons.Disc, contentDescription = null, tint = Ytm.faint, modifier = Modifier.fillMaxSize(0.4f))
    }
}
