package com.cronosmanager.app.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.cronosmanager.app.MainActivity
import com.cronosmanager.app.R
import com.cronosmanager.app.util.formatBytes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * User-initiated `dataSync` Foreground Service for active downloads.
 *
 * Respects Android 14+ FGS start restrictions (`START_NOT_STICKY`, started only from eligible
 * foreground triggers) and Android 15+ shared 6h/24h `dataSync` time limits:
 *  - Acquires a bounded 60-minute `PARTIAL_WAKE_LOCK` ONLY while transfers are active (prevents
 *    CPU sleep between socket reads & disk writes while the active FGS preserves network access).
 *  - Stops itself immediately when active download count reaches 0.
 *  - Handles `onTimeout(startId, fgsType)` non-blockingly (<50ms) so Android never kills the app.
 */
class DownloadService : Service() {
    private val serviceScope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private var notifJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannels(this)
        val initial = buildProgressNotification(DownloadManager.summary.value)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                ONGOING_NOTIF_ID,
                initial,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            startForeground(ONGOING_NOTIF_ID, initial)
        }
        acquireWakeLock()
        startNotificationTicker()
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Non-blocking immediate pause & prompt service shutdown within Android 15's deadline
        DownloadManager.pauseAllNonBlocking()
        releaseWakeLock()
        postAlertNotification(
            title = "Downloads paused",
            body = "Android background limit reached — tap to open Cronos and resume.",
        )
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(startId)
    }

    override fun onDestroy() {
        notifJob?.cancel()
        serviceScope.cancel()
        releaseWakeLock()
        super.onDestroy()
    }

    private fun startNotificationTicker() {
        if (notifJob?.isActive == true) return
        val nm = getSystemService(NotificationManager::class.java)
        notifJob = serviceScope.launch {
            while (isActive) {
                val sum = DownloadManager.summary.value
                if (!sum.hasActiveWork) {
                    releaseWakeLock()
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    break
                }
                acquireWakeLock()
                nm?.notify(ONGOING_NOTIF_ID, buildProgressNotification(sum))
                delay(1_000L)
            }
        }
    }

    private fun buildProgressNotification(summary: DownloadSummaryState): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            4501,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val pauseAllIntent = PendingIntent.getBroadcast(
            this,
            4502,
            Intent(this, DownloadActionReceiver::class.java).setAction(ACTION_PAUSE_ALL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val title = when (summary.activeCount) {
            0 -> "Preparing downloads…"
            1 -> "Downloading 1 file"
            else -> "Downloading ${summary.activeCount} files"
        }
        val speedText = if (summary.totalSpeedBps > 0L) "${formatBytes(summary.totalSpeedBps)}/s" else "Connecting…"
        val subtitle = buildString {
            append(speedText)
            if (summary.queuedCount > 0) append(" · ${summary.queuedCount} queued")
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .addAction(0, "Pause all", pauseAllIntent)
            .build()
    }

    private fun postAlertNotification(title: String, body: String) {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val openIntent = PendingIntent.getActivity(
            this,
            4503,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(openIntent)
            .setAutoCancel(true)
            .build()
        nm.notify(ALERT_NOTIF_ID, notif)
    }

    private fun acquireWakeLock() {
        val current = wakeLock
        if (current != null && current.isHeld) return
        val pm = getSystemService(PowerManager::class.java) ?: return
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CronosManager:Downloads").apply {
            setReferenceCounted(false)
            runCatching { acquire(60L * 60L * 1000L) }
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.let { wl ->
            runCatching { if (wl.isHeld) wl.release() }
        }
        wakeLock = null
    }

    companion object {
        const val CHANNEL_ID = "cronos_downloads"
        const val ONGOING_NOTIF_ID = 4501
        const val ALERT_NOTIF_ID = 4502
        const val COMPLETE_NOTIF_ID = 4503
        const val ACTION_PAUSE_ALL = "com.cronosmanager.app.download.ACTION_PAUSE_ALL"
        const val ACTION_RESUME_ALL = "com.cronosmanager.app.download.ACTION_RESUME_ALL"

        fun ensureChannels(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = context.getSystemService(NotificationManager::class.java) ?: return
                if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                    nm.createNotificationChannel(
                        NotificationChannel(
                            CHANNEL_ID,
                            "Downloads",
                            NotificationManager.IMPORTANCE_LOW,
                        ).apply {
                            description = "Active file download progress and status"
                            setShowBadge(false)
                        },
                    )
                }
            }
        }

        fun startSafely(context: Context) {
            runCatching {
                context.startForegroundService(Intent(context, DownloadService::class.java))
            }
        }

        fun postCompletedNotification(context: Context, fileName: String) {
            if (!DownloadSettings.state.value.notificationsEnabled) return
            ensureChannels(context)
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            val openIntent = PendingIntent.getActivity(
                context,
                4504,
                Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val notif = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle("Download complete")
                .setContentText(fileName)
                .setContentIntent(openIntent)
                .setAutoCancel(true)
                .build()
            nm.notify(COMPLETE_NOTIF_ID, notif)
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, DownloadService::class.java))
            }
        }
    }
}

class DownloadActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            DownloadService.ACTION_PAUSE_ALL -> DownloadManager.pauseAll()
            DownloadService.ACTION_RESUME_ALL -> DownloadManager.resumeAll()
        }
    }
}
