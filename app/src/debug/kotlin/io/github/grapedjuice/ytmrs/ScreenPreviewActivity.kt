package io.github.grapedjuice.ytmrs

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import io.github.grapedjuice.ytmrs.innertube.update.Update
import io.github.grapedjuice.ytmrs.innertube.update.UpdateProblem
import io.github.grapedjuice.ytmrs.player.UpdateState
import io.github.grapedjuice.ytmrs.player.Updates
import io.github.grapedjuice.ytmrs.ui.FullScreenShareView
import io.github.grapedjuice.ytmrs.ui.FullScreenUpdateView
import io.github.grapedjuice.ytmrs.ui.InstalledUpdateView
import io.github.grapedjuice.ytmrs.ui.GetStartedOverlay
import io.github.grapedjuice.ytmrs.ui.OfflinePullBanner
import io.github.grapedjuice.ytmrs.ui.SHARE_PROMPTS
import kotlinx.coroutines.delay

/**
 * Debug builds only: previews full-screen Hear views directly from `adb` with sample state
 * so animations, video edges, and button layouts can be inspected on a real phone without
 * touching the production app's data or waiting for triggers.
 *
 * ```
 * adb shell am start -n app.hear.music.dev/io.github.grapedjuice.ytmrs.ScreenPreviewActivity --es screen update_available
 * adb shell am start -n app.hear.music.dev/io.github.grapedjuice.ytmrs.ScreenPreviewActivity --es screen update_downloading --ei progress 64
 * adb shell am start -n app.hear.music.dev/io.github.grapedjuice.ytmrs.ScreenPreviewActivity --es screen update_downloading --ez simulate true
 * adb shell am start -n app.hear.music.dev/io.github.grapedjuice.ytmrs.ScreenPreviewActivity --es screen update_ready
 * adb shell am start -n app.hear.music.dev/io.github.grapedjuice.ytmrs.ScreenPreviewActivity --es screen update_failed
 * adb shell am start -n app.hear.music.dev/io.github.grapedjuice.ytmrs.ScreenPreviewActivity --es screen share_prompt [--ei copy 0]
 * adb shell am start -n app.hear.music.dev/io.github.grapedjuice.ytmrs.ScreenPreviewActivity --es screen get_started
 * adb shell am start -n app.hear.music.dev/io.github.grapedjuice.ytmrs.ScreenPreviewActivity --es screen offline_banner
 * ```
 */
class ScreenPreviewActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        // Keep this preview visible during capture without changing the phone timeout.
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.decorView.postDelayed({
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }, 30_000L)

        val screen = intent.getStringExtra("screen") ?: "update_available"
        val initialProgress = intent.getIntExtra("progress", 64).coerceIn(0, 100)
        val simulate = intent.getBooleanExtra("simulate", false)
        val copyIndex = intent.getIntExtra("copy", 0).coerceIn(0, SHARE_PROMPTS.lastIndex)

        val sampleUpdate = Update(
            version = "0.0.4",
            url = "https://example.invalid/hear-0.0.4.apk",
            size = 7_518_770L,
            notes = "• Full-screen UpdateScreen with looping animation\n• Animated covers & Smart downloads\n• Shuffle the whole playlist",
        )

        setContent {
            val updates = remember { Updates.get(applicationContext) }
            when (screen) {
                "share_prompt" -> FullScreenShareView(
                    copy = SHARE_PROMPTS[copyIndex],
                    onShare = { finish() },
                    onLater = { finish() },
                    onNever = { finish() },
                )

                "get_started" -> GetStartedOverlay(
                    visible = true,
                    onContinue = { finish() },
                    onImportSpotify = { finish() },
                )

                "update_success" -> InstalledUpdateView("0.0.3", sampleUpdate.version) { finish() }
                "offline_banner" -> Box(Modifier.fillMaxSize().background(Color(0xFF0A0A0A))) {
                    OfflinePullBanner(offline = true, isPlaying = true)
                }

                else -> {
                    var pct by remember { mutableIntStateOf(initialProgress) }
                    var mode by remember { mutableStateOf(if (simulate && screen == "update_failed") "update_downloading" else screen) }

                    LaunchedEffect(simulate, mode) {
                        if (simulate && mode == "update_downloading") {
                            pct = 0
                            while (pct < 100) {
                                delay(70L)
                                pct = (pct + 2).coerceAtMost(100)
                                if (screen == "update_failed" && pct >= initialProgress) {
                                    mode = "update_failed"
                                    return@LaunchedEffect
                                }
                            }
                            delay(300L)
                            mode = "update_ready"
                        }
                    }

                    val previewState: UpdateState = when (mode) {
                        "update_downloading" -> UpdateState.Downloading(
                            update = sampleUpdate,
                            done = (sampleUpdate.size * pct) / 100L,
                            total = sampleUpdate.size,
                        )
                        "update_ready" -> UpdateState.Ready(sampleUpdate)
                        "update_installing" -> UpdateState.Installing(sampleUpdate, asked = true)
                        "update_failed" -> UpdateState.Failed(UpdateProblem.Download, sampleUpdate)
                        else -> UpdateState.Available(sampleUpdate)
                    }

                    FullScreenUpdateView(
                        updates = updates,
                        state = previewState,
                        isPlaying = false,
                        onDownload = {
                            pct = 0
                            mode = "update_downloading"
                        },
                        onCancel = { mode = "update_available" },
                        onInstall = { mode = "update_installing" },
                        onSkip = { finish() },
                        onDismiss = { finish() },
                        version = sampleUpdate.version,
                        notes = sampleUpdate.notes,
                        startInLater = screen == "update_later",
                    )
                }
            }
        }
    }
}
