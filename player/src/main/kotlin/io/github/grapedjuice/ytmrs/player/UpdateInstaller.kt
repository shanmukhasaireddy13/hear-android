package io.github.grapedjuice.ytmrs.player

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.content.IntentCompat
import androidx.core.net.toUri
import io.github.grapedjuice.ytmrs.innertube.update.UpdateProblem
import java.io.File
import java.io.IOException

/** Hands a checked package to Android's installer, which tells [UpdateResult] how it went. */
internal class UpdateInstaller(private val context: Context) {
    private val installer get() = context.packageManager.packageInstaller

    /** The install under way; what is said about any other is out of date. */
    @Volatile var session = NONE
        private set

    /** Starts installing [apk] over the app. Throws IOException or SecurityException when Android won't take it. */
    fun install(apk: File) {
        session = NONE
        // One left without an answer earlier goes: it would keep its copy of the package.
        installer.mySessions.forEach { old -> runCatching { installer.abandonSession(old.sessionId) } }
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            // Android refuses any other app's package in this session.
            setAppPackageName(context.packageName)
            setSize(apk.length())
            setInstallReason(PackageManager.INSTALL_REASON_USER)
            // Once the app was installed by itself, later updates need no confirmation.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { s ->
                s.openWrite("base.apk", 0, apk.length()).use { out ->
                    apk.inputStream().use { it.copyTo(out) }
                    s.fsync(out)
                }
                session = id
                s.commit(result(id).intentSender)
            }
        } catch (e: Exception) {
            session = NONE
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }

    /** Explicit, so only the app's own receiver gets it; mutable, as Android fills in how it went. */
    private fun result(id: Int): PendingIntent {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        return PendingIntent.getBroadcast(context, id, Intent(context, UpdateResult::class.java).setPackage(context.packageName), flags)
    }

    companion object {
        const val NONE = -1

        /**
         * Whether the person has to allow the app to install apps before an install starts. From
         * Android 17 the phone may be set to ask each time, which can't be told from "no" here:
         * there the installer asks by itself.
         */
        fun needsAllowing(context: Context): Boolean =
            Build.VERSION.SDK_INT <= Build.VERSION_CODES.BAKLAVA && !context.packageManager.canRequestPackageInstalls()

        /** Android's page with this app's "install unknown apps" switch. */
        fun allowPage(context: Context): Intent =
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri())

        fun problemFor(status: Int): UpdateProblem = when (status) {
            PackageInstaller.STATUS_FAILURE_BLOCKED -> UpdateProblem.Blocked
            PackageInstaller.STATUS_FAILURE_STORAGE -> UpdateProblem.Space
            PackageInstaller.STATUS_FAILURE_INVALID -> UpdateProblem.Damaged
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> UpdateProblem.Incompatible
            else -> UpdateProblem.Install
        }
    }
}

/** What Android's installer says about the update. Not exported: only the app's own PendingIntent reaches it. */
class UpdateResult : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Updates.get(context).onResult(
            session = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, UpdateInstaller.NONE),
            status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE),
            confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java),
        )
    }
}
