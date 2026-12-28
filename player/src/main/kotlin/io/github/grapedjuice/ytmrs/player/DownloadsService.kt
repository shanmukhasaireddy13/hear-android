package io.github.grapedjuice.ytmrs.player

import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Requirements
import androidx.media3.exoplayer.scheduler.Scheduler
import kotlin.math.roundToInt

/**
 * Keeps downloads going in the background, as a data sync foreground service with its
 * notification ("Downloading 3 songs", the progress, Cancel). Media3's service stops it when
 * Android's time limit for such services runs out; what is left resumes the next time the app
 * opens, as it does after a reboot (there is no scheduler starting it from the background,
 * which Android no longer allows for these services).
 */
@OptIn(UnstableApi::class)
class DownloadsService : DownloadService(NOTIFICATION_ID, DEFAULT_FOREGROUND_NOTIFICATION_UPDATE_INTERVAL, CHANNEL, R.string.downloads_channel, 0) {
    override fun getDownloadManager(): DownloadManager = YtmServices.get(this).offline.manager

    override fun getScheduler(): Scheduler? = null

    /** Every song of the downloads running now, finished ones too (cleared once none is left). */
    private val batch = LinkedHashSet<String>()

    /** The network changing what downloads wait for shows in the notification at once. */
    private val requirementsChanged = object : DownloadManager.Listener {
        override fun onRequirementsStateChanged(downloadManager: DownloadManager, requirements: Requirements, notMetRequirements: Int) {
            invalidateForegroundNotification()
        }
    }

    override fun onCreate() {
        super.onCreate()
        downloadManager.addListener(requirementsChanged)
    }

    override fun onDestroy() {
        downloadManager.removeListener(requirementsChanged)
        up = false
        // Downloads still waiting get the app's notice back.
        YtmServices.get(this).offline.showWaiting()
        super.onDestroy()
    }

    override fun getForegroundNotification(downloads: List<Download>, notMetRequirements: Int): Notification {
        // This notification says what the downloads wait for from here on: the app's own notice
        // goes. Not before: started only to hold downloads that wait from the first moment (off
        // Wi-Fi with Wi-Fi only on), the service shows nothing, and the app's notice is the one there is.
        if (!up) {
            up = true
            YtmServices.get(this).offline.showWaiting()
        }
        val active = downloads.filter { it.state == Download.STATE_DOWNLOADING || it.state == Download.STATE_QUEUED || it.state == Download.STATE_RESTARTING }
        val n = active.size
        val running = active.filter { it.state == Download.STATE_DOWNLOADING }
        // The bar is the batch's: songs finished since it began, plus how far the ones in flight are.
        if (active.isEmpty()) batch.clear() else batch += active.map { it.request.id }
        val now = active.mapTo(HashSet()) { it.request.id }
        val finished = batch.count { it !in now }
        val inFlight = running.sumOf { it.percentDownloaded.coerceIn(0f, 100f).toDouble() / 100 }
        val percent = if (batch.isEmpty() || (running.isEmpty() && finished == 0)) null else ((finished + inFlight) * 100 / batch.size).toFloat()
        val waiting = notMetRequirements != 0 && running.isEmpty()
        // Held back by the network, nothing is downloading: the title says what they wait for.
        val waitingFor = if (waiting) Offline.waitingText(notMetRequirements) else null
        val count = n.coerceAtLeast(1)
        val title = if (waitingFor != null) getString(waitingFor) else resources.getQuantityString(R.plurals.downloading_songs, count, count)
        val text = if (waitingFor != null) resources.getQuantityString(R.plurals.songs_to_download, count, count) else null
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        val cancel = PendingIntent.getBroadcast(
            this, 0, Intent(this, CancelDownloads::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setProgress(100, percent?.roundToInt() ?: 0, !waiting && percent == null)
            .addAction(0, getString(R.string.download_cancel), cancel)
            .build()
    }

    companion object {
        /** The service is running and its notification shows (main thread only). */
        @Volatile internal var up = false

        const val NOTIFICATION_ID = 2001
        const val CHANNEL = "downloads"
    }
}

/** The notification's Cancel: the downloads not finished yet stop; finished songs stay. */
class CancelDownloads : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        YtmServices.get(context).offline.cancel()
    }
}
