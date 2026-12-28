package io.github.grapedjuice.ytmrs.ui.onboarding

import android.content.Context
import androidx.compose.runtime.Stable
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Whether the first-run onboarding flow should be shown. */
enum class OnboardingState { Loading, Show, Done }

/** Remembers whether the listener has finished the Get started + Showcase onboarding flow. */
@Stable
internal class OnboardingPrefs(context: Context, private val scope: CoroutineScope) {
    private val app = context.applicationContext
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val prefs by lazy { app.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }

    private val _state = MutableStateFlow(OnboardingState.Loading)
    val state: StateFlow<OnboardingState> = _state.asStateFlow()

    private var readStarted = false

    /** Loads the saved flag once off the main thread. */
    fun load() {
        if (readStarted) return
        readStarted = true
        scope.launch(disk) {
            val done = prefs.getBoolean(DONE, false)
            _state.compareAndSet(OnboardingState.Loading, if (done) OnboardingState.Done else OnboardingState.Show)
        }
    }

    /** Marks onboarding finished immediately in memory and saves it on disk. */
    fun complete() {
        readStarted = true
        _state.value = OnboardingState.Done
        scope.launch(disk) { prefs.edit { putBoolean(DONE, true) } }
    }

    private companion object {
        const val PREFS = "onboarding"
        const val DONE = "done"
    }
}
