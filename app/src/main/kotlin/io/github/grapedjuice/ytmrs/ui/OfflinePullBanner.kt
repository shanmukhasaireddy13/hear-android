package io.github.grapedjuice.ytmrs.ui

import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.net.Uri
import android.view.Surface
import android.view.TextureView
import android.view.View
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.grapedjuice.ytmrs.R
import kotlinx.coroutines.delay
import kotlin.random.Random

private enum class ConnStripState { Hidden, Offline, Reconnecting }

private val OFFLINE_PLAYING_LINES = listOf(
    "Ohh, the song is still playing without internet!",
    "Wi-Fi left the chat. Music didn't.",
    "Network took a nap. Your song stayed awake.",
    "Signal ghosted us, not this track.",
    "Zero bars, full vibes.",
    "Internet quit. The beat kept its job.",
    "No data? Still vibing like a boss.",
    "Offline mode unlocked. Enjoy the free ride.",
)

private val OFFLINE_IDLE_LINES = listOf(
    "Wi-Fi went for a little walk.",
    "Your signal is playing hide and seek.",
    "No internet right now. Checking saved songs.",
    "Zero bars. Even the cable unplugged itself.",
    "Offline for now. Hang tight!",
    "Internet is taking a coffee break.",
)

private val RECONNECT_LINES = listOf(
    "Oh hey, the internet is back!",
    "Wi-Fi remembered where we live.",
    "Signal came back with snacks.",
    "And just like that, we're live again.",
    "Back online! Queue is happy again.",
    "Connection fixed itself. Pure magic.",
    "Hello again, sweet internet.",
    "Missed you, Wi-Fi. Don't leave like that.",
)

private fun pickNext(pool: List<String>, last: String?): String {
    if (pool.size <= 1) return pool.firstOrNull().orEmpty()
    val choices = pool.filterNot { it == last }
    return choices[Random.nextInt(choices.size)]
}

/**
 * Backgroundless top animation strip blended directly onto the live page backdrop via
 * hardware `PorterDuff.Mode.SCREEN` (pure `#000000` video background vanishes completely):
 *  - Avoids `fadeIn`/`fadeOut` (`saveLayerAlpha`), which breaks `SCREEN` blending and flashes black.
 *  - Hides the `TextureView` cleanly before shrinking closed so exit never flashes a black surface.
 */
@Composable
internal fun OfflinePullBanner(
    offline: Boolean,
    isPlaying: Boolean,
    onOccupyingTopChanged: (Boolean) -> Unit = {},
) {
    val motion = LocalMotion.current
    var state by remember { mutableStateOf(if (offline) ConnStripState.Offline else ConnStripState.Hidden) }
    var lastOfflineLine by remember { mutableStateOf<String?>(null) }
    var lastOnlineLine by remember { mutableStateOf<String?>(null) }
    var message by remember {
        mutableStateOf(
            if (offline) {
                pickNext(if (isPlaying) OFFLINE_PLAYING_LINES else OFFLINE_IDLE_LINES, null).also { lastOfflineLine = it }
            } else ""
        )
    }

    LaunchedEffect(offline) {
        if (offline) {
            val pool = if (isPlaying) OFFLINE_PLAYING_LINES else OFFLINE_IDLE_LINES
            message = pickNext(pool, lastOfflineLine).also { lastOfflineLine = it }
            state = ConnStripState.Offline
        } else if (state == ConnStripState.Offline) {
            message = pickNext(RECONNECT_LINES, lastOnlineLine).also { lastOnlineLine = it }
            state = ConnStripState.Reconnecting
            delay(3350L)
            if (state == ConnStripState.Reconnecting) {
                state = ConnStripState.Hidden
            }
        }
    }

    val visible = state != ConnStripState.Hidden
    LaunchedEffect(visible) {
        onOccupyingTopChanged(visible)
    }

    AnimatedVisibility(
        visible = visible,
        enter = expandVertically(
            animationSpec = tween(motion.move(320), easing = Settle),
            expandFrom = Alignment.Top,
        ),
        exit = shrinkVertically(
            animationSpec = tween(motion.move(260), easing = Settle),
            shrinkTowards = Alignment.Top,
        ),
    ) {
        val rawRes = if (state == ConnStripState.Reconnecting) R.raw.hear_reconnect else R.raw.hear_offline
        val loop = state == ConnStripState.Offline
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(bottom = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(74.dp),
                contentAlignment = Alignment.Center,
            ) {
                StripVideoView(
                    rawRes = rawRes,
                    loop = loop,
                    active = visible,
                    onComplete = {
                        if (state == ConnStripState.Reconnecting) {
                            state = ConnStripState.Hidden
                        }
                    },
                )
            }
            if (message.isNotBlank()) {
                Text(
                    text = message,
                    color = Ytm.dim,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
            }
        }
    }
}

@Composable
private fun StripVideoView(
    rawRes: Int,
    loop: Boolean,
    active: Boolean,
    onComplete: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val holder = remember { StripPlayerHolder() }

    LaunchedEffect(rawRes, loop, active) {
        if (active) holder.play(context, rawRes, loop, onComplete)
        else holder.pause()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> if (active) holder.resume()
                Lifecycle.Event.ON_PAUSE -> holder.pause()
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            holder.release()
        }
    }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            val screenPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
            }
            TextureView(ctx).apply {
                isOpaque = false
                setLayerType(View.LAYER_TYPE_HARDWARE, screenPaint)
                visibility = if (active) View.VISIBLE else View.INVISIBLE
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                        holder.setSurface(ctx, st, rawRes, loop, onComplete)
                        applyCenterFit(this@apply, width, height, 720, 320)
                    }

                    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
                        applyCenterFit(this@apply, width, height, 720, 320)
                    }

                    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                        holder.release()
                        return true
                    }

                    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                }
            }
        },
        update = { view ->
            // Hide immediately when exiting so HWUI never composites a cleared black TextureView frame.
            view.visibility = if (active) View.VISIBLE else View.INVISIBLE
            if (active && view.width > 0 && view.height > 0) {
                applyCenterFit(view, view.width, view.height, 720, 320)
            }
        },
    )
}

private class StripPlayerHolder {
    private var player: MediaPlayer? = null
    private var surface: Surface? = null
    private var prepared = false
    private var currentRes = 0

    fun setSurface(context: android.content.Context, st: SurfaceTexture, rawRes: Int, loop: Boolean, onComplete: () -> Unit) {
        release()
        surface = Surface(st)
        play(context, rawRes, loop, onComplete)
    }

    fun play(context: android.content.Context, rawRes: Int, loop: Boolean, onComplete: () -> Unit) {
        val s = surface ?: return
        if (player != null && currentRes == rawRes) {
            player?.isLooping = loop
            return
        }
        releasePlayerOnly()
        currentRes = rawRes
        val uri = Uri.parse("android.resource://${context.packageName}/$rawRes")
        val mp = MediaPlayer()
        try {
            mp.setDataSource(context, uri)
            mp.setSurface(s)
            mp.isLooping = loop
            mp.setVolume(0f, 0f)
            mp.setOnCompletionListener {
                if (!loop) onComplete()
            }
            mp.setOnPreparedListener { ready ->
                prepared = true
                try { ready.start() } catch (_: Exception) {}
            }
            mp.prepareAsync()
            player = mp
        } catch (_: Exception) {
            try { mp.release() } catch (_: Exception) {}
            prepared = false
            currentRes = 0
        }
    }

    fun resume() {
        if (prepared) {
            try {
                player?.let { if (!it.isPlaying) it.start() }
            } catch (_: Exception) {}
        }
    }

    fun pause() {
        if (prepared) {
            try {
                player?.let { if (it.isPlaying) it.pause() }
            } catch (_: Exception) {}
        }
    }

    private fun releasePlayerOnly() {
        prepared = false
        currentRes = 0
        try { player?.release() } catch (_: Exception) {}
        player = null
    }

    fun release() {
        releasePlayerOnly()
        try { surface?.release() } catch (_: Exception) {}
        surface = null
    }
}

private fun applyCenterFit(view: TextureView, viewW: Int, viewH: Int, videoW: Int, videoH: Int) {
    if (viewW <= 0 || viewH <= 0 || videoW <= 0 || videoH <= 0) return
    val viewRatio = viewW.toFloat() / viewH.toFloat()
    val videoRatio = videoW.toFloat() / videoH.toFloat()
    val scaleX: Float
    val scaleY: Float
    if (videoRatio > viewRatio) {
        scaleX = 1f
        scaleY = viewRatio / videoRatio
    } else {
        scaleX = videoRatio / viewRatio
        scaleY = 1f
    }
    view.setTransform(Matrix().apply { setScale(scaleX, scaleY, viewW / 2f, viewH / 2f) })
}
