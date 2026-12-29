package io.github.grapedjuice.ytmrs.ui.onboarding

import android.content.Context
import androidx.compose.runtime.Stable
import androidx.core.content.edit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Whether the first-run onboarding flow should be shown. */
enum class OnboardingState { Loading, Show, Done }

/** Remembers whether the listener has finished onboarding and whether notification permission was already requested. */
@Stable
internal class OnboardingPrefs(context: Context, private val scope: CoroutineScope) {
    private val app = context.applicationContext
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val prefs by lazy { app.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }

    private val _state = MutableStateFlow(OnboardingState.Loading)
    val state: StateFlow<OnboardingState> = _state.asStateFlow()

    private val notifLoaded = CompletableDeferred<Boolean>()
    @Volatile
    private var notifAsked = false
    private var readStarted = false

    /** Loads saved flags once off the main thread. */
    fun load() {
        if (readStarted) return
        readStarted = true
        scope.launch(disk) {
            val done = prefs.getBoolean(DONE, false)
            val asked = prefs.getBoolean(NOTIF_ASKED, false)
            notifAsked = asked
            notifLoaded.complete(asked)
            _state.compareAndSet(OnboardingState.Loading, if (done) OnboardingState.Done else OnboardingState.Show)
        }
    }

    /** Marks onboarding finished immediately in memory and saves it on disk. */
    fun complete() {
        readStarted = true
        _state.value = OnboardingState.Done
        scope.launch(disk) { prefs.edit { putBoolean(DONE, true) } }
    }

    /** Waits until disk state is loaded and returns whether the notification prompt was already shown. */
    suspend fun awaitNotificationsAsked(): Boolean {
        load()
        return if (notifAsked) true else notifLoaded.await()
    }

    /** Records that the notification permission dialog has been shown on first playback. */
    fun markNotificationsAsked() {
        notifAsked = true
        notifLoaded.complete(true)
        scope.launch(disk) { prefs.edit { putBoolean(NOTIF_ASKED, true) } }
    }

    private companion object {
        const val PREFS = "onboarding"
        const val DONE = "done"
        const val NOTIF_ASKED = "notifications_asked"
    }
}
