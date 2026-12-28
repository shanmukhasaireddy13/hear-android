package io.github.grapedjuice.ytmrs.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.core.net.toUri
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.scrobble.ScrobbleApiError
import io.github.grapedjuice.ytmrs.innertube.scrobble.ScrobbleError
import io.github.grapedjuice.ytmrs.player.ScrobbleState
import io.github.grapedjuice.ytmrs.player.Scrobbler
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch

/** No app on the phone opens web pages. */
private class NoBrowser : IOException("no browser")

/** Opens [url] in the person's browser. False when no app can. */
internal fun openInBrowser(context: Context, url: String): Boolean = try {
    context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (_: ActivityNotFoundException) {
    false
}

/**
 * Settings › Last.fm and ListenBrainz: signing in to and out of Last.fm and ListenBrainz. Kept for the
 * whole process, so a Last.fm sign-in goes on while the person is in their browser allowing it,
 * and finishes when they come back.
 */
class ConnectionsModel(context: Context, private val scrobbler: Scrobbler) {
    private val app = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val state: StateFlow<ScrobbleState> get() = scrobbler.state

    /** Waiting for the person to allow the app on the Last.fm page. */
    val lastFmWaiting = MutableStateFlow(false)
    val listenBrainzBusy = MutableStateFlow(false)

    /** What went wrong last, shown under the service until the next try. */
    val lastFmError = MutableStateFlow<String?>(null)
    val listenBrainzError = MutableStateFlow<String?>(null)

    /** The ListenBrainz fields, kept while the page is away. */
    val token = TextFieldState()
    val server = TextFieldState()

    private val _notes = MutableSharedFlow<String>(extraBufferCapacity = 4)

    /** Things to say in a toast, wherever the app is. */
    val notes: SharedFlow<String> = _notes.asSharedFlow()
    private var lastFmJob: Job? = null

    init {
        scope.launch { scrobbler.lastFmRevoked.collect { _notes.tryEmit(app.getString(R.string.lastfm_signed_out)) } }
    }

    fun connectLastFm() {
        if (lastFmJob?.isActive == true) return
        lastFmError.value = null
        lastFmWaiting.value = true
        lastFmJob = scope.launch {
            try {
                val name = scrobbler.connectLastFm { url ->
                    Log.i(TAG, "opening the Last.fm page to allow the app")
                    if (!openInBrowser(app, url)) throw NoBrowser()
                }
                _notes.tryEmit(app.getString(R.string.lastfm_connected, name))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val text = errorText(e)
                lastFmError.value = text
                _notes.tryEmit(errorToast(app.getString(R.string.lastfm), text))
            } finally {
                lastFmWaiting.value = false
            }
        }
    }

    /** Stops waiting for the Last.fm page. */
    fun cancelLastFm() {
        lastFmJob?.cancel()
    }

    fun disconnectLastFm() {
        scope.launch { scrobbler.disconnectLastFm() }
    }

    fun connectListenBrainz() {
        if (listenBrainzBusy.value) return
        listenBrainzError.value = null
        listenBrainzBusy.value = true
        scope.launch {
            try {
                val name = scrobbler.connectListenBrainz(token.text.toString(), server.text.toString())
                token.clearText()
                _notes.tryEmit(app.getString(R.string.listenbrainz_connected, name))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val text = errorText(e)
                Log.i(TAG, "ListenBrainz did not connect: ${e.javaClass.simpleName}")
                listenBrainzError.value = text
                _notes.tryEmit(errorToast(app.getString(R.string.listenbrainz), text))
            } finally {
                listenBrainzBusy.value = false
            }
        }
    }

    fun disconnectListenBrainz() {
        scope.launch { scrobbler.disconnectListenBrainz() }
    }

    /** [text] with the service it is about before it, unless it names it itself. */
    private fun errorToast(service: String, text: String): String =
        if (service in text) text.replaceFirstChar { it.uppercase() } else app.getString(R.string.connection_error, service, text)

    private fun errorText(e: Exception): String = when (e) {
        is ScrobbleError.Unavailable -> app.getString(R.string.lastfm_unavailable)
        is ScrobbleError.NotAllowed -> app.getString(R.string.lastfm_not_allowed)
        is ScrobbleError.TokenMissing -> app.getString(R.string.listenbrainz_token_missing)
        is ScrobbleError.TokenRefused -> app.getString(R.string.listenbrainz_token_refused)
        is ScrobbleError.ServerInvalid -> app.getString(R.string.listenbrainz_server_invalid)
        is ScrobbleError.NotAServer -> app.getString(R.string.listenbrainz_not_a_server)
        is ScrobbleError.NotSaved -> app.getString(R.string.connection_not_saved)
        is NoBrowser -> app.getString(R.string.lastfm_no_browser)
        is ScrobbleApiError -> e.detail.ifBlank { e.code.toString() }
        is IOException -> app.getString(R.string.connection_no_network)
        // Nothing expected: its own words are for a log, not a person.
        else -> app.getString(R.string.connection_failed)
    }

    private companion object {
        const val TAG = "aeri"
    }
}
