package com.cronosmanager.app.lan

import com.cronosmanager.app.util.formatDuration
import com.cronosmanager.app.util.formatBytes
import android.os.SystemClock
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
import android.os.Environment
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.cronosmanager.app.util.hasStorageAccess
import java.net.BindException
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Collections
import java.security.SecureRandom
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object LanShare {
    const val DEFAULT_PORT = 2121

    data class Status(
        val running: Boolean = false,
        val addresses: List<String> = emptyList(),
        val port: Int = DEFAULT_PORT,
        val password: String? = null,
        val readOnly: Boolean = false,
        val error: String? = null,
    )

    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status.asStateFlow()

    private val _activity = MutableStateFlow(LanServerActivity())
    val activity: StateFlow<LanServerActivity> = _activity.asStateFlow()

    fun publish(value: Status) {
        _status.value = value
    }

    fun publishActivity(value: LanServerActivity) {
        _activity.value = value
    }

    fun friendlyDeviceName(): String {
        val model = Build.MODEL?.trim().orEmpty()
        val mfr = Build.MANUFACTURER?.trim().orEmpty()
        return when {
            model.isEmpty() -> "Cronos Phone"
            mfr.isNotEmpty() && !model.startsWith(mfr, ignoreCase = true) ->
                "${mfr.replaceFirstChar { it.uppercase(Locale.US) }} $model"
            else -> model
        }.take(42)
    }
}

class LanServerService : Service() {
    private var server: FtpServer? = null
    private var activePort: Int = LanShare.DEFAULT_PORT
    private var activePassword: String? = null
    private var activeReadOnly: Boolean = false
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var idleLabel: String = "Cronos Quick Share active"
    @Volatile
    private var lastActivityNotifAt: Long = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSharing()
            stopSelf()
            return START_NOT_STICKY
        }
        val requirePassword = intent?.getBooleanExtra(EXTRA_REQUIRE_PASSWORD, true) ?: true
        val readOnly = intent?.getBooleanExtra(EXTRA_READ_ONLY, false) ?: false
        if (server == null) {
            startSharing(requirePassword = requirePassword, readOnly = readOnly)
        } else {
            val addresses = localAddresses()
            LanShare.publish(
                LanShare.Status(
                    running = true,
                    addresses = addresses,
                    port = activePort,
                    password = activePassword,
                    readOnly = activeReadOnly,
                ),
            )
        }
        return START_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        stopSharing()
        stopSelf(startId)
    }

    override fun onDestroy() {
        stopSharing()
        super.onDestroy()
    }

    private fun startSharing(requirePassword: Boolean, readOnly: Boolean) {
        ensureChannel()
        promoteToForeground(notification("Starting…"))

        if (!hasStorageAccess(this)) {
            release()
            LanShare.publish(
                LanShare.Status(
                    error = "Turn on All files access first so other devices can see your files.",
                ),
            )
            stopSelf()
            return
        }

        val addresses = localAddresses()
        val root = Environment.getExternalStorageDirectory()
        val sessionPin = if (requirePassword) generateSessionPin() else null
        var boundPort = -1
        var lastError: Exception? = null

        for (candidate in LanShare.DEFAULT_PORT..(LanShare.DEFAULT_PORT + 8)) {
            try {
                val ftp = FtpServer(
                    root = root,
                    port = candidate,
                    password = sessionPin,
                    readOnly = readOnly,
                    deviceName = LanShare.friendlyDeviceName(),
                    onActivity = { act ->
                        LanShare.publishActivity(act)
                        updateActivityNotification(act)
                    },
                )
                ftp.start()
                server = ftp
                boundPort = candidate
                break
            } catch (e: BindException) {
                lastError = e
            } catch (e: Exception) {
                lastError = e
                break
            }
        }

        if (boundPort < 0) {
            release()
            LanShare.publish(
                LanShare.Status(error = "Could not start sharing: ${lastError?.message ?: "port unavailable"}"),
            )
            stopSelf()
            return
        }

        activePort = boundPort
        activePassword = sessionPin
        activeReadOnly = readOnly
        acquireLocks()
        val modeTag = buildString {
            append(if (sessionPin != null) "PIN protected" else "Open access")
            if (readOnly) append(" · Read-only")
        }
        val label = addresses.firstOrNull()?.let { "ftp://$it:$boundPort · $modeTag" } ?: "Port $boundPort · $modeTag"
        idleLabel = label
        LanShare.publishActivity(LanServerActivity())
        LanDiscovery.startBroadcast(
            deviceName = LanShare.friendlyDeviceName(),
            ftpPort = boundPort,
            pinRequired = sessionPin != null,
            readOnly = readOnly,
        )
        promoteToForeground(notification(label))
        LanShare.publish(
            LanShare.Status(
                running = true,
                addresses = addresses,
                port = boundPort,
                password = sessionPin,
                readOnly = readOnly,
            ),
        )
    }

    private fun generateSessionPin(): String {
        val rng = SecureRandom()
        return String.format(Locale.US, "%06d", rng.nextInt(1_000_000))
    }

    private fun stopSharing() {
        release()
        LanShare.publish(LanShare.Status())
        LanShare.publishActivity(LanServerActivity())
    }

    private fun updateActivityNotification(act: LanServerActivity) {
        val now = SystemClock.elapsedRealtime()
        val xfer = act.activeTransfer
        if (xfer != null && (now - lastActivityNotifAt) < 450L) return
        lastActivityNotifAt = now
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val notif = if (xfer != null) {
            val pct = (xfer.fraction * 100f).toInt().coerceIn(0, 100)
            val speed = if (xfer.speedBytesPerSec > 1024.0) " · ${formatBytes(xfer.speedBytesPerSec.toLong())}/s" else ""
            val eta = if (xfer.etaSeconds > 0L) " · ${formatDuration(xfer.etaSeconds)} left" else ""
            val title = "${xfer.mode.serverLabel} · $pct%$speed"
            val detail = buildString {
                append(xfer.currentFile)
                if (xfer.totalBytes > 0L) {
                    append(" (${formatBytes(xfer.doneBytes)} / ${formatBytes(xfer.totalBytes)}$eta)")
                }
            }
            transferNotification(title, detail, pct)
        } else {
            val suffix = if (act.connectedPeers > 0) " · ${act.connectedPeers} device connected" else ""
            notification(idleLabel + suffix)
        }
        runCatching { nm.notify(NOTIFICATION_ID, notif) }
    }

    private fun transferNotification(title: String, text: String, percent: Int): Notification {
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        val stop = PendingIntent.getService(
            this,
            1,
            Intent(this, LanServerService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, percent, percent == 0)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stop)
            .build()
    }

    private fun release() {
        LanDiscovery.stopBroadcast()
        runCatching { server?.close() }
        server = null
        activePassword = null
        activeReadOnly = false
        runCatching { wakeLock?.let { if (it.isHeld) it.release() } }
        wakeLock = null
        runCatching { wifiLock?.let { if (it.isHeld) it.release() } }
        wifiLock = null
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    @Suppress("DEPRECATION")
    private fun acquireLocks() {
        val power = getSystemService(PowerManager::class.java)
        wakeLock = power?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CronosManager:lan")?.apply {
            setReferenceCounted(false)
            acquire(WAKELOCK_TIMEOUT_MS)
        }
        val wifi = applicationContext.getSystemService(WifiManager::class.java)
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            WifiManager.WIFI_MODE_FULL_LOW_LATENCY
        } else {
            WifiManager.WIFI_MODE_FULL_HIGH_PERF
        }
        wifiLock = wifi?.createWifiLock(mode, "CronosManager:lan")?.apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    private fun promoteToForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun notification(text: String): Notification {
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        val stop = PendingIntent.getService(
            this,
            1,
            Intent(this, LanServerService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("Cronos Quick Share active")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stop)
            .build()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "LAN sharing", NotificationManager.IMPORTANCE_LOW),
        )
    }

    private fun localAddresses(): List<String> {
        val interfaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull() ?: return emptyList()
        val scored = mutableListOf<Pair<Int, String>>()
        for (iface in Collections.list(interfaces)) {
            if (!iface.isUp || iface.isLoopback) continue
            val name = iface.name.lowercase(Locale.ROOT)
            val priority = when {
                name.startsWith("wlan") || name.startsWith("swlan") || name.startsWith("ap") || name.startsWith("softap") -> 0
                name.startsWith("eth") || name.startsWith("usb") || name.startsWith("rndis") -> 1
                name.startsWith("tun") || name.startsWith("ppp") || name.startsWith("rmnet") || name.startsWith("ccmni") -> 4
                else -> 2
            }
            for (addr in Collections.list(iface.inetAddresses)) {
                if (addr is Inet4Address && !addr.isLoopbackAddress) {
                    val host = addr.hostAddress ?: continue
                    val ipBonus = if (host.startsWith("192.168.")) 0 else 1
                    scored.add((priority * 2 + ipBonus) to host)
                }
            }
        }
        return scored.sortedBy { it.first }.map { it.second }.distinct()
    }

    companion object {
        const val ACTION_STOP = "com.cronosmanager.app.lan.STOP_SHARING"
        private const val CHANNEL_ID = "lan_share"
        private const val NOTIFICATION_ID = 4201
        private const val WAKELOCK_TIMEOUT_MS = 4 * 60 * 60 * 1000L

        private const val EXTRA_REQUIRE_PASSWORD = "extra_require_password"
        private const val EXTRA_READ_ONLY = "extra_read_only"

        fun start(
            context: Context,
            requirePassword: Boolean = true,
            readOnly: Boolean = false,
        ) {
            val intent = Intent(context, LanServerService::class.java).apply {
                putExtra(EXTRA_REQUIRE_PASSWORD, requirePassword)
                putExtra(EXTRA_READ_ONLY, readOnly)
            }
            runCatching { ContextCompat.startForegroundService(context, intent) }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, LanServerService::class.java)) }
        }
    }
}
