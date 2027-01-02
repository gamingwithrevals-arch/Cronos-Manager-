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
import com.cronosmanager.app.util.formatDuration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Race-free monotonic sequence bridge for notification taps into CronosApp's NavHost.
 * Rapid taps increment [requestSeq]; [consumeIfPending] only consumes up to the handled
 * sequence so a newer tap is never silently lost by an older consume() call.
 */
object DownloadNavigationBridge {
    private val _requestSeq = MutableStateFlow(0L)
    val requestSeq: StateFlow<Long> = _requestSeq.asStateFlow()
    private val consumedSeq = AtomicLong(0L)

    fun requestOpen() {
        _requestSeq.update { it + 1L }
    }

    fun consumeIfPending(seq: Long): Boolean {
        if (seq <= 0L) return false
        while (true) {
            val prev = consumedSeq.get()
            if (seq <= prev) return false
            if (consumedSeq.compareAndSet(prev, seq)) return true
        }
    }
}

class DownloadService : Service() {
    private val serviceScope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private var notifJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannels(this)
        val initial = buildProgressNotification(
            items = DownloadManager.items.value,
            progressMap = DownloadManager.progressMap.value,
        )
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
        DownloadManager.pauseAllNonBlocking()
        releaseWakeLock()
        postAlertNotification(
            title = "Downloads paused",
            body = "Android background limit reached - tap to open Downloads and resume.",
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
                val notif = buildProgressNotification(
                    items = DownloadManager.items.value,
                    progressMap = DownloadManager.progressMap.value,
                )
                nm?.notify(ONGOING_NOTIF_ID, notif)
                delay(1_000L)
            }
        }
    }

    private fun buildDownloadsPendingIntent(requestCode: Int): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            action = ACTION_OPEN_DOWNLOADS
            putExtra(EXTRA_OPEN_DOWNLOADS, true)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun buildProgressNotification(
        items: List<DownloadItem>,
        progressMap: Map<String, DownloadProgressSnapshot>,
    ): Notification {
        val openDownloadsIntent = buildDownloadsPendingIntent(4501)
        val pauseAllIntent = PendingIntent.getBroadcast(
            this,
            4502,
            Intent(this, DownloadActionReceiver::class.java).setAction(ACTION_PAUSE_ALL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val activeItems = items.filter { it.isActive }
        val primary = activeItems.firstOrNull()

        if (primary == null) {
            return NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle("Cronos Manager")
                .setContentText("Preparing downloads...")
                .setContentIntent(openDownloadsIntent)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setProgress(100, 0, true)
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                .addAction(0, "Pause all", pauseAllIntent)
                .build()
        }

        val live = progressMap[primary.id]
        val downloaded = live?.downloadedBytes ?: primary.downloadedBytes
        val total = live?.totalBytes?.takeIf { it > 0L } ?: primary.totalBytes
        val speedBps = live?.speedBps ?: 0L
        val etaSec = live?.etaSeconds

        val activeCount = activeItems.size
        val title = if (activeCount > 1) {
            "Downloading ($activeCount active): ${primary.fileName}"
        } else {
            "Downloading: ${primary.fileName}"
        }

        val hasKnownTotal = total > 0L
        val percent = if (hasKnownTotal) {
            ((downloaded.toDouble() / total.toDouble()) * 100.0).coerceIn(0.0, 100.0)
        } else {
            0.0
        }

        val progressLine = if (hasKnownTotal) {
            val pctStr = String.format(java.util.Locale.US, "%.1f%%", percent)
            "${formatBytes(downloaded)} / ${formatBytes(total)} · $pctStr"
        } else {
            "${formatBytes(downloaded)} downloaded"
        }

        val speedLine = buildString {
            append("Speed: ")
            if (speedBps > 0L) append("${formatBytes(speedBps)}/s") else append("Connecting...")
            if (etaSec != null && etaSec > 0L) append(" · ${formatDuration(etaSec)}")
        }

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(title)
            .setContentText("$progressLine · ${if (speedBps > 0L) "${formatBytes(speedBps)}/s" else "Connecting..."}")
            .setSubText(if (speedBps > 0L) "${formatBytes(speedBps)}/s" else null)
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText("$progressLine\n$speedLine")
                    .setSummaryText(if (activeCount > 1) "$activeCount active" else "Cronos Downloads"),
            )
            .setContentIntent(openDownloadsIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .addAction(0, "Pause all", pauseAllIntent)

        if (hasKnownTotal) {
            val scaledMax = 1000
            val scaledProgress = ((downloaded.coerceAtMost(total).toDouble() / total.toDouble()) * scaledMax)
                .toInt()
                .coerceIn(0, scaledMax)
            builder.setProgress(scaledMax, scaledProgress, false)
        } else {
            builder.setProgress(100, 0, true)
        }

        return builder.build()
    }

    private fun postAlertNotification(title: String, body: String) {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val openDownloadsIntent = buildDownloadsPendingIntent(4503)
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(openDownloadsIntent)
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
        const val ACTION_OPEN_DOWNLOADS = "com.cronosmanager.app.download.ACTION_OPEN_DOWNLOADS"
        const val EXTRA_OPEN_DOWNLOADS = "cronos_open_downloads"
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
            val openIntent = Intent(context, MainActivity::class.java).apply {
                action = ACTION_OPEN_DOWNLOADS
                putExtra(EXTRA_OPEN_DOWNLOADS, true)
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pi = PendingIntent.getActivity(
                context,
                4504,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val notif = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle("Download complete")
                .setContentText(fileName)
                .setContentIntent(pi)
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
