package io.github.grapedjuice.ytmrs.player.sources

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import io.github.grapedjuice.ytmrs.innertube.Resolved
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.scrobble.Credentials
import io.github.grapedjuice.ytmrs.innertube.sources.SourceClient
import io.github.grapedjuice.ytmrs.innertube.sources.SourceFinder
import io.github.grapedjuice.ytmrs.innertube.sources.SourceQuality
import io.github.grapedjuice.ytmrs.innertube.sources.UserSource
import io.github.grapedjuice.ytmrs.player.AudioProviders
import io.github.grapedjuice.ytmrs.player.BackupParts
import io.github.grapedjuice.ytmrs.player.JsonFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.File

/**
 * The user's own audio sources: small web services at addresses they gave, asked for a song's
 * audio before YouTube is. The app comes with none and names none.
 */
class Sources internal constructor(
    context: Context,
    http: OkHttpClient,
    version: String,
    vault: Credentials,
    audio: AudioProviders,
    /** Whether the network in use is metered. */
    metered: () -> Boolean,
) {
    val list = SourceList(vault, file = JsonFile { File(context.applicationContext.filesDir, BackupParts.WAITING) })
    val prefs = SourcePrefs(context)
    private val finder = SourceFinder(SourceClient(http, version, now = SystemClock::elapsedRealtime)) { Log.w(TAG, it) }
    private val provider = SourceProvider(
        finder,
        sources = { list.list.value },
        downloads = { prefs.downloads.value },
        allowedHere = { prefs.mobileData.value || !metered() },
        decodes = { decodes(it) },
        now = SystemClock::elapsedRealtime,
    ) { Log.w(TAG, it) }

    /** Whether any source is asked for songs. */
    val asked: Boolean get() = list.list.value.any { it.enabled }

    init {
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            list.list.collect { now ->
                provider.changed()
                // There from the first source on: what plays from one goes on with it when it's switched off.
                if (now.any { it.enabled }) audio.add(provider)
            }
        }
    }

    /**
     * Asks the address the user pasted whether a source is there, by its manifest and one search: the
     * source to add to [list], once they agree. Throws
     * [SourceNotAdded][io.github.grapedjuice.ytmrs.innertube.sources.SourceNotAdded].
     */
    suspend fun check(pasted: String): UserSource = finder.check(pasted, list.list.value)

    /** Asks a source of the list the same. One that answers is asked for songs again at once, if it was left out for a while. */
    suspend fun test(source: UserSource) = finder.test(source)

    /** The qualities [source] has to pick from. Empty when it says of none, or doesn't answer. */
    suspend fun qualities(source: UserSource): List<SourceQuality> = finder.qualities(source)

    internal fun prefetch(track: Track) = provider.prefetch(track)

    /** The name of the source [audio] is from. */
    internal fun nameOf(audio: Resolved.External): String? = provider.nameOf(audio)

    private companion object {
        const val TAG = "aeri"

        /** Whether the phone can play audio of the type [mime]: most have nothing for ALAC. */
        @OptIn(UnstableApi::class)
        fun decodes(mime: String): Boolean = mime == MimeTypes.AUDIO_RAW || try {
            MediaCodecUtil.getDecoderInfos(mime, false, false).isNotEmpty()
        } catch (_: MediaCodecUtil.DecoderQueryException) {
            // Not known: the player finds out.
            true
        }
    }
}
