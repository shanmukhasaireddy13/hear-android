package io.github.grapedjuice.ytmrs.innertube

import io.github.grapedjuice.ytmrs.innertube.update.UpdateCheck
import okhttp3.HttpUrl

/**
 * What an official build sends the lyrics proxy with a request: its access key, and which build it
 * is, which the proxy only logs. Every copy of a release has the same key, so it says nothing
 * about who asks.
 *
 * It is not a real secret either. The build masks it, which keeps it out of plain sight in the
 * APK, but whoever takes the app apart can work it out.
 */
class LyricsAccess private constructor(private val key: String, private val version: String, private val arch: String, private val channel: String) {
    /** The headers for a request to [url]: none for any address but the proxy's own ([official]). */
    fun headers(url: HttpUrl): Map<String, String> {
        if (!official(url)) return emptyMap()
        return buildMap {
            put("X-Aeri-Key", key)
            put("X-Aeri-Client", "android")
            put("X-Aeri-Platform", "android")
            put("X-Aeri-Arch", arch)
            put("X-Aeri-Channel", channel)
            if (version.fitsHeader()) put("X-Aeri-Version", version)
        }
    }

    companion object {
        /** The one address the key is sent to. */
        internal const val STREAM = "https://lyrics.aerimusic.app/v2/lyrics"

        /**
         * The form the proxy takes. Checked before a request is made: OkHttp puts a header value
         * it can't send into its error's text.
         */
        private val KEY = Regex("[A-Za-z0-9_-]{32,128}")

        /**
         * The access of a build given the key [masked] (see [unmaskText]), or null without a
         * usable one. [abi] is the phone's; [released]: the release workflow made this build.
         */
        fun of(masked: ByteArray, pad: ByteArray, version: String, abi: String?, released: Boolean): LyricsAccess? {
            val key = unmaskText(masked, pad)?.takeIf { KEY.matches(it) } ?: return null
            return LyricsAccess(key, version, arch(abi), channel(version, released))
        }

        /**
         * Whether [url] is the proxy's own address, however it was written: it has to be [STREAM]
         * to the letter once parsed, so not over plain http, at another port, or with a login or
         * a query.
         */
        internal fun official(url: HttpUrl): Boolean = url.toString() == STREAM

        /** [abi] by the name the proxy knows it by. */
        internal fun arch(abi: String?): String = when (abi) {
            "arm64-v8a" -> "aarch64"
            "armeabi-v7a", "armeabi" -> "arm"
            "x86_64" -> "x86_64"
            "x86" -> "x86"
            else -> "unknown"
        }

        /** The release channel of a build of [version]. */
        internal fun channel(version: String, released: Boolean): String = when {
            UpdateCheck.isNightly(version) -> "nightly"
            released -> "stable"
            else -> "dev"
        }
    }
}
