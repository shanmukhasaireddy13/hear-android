package io.github.grapedjuice.ytmrs.player

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Keeps uploads going in the background, as a data sync foreground service with its notification
 * ("Uploading 3 songs", the progress, Cancel). The [Uploader] does the work: this is up while it is
 * busy, and nothing starts it again. Android limits the time such services get, downloads included.
 */
class UploadsService : Service() {
    private val scope = MainScope()
    private var watching: Job? = null
    private var lastStart = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStart = startId
        val uploader = YtmServices.get(this).uploader
        try {
            // Also with nothing left to do: Android wants to see it from every service started this way.
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(uploader.state.value), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } catch (_: RuntimeException) {
            // Not from the background, or the time for it is used up: the uploads go on for as long as they can.
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (watching == null) watching = scope.launch { uploader.state.collect { if (it.busy) show(it) else stop() } }
        if (!uploader.state.value.busy) stop()
        return START_NOT_STICKY
    }

    /** Android 15 and later: the time for it is used up, and it has seconds to stop. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        YtmServices.get(this).uploader.timeUp()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    /** Stops, unless it has been started again by now: then that one does. */
    private fun stop() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf(lastStart)
    }

    private fun show(list: UploadList) {
        val nm = NotificationManagerCompat.from(this)
        if (!nm.areNotificationsEnabled()) return
        try {
            nm.notify(NOTIFICATION_ID, notification(list))
        } catch (_: SecurityException) {
        }
    }

    private fun notification(list: UploadList): Notification {
        UploadNotice.makeChannel(this)
        val count = list.total.coerceAtLeast(1)
        val cancel = PendingIntent.getBroadcast(
            this, 0, Intent(this, CancelUploads::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, UploadNotice.CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle(resources.getQuantityString(R.plurals.uploading_songs, count, count))
            .setContentText(if (list.total > 1) getString(R.string.upload_place, list.place, list.total) else null)
            .setContentIntent(UploadNotice.openApp(this))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setProgress(100, (list.fraction * 100).roundToInt(), false)
            .addAction(0, getString(R.string.upload_cancel), cancel)
            .build()
    }

    private companion object {
        const val NOTIFICATION_ID = 2005
    }
}

/** The notification's Cancel: the songs not uploaded yet stay where they are. */
class CancelUploads : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        YtmServices.get(context).uploader.cancelAll()
    }
}

/** Says that songs couldn't be uploaded, when that happened out of view. */
internal object UploadNotice {
    const val CHANNEL = "uploads"
    private const val ID = 2006

    fun show(context: Context, count: Int) {
        val nm = NotificationManagerCompat.from(context)
        if (!nm.areNotificationsEnabled()) return
        makeChannel(context)
        val notice = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_playback_wave)
            .setContentTitle(context.resources.getQuantityString(R.plurals.songs_not_uploaded, count, count))
            .setContentText(context.getString(R.string.songs_not_uploaded_text))
            .setContentIntent(openApp(context))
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

    fun makeChannel(context: Context) = NotificationManagerCompat.from(context).createNotificationChannel(
        NotificationChannelCompat.Builder(CHANNEL, NotificationManager.IMPORTANCE_LOW).setName(context.getString(R.string.uploads_channel)).build(),
    )

    fun openApp(context: Context): PendingIntent? = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
        PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
}
