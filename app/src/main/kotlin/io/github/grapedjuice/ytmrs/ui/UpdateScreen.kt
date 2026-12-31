package io.github.grapedjuice.ytmrs.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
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
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.update.ReleaseNotes
import io.github.grapedjuice.ytmrs.innertube.update.UpdateProblem
import io.github.grapedjuice.ytmrs.player.UpdateState
import io.github.grapedjuice.ytmrs.player.Updates
import kotlin.math.roundToInt

private val UPDATE_BG = Color(0xFF0C0C0C)
private val UPDATE_RED = Color(0xFFFF3B30)
private val UPDATE_GREEN = Color(0xFF30D158)
private val UPDATE_ERROR = Color(0xFFFF453A)

/**
 * Full-screen update experience driven by one continuous Hear logo + 3.5mm audio jack story
 * inspired by `hear_update_full.mp4` (see [UpdateAnimations.kt]):
 * - Available: muted logo + hovering jack carrying white `X.Y.Z` tag; snaps in on tap.
 * - Downloading: plugged-in jack + pulsing waveform + live bottom-to-top logo fill (`done / total`).
 * - Ready: keep the cable attached until Android replaces the app.
 * - First launch after upgrade: the ear becomes the waveform and the version changes.
 * - Installing: rotating dual-arc spinner around the Hear logo.
 * - Failed: wire breaks cleanly once with tilted white `FAILED` tag.
 * - Maybe later: headphones morph into solid white Settings gear (red ear inside) and cable winds twice.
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

    val previous by updates.previousVersion.collectAsState()
    val celebrating = previous != null && !blocked
    val version = state.update?.version
    val shouldShow = !blocked && !celebrating && version != null && version != dismissedVersion && when (state) {
        is UpdateState.Available -> true
        is UpdateState.Ready -> true
        is UpdateState.Downloading -> keepOpenForDownload
        is UpdateState.Installing -> keepOpenForDownload
        is UpdateState.Failed -> keepOpenForDownload
        else -> false
    }

    LaunchedEffect(shouldShow, celebrating) {
        onVisibilityChanged(shouldShow || celebrating)
    }

    val allow = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (!updates.needsAllowing()) updates.install()
    }
    fun startInstall() {
        keepOpenForDownload = true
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
    if (celebrating) {
        BackHandler { updates.acknowledgeUpgrade() }
        InstalledUpdateView(previous.orEmpty().ifEmpty { "Hear" }, updates.version, updates::acknowledgeUpgrade)
    }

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
internal fun InstalledUpdateView(previous: String, version: String, onFinished: () -> Unit) {
    Box(
        Modifier.fillMaxSize().background(Color(0xFF0B0B0C)).blockPointers()
            .statusBarsPadding().navigationBarsPadding()
            .clickable(role = Role.Button, onClickLabel = "Continue", onClick = onFinished),
        contentAlignment = Alignment.Center,
    ) {
        UpdateSuccessHero(previous, version, onFinished)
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
    startInLater: Boolean = false,
) {
    val context = LocalContext.current
    var confirmPause by remember(version, state is UpdateState.Ready) { mutableStateOf(false) }
    var pluggingIn by remember(version) { mutableStateOf(false) }
    var windingToSettings by remember(version, startInLater) { mutableStateOf(startInLater) }
    var lastFill by remember(version) { mutableStateOf(0f) }
    if (state is UpdateState.Downloading) {
        androidx.compose.runtime.SideEffect {
            lastFill = if (state.total > 0) (state.done.toFloat() / state.total).coerceIn(0f, 1f) else 0f
        }
    }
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

            // Continuous Hear logo + audio jack story animation.
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    windingToSettings -> LaterWindToSettingsHero(
                        version = version,
                        onFinished = if (startInLater) null else onDismiss,
                    )
                    state is UpdateState.Downloading -> DownloadingJackHero(
                        version = version,
                        progress = if (state.total > 0L) (state.done.toFloat() / state.total.toFloat()).coerceIn(0f, 1f) else 0f,
                    )
                    state is UpdateState.Ready -> VerifiedJackHero(version)
                    state is UpdateState.Installing -> InstallingSpinnerHero()
                    state is UpdateState.Failed -> FailedBrokenJackHero(version, lastFill)
                    else -> AvailableJackHero(
                        version = version,
                        pluggingIn = pluggingIn,
                        onPlugFinished = {
                            pluggingIn = false
                            onDownload()
                        },
                    )
                }
            }

            // Bottom details, real-time progress bar, and one button per distinct action.
            AnimatedVisibility(
                visible = !windingToSettings,
                enter = fadeIn(tween(180)),
                exit = fadeOut(tween(180)),
            ) {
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
                                    .background(UPDATE_RED)
                                    .clickable(role = Role.Button) {
                                        if (isPlaying && !confirmPause) confirmPause = true else onInstall()
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = if (confirmPause) "Pause & install" else "Install now",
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
                                    .clickable(role = Role.Button) { windingToSettings = true },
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
                                    .clickable(enabled = !pluggingIn, role = Role.Button) {
                                        pluggingIn = true
                                    },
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
                                    .clickable(enabled = !pluggingIn, role = Role.Button) {
                                        windingToSettings = true
                                    },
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
                                    .clickable(enabled = !pluggingIn, role = Role.Button, onClick = onSkip)
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
            }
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
