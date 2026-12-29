package com.cronosmanager.app.service

import kotlinx.coroutines.CancellationException
import com.cronosmanager.app.data.TransferSummary
import com.cronosmanager.app.data.TransferFailure
import com.cronosmanager.app.data.FileTransfer
import android.os.PowerManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import com.cronosmanager.app.MainActivity
import com.cronosmanager.app.data.LiveTaskStore
import com.cronosmanager.app.data.TransferProgress
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Foreground service keeping large Copy, Move, and Delete operations alive across tab switches
 * and backgrounding, while streaming live progress to both Android notifications and the Tasks tab.
 */
class FileOperationService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannel(this)
        if (intent?.action == ACTION_CANCEL) {
            FileTransfer.cancel()
            releaseWakeLock()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val notification = buildNotification(this, "File operation", "Working…", 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ID, notification)
        }
        // If the operation already finished while the service was starting, stop cleanly AFTER startForeground().
        if (!BackgroundFileOps.isBusy) {
            releaseWakeLock()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        acquireWakeLock()
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        FileTransfer.cancel()
        releaseWakeLock()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(startId)
    }

    override fun onDestroy() {
        releaseWakeLock()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(PowerManager::class.java) ?: return
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CronosManager:FileOps").apply {
            setReferenceCounted(false)
            runCatching { acquire(4L * 60L * 60L * 1000L) }
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.let { wl -> runCatching { if (wl.isHeld) wl.release() } }
        wakeLock = null
    }

    companion object {
        const val ACTION_CANCEL = "com.cronosmanager.app.service.CANCEL_FILE_OP"
        private const val CHANNEL_ID = "cronos_file_ops"
        private const val NOTIF_ID = 4402
        private const val NOTIF_THROTTLE_MS = 400L

        @Volatile
        private var lastNotifAt = 0L

        fun start(context: Context) {
            lastNotifAt = 0L
            runCatching { context.startForegroundService(Intent(context, FileOperationService::class.java)) }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, FileOperationService::class.java)) }
        }

        fun updateProgress(context: Context, p: TransferProgress, force: Boolean = false) {
            val now = SystemClock.elapsedRealtime()
            if (!force && now - lastNotifAt < NOTIF_THROTTLE_MS) return
            lastNotifAt = now

            ensureChannel(context)
            val determinate = p.totalBytes > 0L || (p.totalItems > 0 && p.doneItems > 0)
            val pct = when {
                p.totalBytes > 0L -> ((p.doneBytes * 100L) / p.totalBytes).toInt().coerceIn(0, 100)
                p.totalItems > 0 -> ((p.doneItems * 100) / p.totalItems).toInt().coerceIn(0, 100)
                else -> 0
            }
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            runCatching {
                val label = if (determinate) "${p.title} · $pct%" else "${p.title} (${p.doneItems}/${p.totalItems})"
                nm.notify(NOTIF_ID, buildNotification(context, label, p.current, if (determinate) pct else 0))
            }
        }

        private fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = context.getSystemService(NotificationManager::class.java) ?: return
                if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                    nm.createNotificationChannel(
                        NotificationChannel(CHANNEL_ID, "File operations", NotificationManager.IMPORTANCE_LOW),
                    )
                }
            }
        }

        private fun buildNotification(context: Context, title: String, text: String, percent: Int) =
            NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(title)
                .setContentText(text.ifBlank { "Working…" })
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .setProgress(100, percent, percent == 0)
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                .setContentIntent(
                    PendingIntent.getActivity(
                        context,
                        0,
                        Intent(context, MainActivity::class.java),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    ),
                )
                .addAction(
                    android.R.drawable.ic_menu_close_clear_cancel,
                    "Cancel",
                    PendingIntent.getService(
                        context,
                        2,
                        Intent(context, FileOperationService::class.java).setAction(ACTION_CANCEL),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    ),
                )
                .build()
    }
}

/** Coordinates background Copy/Move/Delete execution independent of screen lifecycle. */
object BackgroundFileOps {
    private const val SERVICE_DELAY_MS = 350L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = AtomicInteger(0)
    private val serviceRunning = AtomicBoolean(false)

    val isBusy: Boolean
        get() = activeJobs.get() > 0

    private val _completedTick = MutableStateFlow(0)
    val completedTick = _completedTick.asStateFlow()

    private val _lastMessage = MutableStateFlow<String?>(null)
    val lastMessage = _lastMessage.asStateFlow()

    fun clearMessage() {
        _lastMessage.value = null
    }

    fun launch(
        context: Context,
        initial: TransferProgress,
        work: suspend ((TransferProgress) -> Unit) -> Result<Int>,
        successMessage: (Int) -> String,
        cancelledMessage: String = "Cancelled.",
        onFinished: (() -> Unit)? = null,
    ) {
        val appContext = context.applicationContext
        activeJobs.incrementAndGet()
        LiveTaskStore.updateTransfer(initial)

        // Only promote to a foreground service if the operation takes longer than 350ms.
        val serviceTimer = scope.launch {
            delay(SERVICE_DELAY_MS)
            if (isBusy && serviceRunning.compareAndSet(false, true)) {
                FileOperationService.start(appContext)
                FileOperationService.updateProgress(appContext, initial, force = true)
            }
        }

        scope.launch {
            val result = try {
                work { progress ->
                    LiveTaskStore.updateTransfer(progress)
                    if (serviceRunning.get()) {
                        FileOperationService.updateProgress(appContext, progress)
                    }
                }
            } catch (err: CancellationException) {
                throw err
            } catch (err: Error) {
                throw err
            } catch (err: Exception) {
                Result.failure(err)
            } finally {
                serviceTimer.cancel()
                val remaining = activeJobs.decrementAndGet().coerceAtLeast(0)
                if (remaining == 0) {
                    LiveTaskStore.updateTransfer(null)
                    if (serviceRunning.compareAndSet(true, false)) {
                        FileOperationService.stop(appContext)
                    }
                }
            }

            if (onFinished != null) {
                withContext(Dispatchers.Main) { onFinished.invoke() }
            }
            val message = result.fold(
                onSuccess = { count -> successMessage(count) },
                onFailure = { err ->
                    if (err is InterruptedException) cancelledMessage
                    else (err.message ?: "Operation failed.")
                },
            )
            _lastMessage.value = message
            _completedTick.value += 1
        }
    }

    /**
     * Launches a file operation returning a full [TransferSummary] so added/replaced/skipped/failed
     * counts are reported accurately and failed/remaining items stay ready for retry.
     */
    fun launchSummary(
        context: Context,
        initial: TransferProgress,
        work: suspend ((TransferProgress) -> Unit) -> TransferSummary,
        formatSummary: (TransferSummary) -> String,
        onFinished: ((TransferSummary) -> Unit)? = null,
    ) {
        val appContext = context.applicationContext
        activeJobs.incrementAndGet()
        LiveTaskStore.updateTransfer(initial)

        val serviceTimer = scope.launch {
            delay(SERVICE_DELAY_MS)
            if (isBusy && serviceRunning.compareAndSet(false, true)) {
                FileOperationService.start(appContext)
                FileOperationService.updateProgress(appContext, initial, force = true)
            }
        }

        scope.launch {
            val summary = try {
                work { progress ->
                    LiveTaskStore.updateTransfer(progress)
                    if (serviceRunning.get()) {
                        FileOperationService.updateProgress(appContext, progress)
                    }
                }
            } catch (_: InterruptedException) {
                TransferSummary(cancelled = true)
            } catch (err: CancellationException) {
                throw err
            } catch (err: Error) {
                throw err
            } catch (err: Exception) {
                TransferSummary(
                    failedItems = listOf(TransferFailure("", initial.title, err.message ?: "Operation failed.")),
                )
            } finally {
                serviceTimer.cancel()
                val remaining = activeJobs.decrementAndGet().coerceAtLeast(0)
                if (remaining == 0) {
                    LiveTaskStore.updateTransfer(null)
                    if (serviceRunning.compareAndSet(true, false)) {
                        FileOperationService.stop(appContext)
                    }
                }
            }

            if (onFinished != null) {
                withContext(Dispatchers.Main) { onFinished.invoke(summary) }
            }
            _lastMessage.value = formatSummary(summary)
            _completedTick.value += 1
        }
    }
}
