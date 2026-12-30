/*
 *  Description : Array and textureless GLSL 2D simplex noise function.
 *       Author : Ian McEwan, Ashima Arts.
 *   Maintainer : stegu
 *      Lastmod : 20110822 (ijm)
 *      License : Copyright (C) 2011 Ashima Arts. All rights reserved.
 *                Distributed under the MIT License. See LICENSE file.
 *                https://github.com/ashima/webgl-noise
 *                https://github.com/stegu/webgl-noise
 *
 * From webgl-noise (https://github.com/ashima/webgl-noise), changed for Aeri in December 2026.
 * This covers snoise in the shader. See THIRD_PARTY_NOTICES.md for the license text.
 */

package io.github.grapedjuice.ytmrs.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import io.github.grapedjuice.ytmrs.player.YtmServices
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlin.math.ceil

/** A cover blurred for one place, on dark or [light] pages: its [colors] for the shader, and [still], the same with the shader's first moment drawn already. */
internal class BlurredCover(
    val colors: ImageBitmap,
    val still: ImageBitmap,
    val look: CoverLook,
    val light: Boolean,
    /** What [still] comes to along its top and along its bottom. */
    val top: Color,
    val bottom: Color,
) {
    /** How much darker the corners are; a light page has none of that under its dark text. */
    val edges: Float get() = edges(light)
}

private fun edges(light: Boolean): Float = if (light) 0f else 0.3f

/** The playing cover blurred for the pages and for Now Playing; null where the look has something else, and until there is a cover. */
internal class CoverArt(val pages: BlurredCover? = null, val player: BlurredCover? = null)

internal val LocalCoverArt = compositionLocalOf { CoverArt() }

/** The blurred cover made last, and all it was made [from]. */
private class MadeCover(val from: List<Any?>, val art: CoverArt)

/** So that a screen that opens with the same song and look has it in its first frame. It is small, and only this one is kept. */
@Volatile
private var lastMade: MadeCover? = null

private fun madeFrom(from: List<Any?>?): CoverArt? = lastMade?.takeIf { it.from == from }?.art

/**
 * Gives [content] the blurred cover [artwork] to draw behind it, where the look in use asks for one. It is fetched and
 * made for no other. A [ClipFrame] is a picture already.
 */
@Composable
internal fun WithCoverArt(artwork: Any?, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val spec = LocalSpec.current
    val url = if (LocalHideCovers.current) null else artwork
    val wanted = url != null && (spec.pages == BackdropKind.Cover || spec.player == BackdropKind.Cover)
    // The song and all that [coverArt] goes by.
    val from = if (wanted) listOf(url, spec.tone, spec.pages, spec.player, spec.pagesCover, spec.playerCover, spec.dimBright) else null
    var art by remember { mutableStateOf(madeFrom(from) ?: CoverArt()) }
    LaunchedEffect(from) {
        if (from == null) {
            art = CoverArt()
            return@LaunchedEffect
        }
        madeFrom(from)?.let {
            art = it
            return@LaunchedEffect
        }
        // A cover that doesn't load leaves the last one; offline, it comes once the network is back.
        val bitmap = (url as? ClipFrame)?.picture ?: smallCover(context, url) ?: return@LaunchedEffect
        art = withContext(Dispatchers.Default) { coverArt(bitmap, spec) }.also { lastMade = MadeCover(from, it) }
    }
    CompositionLocalProvider(LocalCoverArt provides art, content = content)
}

/** A small copy of the cover at [url]; offline, it comes once the network is back. */
internal suspend fun smallCover(context: Context, url: Any?): Bitmap? {
    coverNow(context, url)?.let { return it }
    val returns = YtmServices.get(context).networkReturns
    val at = returns.value
    returns.first { it > at }
    return coverNow(context, url)
}

/** A small copy of the cover at [url], or null when it can't be had now. */
internal suspend fun coverNow(context: Context, url: Any?): Bitmap? {
    val request = ImageRequest.Builder(context).data(url).size(CoverBlur.SIDE * 2).allowHardware(false).build()
    return (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toBitmap()
}

/** [bitmap]'s middle square, [CoverBlur.SIDE] points across. */
internal fun middlePixels(bitmap: Bitmap): IntArray {
    val side = minOf(bitmap.width, bitmap.height)
    val square = Bitmap.createBitmap(bitmap, (bitmap.width - side) / 2, (bitmap.height - side) / 2, side, side)
    val small = Bitmap.createScaledBitmap(square, CoverBlur.SIDE, CoverBlur.SIDE, true)
    val px = IntArray(CoverBlur.SIDE * CoverBlur.SIDE)
    small.getPixels(px, 0, CoverBlur.SIDE, 0, 0, CoverBlur.SIDE, CoverBlur.SIDE)
    return px
}

/** [bitmap]'s middle square, blurred as [spec] wants it for each place that shows it. */
internal fun coverArt(bitmap: Bitmap, spec: ThemeSpec): CoverArt {
    val px = middlePixels(bitmap)
    val colors = Palette.fromPixels(px) ?: return CoverArt()
    val light = spec.tone == Tone.Light
    val blurred = CoverBlur.soften(px, colors.accent)
    fun made(look: CoverLook, most: Float): BlurredCover {
        val dimmed = if (spec.dimBright) look.copy(level = look.level * (1f - Palette.dimFor(colors.brightness))) else look
        val graded = CoverBlur.grade(blurred, dimmed, colors.brightness, if (light) CoverBlur.LIGHT_LEAST else most, light)
        val still = CoverBlur.warp(graded, look, edges(light))
        return BlurredCover(picture(graded), picture(still), look, light, top = CoverBlur.rowOf(still, 0), bottom = CoverBlur.rowOf(still, CoverBlur.SIDE - 1))
    }
    return CoverArt(
        // Pure black pages stay black.
        pages = if (spec.pages == BackdropKind.Cover && spec.tone != Tone.Black) made(spec.pagesCover, CoverBlur.PAGE_MOST) else null,
        player = if (spec.player == BackdropKind.Cover) made(spec.playerCover, CoverBlur.PLAYER_MOST) else null,
    )
}

/** [art] blurred as the pages would have it in [spec], for a small picture of them; null when they have something else. */
@Composable
internal fun rememberPageBlur(art: ImageBitmap?, spec: ThemeSpec): BlurredCover? {
    val from = if (spec.pages == BackdropKind.Cover) art else null
    var blur by remember { mutableStateOf<BlurredCover?>(null) }
    LaunchedEffect(from, spec) {
        blur = if (from == null) null else withContext(Dispatchers.Default) { coverArt(from.asAndroidBitmap(), spec.copy(player = BackdropKind.Plain)).pages }
    }
    return blur
}

private fun picture(px: IntArray): ImageBitmap = Bitmap.createBitmap(px, CoverBlur.SIDE, CoverBlur.SIDE, Bitmap.Config.ARGB_8888).asImageBitmap()

/** Black over the blurred cover behind the dark pages, more of it toward the bottom. */
internal val PageShade = Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.12f), 1f to Color.Black.copy(alpha = 0.55f))

/** The blurred cover as it stands, over all of the node. */
internal fun DrawScope.drawStill(art: BlurredCover, alpha: Float = 1f) =
    drawImage(art.still, dstSize = IntSize(ceil(size.width).toInt(), ceil(size.height).toInt()), alpha = alpha)

/** The blurred cover as the pages have it, in a small picture of them. */
internal fun DrawScope.drawPageStill(art: BlurredCover) {
    drawStill(art)
    if (!art.light) drawRect(PageShade)
}

/**
 * [art] over all of this node, with [over] on it; a new cover fades in over the last one. With
 * "Theme motion" on it flows, on Android 13 and later: only while [moving] (a song plays
 * and this is on the screen), and not in battery saver, Lite effects or with Reduce motion.
 * It holds its place in between, which costs no frames.
 */
@Composable
internal fun CoverBackdrop(art: BlurredCover?, moving: Boolean, modifier: Modifier = Modifier, over: Brush? = null) {
    val motion = LocalMotion.current
    var front by remember { mutableStateOf(art) }
    var back by remember { mutableStateOf<BlurredCover?>(null) }
    val mix = remember { Animatable(1f) }
    LaunchedEffect(art) {
        if (art === front) return@LaunchedEffect
        back = front
        front = art
        mix.snapTo(0f)
        mix.animateTo(1f, motion.fadeTween(1100, ColorEase))
        back = null
    }
    // One made for dark pages is gone at once on light ones, and the other way around.
    val light = Ytm.light
    val now = front?.takeIf { it.light == light }
    val was = back?.takeIf { it.light == light }
    if (now == null && was == null) return
    val flow = LocalSpec.current.moves && flowWorks
    val clock = rememberDriftClock(moving && flow && !motion.saver && now != null && now.look.warp > 0f)
    Box(modifier.fillMaxSize().clipToBounds()) {
        if (was != null) Blurred(was, flow, clock) { if (now == null) 1f - mix.value else 1f }
        if (now != null) Blurred(now, flow, clock) { mix.value }
        if (over != null) {
            Box(Modifier.fillMaxSize().drawBehind { drawRect(over, alpha = if (now == null) 1f - mix.value else if (was == null) mix.value else 1f) })
        }
    }
}

@Composable
private fun Blurred(art: BlurredCover, flow: Boolean, clock: () -> Float, alpha: () -> Float) {
    if (flow && art.look.warp > 0f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Flowing(art, clock, alpha)
    } else {
        Box(Modifier.fillMaxSize().drawBehind { drawStill(art, alpha()) })
    }
}

/**
 * The shader is drawn this many times smaller, into a layer of its own that is stretched: there is
 * nothing sharp in it to lose, and each step has 36 times fewer points to work out.
 */
private const val SMALLER = 6

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun Flowing(art: BlurredCover, clock: () -> Float, alpha: () -> Float) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = constraints.maxWidth.toFloat()
        val high = constraints.maxHeight.toFloat()
        Box(
            Modifier.align(Alignment.TopStart).requiredSize(maxWidth / SMALLER, maxHeight / SMALLER)
                .graphicsLayer {
                    compositingStrategy = CompositingStrategy.Offscreen
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = wide / size.width.coerceAtLeast(1f)
                    scaleY = high / size.height.coerceAtLeast(1f)
                    this.alpha = alpha()
                }
                .drawWithCache {
                    val shader = RuntimeShader(FLOW)
                    val cover = BitmapShader(art.colors.asAndroidBitmap(), Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                    cover.filterMode = BitmapShader.FILTER_MODE_LINEAR
                    shader.setInputShader("cover", cover)
                    shader.setFloatUniform("size", size.width, size.height)
                    shader.setFloatUniform("side", CoverBlur.SIDE.toFloat())
                    shader.setFloatUniform("zoom", art.look.zoom)
                    shader.setFloatUniform("warp", art.look.warp)
                    shader.setFloatUniform("edges", art.edges)
                    val brush = ShaderBrush(shader)
                    onDrawBehind {
                        shader.setFloatUniform("time", clock())
                        drawRect(brush)
                    }
                },
        )
    }
}

/** Whether the phone can draw the flowing cover: Android 13 or later. */
internal val canFlow: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

/** And whether its graphics take the shader; where they don't, the cover holds still. Tried once, when it is first wanted. */
private val flowWorks: Boolean by lazy {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        false
    } else {
        try {
            RuntimeShader(FLOW)
            true
        } catch (e: IllegalArgumentException) {
            Log.w("CoverBackdrop", "The moving background's shader was refused", e)
            false
        }
    }
}

/**
 * The cover's colors, pushed around by two layers of slowly drifting noise, less toward the edges,
 * and a little darker in the corners. A bit of grain keeps the soft fades free of steps.
 */
private const val FLOW = """
uniform shader cover;
uniform float2 size;
uniform float side;
uniform float time;
uniform float zoom;
uniform float warp;
uniform float edges;

float3 mod289c(float3 x) { return x - floor(x / 289.0) * 289.0; }
float2 mod289b(float2 x) { return x - floor(x / 289.0) * 289.0; }
float3 permute(float3 x) { return mod289c((x * 34.0 + 1.0) * x); }

float snoise(float2 v) {
    const float4 C = float4(0.211324865405187, 0.366025403784439, -0.577350269189626, 0.024390243902439);
    float2 i = floor(v + dot(v, C.yy));
    float2 x0 = v - i + dot(i, C.xx);
    float2 i1 = (x0.x > x0.y) ? float2(1.0, 0.0) : float2(0.0, 1.0);
    float2 x1 = x0 + C.xx - i1;
    float2 x2 = x0 + C.zz;
    i = mod289b(i);
    float3 p = permute(permute(i.y + float3(0.0, i1.y, 1.0)) + i.x + float3(0.0, i1.x, 1.0));
    float3 m = max(0.5 - float3(dot(x0, x0), dot(x1, x1), dot(x2, x2)), 0.0);
    m = m * m;
    m = m * m;
    float3 x = 2.0 * fract(p * C.www) - 1.0;
    float3 h = abs(x) - 0.5;
    float3 a = x - floor(x + 0.5);
    m = m * (1.79284291400159 - 0.85373472095314 * (a * a + h * h));
    float3 g = float3(a.x * x0.x + h.x * x0.y, a.y * x1.x + h.y * x1.y, a.z * x2.x + h.z * x2.y);
    return 130.0 * dot(m, g);
}

float grain(float2 v) { return fract(sin(dot(v, float2(12.9898, 78.233))) * 43758.5453); }

half4 main(float2 at) {
    float2 uv = at / size;
    float2 p = (uv - 0.5) / zoom + 0.5;
    float t = time * 0.05;
    float push = warp * (1.0 - smoothstep(0.0, 0.7, length(p - 0.5)));
    float n1 = snoise(p * 0.35 + float2(t, 0.7 * t));
    float n2 = snoise(p * 0.35 + float2(-0.8 * t, 0.5 * t) + float2(50.0, 50.0));
    float n3 = snoise(p * 0.9 + float2(1.2 * t, -t) + float2(100.0, 0.0));
    float n4 = snoise(p * 0.9 + float2(-t, 1.1 * t) + float2(0.0, 100.0));
    float2 s = clamp(p + float2(0.65 * n1 + 0.35 * n3, 0.65 * n2 + 0.35 * n4) * push, 0.0, 1.0);
    float2 c = uv - 0.5;
    float3 color = float3(cover.eval(s * side).rgb) * (1.0 - edges * dot(c, c));
    color += (grain(at) - 0.5) / 255.0;
    return half4(half3(clamp(color, 0.0, 1.0)), 1.0);
}
"""
