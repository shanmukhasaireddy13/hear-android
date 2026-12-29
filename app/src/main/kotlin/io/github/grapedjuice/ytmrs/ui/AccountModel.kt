package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.AccountInfo
import io.github.grapedjuice.ytmrs.innertube.Channel
import io.github.grapedjuice.ytmrs.innertube.NotSignedIn
import io.github.grapedjuice.ytmrs.innertube.Revoked
import io.github.grapedjuice.ytmrs.innertube.Session
import io.github.grapedjuice.ytmrs.player.YtmServices
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Whether someone is signed in, and as whom. */
sealed interface AccountState {
    /** The saved session is still being read. */
    data object Loading : AccountState

    data object SignedOut : AccountState

    /** [info] is null until the account menu has answered; [channels] lists what it can act as. */
    data class SignedIn(val info: AccountInfo?, val pageId: String?, val channels: List<Channel>) : AccountState
}

/**
 * The Google account: signing in with the cookies the sign-in page left, the account's name
 * and photo, its channels, keeping the cookies fresh, and signing out. Every network and disk
 * call runs on the IO pool; state is published on the main thread.
 */
class AccountModel(private val services: YtmServices, private val scope: CoroutineScope) {
    private val api = services.api
    private val _state = MutableStateFlow<AccountState>(AccountState.Loading)
    val state: StateFlow<AccountState> = _state.asStateFlow()

    /** Bumped whenever who requests go as changes (sign-in, sign-out, another channel): pages reload. */
    private val _epoch = MutableStateFlow(0)
    val epoch: StateFlow<Int> = _epoch.asStateFlow()

    /** The [epoch] of the saved session read late: who requests go as is the account kept here. */
    var lateEpoch = 0
        private set

    /** Messages for a toast (string resources). */
    private val _notes = MutableSharedFlow<Int>(extraBufferCapacity = 4)
    val notes: SharedFlow<Int> = _notes.asSharedFlow()

    private val _busy = MutableStateFlow(false)
    /** Signing in or switching channels. */
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private var keepAlive: Job? = null

    val signedIn: Boolean get() = _state.value is AccountState.SignedIn

    init {
        scope.launch {
            services.accountLoaded.await()
            // Again when the saved session could only be read later on.
            services.accountFound.collect { late ->
                if (signedIn) return@collect
                if (api.account != null) {
                    _state.value = AccountState.SignedIn(null, api.account?.pageId, emptyList())
                    if (late > 0) {
                        lateEpoch = _epoch.value + 1
                        _epoch.value++
                    }
                    refreshInfo()
                    startKeepAlive()
                } else {
                    _state.value = AccountState.SignedOut
                }
            }
        }
    }

    private suspend fun <T> io(block: suspend CoroutineScope.() -> T): T = withContext(Dispatchers.IO, block)

    /** The sign-in page handed over [cookie] (null: it was closed first). */
    fun completeSignIn(cookie: String?) {
        if (cookie == null) return
        scope.launch {
            _busy.value = true
            try {
                val s = io { api.sessionFromCookie(cookie) }
                val saved = io { services.signIn(s) }
                if (!saved) _notes.tryEmit(R.string.sign_in_not_saved)
                _state.value = AccountState.SignedIn(null, s.pageId, emptyList())
                _epoch.value++
                refreshInfo()
                startKeepAlive()
            } catch (e: CancellationException) {
                throw e
            } catch (e: NotSignedIn) {
                _notes.tryEmit(R.string.sign_in_not_recognized)
            } catch (e: Exception) {
                _notes.tryEmit(AppModel.messageFor(e))
            } finally {
                _busy.value = false
            }
        }
    }

    /** Reads the account's name, photo and channels again. */
    fun refreshInfo() {
        scope.launch {
            val info = try { io { api.accountInfo() } } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            val channels = try { io { api.channels() } } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
            val cur = _state.value as? AccountState.SignedIn ?: return@launch
            _state.value = cur.copy(info = info ?: cur.info, channels = channels.ifEmpty { cur.channels })
            checkRevoked()
        }
    }

    /** Acts as another of the account's channels from now on (null: its own). */
    fun switchChannel(pageId: String?) {
        val s = api.account ?: return
        if (s.pageId == pageId) return
        scope.launch {
            _busy.value = true
            try {
                val next = s.copy(pageId = pageId)
                io { services.signIn(next) }
                _state.value = (_state.value as? AccountState.SignedIn)?.copy(pageId = pageId, info = null) ?: return@launch
                _epoch.value++
                refreshInfo()
            } finally {
                _busy.value = false
            }
        }
    }

    fun signOut() {
        keepAlive?.cancel()
        scope.launch {
            io { services.signOut() }
            _state.value = AccountState.SignedOut
            _epoch.value++
        }
    }

    /**
     * Keeps the session's cookies fresh, as an open YouTube tab does: now and every ten minutes
     * while the app runs. A session Google signed out is let go.
     */
    private fun startKeepAlive() {
        keepAlive?.cancel()
        keepAlive = scope.launch {
            while (isActive && api.account != null) {
                try {
                    io { api.rotateCookies() }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Revoked) {
                    revoked()
                    return@launch
                } catch (_: Exception) {
                    // Offline or refused for now: the next round tries again.
                }
                checkRevoked()
                delay(ROTATE_MS)
            }
        }
    }

    /** A request came back signed out: asks YouTube whether the cookies still sign in, and lets them go if not. */
    private suspend fun checkRevoked() {
        val s = api.account ?: return
        if (!api.signedOutSeen) return
        api.signedOutSeen = false
        try {
            io { api.sessionFromCookie(s.cookie) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: NotSignedIn) {
            revoked()
        } catch (_: Exception) {
            // Could not ask: the next signed-out answer asks again.
        }
    }

    private fun revoked() {
        _notes.tryEmit(R.string.signed_out_by_google)
        signOut()
    }

    /** The session in use, for the sign-in page's own clean-up. */
    val session: Session? get() = api.account

    private companion object {
        const val ROTATE_MS = 10 * 60 * 1000L
    }
}
