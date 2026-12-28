package io.github.grapedjuice.ytmrs.player.releases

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
import io.github.grapedjuice.ytmrs.player.R
import io.github.grapedjuice.ytmrs.player.YtmServices
import kotlinx.coroutines.Job

/**
 * The daily look for new releases ([Releases]), on any network. It stays set up when the phone
 * restarts.
 */
class ReleaseJob : JobService() {
    private var running: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val releases = YtmServices.get(this).releases
        running = releases.launch {
            var again = false
            try {
                again = releases.check()
            } finally {
                jobFinished(params, again)
            }
        }
        return true
    }

    /** The network went away, or its time is up: the artists left are looked at another time. */
    override fun onStopJob(params: JobParameters): Boolean {
        running?.cancel()
        return true
    }

    companion object {
        private const val ID = 3021
        private const val DAY_MS = 24 * 60 * 60 * 1000L
        private const val RETRY_MS = 30 * 60 * 1000L

        private fun scheduler(context: Context): JobScheduler? = context.getSystemService(JobScheduler::class.java)

        /** Once a day from here on; one set up already is left alone. */
        fun daily(context: Context) {
            val s = scheduler(context) ?: return
            if (s.getPendingJob(ID) != null) return
            s.schedule(
                JobInfo.Builder(ID, ComponentName(context, ReleaseJob::class.java))
                    .setPeriodic(DAY_MS).setPersisted(true).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setRequiresBatteryNotLow(true)
                    .setBackoffCriteria(RETRY_MS, JobInfo.BACKOFF_POLICY_EXPONENTIAL).build(),
            )
        }

        fun cancel(context: Context) {
            scheduler(context)?.cancel(ID)
        }
    }
}

/** The one notification about new releases. A tap opens the page with them. */
internal object ReleaseNotice {
    private const val CHANNEL = "releases"
    private const val ID = 2004

    /** How many releases it lists by name. */
    private const val LINES = 6

    fun show(context: Context, news: List<NewRelease>) {
        val nm = NotificationManagerCompat.from(context)
        if (!nm.areNotificationsEnabled()) return
        nm.createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL, NotificationManager.IMPORTANCE_LOW).setName(context.getString(R.string.releases_channel)).build(),
        )
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?.setAction(Releases.ACTION_OPEN)?.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            ?.let { PendingIntent.getActivity(context, ID, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) }
        val b = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_playback_wave)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setSilent(true)
        val one = news.singleOrNull()
        if (one != null) {
            b.setContentTitle(context.getString(R.string.release_from, one.artist.name)).setContentText(one.title)
        } else {
            val lines = news.take(LINES).map { context.getString(R.string.release_line, it.artist.name, it.title) }
            val left = news.size - lines.size
            val style = NotificationCompat.InboxStyle()
            for (l in lines) style.addLine(l)
            if (left > 0) style.setSummaryText(context.resources.getQuantityString(R.plurals.releases_more, left, left))
            b.setContentTitle(context.resources.getQuantityString(R.plurals.releases_new, news.size, news.size))
                .setContentText(news.map { it.artist.name }.distinct().joinToString(", "))
                .setStyle(style)
                .setNumber(news.size)
        }
        try {
            nm.notify(ID, b.build())
        } catch (_: SecurityException) {
        }
    }

    /** Whether the last one is still there, neither tapped nor swiped away. */
    fun isUp(context: Context): Boolean =
        context.getSystemService(NotificationManager::class.java)?.activeNotifications.orEmpty().any { it.id == ID }

    fun clear(context: Context) = NotificationManagerCompat.from(context).cancel(ID)
}
