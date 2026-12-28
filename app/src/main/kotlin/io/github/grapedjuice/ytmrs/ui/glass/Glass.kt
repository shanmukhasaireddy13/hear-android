package io.github.grapedjuice.ytmrs.ui.glass

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.shadow.Shadow as SolidShadow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow
import io.github.grapedjuice.ytmrs.ui.LocalMotion
import io.github.grapedjuice.ytmrs.ui.Tokens
import io.github.grapedjuice.ytmrs.ui.Ytm
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * How strong a glass surface is: how far it blurs, how wide its bent rim is and how far that bends, and
 * how much of its own color lies on it. [tint] is as much as the text on it needs ([GlassInk]).
 */
internal enum class GlassKind(val blur: Dp, val rim: Dp, val bend: Dp, val tint: Float) {
    /** The dock's bars, a toast. */
    Bar(8.dp, 18.dp, 24.dp, 0.5f),

    /** Small round buttons and pills with an icon or a title. */
    Button(4.dp, 10.dp, 16.dp, 0.45f),

    /** Now Playing's buttons. What is under them is smooth already, so they only bend it: there are many, and they move with the player. */
    Player(0.dp, 10.dp, 16.dp, 0.45f),

    /** Sheets and menus: more text on it, quieter text too. */
    Sheet(20.dp, 22.dp, 32.dp, 0.76f),
}

/**
 * What text on glass has behind it at worst. Dark glass lets nothing through that is lighter than
 * [MOST] of white, and light glass nothing darker than [LEAST]; its own color goes on that.
 */
internal object GlassInk {
    const val MOST = 0.5f
    const val LEAST = 0.6f

    /** Whether glass of this color holds dark things back, for light text, or light ones. */
    fun dark(tint: Color): Boolean = tint.luminance() < 0.3f

    /** The gray nothing under glass of the color [tint] gets past. */
    fun limit(tint: Color): Color = if (dark(tint)) Color(MOST, MOST, MOST) else Color(LEAST, LEAST, LEAST)

    /** The worst ground for text on glass of the color [tint], [strength] strong: over a white cover for dark glass, over a black one for light. */
    fun worst(tint: Color, strength: Float): Color = tint.copy(alpha = strength).compositeOver(limit(tint))
}

/** How solid glass is where nothing can be blurred. */
private const val SOLID = 0.96f

/**
 * The one glass surface: what is under it, blurred, a little more colorful, bent at the rim (Android 13
 * and later), with a fine light along the edge, a shadow and [tint] on it, [strength] strong. It cuts its
 * content to [shape], so no `clip` or `background` beside it. Where the phone can't blur, or with no
 * [source], it is [tint], all but solid: safe to put anywhere.
 *
 *     Row(Modifier.glass(Ytm.corners.bar(28)).padding(8.dp)) { … }
 *     Box(Modifier.size(44.dp).glass(CircleShape, GlassKind.Button, press = source).clickable(source, indication = null) { … })
 *
 * Never glass on glass: a button on a glass bar is only a wash. With [press] it gives way under a finger
 * and springs back; with Reduce motion it stays as it is. [light] is how much of the light along the edge
 * shows, asked as it is drawn. [tint] is a solid color of the look. For one
 * filled with the accent, make [strength] 0.85 or more, so that what stands on it reads.
 */
@Composable
internal fun Modifier.glass(
    shape: CornerBasedShape,
    kind: GlassKind = GlassKind.Bar,
    source: Backdrop? = LocalGlass.current,
    strength: Float = kind.tint,
    shadow: Boolean = true,
    light: () -> Float = { 1f },
    press: InteractionSource? = null,
    tint: (Tokens) -> Color = { it.menu },
): Modifier {
    val theme = Ytm.theme
    val limit = GlassInk.limit(tint(theme.to))
    val dark = GlassInk.dark(tint(theme.to))
    val under = Ytm.shadow(if (dark) 0.34f else 0.3f)
    val sink = if (press == null) null else pressLayer(press)
    if (source == null) {
        return this
            .then(if (sink == null) Modifier else Modifier.graphicsLayer(sink))
            .then(if (shadow) Modifier.dropShadow(shape, SolidShadow(radius = 24.dp, spread = (-6).dp, color = under, offset = DpOffset(0.dp, 8.dp))) else Modifier)
            .clip(shape)
            .drawBehind { drawRect(theme.color(tint).copy(alpha = SOLID)) }
    }
    val bends = !LocalMotion.current.lite
    return drawBackdrop(
        backdrop = source,
        shape = { shape },
        effects = {
            vibrancy()
            blur(kind.blur.toPx())
            // Not wider than half of a small thing: the two sides of the rim would meet.
            if (bends && size.isSpecified) lens(minOf(kind.rim.toPx(), size.minDimension / 2f), kind.bend.toPx())
        },
        highlight = { Highlight.Default.copy(alpha = (if (dark) 0.7f else 1f) * light()) },
        shadow = if (shadow) ({ Shadow(radius = 20.dp, offset = DpOffset(0.dp, 6.dp), color = under) }) else null,
        layerBlock = sink,
        // Something solid under it all, for a moment in which nothing is kept yet.
        onDrawBehind = { drawRect(theme.color(tint)) },
        onDrawSurface = {
            drawRect(limit, blendMode = if (dark) BlendMode.Darken else BlendMode.Lighten)
            drawRect(theme.color(tint).copy(alpha = strength))
        },
    )
}

/** The way glass gives under a finger, for something that is no glass itself: a button on a glass bar. As it is in the other looks. */
@Composable
internal fun Modifier.glassPress(source: InteractionSource): Modifier = if (isGlass()) graphicsLayer(pressLayer(source)) else this

/** How small something of glass gets under a finger. */
private const val SUNK = 0.9f

/**
 * Gives way under a finger and springs back a little past its size. It follows the touches of [source]
 * themselves: a quick tap ends before the way in is over, and that plays out first.
 */
@Composable
internal fun pressLayer(source: InteractionSource): GraphicsLayerScope.() -> Unit {
    val scale = remember { Animatable(1f) }
    val motion = rememberUpdatedState(LocalMotion.current)
    LaunchedEffect(source) {
        coroutineScope {
            var sinking: Job? = null
            source.interactions.collect { i ->
                val m = motion.value
                when (i) {
                    is PressInteraction.Press -> {
                        if (!m.still) sinking = launch { scale.animateTo(SUNK, m.moveTween(120)) }
                    }
                    is PressInteraction.Release, is PressInteraction.Cancel -> {
                        val before = sinking
                        launch {
                            before?.join()
                            scale.animateTo(1f, m.spring(400f, 0.45f, 0.001f))
                        }
                    }
                    else -> {}
                }
            }
        }
    }
    return remember<GraphicsLayerScope.() -> Unit> {
        {
            scaleX = scale.value
            scaleY = scale.value
        }
    }
}
