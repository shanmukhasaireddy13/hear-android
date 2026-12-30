package io.github.grapedjuice.ytmrs.ui

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.get
import io.github.grapedjuice.ytmrs.player.CoverLoop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

/** A cover that moves: the short clip in [file], whole and on the phone, that goes over the still cover at [artwork]. */
data class ShownClip(val artwork: String?, val file: File)

/** What a clip's screen reports, on the main thread. */
internal interface ClipEvents {
    /** The picture's width by its height. */
    fun sized(ratio: Float)

    /** The first frame shows; [picture] is a small copy of it, null when none could be made. */
    fun first(picture: Bitmap?)

    /** It can't be played. */
    fun failed()
}

/** What plays a clip and draws its frames, stretched to the room it gets. */
internal interface ClipScreen {
    @Composable
    fun Frames(file: File, playing: Boolean, events: ClipEvents)
}

internal val LocalClipScreen = staticCompositionLocalOf<ClipScreen> { VideoScreen }

/**
 * The moving cover, over the still one ([MeltCover]) at [url]: it fades in once its first frame is there, and out
 * when [clip] is no longer the one of that cover. It has one clip at a time, so there are never two
 * decoders: the next one waits until the last has faded out. One that can't be played is left out, and the still cover stays.
 */
@Composable
internal fun CoverClip(clip: ShownClip?, url: String?, playing: Boolean, modifier: Modifier = Modifier) {
    val hidden = LocalHideCovers.current
    var current by remember { mutableStateOf<ShownClip?>(null) }
    var broken by remember { mutableStateOf<ShownClip?>(null) }
    val wanted = clip?.takeIf { !hidden && it.artwork != null && it.artwork == url && it != broken }
    LaunchedEffect(wanted, current) {
        if (current == null) current = wanted
    }
    LaunchedEffect(broken) { broken?.let(ClipColors::drop) }
    // Taken away and found again, it is another file. Also when it breaks as it fades out.
    LaunchedEffect(clip == null, broken) { if (clip == null) broken = null }
    val shown = current ?: return
    key(shown) {
        FadingClip(
            shown, wanted = shown == wanted, playing = playing, modifier = modifier,
            onFailed = { broken = shown },
            onGone = { current = null },
        )
    }
}

/** One clip from its first frame until it has faded out, which [onGone] tells. */
@Composable
private fun FadingClip(clip: ShownClip, wanted: Boolean, playing: Boolean, modifier: Modifier, onFailed: () -> Unit, onGone: () -> Unit) {
    val context = LocalContext.current
    val motion = LocalMotion.current
    val failedNow by rememberUpdatedState(onFailed)
    val goneNow by rememberUpdatedState(onGone)
    var shape by remember { mutableFloatStateOf(1f) }
    var up by remember { mutableStateOf(false) }
    var firstShot by remember { mutableStateOf<Bitmap?>(null) }
    val fade = remember { Animatable(0f) }
    val events = remember {
        object : ClipEvents {
            override fun sized(ratio: Float) {
                shape = ratio
            }

            override fun first(picture: Bitmap?) {
                firstShot = picture
                up = true
            }

            override fun failed() = failedNow()
        }
    }
    LaunchedEffect(wanted, up) {
        if (wanted) {
            if (up) fade.animateTo(1f, motion.fadeTween(320))
        } else {
            if (fade.value > 0f) fade.animateTo(0f, motion.fadeTween(320))
            goneNow()
        }
    }
    // The app takes the first frame's colors when it is another picture than the still cover.
    LaunchedEffect(wanted, firstShot) {
        val first = firstShot
        if (!wanted || first == null || ClipColors.frame?.clip == clip) return@LaunchedEffect
        val still = coverNow(context, clip.artwork)
        val colors = withContext(Dispatchers.Default) {
            val px = middlePixels(first)
            if (still != null && samePicture(px, middlePixels(still))) null else Palette.fromPixels(px)
        }
        if (colors != null) ClipColors.show(ClipFrame(clip, first, colors))
    }
    Box(
        modifier.graphicsLayer {
            // Never quite 0: a layer at 0 may not be drawn at all, and then the video would never get its surface.
            // Until the first frame it is see-through anyway.
            alpha = fade.value.coerceAtLeast(0.01f)
            this.clip = true
        },
    ) {
        Box(Modifier.fillMaxSize().cropped { shape }, propagateMinConstraints = true) {
            LocalClipScreen.current.Frames(clip.file, playing && up && wanted, events)
        }
    }
}

/** Fills its room with what is [ratio] times as wide as high, around the middle; what sticks out is for the parent to cut. */
private fun Modifier.cropped(ratio: () -> Float): Modifier = layout { m, c ->
    val r = usable(ratio())
    val w = c.maxWidth
    val h = c.maxHeight
    val wide = if (r > 1f) (h * r).roundToInt() else w
    val high = if (r < 1f) (w / r).roundToInt() else h
    val p = m.measure(Constraints.fixed(wide, high))
    layout(w, h) { p.place((w - wide) / 2, (h - high) / 2) }
}

/** A clip's [ratio] as it can be measured with: 1 when it is none, and nothing extreme. */
private fun usable(ratio: Float): Float = if (ratio.isFinite() && ratio > 0f) ratio.coerceIn(0.1f, 10f) else 1f

/** Whether two pictures, as [middlePixels] gives them, are the same but for how they were packed. */
internal fun samePicture(a: IntArray, b: IntArray): Boolean {
    if (a.isEmpty() || a.size != b.size) return false
    var apart = 0L
    for (shift in intArrayOf(16, 8, 0)) {
        for (i in a.indices) apart += abs((a[i] shr shift and 0xFF) - (b[i] shr shift and 0xFF))
    }
    return apart < a.size * 3L * SAME_WITHIN
}

/** How far apart the same picture's channels may be on average, of 255. */
private const val SAME_WITHIN = 10

/** How wide the copy of the first frame is, in px, and how many frames it is waited for. */
private const val PICTURE = CoverBlur.SIDE * 2
private const val TRIES = 12

/** Plays the clip as a video. The decoder is there as long as this is composed. */
internal object VideoScreen : ClipScreen {
    @Composable
    override fun Frames(file: File, playing: Boolean, events: ClipEvents) {
        val context = LocalContext.current
        val now by rememberUpdatedState(events)
        key(file) {
            var shape by remember { mutableFloatStateOf(1f) }
            var there by remember { mutableStateOf(false) }
            // Only a view until it is started.
            val loop = remember {
                CoverLoop(
                    context, file,
                    object : CoverLoop.Events {
                        override fun sized(ratio: Float) {
                            shape = ratio
                            now.sized(ratio)
                        }

                        override fun rendered() {
                            there = true
                        }

                        override fun failed() = now.failed()
                    },
                )
            }
            DisposableEffect(loop) {
                loop.start()
                onDispose { loop.release() }
            }
            SideEffect { loop.playing = playing }
            LaunchedEffect(loop, there) {
                if (there) now.first(firstPicture(loop, usable(shape)))
            }
            AndroidView(factory = { loop.view }, modifier = Modifier.fillMaxSize())
        }
    }

    /** The first frame, small. The view has it a frame or two after the player gave it, and is see-through until then. */
    private suspend fun firstPicture(loop: CoverLoop, ratio: Float): Bitmap? {
        repeat(TRIES) {
            withFrameNanos {}
            val shown = loop.picture(PICTURE, (PICTURE / ratio).roundToInt())
            if (shown != null && shown[shown.width / 2, shown.height / 2] ushr 24 != 0) return shown
        }
        return null
    }
}
