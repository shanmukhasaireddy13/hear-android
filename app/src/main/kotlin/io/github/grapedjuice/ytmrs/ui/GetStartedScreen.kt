package io.github.grapedjuice.ytmrs.ui

import android.content.Context
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.net.Uri
import android.view.Surface
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.grapedjuice.ytmrs.R
import kotlinx.coroutines.delay

internal object GetStartedPrefs {
    private const val PREFS = "hear_prefs"
    private const val KEY_SEEN = "seen_get_started"

    fun hasSeen(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_SEEN, false)

    fun markSeen(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_SEEN, true)
            .apply()
    }
}

private enum class OnboardingStep { Intro, Source }

private val HEAR_RED = Color(0xFFFF3B30)
private val SPOTIFY_GREEN = Color(0xFF1DB954)
private val ONBOARDING_BG = Color(0xFF0A0A0A)

/**
 * Two-step first-launch onboarding:
 * 1. Full-screen `res/raw/hear_get_started.mp4` (no baked button) with a real Compose
 *    "Get Started" pill button that smoothly appears as the animation finishes.
 * 2. Source screen asking where the listener is coming from, offering direct Spotify
 *    import or continuing straight into Hear.
 */
@Composable
internal fun GetStartedOverlay(
    visible: Boolean,
    onContinue: () -> Unit,
    onImportSpotify: () -> Unit,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(animationSpec = tween(150)),
        exit = fadeOut(animationSpec = tween(320)),
    ) {
        var step by remember { mutableStateOf(OnboardingStep.Intro) }

        BackHandler(enabled = visible && step == OnboardingStep.Source) {
            step = OnboardingStep.Intro
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(ONBOARDING_BG)
                .blockPointers(),
        ) {
            AnimatedContent(
                targetState = step,
                transitionSpec = {
                    if (targetState == OnboardingStep.Source) {
                        (slideInHorizontally(tween(340, easing = FastOutSlowInEasing)) { it / 3 } + fadeIn(tween(260))) togetherWith
                            (slideOutHorizontally(tween(300, easing = FastOutSlowInEasing)) { -it / 4 } + fadeOut(tween(200)))
                    } else {
                        (slideInHorizontally(tween(340, easing = FastOutSlowInEasing)) { -it / 3 } + fadeIn(tween(260))) togetherWith
                            (slideOutHorizontally(tween(300, easing = FastOutSlowInEasing)) { it / 4 } + fadeOut(tween(200)))
                    }
                },
                label = "onboardingStep",
            ) { current ->
                when (current) {
                    OnboardingStep.Intro -> IntroVideoStep(
                        onGetStarted = { step = OnboardingStep.Source },
                    )
                    OnboardingStep.Source -> ImportSourceStep(
                        onImportSpotify = onImportSpotify,
                        onContinue = onContinue,
                    )
                }
            }
        }
    }
}

@Composable
private fun IntroVideoStep(onGetStarted: () -> Unit) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val holder = remember { IntroVideoHolder() }
    var ctaReady by remember { mutableStateOf(false) }

    // Reveal the native Get Started button smoothly right as the intro video settles (~4.4s).
    LaunchedEffect(Unit) {
        delay(4400L)
        ctaReady = true
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> holder.resume()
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

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ONBOARDING_BG),
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                TextureView(ctx).apply {
                    isOpaque = true
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                            holder.start(ctx, st, R.raw.hear_get_started, this@apply) {
                                ctaReady = true
                            }
                        }

                        override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
                            holder.updateTransform(this@apply, width, height)
                        }

                        override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                            holder.release()
                            return true
                        }

                        override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                    }
                }
            },
        )

        // Subtle Skip link while the video animates.
        AnimatedVisibility(
            visible = !ctaReady,
            enter = fadeIn(tween(200)),
            exit = fadeOut(tween(200)),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(top = 12.dp, end = 16.dp),
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color.White.copy(alpha = 0.08f))
                    .clickable(role = Role.Button, onClick = onGetStarted)
                    .padding(horizontal = 14.dp, vertical = 7.dp),
            ) {
                Text(
                    text = "Skip",
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        // Real native Compose "Get Started" button aligned cleanly at the bottom.
        AnimatedVisibility(
            visible = ctaReady,
            enter = fadeIn(tween(320)) + slideInVertically(tween(360, easing = FastOutSlowInEasing)) { it / 2 },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 28.dp, vertical = 32.dp)
                .fillMaxWidth(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .clip(RoundedCornerShape(50))
                    .background(HEAR_RED)
                    .clickable(role = Role.Button, onClick = onGetStarted),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "Get Started",
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.2.sp,
                )
            }
        }
    }
}

@Composable
private fun ImportSourceStep(
    onImportSpotify: () -> Unit,
    onContinue: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ONBOARDING_BG),
    ) {
        // Subtle ambient red glow at the top matching Hear's branding.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(340.dp)
                .background(
                    Brush.radialGradient(
                        colors = listOf(HEAR_RED.copy(alpha = 0.16f), Color.Transparent),
                        center = Offset(540f, 180f),
                        radius = 640f,
                    ),
                ),
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.weight(0.55f))

            // Compact Hear emblem.
            Image(
                painter = painterResource(R.drawable.ic_launcher_foreground),
                contentDescription = "Hear",
                modifier = Modifier
                    .size(88.dp)
                    .scale(1.35f),
            )

            Spacer(Modifier.height(14.dp))

            Text(
                text = "Where are you\ncoming from?",
                color = Color.White,
                fontSize = 30.sp,
                lineHeight = 35.sp,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center,
            )

            Spacer(Modifier.height(12.dp))

            Text(
                text = "Bring your playlists and liked songs right into Hear, or jump straight in.",
                color = Color(0xFFA0A0A8),
                fontSize = 15.sp,
                lineHeight = 22.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 12.dp),
            )

            Spacer(Modifier.height(36.dp))

            // Spotify import card button.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color(0xFF161619))
                    .border(1.dp, SPOTIFY_GREEN.copy(alpha = 0.35f), RoundedCornerShape(20.dp))
                    .clickable(role = Role.Button, onClick = onImportSpotify)
                    .padding(horizontal = 18.dp, vertical = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .background(SPOTIFY_GREEN),
                    contentAlignment = Alignment.Center,
                ) {
                    SpotifyWaveIcon(modifier = Modifier.size(26.dp))
                }
                Spacer(Modifier.width(16.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Import from Spotify",
                        color = Color.White,
                        fontSize = 16.5.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "Playlists & Liked Songs",
                        color = Color(0xFF9A9AA2),
                        fontSize = 13.sp,
                    )
                }
                ChevronRightIcon(
                    color = Color.White.copy(alpha = 0.55f),
                    modifier = Modifier.size(20.dp),
                )
            }

            Spacer(Modifier.height(14.dp))

            Text(
                text = "Also supports CSV, M3U, and Apple Music XML inside Import.",
                color = Color(0xFF72727B),
                fontSize = 12.5.sp,
                textAlign = TextAlign.Center,
            )

            Spacer(Modifier.weight(1f))

            // Primary bottom button: Continue straight to Hear.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .clip(RoundedCornerShape(50))
                    .background(HEAR_RED)
                    .clickable(role = Role.Button, onClick = onContinue),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "Continue to Hear",
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.2.sp,
                )
            }

            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
private fun SpotifyWaveIcon(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val dark = Color(0xFF0A0A0A)
        val strokes = listOf(
            Triple(0.35f, 0.30f, 0.12f),
            Triple(0.54f, 0.49f, 0.10f),
            Triple(0.71f, 0.67f, 0.085f),
        )
        strokes.forEachIndexed { idx, (ySide, yMid, sw) ->
            val padX = 0.16f + idx * 0.055f
            val path = Path().apply {
                moveTo(w * padX, h * ySide)
                quadraticTo(w * 0.50f, h * (yMid - 0.11f), w * (1f - padX + 0.02f), h * (ySide + 0.03f))
            }
            drawPath(
                path = path,
                color = dark,
                style = Stroke(width = w * sw, cap = StrokeCap.Round),
            )
        }
    }
}

@Composable
private fun ChevronRightIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val path = Path().apply {
            moveTo(size.width * 0.35f, size.height * 0.20f)
            lineTo(size.width * 0.68f, size.height * 0.50f)
            lineTo(size.width * 0.35f, size.height * 0.80f)
        }
        drawPath(
            path = path,
            color = color,
            style = Stroke(width = size.width * 0.10f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

private class IntroVideoHolder {
    private var player: MediaPlayer? = null
    private var surface: Surface? = null
    private var prepared = false
    private var finished = false
    private var videoW = 720
    private var videoH = 1280

    fun start(
        context: Context,
        st: SurfaceTexture,
        rawRes: Int,
        view: TextureView,
        onFinished: () -> Unit,
    ) {
        release()
        finished = false
        val s = Surface(st)
        surface = s
        val mp = MediaPlayer()
        try {
            mp.setDataSource(context, Uri.parse("android.resource://${context.packageName}/$rawRes"))
            mp.setSurface(s)
            mp.isLooping = false
            mp.setVolume(0f, 0f)
            mp.setOnVideoSizeChangedListener { _, w, h ->
                if (w > 0 && h > 0) {
                    videoW = w
                    videoH = h
                    if (view.width > 0 && view.height > 0) updateTransform(view, view.width, view.height)
                }
            }
            mp.setOnCompletionListener {
                finished = true
                onFinished()
            }
            mp.setOnPreparedListener { ready ->
                prepared = true
                if (ready.videoWidth > 0 && ready.videoHeight > 0) {
                    videoW = ready.videoWidth
                    videoH = ready.videoHeight
                }
                if (view.width > 0 && view.height > 0) updateTransform(view, view.width, view.height)
                try { ready.start() } catch (_: Exception) {}
            }
            mp.prepareAsync()
            player = mp
        } catch (_: Exception) {
            try { mp.release() } catch (_: Exception) {}
            prepared = false
            onFinished()
        }
    }

    fun updateTransform(view: TextureView, viewW: Int, viewH: Int) {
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

    fun resume() {
        if (prepared && !finished) {
            try { player?.let { if (!it.isPlaying) it.start() } } catch (_: Exception) {}
        }
    }

    fun pause() {
        if (prepared && !finished) {
            try { player?.let { if (it.isPlaying) it.pause() } } catch (_: Exception) {}
        }
    }

    fun release() {
        prepared = false
        try { player?.release() } catch (_: Exception) {}
        player = null
        try { surface?.release() } catch (_: Exception) {}
        surface = null
    }
}
