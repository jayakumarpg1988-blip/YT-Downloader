package com.jp.ytdownloader

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Keeps a download running in the background and shows its progress in a notification. */
class DownloadService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var watcher: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            DownloadEngine.cancel()
        }
        createChannels(this)
        // Must be called promptly after startForegroundService, even if the download already ended.
        ServiceCompat.startForeground(
            this, PROGRESS_ID, progressNotification(),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        )
        acquireWakeLock()
        if (watcher == null) {
            watcher = scope.launch {
                // Refresh the notification until the download finishes.
                while (DownloadEngine.active) {
                    NotificationManagerCompat.from(this@DownloadService).notifySafe(PROGRESS_ID, progressNotification())
                    delay(800)
                }
                finish()
            }
        }
        return START_NOT_STICKY
    }

    private fun finish() {
        val nm = NotificationManagerCompat.from(this)
        when (val s = DownloadEngine.status) {
            is Status.Done -> nm.notifySafe(RESULT_ID, doneNotification(s))
            is Status.Error -> nm.notifySafe(RESULT_ID, errorNotification(s.message))
            else -> {}
        }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun openAppIntent(): PendingIntent = PendingIntent.getActivity(
        this, 0,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun progressNotification(): Notification {
        val s = DownloadEngine.status
        val cancel = PendingIntent.getService(
            this, 1, Intent(this, DownloadService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val b = NotificationCompat.Builder(this, CHANNEL_PROGRESS)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(DownloadEngine.title ?: "Downloading video")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(openAppIntent())
            .addAction(0, "Cancel", cancel)
        when (s) {
            is Status.Downloading -> {
                val pct = s.percent.toInt()
                val eta = if (s.etaSec > 0) " · ${s.etaSec / 60}:${"%02d".format(s.etaSec % 60)} left" else ""
                b.setContentText("$pct%$eta").setProgress(100, pct, pct == 0)
            }
            is Status.Saving -> b.setContentText("Saving the file…").setProgress(0, 0, true)
            else -> b.setContentText("Starting…").setProgress(0, 0, true)
        }
        return b.build()
    }

    private fun doneNotification(s: Status.Done): Notification {
        val file = s.file
        val uri = file?.uri
        val tap = if (file != null && uri != null) {
            val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, file.mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            PendingIntent.getActivity(this, 2, view, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        } else openAppIntent()
        return NotificationCompat.Builder(this, CHANNEL_RESULT)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("Download complete")
            .setContentText(DownloadEngine.title ?: s.message)
            .setStyle(NotificationCompat.BigTextStyle().bigText("${DownloadEngine.title ?: ""}\n${s.message}".trim()))
            .setContentIntent(tap)
            .setAutoCancel(true)
            .build()
    }

    private fun errorNotification(message: String): Notification =
        NotificationCompat.Builder(this, CHANNEL_RESULT)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle("Download failed")
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setContentIntent(openAppIntent())
            .setAutoCancel(true)
            .build()

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "YTDownloader:download").apply {
            setReferenceCounted(false)
            acquire(4 * 60 * 60 * 1000L) // at most 4 hours
        }
    }

    override fun onDestroy() {
        wakeLock?.let { if (it.isHeld) it.release() }
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_CANCEL = "com.jp.ytdownloader.CANCEL"
        private const val CHANNEL_PROGRESS = "downloads"
        private const val CHANNEL_RESULT = "results"
        private const val PROGRESS_ID = 1
        private const val RESULT_ID = 2

        fun createChannels(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_PROGRESS, "Download progress", NotificationManager.IMPORTANCE_LOW)
            )
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_RESULT, "Finished downloads", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
    }
}

@android.annotation.SuppressLint("MissingPermission")
/** Posting fails silently when the user has turned notifications off; the download still runs. */
private fun NotificationManagerCompat.notifySafe(id: Int, n: Notification) {
    try {
        notify(id, n)
    } catch (_: SecurityException) {
    }
}
