package io.github.grapedjuice.ytmrs.ui

import android.content.Context
import android.content.Intent
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.net.Uri
import android.view.Surface
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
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
import kotlin.random.Random

private const val RELEASE_URL = "https://github.com/shanmukhasaireddy13/hear-android/releases/latest"

// Matches the corner pixels (#0B0B08) of res/raw/hear_share_graph.mp4 so the video melts into the screen.
private val SHARE_BG = Color(0xFF0B0B08)
private val SHARE_RED = Color(0xFFFF3B30)

internal data class SharePromptCopy(val title: String, val body: String, val shareText: String)

internal val SHARE_PROMPTS = listOf(
    SharePromptCopy(
        title = "Keeping this secret?",
        body = "Free music, zero ads, and you're hiding it from your friends? A little rude.",
        shareText = "I stopped listening to music ads — try Hear (free, ad-free Android music player): $RELEASE_URL",
    ),
    SharePromptCopy(
        title = "Save a friend today",
        body = "Someone in your group chat is still staring at a 30-second skip timer. Be the hero.",
        shareText = "Skip the ads forever. Try Hear on Android: $RELEASE_URL",
    ),
    SharePromptCopy(
        title = "Vibing on Hear?",
        body = "Good music hits harder when your friends stop paying just to press the Next button.",
        shareText = "Found a super clean free music app with no ads — Hear: $RELEASE_URL",
    ),
    SharePromptCopy(
        title = "Pass the headphones",
        body = "If Hear made your day better, let one friend in on the secret.",
        shareText = "Check out Hear — fast, ad-free music on Android: $RELEASE_URL",
    ),
    SharePromptCopy(
        title = "Zero ads club",
        body = "Membership is free. Your only job is telling one friend who still suffers through ads.",
        shareText = "Join the zero-ads club with Hear on Android: $RELEASE_URL",
    ),
    SharePromptCopy(
        title = "Quick favor?",
        body = "We don't run ads and we won't ask for money — just share Hear if you're enjoying it.",
        shareText = "I'm using Hear for ad-free music on Android. Download it here: $RELEASE_URL",
    ),
)

/**
 * Tracks gentle engagement rules for the "Share Hear" prompt so it only appears
 * occasionally after the listener has genuinely used the app, and never nags.
 */
internal object SharePromptPrefs {
    private const val PREFS = "hear_share_prompt"
    private const val KEY_OPENS = "opens"
    private const val KEY_SONGS = "songs_played"
    private const val KEY_LAST_SONG = "last_song_id"
    private const val KEY_SNOOZE_UNTIL = "snooze_until"
    private const val KEY_NEVER = "never_ask"
    private const val KEY_LAST_COPY = "last_copy_idx"

    private const val MIN_OPENS = 3
    private const val MIN_SONGS = 5
    private const val SHOW_CHANCE = 0.35f
    private const val SNOOZE_MS = 14L * 24L * 60L * 60L * 1000L

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun recordOpen(context: Context) {
        val p = prefs(context)
        p.edit().putInt(KEY_OPENS, p.getInt(KEY_OPENS, 0) + 1).apply()
    }

    fun recordSong(context: Context, mediaId: String) {
        val p = prefs(context)
        if (mediaId.isBlank() || p.getString(KEY_LAST_SONG, null) == mediaId) return
        p.edit()
            .putString(KEY_LAST_SONG, mediaId)
            .putInt(KEY_SONGS, p.getInt(KEY_SONGS, 0) + 1)
            .apply()
    }

    fun shouldShowThisSession(context: Context, nowMs: Long = System.currentTimeMillis()): Boolean {
        val p = prefs(context)
        if (p.getBoolean(KEY_NEVER, false)) return false
        if (nowMs < p.getLong(KEY_SNOOZE_UNTIL, 0L)) return false
        if (p.getInt(KEY_OPENS, 0) < MIN_OPENS) return false
        if (p.getInt(KEY_SONGS, 0) < MIN_SONGS) return false
        return Random.nextFloat() < SHOW_CHANCE
    }

    fun nextCopyIndex(context: Context): Int {
        val p = prefs(context)
        val last = p.getInt(KEY_LAST_COPY, -1)
        val choices = SHARE_PROMPTS.indices.filterNot { it == last }
        val picked = choices[Random.nextInt(choices.size)]
        p.edit().putInt(KEY_LAST_COPY, picked).apply()
        return picked
    }

    fun snooze(context: Context, nowMs: Long = System.currentTimeMillis()) {
        prefs(context).edit().putLong(KEY_SNOOZE_UNTIL, nowMs + SNOOZE_MS).apply()
    }

    fun neverAsk(context: Context) {
        prefs(context).edit().putBoolean(KEY_NEVER, true).apply()
    }
}

private fun openShareSheet(context: Context, message: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, "Hear — Ad-free music on Android")
        putExtra(Intent.EXTRA_TEXT, message)
    }
    val chooser = Intent.createChooser(send, "Share Hear").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(chooser)
    } catch (_: Exception) {
    }
}

/**
 * Occasional full-screen prompt with the looping Hear share-graph animation,
 * inviting happy listeners to spread Hear to friends.
 */
@Composable
internal fun SharePromptHost(
    model: AppModel,
    mediaId: String?,
    isPlaying: Boolean,
    blocked: Boolean,
) {
    val context = LocalContext.current
    var visible by remember { mutableStateOf(false) }
    var checkedThisSession by remember { mutableStateOf(false) }
    var copy by remember { mutableStateOf(SHARE_PROMPTS[0]) }

    // Count distinct app launches once per AppScreen composition.
    LaunchedEffect(Unit) {
        SharePromptPrefs.recordOpen(context)
    }

    // Count distinct songs the user actually starts playing.
    LaunchedEffect(mediaId, isPlaying) {
        if (isPlaying && !mediaId.isNullOrBlank()) {
            SharePromptPrefs.recordSong(context, mediaId)
        }
    }

    // Check once per session after a calm 8-second settle, only when online and unobscured.
    LaunchedEffect(blocked) {
        if (checkedThisSession || blocked) return@LaunchedEffect
        delay(8_000L)
        if (checkedThisSession || blocked || !model.services.online.value) return@LaunchedEffect
        checkedThisSession = true
        if (SharePromptPrefs.shouldShowThisSession(context)) {
            copy = SHARE_PROMPTS[SharePromptPrefs.nextCopyIndex(context)]
            visible = true
        }
    }

    val dismissLater = {
        SharePromptPrefs.snooze(context)
        visible = false
    }

    BackHandler(enabled = visible, onBack = dismissLater)

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(260)) + slideInVertically(tween(340, easing = FastOutSlowInEasing)) { it / 12 },
        exit = fadeOut(tween(220)) + slideOutVertically(tween(260, easing = FastOutSlowInEasing)) { it / 14 },
    ) {
        FullScreenShareView(
            copy = copy,
            onShare = {
                SharePromptPrefs.neverAsk(context)
                visible = false
                openShareSheet(context, copy.shareText)
            },
            onLater = dismissLater,
            onNever = {
                SharePromptPrefs.neverAsk(context)
                visible = false
            },
        )
    }
}

@Composable
internal fun FullScreenShareView(
    copy: SharePromptCopy,
    onShare: () -> Unit,
    onLater: () -> Unit,
    onNever: () -> Unit,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val holder = remember { LoopingVideoHolder() }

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
            .background(SHARE_BG)
            .blockPointers(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Top bar with subtle dismiss pill.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp, end = 18.dp, start = 18.dp),
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .clip(RoundedCornerShape(50))
                        .background(Color.White.copy(alpha = 0.09f))
                        .clickable(role = Role.Button, onClick = onLater)
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                ) {
                    Text(
                        text = "Not now",
                        color = Color.White.copy(alpha = 0.78f),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }

            // Looping network-graph hero animation blended seamlessly into SHARE_BG.
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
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
                                        holder.start(ctx, st, R.raw.hear_share_graph, this@apply)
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
                    // Soft top/bottom edge fades so the square video melts cleanly into the full screen.
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .height(52.dp)
                            .background(Brush.verticalGradient(listOf(SHARE_BG, Color.Transparent))),
                    )
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(64.dp)
                            .background(Brush.verticalGradient(listOf(Color.Transparent, SHARE_BG))),
                    )
                }
            }

            // Bottom copy + action buttons anchored cleanly at the bottom edge.
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
                    .padding(bottom = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = copy.title,
                    color = Color.White,
                    fontSize = 28.sp,
                    lineHeight = 33.sp,
                    fontWeight = FontWeight.ExtraBold,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = copy.body,
                    color = Color(0xFFB4B4BC),
                    fontSize = 15.sp,
                    lineHeight = 22.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
                Spacer(Modifier.height(24.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .clip(RoundedCornerShape(50))
                        .background(SHARE_RED)
                        .clickable(role = Role.Button, onClick = onShare),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Share Hear",
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.2.sp,
                    )
                }
                Spacer(Modifier.height(10.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color.White.copy(alpha = 0.09f))
                        .clickable(role = Role.Button, onClick = onLater),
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
                    text = "Don't ask again",
                    color = Color(0xFF7A7A84),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable(role = Role.Button, onClick = onNever)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }
    }
}

private class LoopingVideoHolder {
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
