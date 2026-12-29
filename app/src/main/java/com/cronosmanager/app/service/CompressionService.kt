package com.cronosmanager.app.service

import kotlinx.coroutines.CancellationException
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
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.cronosmanager.app.MainActivity
import com.cronosmanager.app.data.ArchiveFormat
import com.cronosmanager.app.data.CompressProgress
import com.cronosmanager.app.data.CompressionLevel
import com.cronosmanager.app.data.CompressionTaskState
import com.cronosmanager.app.data.Compressor
import com.cronosmanager.app.data.LiveTaskStore
import com.cronosmanager.app.data.ZipEncryptionMode
import com.cronosmanager.app.util.formatBytes
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class BackgroundCompressionState(
    val running: Boolean = false,
    val fileName: String = "",
    val formatLabel: String = "",
    val progress: CompressProgress? = null,
    val speedBps: Long = 0L,
    val lastMessage: String? = null,
    val lastError: Boolean = false,
    val completedTick: Int = 0,
)

/**
 * Coordinates background archive compression independently of UI screen lifecycle.
 * Keeps multi-GB packs alive across tab switches and screen-off via CompressionService
 * (Foreground Service + partial WakeLock + live progress notification with 1-tap Stop).
 */
object BackgroundCompression {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val active = AtomicBoolean(false)

    private val _state = MutableStateFlow(BackgroundCompressionState())
    val state: StateFlow<BackgroundCompressionState> = _state.asStateFlow()

    val isRunning: Boolean
        get() = active.get()

    fun clearMessage() {
        _state.value = _state.value.copy(lastMessage = null, lastError = false)
    }

    fun cancel() {
        Compressor.cancel()
    }

    fun start(
        context: Context,
        output: String,
        fileName: String,
        inputs: List<String>,
        format: ArchiveFormat,
        level: CompressionLevel,
        password: String?,
        encryption: ZipEncryptionMode,
        encryptHeaders: Boolean,
        rawSingleFile: Boolean,
        splitBytes: Long,
        keepSources: Boolean,
        keepFree: Long,
    ): Boolean {
        if (!active.compareAndSet(false, true)) return false
        val appContext = context.applicationContext
        val initial = CompressProgress()
        _state.value = _state.value.copy(
            running = true,
            fileName = fileName,
            formatLabel = format.label,
            progress = initial,
            speedBps = 0L,
            lastMessage = null,
            lastError = false,
        )
        LiveTaskStore.updateCompression(
            CompressionTaskState(
                fileName = fileName,
                formatLabel = format.label,
            ),
        )
        CompressionService.start(appContext)
        CompressionService.updateProgress(
            context = appContext,
            fileName = fileName,
            formatLabel = format.label,
            done = 0L,
            total = 0L,
            speedBps = 0L,
            current = "Preparing archive…",
            force = true,
        )

        val startMs = SystemClock.elapsedRealtime()
        scope.launch {
            var message = ""
            var isError = false
            try {
                val result = Compressor.compressAdvanced(
                    output = output,
                    inputs = inputs,
                    format = format,
                    level = level,
                    password = password,
                    encryption = encryption,
                    encryptHeaders = encryptHeaders,
                    rawSingleFile = rawSingleFile,
                    splitBytes = splitBytes,
                    keepSources = keepSources,
                    keepFree = keepFree,
                    onProgress = { p ->
                        val elapsedMs = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(1L)
                        val bps = (p.done * 1000L) / elapsedMs
                        LiveTaskStore.updateCompression(
                            CompressionTaskState(
                                fileName = fileName,
                                formatLabel = format.label,
                                done = p.done,
                                total = p.total,
                                speedBps = bps,
                                current = p.current,
                            ),
                        )
                        _state.value = _state.value.copy(
                            progress = p,
                            speedBps = bps,
                        )
                        CompressionService.updateProgress(
                            context = appContext,
                            fileName = fileName,
                            formatLabel = format.label,
                            done = p.done,
                            total = p.total,
                            speedBps = bps,
                            current = p.current,
                        )
                    },
                )
                result.fold(
                    onSuccess = { summary ->
                        val splitNote = if (splitBytes > 0L) " (split volumes)" else ""
                        message = "Created $fileName$splitNote (${summary.entries} entries, ${formatBytes(summary.bytes)})."
                    },
                    onFailure = { err ->
                        isError = true
                        message = err.message ?: "Compression failed."
                    },
                )
            } catch (err: CancellationException) {
                message = "Compression cancelled."
                throw err
            } catch (err: Error) {
                isError = true
                message = err.message ?: "Compression failed."
                throw err
            } catch (err: Exception) {
                isError = true
                message = err.message ?: "Compression failed."
            } finally {
                active.set(false)
                LiveTaskStore.updateCompression(null)
                CompressionService.stop(appContext)
                _state.value = _state.value.copy(
                    running = false,
                    progress = null,
                    speedBps = 0L,
                    lastMessage = message,
                    lastError = isError,
                    completedTick = _state.value.completedTick + 1,
                )
            }
        }
        return true
    }
}

/**
 * Foreground service keeping archive compression awake with a partial CPU WakeLock and a
 * live progress notification (including 1-tap Stop) so Android Doze never throttles big packs.
 */
class CompressionService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannel(this)
        if (intent?.action == ACTION_STOP) {
            BackgroundCompression.cancel()
            releaseWakeLock()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
            return START_NOT_STICKY
        }

        val cur = BackgroundCompression.state.value
        val notif = buildNotification(
            context = this,
            title = if (cur.fileName.isNotBlank()) "Compressing ${cur.fileName}" else "Compressing archive",
            text = "Starting…",
            percent = 0,
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ID, notif)
        }

        if (!BackgroundCompression.isRunning) {
            releaseWakeLock()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        acquireWakeLock()
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        BackgroundCompression.cancel()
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
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CronosManager:Compress").apply {
            setReferenceCounted(false)
            runCatching { acquire(WAKELOCK_TIMEOUT_MS) }
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.let { wl -> runCatching { if (wl.isHeld) wl.release() } }
        wakeLock = null
    }

    companion object {
        const val ACTION_STOP = "com.cronosmanager.app.service.STOP_COMPRESSION"
        private const val CHANNEL_ID = "cronos_compression"
        private const val NOTIF_ID = 4403
        private const val WAKELOCK_TIMEOUT_MS = 4L * 60L * 60L * 1000L
        private const val NOTIF_THROTTLE_MS = 400L

        @Volatile
        private var lastNotifAt = 0L

        fun start(context: Context) {
            lastNotifAt = 0L
            runCatching {
                ContextCompat.startForegroundService(context, Intent(context, CompressionService::class.java))
            }
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, CompressionService::class.java))
            }
        }

        fun updateProgress(
            context: Context,
            fileName: String,
            formatLabel: String,
            done: Long,
            total: Long,
            speedBps: Long,
            current: String?,
            force: Boolean = false,
        ) {
            val now = SystemClock.elapsedRealtime()
            if (!force && now - lastNotifAt < NOTIF_THROTTLE_MS) return
            lastNotifAt = now
            ensureChannel(context)
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            val pct = if (total > 0L) ((done * 100L) / total).toInt().coerceIn(0, 100) else 0
            val speedStr = if (speedBps > 1024L) " · ${formatBytes(speedBps)}/s" else ""
            val title = if (total > 0L) "Packing $fileName · $pct%$speedStr" else "Packing $fileName ($formatLabel)"
            val detail = buildString {
                if (total > 0L) {
                    append("${formatBytes(done)} / ${formatBytes(total)}")
                    if (!current.isNullOrBlank()) append(" · $current")
                } else {
                    append(current?.takeIf { it.isNotBlank() } ?: "Working…")
                }
            }
            runCatching {
                nm.notify(NOTIF_ID, buildNotification(context, title, detail, pct))
            }
        }

        private fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) != null) return
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Archive compression", NotificationManager.IMPORTANCE_LOW),
            )
        }

        private fun buildNotification(
            context: Context,
            title: String,
            text: String,
            percent: Int,
        ): Notification {
            val open = PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val stop = PendingIntent.getService(
                context,
                3,
                Intent(context, CompressionService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_upload)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(open)
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .setProgress(100, percent, percent == 0)
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stop)
                .build()
        }
    }
}
