package io.github.grapedjuice.ytmrs.player

import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.Job

/** "Automatic updates" while the app is away: a check a day, and the download it leads to. Both stay set up when the phone restarts. */
class UpdateJob : JobService() {
    // Both can run at once, in this one service. Main thread only.
    private val running = HashMap<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        val updates = Updates.get(this)
        running[params.jobId] = updates.launch {
            var again = false
            try {
                if (params.jobId == DOWNLOAD) again = updates.downloadByItself() else updates.checkByItself(CHECK_SLACK_MS)
            } finally {
                jobFinished(params, again)
            }
        }
        return true
    }

    /** The network it needs went away, or its time is up: a download goes on another time. */
    override fun onStopJob(params: JobParameters): Boolean {
        running.remove(params.jobId)?.cancel()
        return params.jobId == DOWNLOAD
    }

    companion object {
        private const val CHECK = 3001
        private const val DOWNLOAD = 3002

        /** A daily job may come somewhat early: it still counts as the day's. */
        private const val CHECK_SLACK_MS = 18 * 60 * 60 * 1000L

        private fun scheduler(context: Context): JobScheduler? = context.getSystemService(JobScheduler::class.java)

        private fun info(context: Context, id: Int) = JobInfo.Builder(id, ComponentName(context, UpdateJob::class.java)).setPersisted(true)

        /** Checks once a day from here on; one set up already is left alone. */
        fun daily(context: Context) {
            val s = scheduler(context) ?: return
            if (s.getPendingJob(CHECK) != null) return
            s.schedule(info(context, CHECK).setPeriodic(UpdateRules.DAY_MS).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).build())
        }

        /** Downloads what was found once there is a network for it, after [delayMs] at the earliest. */
        fun download(context: Context, wifiOnly: Boolean, delayMs: Long = 0) {
            val network = if (wifiOnly) JobInfo.NETWORK_TYPE_UNMETERED else JobInfo.NETWORK_TYPE_ANY
            scheduler(context)?.schedule(
                info(context, DOWNLOAD).setRequiredNetworkType(network).setRequiresBatteryNotLow(true).setMinimumLatency(delayMs).build(),
            )
        }

        /** Whether a download is waiting or running. */
        fun downloadPending(context: Context): Boolean = scheduler(context)?.getPendingJob(DOWNLOAD) != null

        fun cancelDownload(context: Context) {
            scheduler(context)?.cancel(DOWNLOAD)
        }

        fun cancelAll(context: Context) {
            scheduler(context)?.run {
                cancel(CHECK)
                cancel(DOWNLOAD)
            }
        }
    }
}

/** The one notification updates make: a downloaded version waits to be installed. */
internal object UpdateNotice {
    private const val CHANNEL = "updates"
    private const val ID = 2003

    fun show(context: Context, version: String) {
        val nm = NotificationManagerCompat.from(context)
        if (!nm.areNotificationsEnabled()) return
        nm.createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL, NotificationManager.IMPORTANCE_LOW).setName(context.getString(R.string.updates_channel)).build(),
        )
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?.setAction(Updates.ACTION_OPEN)?.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            ?.let { PendingIntent.getActivity(context, ID, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) }
        val notice = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_playback_wave)
            .setContentTitle(context.getString(R.string.update_notice_title, version))
            .setContentText(context.getString(R.string.update_notice_text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setShowWhen(false)
            .setSilent(true)
            .build()
        try {
            nm.notify(ID, notice)
        } catch (_: SecurityException) {
        }
    }

    fun clear(context: Context) = NotificationManagerCompat.from(context).cancel(ID)
}
