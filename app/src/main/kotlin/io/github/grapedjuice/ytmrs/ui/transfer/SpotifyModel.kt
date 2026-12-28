package io.github.grapedjuice.ytmrs.ui.transfer

import android.os.Looper
import android.os.StrictMode
import android.webkit.CookieManager
import android.webkit.WebStorage
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.SignInActivity
import io.github.grapedjuice.ytmrs.player.YtmServices
import io.github.grapedjuice.ytmrs.player.transfer.Importer
import io.github.grapedjuice.ytmrs.player.transfer.SpotifySignIn
import io.github.grapedjuice.ytmrs.ui.Notice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Signing in to Spotify and out again, for the import of one's own playlists. [scope] is the
 * app's, on the main thread: what is begun here is finished, whichever page is open by then.
 */
internal class SpotifyModel(
    private val services: YtmServices,
    private val scope: CoroutineScope,
    private val notices: MutableSharedFlow<Notice>,
    private val importer: () -> Importer,
) {
    val state: StateFlow<SpotifySignIn.State> get() = services.spotify.state

    /** Reads whether someone is signed in: the first time something asks, not as the app starts. */
    fun load() {
        scope.launch(Dispatchers.IO) { services.spotify.load() }
    }

    /** The sign-in page handed over [value], what its cookie holds (null: it was closed first). */
    fun completeSignIn(value: String?) {
        if (value == null) return
        scope.launch {
            val saved = withContext(Dispatchers.IO) { services.spotify.signIn(value) }
            if (state.value != SpotifySignIn.State.SignedIn) {
                notices.tryEmit(Notice(R.string.sign_in_not_recognized))
                return@launch
            }
            if (!saved) notices.tryEmit(Notice(R.string.sign_in_not_saved))
            // The importer first picks up an import that was cut off, which needs to know the account.
            services.accountLoaded.await()
            importer().signedIn()
        }
    }

    fun signOut() {
        scope.launch {
            withContext(Dispatchers.IO) { services.spotify.signOut() }
            importer().signedOut()
            // The first WebView of the process takes a while on the main thread: after the toast is up, and once nothing else waits.
            delay(TOAST_UP_MS)
            Looper.myQueue().addIdleHandler {
                // A sign-in page that is open wipes by itself, and needs its cookies until then.
                if (SignInActivity.pages == 0) wipe()
                false
            }
        }
    }

    /** What the sign-in page may have left, had the app been ended while it was open. The YouTube session isn't kept there. */
    private fun wipe() {
        // The system WebView reads its own files as it starts; that is its business, not the app's.
        val policy = StrictMode.allowThreadDiskReads()
        try {
            CookieManager.getInstance().apply {
                removeAllCookies(null)
                flush()
            }
            WebStorage.getInstance().deleteAllData()
        } catch (_: RuntimeException) {
            // No WebView on this phone, or it is being updated: there is nothing to remove then.
        } finally {
            StrictMode.setThreadPolicy(policy)
        }
    }

    private companion object {
        const val TOAST_UP_MS = 600L
    }
}
