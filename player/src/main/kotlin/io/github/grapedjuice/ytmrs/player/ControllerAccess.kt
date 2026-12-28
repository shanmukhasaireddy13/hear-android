package io.github.grapedjuice.ytmrs.player

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager

/** Android Auto and the Google Assistant. Phones trust them already; this is for one that does not say so. */
internal val CAR_AND_VOICE = setOf(
    "com.google.android.projection.gearhead",
    "com.google.android.googlequicksearchbox",
    "com.google.android.carassistant",
)

/**
 * Whether an app that connects to the media session may control playback and read the library.
 * Any app on the phone can connect, so only these may: Aeri itself, the system and apps it lets
 * control media (all [trusted]), and Android Auto and the Assistant as they came with the phone.
 * A name alone is not enough, since any app can take the name of one that is not installed.
 */
internal fun hasFullAccess(trusted: Boolean, packageName: String, nameVerified: Boolean, isSystemApp: () -> Boolean): Boolean =
    trusted || (packageName in CAR_AND_VOICE && nameVerified && isSystemApp())

/** Whether [packageName] came with the phone's system. */
internal fun isSystemApp(context: Context, packageName: String): Boolean = try {
    context.packageManager.getApplicationInfo(packageName, 0).flags and ApplicationInfo.FLAG_SYSTEM != 0
} catch (_: PackageManager.NameNotFoundException) {
    false
}
