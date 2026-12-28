package io.github.grapedjuice.ytmrs.player.releases

import android.content.Context
import androidx.core.content.edit
import io.github.grapedjuice.ytmrs.innertube.ArtistShelfKind
import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.NotSignedIn
import io.github.grapedjuice.ytmrs.innertube.Revoked
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.player.JsonFile
import io.github.grapedjuice.ytmrs.player.YtmServices
import io.github.grapedjuice.ytmrs.player.transfer.Pace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * New releases from the artists the account follows: once a day, while it is switched on
 * ([ReleaseJob]), their pages are looked at, and one notification says what came out. Off until
 * the listener turns it on, and it does nothing while signed out.
 */
class Releases(context: Context, private val services: YtmServices) {
    private val app = context.applicationContext

    /** One thing at a time: [log] is only touched here. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val prefs by lazy { app.getSharedPreferences("releases", Context.MODE_PRIVATE) }
    private val file = JsonFile { File(app.filesDir, "releases.json") }
    private var log = ReleaseLog()

    private val _on = MutableStateFlow(false)
    val on: StateFlow<Boolean> = _on.asStateFlow()

    private val _found = MutableStateFlow<List<NewRelease>?>(null)

    /** What was found lately, newest first; null until it is read. */
    val found: StateFlow<List<NewRelease>?> = _found.asStateFlow()

    private val loaded: Job = scope.launch {
        // Turned on before it was read: that stands.
        _on.compareAndSet(false, prefs.getBoolean(ON, false))
        log = ReleaseLog.decode(file.read())
        _found.value = log.found
    }

    internal fun launch(block: suspend () -> Unit): Job = scope.launch {
        loaded.join()
        block()
    }

    /** The app opened: sets up the daily check where there is none, as in an app moved to another phone. */
    fun arm() {
        launch { if (_on.value) ReleaseJob.daily(app) }
    }

    /** The first check comes soon after, and only writes down what is out already. */
    fun setOn(on: Boolean) {
        _on.value = on
        launch {
            prefs.edit { putBoolean(ON, on) }
            if (on) ReleaseJob.daily(app) else ReleaseJob.cancel(app)
        }
    }

    /** The page with them was opened: the notification has done its work. */
    fun looked() {
        launch {
            ReleaseNotice.clear(app)
            if (log.told.isNotEmpty() || log.untold.isNotEmpty()) save(log.copy(told = emptySet(), untold = emptySet()))
        }
    }

    /** Looks at the artists whose turn it is, and tells of what is new. True when it is worth another try before tomorrow. */
    internal suspend fun check(): Boolean {
        if (!_on.value) return false
        services.accountLoaded.await()
        if (services.api.account == null) return false
        services.hidden.loaded.await()
        val followed = try {
            services.api.subscribedArtists().mapNotNull { c -> (c.target as? Target.Artist)?.let { Link(c.title, it.id) } }
        } catch (e: CancellationException) {
            throw e
        } catch (_: NotSignedIn) {
            return false
        } catch (_: Revoked) {
            return false
        } catch (_: Exception) {
            return true
        }
        val hidden = services.hidden.state.value
        val byId = followed.filter { !hidden.artist(it.id) }.associateBy { it.id!! }
        var failed = 0
        val pace = Pace(SPACING_MS)
        try {
            for (id in ReleaseRules.due(byId.keys.toList(), log, System.currentTimeMillis())) {
                val page = try {
                    pace.turn { services.api.artist(id) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // One page that does not read is one artist; several in a row are the network.
                    log = ReleaseRules.missed(log, id, System.currentTimeMillis())
                    if (++failed >= GIVE_UP) break
                    continue
                }
                failed = 0
                val cards = listOf(ArtistShelfKind.Albums, ArtistShelfKind.Singles).flatMap { page.shelf(it)?.cards.orEmpty() }
                log = ReleaseRules.seen(log, byId.getValue(id), cards, System.currentTimeMillis())
            }
        } finally {
            // Stopped halfway too: the ones left are first the next time.
            save(log)
        }
        tell()
        return failed >= GIVE_UP
    }

    /** One notification for all that is new. One that is still up keeps what it had. */
    private fun tell() {
        if (log.untold.isEmpty()) return
        val hidden = services.hidden.state.value
        val ids = if (ReleaseNotice.isUp(app)) log.told + log.untold else log.untold
        val news = log.found.filter { it.id in ids && !hidden.artist(it.artist.id) }
        if (news.isNotEmpty()) ReleaseNotice.show(app, news)
        save(log.copy(told = ids, untold = emptySet()))
    }

    private fun save(now: ReleaseLog) {
        log = now
        _found.value = now.found
        file.write(now.encode())
    }

    companion object {
        private const val ON = "on"

        /** Between two artists' pages: there is no hurry. */
        private const val SPACING_MS = 1000L

        /** This many failures in a row end the check. */
        private const val GIVE_UP = 3

        /** Opens the page with the new releases: the notification's tap. */
        const val ACTION_OPEN = "io.github.grapedjuice.ytmrs.NEW_RELEASES"
    }
}
