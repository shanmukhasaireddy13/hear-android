/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 *
 * From Metrolist (https://github.com/MetrolistGroup/Metrolist), changed for Aeri in December 2026.
 * This covers withWallpaper.
 */

package io.github.grapedjuice.ytmrs.ui.material

import android.os.Build
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import com.materialkolor.dynamiccolor.ColorSpec
import com.materialkolor.dynamiccolor.DynamicScheme
import com.materialkolor.hct.Hct
import com.materialkolor.scheme.SchemeNeutral
import com.materialkolor.scheme.SchemeTonalSpot
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.Palette
import io.github.grapedjuice.ytmrs.ui.ThemeSpec
import io.github.grapedjuice.ytmrs.ui.Tone
import java.util.WeakHashMap

/** Material's press feedback, everywhere in its look. */
internal val MaterialPress: IndicationNodeFactory by lazy { ripple() }

/**
 * [spec] with the phone's wallpaper colors in it, where it is the Material You look in its [own] colors and the
 * phone has some (Android 12 and later). Read again when the phone changes them, or goes light or dark.
 */
@Composable
internal fun withWallpaper(spec: ThemeSpec, own: Boolean): ThemeSpec {
    val context = LocalContext.current
    val resources = LocalResources.current
    val phone = LocalConfiguration.current
    return remember(spec, own, context, resources, phone) {
        val light = spec.tone == Tone.Light
        when {
            spec.style != LookStyle.Material || !own || Build.VERSION.SDK_INT < Build.VERSION_CODES.S -> spec
            // Samsung's own colors by role can be those of an earlier wallpaper; the accent they are made from is the new one.
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && Build.MANUFACTURER.equals("samsung", ignoreCase = true) ->
                spec.copy(wallpaper = seedScheme(Color(resources.getColor(android.R.color.system_accent1_500, context.theme)), light))
            else -> spec.copy(wallpaper = if (light) dynamicLightColorScheme(context) else dynamicDarkColorScheme(context))
        }
    }
}

/** The last few schemes made from a color: every page asks for one, and pages of one cover for the same. */
private val made = object : LinkedHashMap<Triple<Int, Boolean, Boolean>, ColorScheme>(16, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Triple<Int, Boolean, Boolean>, ColorScheme>?): Boolean = size > 12
}

/** Material's colors around the hue of [seed], as the phone makes them from a wallpaper; hardly any color for a [gray] cover. */
internal fun seedScheme(seed: Color, light: Boolean, gray: Boolean = false): ColorScheme {
    val key = Triple(seed.toArgb(), light, gray)
    return synchronized(made) { made.getOrPut(key) { makeScheme(key.first, light, gray) } }
}

private fun makeScheme(seed: Int, light: Boolean, gray: Boolean): ColorScheme {
    val hct = Hct.fromInt(seed)
    val s: DynamicScheme =
        if (gray) SchemeNeutral(hct, !light, 0.0, ColorSpec.SpecVersion.SPEC_2021, DynamicScheme.Platform.PHONE)
        else SchemeTonalSpot(hct, !light, 0.0, ColorSpec.SpecVersion.SPEC_2021, DynamicScheme.Platform.PHONE)
    return (if (light) lightColorScheme() else darkColorScheme()).copy(
        primary = Color(s.primary), onPrimary = Color(s.onPrimary),
        primaryContainer = Color(s.primaryContainer), onPrimaryContainer = Color(s.onPrimaryContainer),
        inversePrimary = Color(s.inversePrimary),
        secondary = Color(s.secondary), onSecondary = Color(s.onSecondary),
        secondaryContainer = Color(s.secondaryContainer), onSecondaryContainer = Color(s.onSecondaryContainer),
        tertiary = Color(s.tertiary), onTertiary = Color(s.onTertiary),
        tertiaryContainer = Color(s.tertiaryContainer), onTertiaryContainer = Color(s.onTertiaryContainer),
        background = Color(s.background), onBackground = Color(s.onBackground),
        surface = Color(s.surface), onSurface = Color(s.onSurface),
        surfaceVariant = Color(s.surfaceVariant), onSurfaceVariant = Color(s.onSurfaceVariant),
        surfaceTint = Color(s.surfaceTint),
        inverseSurface = Color(s.inverseSurface), inverseOnSurface = Color(s.inverseOnSurface),
        error = Color(s.error), onError = Color(s.onError),
        errorContainer = Color(s.errorContainer), onErrorContainer = Color(s.onErrorContainer),
        outline = Color(s.outline), outlineVariant = Color(s.outlineVariant), scrim = Color(s.scrim),
        surfaceBright = Color(s.surfaceBright), surfaceDim = Color(s.surfaceDim),
        surfaceContainer = Color(s.surfaceContainer), surfaceContainerHigh = Color(s.surfaceContainerHigh),
        surfaceContainerHighest = Color(s.surfaceContainerHighest), surfaceContainerLow = Color(s.surfaceContainerLow),
        surfaceContainerLowest = Color(s.surfaceContainerLowest),
    )
}

/** The black one of each scheme in use. A scheme only equals itself, so another one for every song would be new colors for the whole app. */
private val blacks = WeakHashMap<ColorScheme, ColorScheme>()

/** A dark scheme on pure black: the page has no light at all, and what stands on it is close to none. */
internal fun ColorScheme.onBlack(): ColorScheme = synchronized(blacks) { blacks.getOrPut(this) { blackened() } }

private fun ColorScheme.blackened(): ColorScheme {
    fun near(c: Color, much: Float) = Palette.mix(Color.Black, c, much)
    return copy(
        background = Color.Black, surface = Color.Black, surfaceDim = Color.Black, surfaceContainerLowest = Color.Black,
        surfaceContainerLow = near(surfaceContainerLow, 0.6f), surfaceContainer = near(surfaceContainer, 0.65f),
        surfaceContainerHigh = near(surfaceContainerHigh, 0.7f), surfaceContainerHighest = near(surfaceContainerHighest, 0.8f),
        surfaceBright = near(surfaceBright, 0.8f), surfaceVariant = near(surfaceVariant, 0.8f),
    )
}

/** Material's type in [font]. Its body text has no added letter spacing, as every other text of the app. */
internal fun materialType(font: FontFamily?): Typography {
    val t = Typography()
    if (font == null) return t.copy(bodyLarge = t.bodyLarge.copy(letterSpacing = 0.sp))
    fun TextStyle.own() = copy(fontFamily = font)
    return t.copy(
        displayLarge = t.displayLarge.own(), displayMedium = t.displayMedium.own(), displaySmall = t.displaySmall.own(),
        headlineLarge = t.headlineLarge.own(), headlineMedium = t.headlineMedium.own(), headlineSmall = t.headlineSmall.own(),
        titleLarge = t.titleLarge.own(), titleMedium = t.titleMedium.own(), titleSmall = t.titleSmall.own(),
        bodyLarge = t.bodyLarge.copy(letterSpacing = 0.sp, fontFamily = font), bodyMedium = t.bodyMedium.own(), bodySmall = t.bodySmall.own(),
        labelLarge = t.labelLarge.own(), labelMedium = t.labelMedium.own(), labelSmall = t.labelSmall.own(),
    )
}
