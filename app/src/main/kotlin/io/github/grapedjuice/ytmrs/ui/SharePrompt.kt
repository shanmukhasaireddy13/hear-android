package io.github.grapedjuice.ytmrs.ui

import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import kotlinx.coroutines.delay
import kotlin.random.Random

private const val RELEASE_URL = "https://github.com/shanmukhasaireddy13/hear-android/releases/latest"

private data class SharePromptCopy(val title: String, val body: String, val shareText: String)

private val SHARE_PROMPTS = listOf(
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
 * Occasional, lighthearted prompt inviting happy listeners to share Hear with friends.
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
        enter = fadeIn(tween(220)),
        exit = fadeOut(tween(180)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.62f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = dismissLater,
                ),
            contentAlignment = Alignment.Center,
        ) {
            AnimatedVisibility(
                visible = visible,
                enter = scaleIn(tween(260, easing = FastOutSlowInEasing), initialScale = 0.92f) + fadeIn(tween(220)),
                exit = scaleOut(tween(180), targetScale = 0.94f) + fadeOut(tween(150)),
            ) {
                Box(
                    modifier = Modifier
                        .padding(horizontal = 24.dp)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(28.dp))
                        .background(Color(0xFF141418))
                        .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(28.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {},
                        ),
                ) {
                    // Subtle red ambient wash at the top matching Hear's branding.
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp)
                            .background(
                                Brush.radialGradient(
                                    colors = listOf(Color(0xFFFF3B30).copy(alpha = 0.22f), Color.Transparent),
                                    center = Offset(320f, 0f),
                                    radius = 420f,
                                ),
                            ),
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 26.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Image(
                            painter = painterResource(R.drawable.ic_launcher_foreground),
                            contentDescription = "Hear",
                            modifier = Modifier
                                .size(64.dp)
                                .scale(1.35f),
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = copy.title,
                            color = Color.White,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.ExtraBold,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = copy.body,
                            color = Color(0xFFB4B4BC),
                            fontSize = 14.5.sp,
                            lineHeight = 21.sp,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(22.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .clip(RoundedCornerShape(50))
                                .background(Color(0xFFFF3B30))
                                .clickable(role = Role.Button) {
                                    SharePromptPrefs.neverAsk(context)
                                    visible = false
                                    openShareSheet(context, copy.shareText)
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "Share Hear",
                                color = Color.White,
                                fontSize = 15.5.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp)
                                .clip(RoundedCornerShape(50))
                                .background(Color.White.copy(alpha = 0.08f))
                                .clickable(role = Role.Button, onClick = dismissLater),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "Maybe later",
                                color = Color.White,
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "Don't ask again",
                            color = Color(0xFF7A7A84),
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .clickable(role = Role.Button) {
                                    SharePromptPrefs.neverAsk(context)
                                    visible = false
                                }
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }
    }
}
