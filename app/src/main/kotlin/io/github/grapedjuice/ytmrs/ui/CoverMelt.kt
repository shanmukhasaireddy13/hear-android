package io.github.grapedjuice.ytmrs.ui

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.request.crossfade
import coil3.size.Precision
import coil3.size.Scale
import coil3.toBitmap
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlin.math.max

/**
 * The big cover. When [url] changes and [animate] is set, the old cover melts into the new
 * one in place over 450 ms: each patch of a noise field flips at its own moment, with a
 * slight warp and RGB split at the midpoint (a GPU shader, Android 13 and later). Below 13,
 * with Reduce motion, or with Lite effects, it crossfades over 200 ms. Without [animate] it swaps at once.
 * A melt cut short goes on from whichever cover was mostly showing. [small] is the cover the mini
 * player has loaded: that one stands in until the big one is there.
 */
@Composable
fun MeltCover(url: String?, animate: Boolean, sizePx: Int, small: String?, modifier: Modifier = Modifier) {
    if (LocalHideCovers.current) {
        HiddenCover(modifier, RectangleShape)
        return
    }
    val context = LocalContext.current
    val motion = LocalMotion.current
    var base by remember { mutableStateOf(url) }
    var incoming by remember { mutableStateOf<String?>(null) }
    val progress = remember { Animatable(0f) }
    var bitmaps by remember { mutableStateOf<Pair<Bitmap, Bitmap>?>(null) }
    val shaderMelt = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !motion.reduce && !motion.lite && motion.dm > 0f

    LaunchedEffect(url) {
        // A melt cut short goes on from the cover that was mostly showing.
        val from = if (incoming != null && progress.value >= 0.5f) incoming else base
        incoming = null
        bitmaps = null
        progress.snapTo(0f)
        base = from
        if (url == from) return@LaunchedEffect
        if (!animate || url == null || from == null || motion.fm == 0f) {
            base = url
            return@LaunchedEffect
        }
        if (shaderMelt) {
            val pair = coroutineScope {
                val a = async { load(context, from, sizePx) }
                val b = async { load(context, url, sizePx) }
                a.await() to b.await()
            }
            val (a, b) = pair
            if (a != null && b != null) bitmaps = a to b
        }
        incoming = url
        if (bitmaps != null) {
            progress.animateTo(1f, motion.moveTween(450, Seamless))
        } else {
            progress.animateTo(1f, motion.fadeTween(200, Seamless))
        }
        base = url
        incoming = null
        bitmaps = null
        progress.snapTo(0f)
    }

    Box(modifier.background(Ytm.placeholder)) {
        // Each cover's image keeps its place in the composition by its address, also while the
        // melt draws over it: when the incoming cover becomes the base, the same (loaded) image
        // stays, so a cover that has landed never drops back to the placeholder.
        val next = incoming
        for (u in listOfNotNull(base, next).distinct()) {
            key(u) {
                CoverImage(u, sizePx, small == u, if (u == next) Modifier.graphicsLayer { alpha = progress.value } else Modifier)
            }
        }
        if (base == null && next == null) CoverImage(null, sizePx, small = false)
        val pair = bitmaps
        if (pair != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            MeltCanvas(pair.first, pair.second) { progress.value }
        }
    }
}

/**
 * One cover, [sizePx] large. Until it has loaded, and for good when it can't be, the [small] one is in its place,
 * when the mini player has it: asked for just as that one asks, so it comes from memory for the first frame,
 * whatever was cut off it.
 *
 * Neither fades in. A fade starts when a picture is first drawn, and this one is loaded while Now Playing is
 * closed: it would come up from nothing in the middle of its flight.
 */
@Composable
private fun CoverImage(url: String?, sizePx: Int, small: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val smallPx = with(LocalDensity.current) { MINI_COVER.roundToPx() }
    var loaded by remember(url) { mutableStateOf(false) }
    val request = remember(url, sizePx) { ImageRequest.Builder(context).data(url).size(sizePx).allowHardware(false).crossfade(false).build() }
    Box(modifier.fillMaxSize()) {
        if (small && !loaded) {
            val same = remember(url, smallPx) {
                ImageRequest.Builder(context).data(url).size(smallPx).scale(Scale.FILL).precision(Precision.INEXACT).crossfade(false).build()
            }
            AsyncImage(model = same, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        RetryImage { failed ->
            AsyncImage(
                model = request,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                onSuccess = { loaded = true },
                onError = { failed() },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/** The cover's bitmap at [sizePx], from the memory cache when it is there. */
private suspend fun load(context: android.content.Context, url: String, sizePx: Int): Bitmap? {
    val request = ImageRequest.Builder(context).data(url).size(sizePx).allowHardware(false).build()
    val result = SingletonImageLoader.get(context).execute(request) as? SuccessResult ?: return null
    return result.image.toBitmap()
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun MeltCanvas(from: Bitmap, to: Bitmap, progress: () -> Float) {
    val density = LocalDensity.current.density
    Box(
        Modifier.fillMaxSize().drawWithCache {
            val shader = RuntimeShader(MELT)
            fun input(name: String, b: Bitmap) {
                val bs = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                // Center-crop the bitmap onto the box.
                val s = max(size.width / b.width, size.height / b.height)
                bs.setLocalMatrix(
                    Matrix().apply {
                        setScale(s, s)
                        postTranslate((size.width - b.width * s) / 2f, (size.height - b.height * s) / 2f)
                    },
                )
                shader.setInputShader(name, bs)
            }
            input("a", from)
            input("b", to)
            shader.setFloatUniform("size", size.width, size.height)
            shader.setFloatUniform("dp", density)
            val brush = ShaderBrush(shader)
            onDrawBehind {
                shader.setFloatUniform("p", progress())
                drawRect(brush)
            }
        },
    )
}

/**
 * The melt: a five-octave value-noise field 2.4 cells across decides when each patch flips
 * (smoothstep around its own threshold as p runs from 0 to 1). Both covers are pushed
 * around by the noise, and red and blue split sideways, most at the midpoint.
 */
private const val MELT = """
uniform shader a;
uniform shader b;
uniform float2 size;
uniform float dp;
uniform float p;

float hash(float2 v) { return fract(sin(dot(v, float2(127.1, 311.7))) * 43758.5453); }

float vnoise(float2 x) {
    float2 i = floor(x);
    float2 f = fract(x);
    float2 u = f * f * (3.0 - 2.0 * f);
    float n00 = hash(i);
    float n10 = hash(i + float2(1.0, 0.0));
    float n01 = hash(i + float2(0.0, 1.0));
    float n11 = hash(i + float2(1.0, 1.0));
    return mix(mix(n00, n10, u.x), mix(n01, n11, u.x), u.y);
}

float fbm(float2 x) {
    float v = 0.0;
    float amp = 0.5;
    for (int o = 0; o < 5; o++) {
        v += amp * vnoise(x + float2(float(o) * 17.3, float(o) * 9.1));
        x *= 2.0;
        amp *= 0.5;
    }
    return v;
}

half4 main(float2 c) {
    float2 uv = c / size;
    float n = clamp((fbm(uv * 2.4) - 0.2) / 0.6, 0.0, 1.0);
    float q = -0.15 + p * 1.3;
    float t = smoothstep(n - 0.15, n + 0.15, q);
    float w = sin(3.14159265 * p);
    float2 d = (float2(fbm(uv * 2.4 + 3.7), fbm(uv * 2.4 + 8.1)) - 0.5) * 18.0 * dp * w;
    float s = 3.6 * dp * w;
    float2 ca = c + d * p;
    float2 cb = c - d * (1.0 - p);
    half4 A = a.eval(ca);
    A.r = a.eval(ca + float2(s, 0.0)).r;
    A.b = a.eval(ca - float2(s, 0.0)).b;
    half4 B = b.eval(cb);
    B.r = b.eval(cb + float2(s, 0.0)).r;
    B.b = b.eval(cb - float2(s, 0.0)).b;
    return mix(A, B, half(t));
}
"""
