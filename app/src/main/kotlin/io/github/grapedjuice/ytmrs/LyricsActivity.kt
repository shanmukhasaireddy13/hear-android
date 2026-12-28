package io.github.grapedjuice.ytmrs

import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import io.github.grapedjuice.ytmrs.player.PlayerController
import io.github.grapedjuice.ytmrs.player.YtmServices
import io.github.grapedjuice.ytmrs.ui.AppLook
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.LyricsLandscape
import io.github.grapedjuice.ytmrs.ui.VolumeKeys

/**
 * The lyrics in full screen with the phone on its side, opened from the Lyrics screen. It is a
 * screen of its own so the rest of the app can stay upright: Back, or its button, goes there.
 */
class LyricsActivity : ComponentActivity() {
    private lateinit var player: PlayerController
    private val keys by lazy { VolumeKeys(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        lifecycle.addObserver(FastScreen(this))
        player = PlayerController(this)
        val model = AppModel.get(this)
        hideSystemBars()
        setContent {
            val state by player.state.collectAsState()
            // The lyrics are drawn only while the player answers. The colors stay while the screen is
            // left and come back to, so they ease into those of the song there is on return.
            var answered by remember { mutableStateOf(false) }
            if (state.connected) answered = true
            if (answered) AppLook(model, state) { if (state.connected) LyricsLandscape(model, player, state, onClose = ::finish) }
        }
    }

    /** A swipe from the edge shows them for a moment. */
    private fun hideSystemBars() {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun onStart() {
        super.onStart()
        player.connect()
        YtmServices.get(this).link.inFront(true)
    }

    // A computer's player in Now Playing takes the volume keys.
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean = keys.down(keyCode) || super.onKeyDown(keyCode, event)

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean = keys.up(keyCode) || super.onKeyUp(keyCode, event)

    override fun onStop() {
        YtmServices.get(this).link.inFront(false)
        player.release()
        super.onStop()
    }

    override fun finish() {
        super.finish()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, android.R.anim.fade_in, android.R.anim.fade_out)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        }
    }
}
