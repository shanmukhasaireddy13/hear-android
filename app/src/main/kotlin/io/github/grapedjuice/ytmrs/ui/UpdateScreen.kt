package io.github.grapedjuice.ytmrs.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.net.Uri
import android.text.format.Formatter
import android.view.Surface
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.update.ReleaseNotes
import io.github.grapedjuice.ytmrs.innertube.update.UpdateProblem
import io.github.grapedjuice.ytmrs.player.UpdateState
import io.github.grapedjuice.ytmrs.player.Updates
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

// Matches the rendered corner pixels (#0C0C0C) of res/raw/hear_update.mp4 so every state stays seamless.
private val UPDATE_BG = Color(0xFF0C0C0C)
private val UPDATE_RED = Color(0xFFFF3B30)
private val UPDATE_GREEN = Color(0xFF30D158)
private val UPDATE_ERROR = Color(0xFFFF453A)

/**
 * Full-screen update experience shown when a newer Hear release is available or ready to install.
 * Each state has its own distinct animation:
 * - Available: floating Hear emblem with pulsing beacon rings and bouncing download arrow.
 * - Downloading: looping `res/raw/hear_update.mp4` hero animation + live Compose progress bar.
 * - Ready: spring-drawn verified checkmark ring with celebratory radial burst.
 * - Installing: rotating dual-arc red ring around the Hear emblem.
 * - Failed: damped shake alert ring with drawn exclamation mark.
 */
@Composable
internal fun UpdateOverlayHost(
    model: AppModel,
    isPlaying: Boolean,
    blocked: Boolean,
    onVisibilityChanged: (Boolean) -> Unit = {},
) {
    val updates = model.services.updates
    val state by updates.state.collectAsState()
    var dismissedVersion by remember { mutableStateOf<String?>(null) }
    var keepOpenForDownload by remember { mutableStateOf(false) }

    val version = state.update?.version
    val shouldShow = !blocked && version != null && version != dismissedVersion && when (state) {
        is UpdateState.Available -> true
        is UpdateState.Ready -> true
        is UpdateState.Downloading -> keepOpenForDownload
        is UpdateState.Installing -> keepOpenForDownload
        is UpdateState.Failed -> keepOpenForDownload
        else -> false
    }

    LaunchedEffect(shouldShow) {
        onVisibilityChanged(shouldShow)
    }

    val allow = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (!updates.needsAllowing()) updates.install()
    }
    fun startInstall() {
        if (!updates.needsAllowing()) return updates.install()
        try {
            allow.launch(updates.allowPage())
        } catch (_: ActivityNotFoundException) {
            updates.install()
        }
    }

    val dismiss = {
        dismissedVersion = version
        keepOpenForDownload = false
    }

    DisposableEffect(shouldShow, updates) {
        if (shouldShow) updates.watching = true
        onDispose {
            if (shouldShow) updates.watching = false
        }
    }

    BackHandler(enabled = shouldShow, onBack = dismiss)

    AnimatedVisibility(
        visible = shouldShow,
        enter = fadeIn(tween(260)) + slideInVertically(tween(340, easing = FastOutSlowInEasing)) { it / 12 },
        exit = fadeOut(tween(220)) + slideOutVertically(tween(260, easing = FastOutSlowInEasing)) { it / 14 },
    ) {
        val current = state
        val update = current.update ?: return@AnimatedVisibility
        FullScreenUpdateView(
            updates = updates,
            state = current,
            isPlaying = isPlaying,
            onDownload = {
                keepOpenForDownload = true
                updates.download()
            },
            onCancel = { updates.cancelDownload() },
            onInstall = { startInstall() },
            onSkip = {
                updates.skip()
                keepOpenForDownload = false
            },
            onDismiss = dismiss,
            version = update.version,
            notes = update.notes,
        )
    }
}

@Composable
internal fun FullScreenUpdateView(
    updates: Updates,
    state: UpdateState,
    isPlaying: Boolean,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onInstall: () -> Unit,
    onSkip: () -> Unit,
    onDismiss: () -> Unit,
    version: String,
    notes: String,
) {
    val context = LocalContext.current
    var confirmPause by remember(version, state is UpdateState.Ready) { mutableStateOf(false) }
    val plainNotes = remember(notes) { ReleaseNotes.plain(notes).trim() }

    val badgeColor = when (state) {
        is UpdateState.Ready -> UPDATE_GREEN
        is UpdateState.Failed -> UPDATE_ERROR
        else -> UPDATE_RED
    }
    val badgeTextColor = when (state) {
        is UpdateState.Ready -> Color(0xFF5EE880)
        is UpdateState.Failed -> Color(0xFFFF6E66)
        else -> Color(0xFFFF6961)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(UPDATE_BG)
            .blockPointers(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Top version badge (dismiss lives once at the bottom — DESIGN.md Rule #1).
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(badgeColor.copy(alpha = 0.14f))
                        .border(1.dp, badgeColor.copy(alpha = 0.35f), RoundedCornerShape(50))
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = "v${updates.version} → v$version",
                        color = badgeTextColor,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            // State-specific hero animation.
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                when (state) {
                    is UpdateState.Downloading -> DownloadingVideoHero()
                    is UpdateState.Ready -> ReadyCheckmarkHero()
                    is UpdateState.Installing -> InstallingSpinnerHero()
                    is UpdateState.Failed -> FailedAlertHero()
                    else -> AvailableBeaconHero()
                }
            }

            // Bottom details, real-time progress bar, and one button per distinct action.
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
                    .padding(bottom = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val title = when (state) {
                    is UpdateState.Available -> "Hear $version is here"
                    is UpdateState.Downloading -> "Updating Hear…"
                    is UpdateState.Ready -> "Ready to install"
                    is UpdateState.Installing -> if (state.asked) "Confirm to install" else "Installing Hear…"
                    is UpdateState.Failed -> "Update didn't finish"
                    else -> "Hear $version"
                }
                Text(
                    text = title,
                    color = Color.White,
                    fontSize = 27.sp,
                    lineHeight = 32.sp,
                    fontWeight = FontWeight.ExtraBold,
                    textAlign = TextAlign.Center,
                )

                Spacer(Modifier.height(10.dp))

                when (state) {
                    is UpdateState.Downloading -> {
                        UpdateDownloadProgress(context = context, done = state.done, total = state.total)
                        Spacer(Modifier.height(22.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .clip(RoundedCornerShape(50))
                                .background(Color.White.copy(alpha = 0.10f))
                                .clickable(role = Role.Button, onClick = onDismiss),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "Continue in background",
                                color = Color.White,
                                fontSize = 15.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Cancel download",
                            color = Color(0xFF7A7A84),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .clickable(role = Role.Button, onClick = onCancel)
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }

                    is UpdateState.Ready -> {
                        Text(
                            text = if (confirmPause) {
                                "Music will pause while Android updates Hear."
                            } else {
                                "Downloaded and verified. Tap below to update Hear $version."
                            },
                            color = Color(0xFFB4B4BC),
                            fontSize = 14.5.sp,
                            lineHeight = 21.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 8.dp),
                        )
                        Spacer(Modifier.height(22.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(56.dp)
                                .clip(RoundedCornerShape(50))
                                .background(UPDATE_GREEN)
                                .clickable(role = Role.Button) {
                                    if (isPlaying && !confirmPause) confirmPause = true else onInstall()
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = if (confirmPause) "Pause & install" else "Install now",
                                color = Color(0xFF061A0B),
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .clip(RoundedCornerShape(50))
                                .background(Color.White.copy(alpha = 0.09f))
                                .clickable(role = Role.Button, onClick = onDismiss),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "Later",
                                color = Color.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }

                    is UpdateState.Installing -> {
                        Text(
                            text = stringResource(if (state.asked) R.string.update_confirm else R.string.update_installing),
                            color = Color(0xFFB4B4BC),
                            fontSize = 14.5.sp,
                            lineHeight = 21.sp,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(22.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(56.dp)
                                .clip(RoundedCornerShape(50))
                                .background(if (state.asked) UPDATE_RED else Color.White.copy(alpha = 0.14f))
                                .clickable(enabled = state.asked, role = Role.Button, onClick = onInstall),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(R.string.update_install),
                                color = Color.White.copy(alpha = if (state.asked) 1f else 0.6f),
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }

                    is UpdateState.Failed -> {
                        Text(
                            text = updateFailureText(context, state.problem),
                            color = Color(0xFFB4B4BC),
                            fontSize = 14.5.sp,
                            lineHeight = 21.sp,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(22.dp))
                        val canRetry = !state.problem.lasting && state.problem != UpdateProblem.Gone
                        if (canRetry) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(56.dp)
                                    .clip(RoundedCornerShape(50))
                                    .background(UPDATE_RED)
                                    .clickable(role = Role.Button, onClick = onDownload),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = stringResource(R.string.retry),
                                    color = Color.White,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            Spacer(Modifier.height(10.dp))
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .clip(RoundedCornerShape(50))
                                .background(Color.White.copy(alpha = 0.09f))
                                .clickable(role = Role.Button, onClick = onDismiss),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "Close",
                                color = Color.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }

                    else -> {
                        val sizeText = state.update?.size?.takeIf { it > 0L }?.let { Formatter.formatShortFileSize(context, it) }
                        if (plainNotes.isNotBlank()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 112.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(Color.White.copy(alpha = 0.05f))
                                    .border(1.dp, Color.White.copy(alpha = 0.07f), RoundedCornerShape(16.dp))
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                            ) {
                                Text(
                                    text = plainNotes,
                                    color = Color(0xFFB8B8C0),
                                    fontSize = 13.sp,
                                    lineHeight = 19.sp,
                                    modifier = Modifier.verticalScroll(rememberScrollState()),
                                )
                            }
                        } else {
                            Text(
                                text = if (sizeText != null) {
                                    "A new version ($sizeText) is ready to download."
                                } else {
                                    "A fresh version of Hear is ready to download."
                                },
                                color = Color(0xFFB4B4BC),
                                fontSize = 14.5.sp,
                                lineHeight = 21.sp,
                                textAlign = TextAlign.Center,
                            )
                        }
                        Spacer(Modifier.height(22.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(56.dp)
                                .clip(RoundedCornerShape(50))
                                .background(UPDATE_RED)
                                .clickable(role = Role.Button, onClick = onDownload),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = if (sizeText != null) "Update now · $sizeText" else "Update now",
                                color = Color.White,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .clip(RoundedCornerShape(50))
                                .background(Color.White.copy(alpha = 0.09f))
                                .clickable(role = Role.Button, onClick = onDismiss),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "Maybe later",
                                color = Color.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.skip_version),
                            color = Color(0xFF7A7A84),
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .clickable(role = Role.Button, onClick = onSkip)
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Available state: floating Hear emblem with two expanding radar beacon rings
 * and a softly bouncing download arrow badge below.
 */
@Composable
private fun AvailableBeaconHero() {
    val inf = rememberInfiniteTransition(label = "availableBeacon")
    val ring1 by inf.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2400, easing = FastOutSlowInEasing), RepeatMode.Restart),
        label = "ring1",
    )
    val ring2 by inf.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            tween(2400, easing = FastOutSlowInEasing),
            RepeatMode.Restart,
            initialStartOffset = androidx.compose.animation.core.StartOffset(1200),
        ),
        label = "ring2",
    )
    val floatY by inf.animateFloat(
        initialValue = -7f,
        targetValue = 7f,
        animationSpec = infiniteRepeatable(tween(2000, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "floatY",
    )
    val arrowBounce by inf.animateFloat(
        initialValue = -3f,
        targetValue = 4f,
        animationSpec = infiniteRepeatable(tween(820, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "arrowBounce",
    )

    Box(
        modifier = Modifier.size(300.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val maxR = size.minDimension * 0.48f
            val baseR = size.minDimension * 0.24f

            // Ambient red halo glow.
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(UPDATE_RED.copy(alpha = 0.22f), Color.Transparent),
                    center = center,
                    radius = maxR * 0.9f,
                ),
                radius = maxR * 0.9f,
                center = center,
            )

            // Expanding beacon rings.
            listOf(ring1, ring2).forEach { p ->
                val radius = baseR + (maxR - baseR) * p
                val alpha = (1f - p) * 0.55f
                drawCircle(
                    color = UPDATE_RED.copy(alpha = alpha),
                    radius = radius,
                    center = center,
                    style = Stroke(width = (3.5f - p * 2f).dp.toPx()),
                )
            }

            // Crisp static inner ring holding the Hear emblem.
            drawCircle(
                color = Color(0xFF1A1414),
                radius = baseR,
                center = center,
            )
            drawCircle(
                color = UPDATE_RED.copy(alpha = 0.45f),
                radius = baseR,
                center = center,
                style = Stroke(width = 2.dp.toPx()),
            )
        }

        // Floating Hear logo centered inside the beacon.
        Image(
            painter = painterResource(R.drawable.ic_launcher_foreground),
            contentDescription = "Hear",
            modifier = Modifier
                .size(96.dp)
                .offset(y = floatY.dp)
                .scale(1.38f),
        )

        // Bouncing download-arrow badge anchored to the lower edge of the inner ring.
        Box(
            modifier = Modifier
                .offset(y = (76f + arrowBounce).dp)
                .size(38.dp)
                .clip(CircleShape)
                .background(UPDATE_RED)
                .border(3.dp, UPDATE_BG, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.size(18.dp)) {
                val w = size.width
                val h = size.height
                val stroke = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                drawLine(Color.White, Offset(w / 2f, h * 0.16f), Offset(w / 2f, h * 0.78f), stroke.width, StrokeCap.Round)
                val chevron = Path().apply {
                    moveTo(w * 0.22f, h * 0.52f)
                    lineTo(w / 2f, h * 0.80f)
                    lineTo(w * 0.78f, h * 0.52f)
                }
                drawPath(chevron, Color.White, style = stroke)
            }
        }
    }
}

/**
 * Downloading state: full edge-to-edge looping `res/raw/hear_update.mp4` hero animation
 * (audio jack plugs in, equalizer pulses, headphones fill red).
 */
@Composable
private fun DownloadingVideoHero() {
    val lifecycleOwner = LocalLifecycleOwner.current
    val holder = remember { UpdateVideoHolder() }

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
            .fillMaxWidth()
            .aspectRatio(1f),
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                TextureView(ctx).apply {
                    isOpaque = true
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                            holder.start(ctx, st, R.raw.hear_update, this@apply)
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
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(40.dp)
                .background(Brush.verticalGradient(listOf(UPDATE_BG, Color.Transparent))),
        )
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(44.dp)
                .background(Brush.verticalGradient(listOf(Color.Transparent, UPDATE_BG))),
        )
    }
}

/**
 * Ready state: emerald circle draws itself, pops gently with a spring, draws a crisp
 * checkmark, and fires a clean radial confetti/particle burst around the ring.
 */
@Composable
private fun ReadyCheckmarkHero() {
    val ringDraw = remember { Animatable(0f) }
    val popScale = remember { Animatable(0.76f) }
    val checkDraw = remember { Animatable(0f) }
    val burst = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        ringDraw.animateTo(1f, tween(520, easing = FastOutSlowInEasing))
        popScale.animateTo(1f, spring(dampingRatio = 0.52f, stiffness = Spring.StiffnessMediumLow))
    }
    LaunchedEffect(Unit) {
        delay(280L)
        checkDraw.animateTo(1f, tween(380, easing = FastOutSlowInEasing))
    }
    LaunchedEffect(Unit) {
        delay(340L)
        burst.animateTo(1f, tween(850, easing = FastOutSlowInEasing))
    }

    val inf = rememberInfiniteTransition(label = "readyGlow")
    val glowPulse by inf.animateFloat(
        initialValue = 0.16f,
        targetValue = 0.30f,
        animationSpec = infiniteRepeatable(tween(1900, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "glowPulse",
    )

    Box(
        modifier = Modifier.size(280.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = popScale.value
                    scaleY = popScale.value
                },
        ) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val circleR = size.minDimension * 0.27f

            // Soft breathing green halo.
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(UPDATE_GREEN.copy(alpha = glowPulse), Color.Transparent),
                    center = center,
                    radius = size.minDimension * 0.49f,
                ),
                radius = size.minDimension * 0.49f,
                center = center,
            )

            // Radial celebratory burst dots expanding and fading once verified.
            val b = burst.value
            if (b > 0f && b < 1f) {
                val count = 12
                val dotAlpha = (1f - b).coerceIn(0f, 1f)
                for (i in 0 until count) {
                    val angle = (i * 360f / count) * (PI / 180.0)
                    val dist = circleR * 1.08f + circleR * 0.68f * b
                    val dotR = (4.5f - b * 2.5f).dp.toPx()
                    val pos = Offset(
                        center.x + (cos(angle) * dist).toFloat(),
                        center.y + (sin(angle) * dist).toFloat(),
                    )
                    val dotColor = if (i % 2 == 0) UPDATE_GREEN else Color(0xFF9BFFB3)
                    drawCircle(dotColor.copy(alpha = dotAlpha), radius = dotR, center = pos)
                }
            }

            // Soft translucent green disc behind checkmark.
            drawCircle(
                color = UPDATE_GREEN.copy(alpha = 0.14f * ringDraw.value),
                radius = circleR,
                center = center,
            )

            // Drawn outer stroke ring.
            drawArc(
                color = UPDATE_GREEN,
                startAngle = -90f,
                sweepAngle = 360f * ringDraw.value,
                useCenter = false,
                topLeft = Offset(center.x - circleR, center.y - circleR),
                size = Size(circleR * 2f, circleR * 2f),
                style = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round),
            )

            // Animated checkmark drawn in two smooth segments.
            val c = checkDraw.value
            if (c > 0f) {
                val p1 = Offset(center.x - circleR * 0.36f, center.y + circleR * 0.02f)
                val p2 = Offset(center.x - circleR * 0.08f, center.y + circleR * 0.30f)
                val p3 = Offset(center.x + circleR * 0.40f, center.y - circleR * 0.24f)
                val path = Path().apply {
                    moveTo(p1.x, p1.y)
                    val seg1 = (c / 0.42f).coerceIn(0f, 1f)
                    lineTo(p1.x + (p2.x - p1.x) * seg1, p1.y + (p2.y - p1.y) * seg1)
                    if (c > 0.42f) {
                        val seg2 = ((c - 0.42f) / 0.58f).coerceIn(0f, 1f)
                        lineTo(p2.x + (p3.x - p2.x) * seg2, p2.y + (p3.y - p2.y) * seg2)
                    }
                }
                drawPath(
                    path = path,
                    color = UPDATE_GREEN,
                    style = Stroke(width = 7.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }
        }
    }
}

/**
 * Installing state: Hear emblem encircled by a sleek rotating dual-arc spinner.
 */
@Composable
private fun InstallingSpinnerHero() {
    val inf = rememberInfiniteTransition(label = "installingSpin")
    val angle by inf.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1300, easing = LinearEasing), RepeatMode.Restart),
        label = "angle",
    )

    Box(
        modifier = Modifier.size(260.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val r = size.minDimension * 0.30f
            drawCircle(
                color = Color.White.copy(alpha = 0.08f),
                radius = r,
                center = center,
                style = Stroke(width = 4.dp.toPx()),
            )
            rotate(angle, pivot = center) {
                drawArc(
                    color = UPDATE_RED,
                    startAngle = 0f,
                    sweepAngle = 100f,
                    useCenter = false,
                    topLeft = Offset(center.x - r, center.y - r),
                    size = Size(r * 2f, r * 2f),
                    style = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round),
                )
                drawArc(
                    color = Color(0xFFFF6961).copy(alpha = 0.5f),
                    startAngle = 180f,
                    sweepAngle = 70f,
                    useCenter = false,
                    topLeft = Offset(center.x - r, center.y - r),
                    size = Size(r * 2f, r * 2f),
                    style = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round),
                )
            }
        }
        Image(
            painter = painterResource(R.drawable.ic_launcher_foreground),
            contentDescription = "Hear",
            modifier = Modifier
                .size(88.dp)
                .scale(1.35f),
        )
    }
}

/**
 * Failed state: damped horizontal shake on entry with a pulsing broken red ring
 * and a drawn exclamation mark.
 */
@Composable
private fun FailedAlertHero() {
    val shakeX = remember { Animatable(0f) }
    val ringFade = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        ringFade.animateTo(1f, tween(320))
    }
    LaunchedEffect(Unit) {
        listOf(14f, -12f, 8f, -5f, 2f, 0f).forEach { target ->
            shakeX.animateTo(target, tween(65, easing = FastOutSlowInEasing))
        }
    }

    val inf = rememberInfiniteTransition(label = "failedPulse")
    val pulseAlpha by inf.animateFloat(
        initialValue = 0.10f,
        targetValue = 0.22f,
        animationSpec = infiniteRepeatable(tween(1800, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "pulseAlpha",
    )

    Box(
        modifier = Modifier
            .size(280.dp)
            .offset(x = shakeX.value.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val circleR = size.minDimension * 0.27f

            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(UPDATE_ERROR.copy(alpha = pulseAlpha), Color.Transparent),
                    center = center,
                    radius = size.minDimension * 0.46f,
                ),
                radius = size.minDimension * 0.46f,
                center = center,
            )

            drawCircle(
                color = UPDATE_ERROR.copy(alpha = 0.12f * ringFade.value),
                radius = circleR,
                center = center,
            )

            // Broken 3-segment ring to signal an interrupted transfer.
            val topLeft = Offset(center.x - circleR, center.y - circleR)
            val arcSize = Size(circleR * 2f, circleR * 2f)
            val ringStroke = Stroke(width = 5.5.dp.toPx(), cap = StrokeCap.Round)
            listOf(-75f to 105f, 50f to 105f, 175f to 90f).forEach { (start, sweep) ->
                drawArc(
                    color = UPDATE_ERROR.copy(alpha = 0.90f * ringFade.value),
                    startAngle = start,
                    sweepAngle = sweep,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = ringStroke,
                )
            }

            // Crisp exclamation mark.
            drawLine(
                color = UPDATE_ERROR,
                start = Offset(center.x, center.y - circleR * 0.40f),
                end = Offset(center.x, center.y + circleR * 0.10f),
                strokeWidth = 7.dp.toPx(),
                cap = StrokeCap.Round,
            )
            drawCircle(
                color = UPDATE_ERROR,
                radius = 4.6.dp.toPx(),
                center = Offset(center.x, center.y + circleR * 0.36f),
            )
        }
    }
}

@Composable
private fun UpdateDownloadProgress(context: Context, done: Long, total: Long) {
    val hasTotal = total > 0L
    val rawFraction = if (hasTotal) (done.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
    val smoothFraction by animateFloatAsState(
        targetValue = rawFraction,
        animationSpec = tween(180, easing = FastOutSlowInEasing),
        label = "updateProgress",
    )
    val label = stringResource(R.string.update_progress)
    val doneText = Formatter.formatShortFileSize(context, done)
    val statusLine = if (hasTotal) {
        "$doneText of ${Formatter.formatShortFileSize(context, total)}"
    } else {
        "$doneText downloaded"
    }
    val percentText = if (hasTotal) "${(smoothFraction * 100f).roundToInt()}%" else "…"

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = statusLine,
                color = Color(0xFFB4B4BC),
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = percentText,
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        Spacer(Modifier.height(10.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(50))
                .background(Color.White.copy(alpha = 0.12f))
                .semantics {
                    contentDescription = label
                    if (hasTotal) progressBarRangeInfo = ProgressBarRangeInfo(smoothFraction, 0f..1f)
                },
        ) {
            if (hasTotal) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(smoothFraction.coerceAtLeast(0.02f))
                        .height(8.dp)
                        .clip(RoundedCornerShape(50))
                        .background(
                            Brush.horizontalGradient(
                                listOf(Color(0xFFFF3B30), Color(0xFFFF6961)),
                            ),
                        ),
                )
            } else {
                val pulse = rememberInfiniteTransition(label = "updateIndeterminate")
                val shift by pulse.animateFloat(
                    initialValue = 0.15f,
                    targetValue = 0.7f,
                    animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Reverse),
                    label = "shift",
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth(shift)
                        .height(8.dp)
                        .clip(RoundedCornerShape(50))
                        .background(UPDATE_RED),
                )
            }
        }
    }
}

private fun updateFailureText(context: Context, problem: UpdateProblem): String = context.getString(
    when (problem) {
        UpdateProblem.Offline -> R.string.update_problem_offline
        UpdateProblem.Check -> R.string.update_failed
        UpdateProblem.Download -> R.string.update_problem_download
        UpdateProblem.Gone -> R.string.update_problem_gone
        UpdateProblem.Elsewhere -> R.string.update_problem_elsewhere
        UpdateProblem.Space -> R.string.update_problem_space
        UpdateProblem.NoChecksum -> R.string.update_problem_no_checksum
        UpdateProblem.Checksum -> R.string.update_problem_checksum
        UpdateProblem.Damaged -> R.string.update_problem_damaged
        UpdateProblem.OtherApp -> R.string.update_problem_other_app
        UpdateProblem.OtherKey -> R.string.update_problem_other_key
        UpdateProblem.NotNewer -> R.string.update_problem_not_newer
        UpdateProblem.Incompatible -> R.string.update_problem_incompatible
        UpdateProblem.Blocked -> R.string.update_problem_blocked
        UpdateProblem.Install -> R.string.update_problem_install
    },
)

private class UpdateVideoHolder {
    private var player: MediaPlayer? = null
    private var surface: Surface? = null
    private var prepared = false
    private var videoW = 720
    private var videoH = 720

    fun start(
        context: Context,
        st: SurfaceTexture,
        rawRes: Int,
        view: TextureView,
    ) {
        release()
        val s = Surface(st)
        surface = s
        val mp = MediaPlayer()
        try {
            mp.setDataSource(context, Uri.parse("android.resource://${context.packageName}/$rawRes"))
            mp.setSurface(s)
            mp.isLooping = true
            mp.setVolume(0f, 0f)
            mp.setOnVideoSizeChangedListener { _, w, h ->
                if (w > 0 && h > 0) {
                    videoW = w
                    videoH = h
                    if (view.width > 0 && view.height > 0) updateTransform(view, view.width, view.height)
                }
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
        if (prepared) {
            try { player?.let { if (!it.isPlaying) it.start() } } catch (_: Exception) {}
        }
    }

    fun pause() {
        if (prepared) {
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
