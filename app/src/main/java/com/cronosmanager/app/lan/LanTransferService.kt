package com.cronosmanager.app.lan

import androidx.compose.runtime.Immutable
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.cronosmanager.app.MainActivity
import com.cronosmanager.app.util.formatBytes
import com.cronosmanager.app.util.formatDuration
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

@Immutable
data class ClientTransferRecord(
    val title: String,
    val directionLabel: String,
    val totalBytes: Long,
    val timestampMs: Long,
)

data class LanTransferUiState(
    val active: Boolean = false,
    val progress: LanProgress? = null,
    val lastMessage: String? = null,
    val lastError: Boolean = false,
    val completedTick: Int = 0,
    val recentHistory: List<ClientTransferRecord> = emptyList(),
)

/**
 * Coordinates background LAN Receive / Send transfers independently of UI screen lifecycle.
 * Uses a dedicated FTP connection per transfer so users can browse, switch tabs, or lock
 * their screen while transferring 60 GB+ files at full Wi-Fi speed.
 */
object LanTransferManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = AtomicBoolean(false)

    private val _state = MutableStateFlow(LanTransferUiState())
    val state: StateFlow<LanTransferUiState> = _state.asStateFlow()

    val isRunning: Boolean
        get() = running.get()

    fun clearMessage() {
        _state.value = _state.value.copy(lastMessage = null, lastError = false)
    }

    fun cancel() {
        LanTransfer.cancel()
    }

    fun startReceive(
        context: Context,
        host: String,
        port: Int,
        password: String,
        entries: List<RemoteEntry>,
        move: Boolean,
        destinationDir: File = LanTransfer.inbox(),
    ): Boolean {
        if (!running.compareAndSet(false, true)) return false
        val appContext = context.applicationContext
        val initial = LanProgress(
            title = if (move) "Moving to phone" else "Receiving",
            currentFile = entries.firstOrNull()?.name.orEmpty(),
            doneBytes = 0L,
            totalBytes = entries.sumOf { if (it.directory) 0L else it.size.coerceAtLeast(0L) },
            speedBytesPerSec = 0.0,
            doneItems = 0,
            totalItems = entries.size,
            statusNote = "Connecting…",
        )
        _state.value = _state.value.copy(active = true, progress = initial, lastMessage = null, lastError = false)
        LanTransferService.start(appContext)
        LanTransferService.updateProgress(appContext, initial, force = true)

        scope.launch {
            var message = ""
            var isError = false
            var recorded: ClientTransferRecord? = null
            var lastTotal = 0L
            try {
                FtpRemote(host, port, password, LanShare.friendlyDeviceName()).use { remote ->
                    remote.connect()
                    val count = LanTransfer.receive(
                        remote = remote,
                        entries = entries,
                        move = move,
                        destinationDir = destinationDir,
                    ) { p ->
                        lastTotal = p.totalBytes.coerceAtLeast(p.doneBytes)
                        _state.value = _state.value.copy(progress = p)
                        LanTransferService.updateProgress(appContext, p)
                    }
                    val destLabel = if (destinationDir.absolutePath == LanTransfer.inbox().absolutePath) {
                        "Download/CronosManager"
                    } else {
                        destinationDir.name.ifBlank { destinationDir.absolutePath }
                    }
                    val label = if (entries.size == 1) entries.first().name else "$count items"
                    recorded = ClientTransferRecord(
                        title = label,
                        directionLabel = if (move) "Moved to phone" else "Received",
                        totalBytes = lastTotal,
                        timestampMs = System.currentTimeMillis(),
                    )
                    message = "${if (move) "Moved" else "Saved"} $count item(s) to $destLabel"
                }
            } catch (e: Exception) {
                isError = true
                message = e.message ?: "Transfer failed."
            } finally {
                running.set(false)
                LanTransferService.stop(appContext)
                val updatedHistory = recorded?.let { rec ->
                    (listOf(rec) + _state.value.recentHistory).take(8)
                } ?: _state.value.recentHistory
                _state.value = _state.value.copy(
                    active = false,
                    progress = null,
                    lastMessage = message,
                    lastError = isError,
                    completedTick = _state.value.completedTick + 1,
                    recentHistory = updatedHistory,
                )
            }
        }
        return true
    }

    fun startSend(
        context: Context,
        host: String,
        port: Int,
        password: String,
        localFile: File,
        remoteDir: String,
        move: Boolean,
        onCompleteSuccess: () -> Unit = {},
    ): Boolean = startSendBatch(
        context = context,
        host = host,
        port = port,
        password = password,
        localFiles = listOf(localFile),
        remoteDir = remoteDir,
        move = move,
        onCompleteSuccess = onCompleteSuccess,
    )

    fun startSendBatch(
        context: Context,
        host: String,
        port: Int,
        password: String,
        localFiles: List<File>,
        remoteDir: String,
        move: Boolean,
        remoteNames: Map<String, String> = emptyMap(),
        cleanupAfter: List<File> = emptyList(),
        onCompleteSuccess: () -> Unit = {},
    ): Boolean {
        if (localFiles.isEmpty()) return false
        if (!running.compareAndSet(false, true)) return false
        val appContext = context.applicationContext
        val firstName = remoteNames[localFiles.first().absolutePath] ?: localFiles.first().name
        val initial = LanProgress(
            title = if (move) "Moving to device" else "Sending",
            currentFile = firstName,
            doneBytes = 0L,
            totalBytes = localFiles.sumOf { if (it.isFile) it.length() else 0L },
            speedBytesPerSec = 0.0,
            doneItems = 0,
            totalItems = localFiles.size,
            statusNote = "Connecting…",
        )
        _state.value = _state.value.copy(active = true, progress = initial, lastMessage = null, lastError = false)
        LanTransferService.start(appContext)
        LanTransferService.updateProgress(appContext, initial, force = true)

        scope.launch {
            var message = ""
            var isError = false
            var recorded: ClientTransferRecord? = null
            var lastTotal = 0L
            try {
                FtpRemote(host, port, password, LanShare.friendlyDeviceName()).use { remote ->
                    remote.connect()
                    val sentCount = LanTransfer.sendBatch(
                        remote = remote,
                        locals = localFiles,
                        remoteDir = remoteDir,
                        move = move,
                        remoteNames = remoteNames,
                    ) { p ->
                        lastTotal = p.totalBytes.coerceAtLeast(p.doneBytes)
                        _state.value = _state.value.copy(progress = p)
                        LanTransferService.updateProgress(appContext, p)
                    }
                    onCompleteSuccess()
                    val label = if (localFiles.size == 1) firstName else "$sentCount items"
                    recorded = ClientTransferRecord(
                        title = label,
                        directionLabel = if (move) "Moved to device" else "Sent",
                        totalBytes = lastTotal,
                        timestampMs = System.currentTimeMillis(),
                    )
                    message = "Sent $label to $remoteDir"
                }
            } catch (e: Exception) {
                isError = true
                message = e.message ?: "Transfer failed."
            } finally {
                cleanupAfter.forEach { tmp -> runCatching { tmp.delete() } }
                running.set(false)
                LanTransferService.stop(appContext)
                val updatedHistory = recorded?.let { rec ->
                    (listOf(rec) + _state.value.recentHistory).take(8)
                } ?: _state.value.recentHistory
                _state.value = _state.value.copy(
                    active = false,
                    progress = null,
                    lastMessage = message,
                    lastError = isError,
                    completedTick = _state.value.completedTick + 1,
                    recentHistory = updatedHistory,
                )
            }
        }
        return true
    }
}

/**
 * Foreground service keeping client LAN transfers awake with CPU WakeLock + Wi-Fi Low-Latency
 * lock and a live notification progress bar with a 1-tap Cancel button.
 */
class LanTransferService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannel(this)
        if (intent?.action == ACTION_CANCEL) {
            LanTransferManager.cancel()
            releaseLocks()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
            return START_NOT_STICKY
        }

        val current = LanTransferManager.state.value.progress
        val notif = if (current != null) {
            buildProgressNotification(this, current)
        } else {
            buildSimpleNotification(this, "Cronos Share transfer", "Preparing…", 0)
        }
        promoteToForeground(notif)

        if (!LanTransferManager.isRunning) {
            releaseLocks()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        acquireLocks()
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        LanTransferManager.cancel()
        releaseLocks()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(startId)
    }

    override fun onDestroy() {
        releaseLocks()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun promoteToForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    @Suppress("DEPRECATION")
    private fun acquireLocks() {
        if (wakeLock?.isHeld != true) {
            val power = getSystemService(PowerManager::class.java)
            wakeLock = power?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CronosManager:lan-xfer")?.apply {
                setReferenceCounted(false)
                acquire(WAKELOCK_TIMEOUT_MS)
            }
        }
        if (wifiLock?.isHeld != true) {
            val wifi = applicationContext.getSystemService(WifiManager::class.java)
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = wifi?.createWifiLock(mode, "CronosManager:lan-xfer")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    private fun releaseLocks() {
        runCatching { wakeLock?.let { if (it.isHeld) it.release() } }
        wakeLock = null
        runCatching { wifiLock?.let { if (it.isHeld) it.release() } }
        wifiLock = null
    }

    companion object {
        const val ACTION_CANCEL = "com.cronosmanager.app.lan.CANCEL_TRANSFER"
        private const val CHANNEL_ID = "lan_transfer_progress"
        private const val NOTIF_ID = 4202
        private const val WAKELOCK_TIMEOUT_MS = 4 * 60 * 60 * 1000L
        private const val NOTIF_THROTTLE_MS = 400L

        @Volatile
        private var lastNotifAt = 0L

        fun start(context: Context) {
            lastNotifAt = 0L
            runCatching {
                ContextCompat.startForegroundService(context, Intent(context, LanTransferService::class.java))
            }
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, LanTransferService::class.java))
            }
        }

        fun updateProgress(context: Context, p: LanProgress, force: Boolean = false) {
            val now = SystemClock.elapsedRealtime()
            if (!force && now - lastNotifAt < NOTIF_THROTTLE_MS) return
            lastNotifAt = now
            ensureChannel(context)
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            runCatching {
                nm.notify(NOTIF_ID, buildProgressNotification(context, p))
            }
        }

        private fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) != null) return
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "LAN transfers", NotificationManager.IMPORTANCE_LOW),
            )
        }

        private fun buildProgressNotification(context: Context, p: LanProgress): Notification {
            val pct = (p.fraction * 100f).toInt().coerceIn(0, 100)
            val speed = if (p.speedBytesPerSec > 1024.0) " · ${formatBytes(p.speedBytesPerSec.toLong())}/s" else ""
            val eta = if (p.etaSeconds > 0L) " · ${formatDuration(p.etaSeconds)} left" else ""
            val title = "${p.title} · $pct%$speed"
            val detail = p.statusNote ?: buildString {
                append(p.currentFile.ifBlank { "Transferring…" })
                if (p.totalBytes > 0L) {
                    append(" (${formatBytes(p.doneBytes)} / ${formatBytes(p.totalBytes)}$eta)")
                }
            }
            return buildSimpleNotification(context, title, detail, pct)
        }

        private fun buildSimpleNotification(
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
            val cancel = PendingIntent.getService(
                context,
                2,
                Intent(context, LanTransferService::class.java).setAction(ACTION_CANCEL),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(open)
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .setProgress(100, percent, percent == 0)
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancel", cancel)
                .build()
        }
    }
}
