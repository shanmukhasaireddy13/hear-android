package io.github.grapedjuice.ytmrs.player

import android.content.Context
import android.net.Uri
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.Base64

/**
 * Covers for the car and for the system's media controls after a restart. Those take a picture
 * from an app and not from the web, so each gets an address of the app's own that has the web
 * one in it, and the app loads it when it is opened.
 */
object CoverUris {
    /** Where YouTube Music's pictures are. Nothing else is loaded for another app. */
    private val HOSTS = listOf("googleusercontent.com", "ggpht.com", "ytimg.com", "gstatic.com")

    /** The app's own address for the cover at [url], or null when it is none of YouTube Music's. */
    fun of(context: Context, url: String?): Uri? = name(url)?.let {
        Uri.Builder().scheme("content").authority("${context.packageName}.covers").appendPath(it).build()
    }

    /** The web address in [name], the last part of what [of] made. Null when it is not one of ours. */
    fun url(name: String): String? = try {
        String(Base64.getUrlDecoder().decode(name)).takeIf(::known)
    } catch (_: IllegalArgumentException) {
        null
    }

    internal fun name(url: String?): String? =
        url?.takeIf(::known)?.let { Base64.getUrlEncoder().withoutPadding().encodeToString(it.toByteArray()) }

    private fun known(url: String): Boolean {
        val u = url.toHttpUrlOrNull() ?: return false
        return u.isHttps && HOSTS.any { u.host == it || u.host.endsWith(".$it") }
    }

    /** Whether the app [caller] may read them: this one, the system and the car. */
    fun mayRead(context: Context, caller: String?): Boolean =
        caller != null && (caller == context.packageName || caller in CAR_AND_VOICE || isSystemApp(context, caller))
}
