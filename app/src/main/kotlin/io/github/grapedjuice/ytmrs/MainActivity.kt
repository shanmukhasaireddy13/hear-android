package io.github.grapedjuice.ytmrs

import android.Manifest
import android.app.SearchManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.StrictMode
import android.provider.MediaStore
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.github.grapedjuice.ytmrs.jam.JamCodes
import io.github.grapedjuice.ytmrs.player.PlayerController
import io.github.grapedjuice.ytmrs.player.Updates
import io.github.grapedjuice.ytmrs.player.YtmServices
import io.github.grapedjuice.ytmrs.player.releases.Releases
import io.github.grapedjuice.ytmrs.ui.AppLinks
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.AppScreen
import io.github.grapedjuice.ytmrs.ui.Shortcut
import io.github.grapedjuice.ytmrs.ui.VolumeKeys
import io.github.grapedjuice.ytmrs.ui.recognize.RECOGNIZE_ACTION
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private lateinit var player: PlayerController
    private val keys by lazy { VolumeKeys(this) }

    /** This activity was started by an intent not acted on before (see [AppLinks.fresh]). */
    private var freshLaunch = false

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Debug builds log any network or disk access on the main thread.
        if (BuildConfig.DEBUG) {
            StrictMode.setThreadPolicy(
                StrictMode.ThreadPolicy.Builder().detectNetwork().detectDiskReads().detectDiskWrites().penaltyLog().build(),
            )
        }
        // Light bar icons until the look is read; [SystemBarIcons] turns them dark on a light page.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        lifecycle.addObserver(FastScreen(this))
        player = PlayerController(this)
        val model = AppModel.get(this)
        // After the system ended the process in the background: the same tab, pages and search.
        model.restore(savedInstanceState)
        watchPlaybackForNotifications()
        // Opened from a jam link or a YouTube Music or YouTube link: acted on once, not again when the
        // activity is only made again (rotation, the process ended in the background) or the app is
        // reopened from Recents, which hands over the intent the task was first started with.
        freshLaunch = AppLinks.fresh(savedInstanceState != null, intent?.flags ?: 0)
        if (freshLaunch) {
            readJamLink(intent)
            readLink(intent)
            readUpdate(intent)
            readReleases(intent)
            readShortcut(intent)
            readRecognize(intent)
            readSpoken(intent)
        }
        openInstallWindows()
        setContent {
            AppScreen(model, player)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (!AppLinks.fresh(false, intent.flags)) return
        readJamLink(intent)
        readLink(intent)
        readUpdate(intent)
        readReleases(intent)
        readShortcut(intent)
        readRecognize(intent)
        readSpoken(intent)
    }

    /**
     * A link to YouTube Music or YouTube, opened with this app or shared to it as text: a song
     * plays, an album, playlist or artist opens. One to another music service, shared to it, is
     * found on YouTube Music first. The screen does it once it is up.
     */
    private fun readLink(intent: Intent?) {
        val text = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.dataString
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            else -> null
        } ?: return
        // A jam link is the Jam sheet's, above; anything else that is no link is left alone.
        if (JamCodes.fromLink(text) != null || AppLinks.parse(text) == null) return
        AppModel.get(this).openLink.value = text
    }

    /** A jam link's code goes to the Jam sheet, filled in; joining waits for Join, so a web page cannot put anyone in a room. */
    private fun readJamLink(intent: Intent?) {
        if (intent?.action != Intent.ACTION_VIEW) return
        val link = intent.dataString ?: return
        val code = JamCodes.fromLink(link) ?: return
        AppModel.get(this).jamLink.value = code
    }

    /** The notification about a downloaded update was tapped: its page opens, and installing waits for a tap there. */
    private fun readUpdate(intent: Intent?) {
        if (intent?.action == Updates.ACTION_OPEN) AppModel.get(this).openUpdates.value = true
    }

    /** The notification about new releases: their page opens. */
    private fun readReleases(intent: Intent?) {
        if (intent?.action == Releases.ACTION_OPEN) AppModel.get(this).openReleases.value = true
    }

    /** A shortcut on the app's icon: the screen does it once it is up. */
    private fun readShortcut(intent: Intent?) {
        Shortcut.of(intent?.action)?.let { AppModel.get(this).shortcut.value = it }
    }

    /** The Quick Settings tile that recognizes a song: its sheet opens, and asks for the microphone if it has to. */
    private fun readRecognize(intent: Intent?) {
        if (intent?.action == RECOGNIZE_ACTION) AppModel.get(this).openRecognize.value = true
    }

    /** "Play X", said to the assistant with this app picked for it. */
    private fun readSpoken(intent: Intent?) {
        if (intent?.action != MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH) return
        player.playFromSearch(intent.getStringExtra(SearchManager.QUERY).orEmpty(), intent.extras)
    }

    /** Android's own window to confirm an update opens over the app, once the app is in view. */
    private fun openInstallWindows() {
        val updates = YtmServices.get(this).updates
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                updates.confirm.collect { window ->
                    if (window == null) return@collect
                    updates.confirmOpened()
                    try {
                        startActivity(window)
                    } catch (_: ActivityNotFoundException) {
                    } catch (_: SecurityException) {
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        AppModel.get(this).save(outState)
    }

    override fun onStart() {
        super.onStart()
        player.connect()
        YtmServices.get(this).retrySignIns()
        YtmServices.get(this).link.inFront(true)
        // Downloads left from last time go on (only allowed while the app is in view).
        YtmServices.get(this).offline.resume()
        val model = AppModel.get(this)
        model.inFront.value = true
        val first = model.firstStart()
        // The queue last played on another device, asked for when the app starts and when it comes back into view.
        player.pickUpQueue(refocused = !first)
        // Resume playback when the app opens: at the start only, not when opened from a jam link, to install an update, to see new releases, to recognize a song or to play something else.
        val opensSomething = freshLaunch &&
            intent?.action in listOf(Intent.ACTION_VIEW, Updates.ACTION_OPEN, Releases.ACTION_OPEN, Shortcut.Shuffle.action, RECOGNIZE_ACTION, MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
        if (first && model.jamLink.value == null && model.openLink.value == null && !opensSomething) player.resumeOnOpen()
    }

    // A computer's player in Now Playing takes the volume keys.
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean = keys.down(keyCode) || super.onKeyDown(keyCode, event)

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean = keys.up(keyCode) || super.onKeyUp(keyCode, event)

    override fun onStop() {
        YtmServices.get(this).link.inFront(false)
        AppModel.get(this).inFront.value = false
        player.release()
        super.onStop()
    }

    // Defer the Android 13+ notification prompt until the user actually starts playing a song.
    private fun watchPlaybackForNotifications() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val prefs = getSharedPreferences("hear_prefs", MODE_PRIVATE)
        if (prefs.getBoolean(PREF_ASKED_NOTIFICATIONS, false)) return
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                player.state.collect { st ->
                    if (st.isPlaying || st.playWhenReady) {
                        if (!prefs.getBoolean(PREF_ASKED_NOTIFICATIONS, false)) {
                            askForNotifications()
                        }
                    }
                }
            }
        }
    }

    // The media notification needs this on Android 13 and later.
    private fun askForNotifications() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) return
        val prefs = getSharedPreferences("hear_prefs", MODE_PRIVATE)
        if (prefs.getBoolean(PREF_ASKED_NOTIFICATIONS, false)) return
        prefs.edit().putBoolean(PREF_ASKED_NOTIFICATIONS, true).apply()
        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private companion object {
        const val PREF_ASKED_NOTIFICATIONS = "asked_notifications"
    }
}
