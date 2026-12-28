package io.github.grapedjuice.ytmrs.player

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import kotlinx.coroutines.Job

/**
 * The weekly backup while the app is away. Each one sets up the next, and stays set up when the
 * phone restarts.
 */
class BackupJob : JobService() {
    private var running: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        running = Backups.get(this).due { jobFinished(params, false) }
        return true
    }

    /** Its time is up: it is tried again another time. */
    override fun onStopJob(params: JobParameters): Boolean {
        running?.cancel()
        return true
    }

    companion object {
        private const val ID = 3011

        private fun scheduler(context: Context): JobScheduler? = context.getSystemService(JobScheduler::class.java)

        /** The next one, [waitMs] from now at the earliest, in the place of the one set up before. */
        fun schedule(context: Context, waitMs: Long) {
            val job = JobInfo.Builder(ID, ComponentName(context, BackupJob::class.java))
                .setMinimumLatency(waitMs).setPersisted(true).setRequiresBatteryNotLow(true).setRequiresStorageNotLow(true).build()
            scheduler(context)?.schedule(job)
        }

        /** Whether one is waiting or running. */
        fun pending(context: Context): Boolean = scheduler(context)?.getPendingJob(ID) != null

        fun cancel(context: Context) {
            scheduler(context)?.cancel(ID)
        }
    }
}
