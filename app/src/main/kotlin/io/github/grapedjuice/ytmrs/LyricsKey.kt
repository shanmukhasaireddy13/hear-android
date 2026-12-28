package io.github.grapedjuice.ytmrs

import android.os.Build
import io.github.grapedjuice.ytmrs.innertube.LyricsAccess

/** What this build sends the lyrics proxy with a request; null for one built without a key (see app/build.gradle.kts). */
internal fun lyricsAccess(): LyricsAccess? = LyricsAccess.of(
    BuildConfig.LYRICS_KEY_MASKED.hexToByteArray(),
    BuildConfig.LYRICS_KEY_PAD.hexToByteArray(),
    version = BuildConfig.VERSION_NAME,
    abi = Build.SUPPORTED_ABIS.firstOrNull(),
    released = BuildConfig.RELEASE_WORKFLOW,
)
