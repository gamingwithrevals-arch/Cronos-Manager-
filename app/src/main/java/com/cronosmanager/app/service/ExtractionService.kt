package com.cronosmanager.app.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager

/**
 * Keeps the process at foreground priority with a partial WakeLock while single or batch
 * extractions run so Android Doze does not throttle CPU or FUSE I/O when the screen turns off.
 */
class ExtractionService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ExtractionNotifications.ensureChannel(this)
        val notification = ExtractionNotifications.ongoing(this, "Extracting archive", "Starting…", percent = null)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                ExtractionNotifications.PROGRESS_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            startForeground(ExtractionNotifications.PROGRESS_ID, notification)
        }
        acquireWakeLock()
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        releaseWakeLock()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(startId)
    }

    override fun onDestroy() {
        releaseWakeLock()
        super.onDestroy()
    }

    private fun acquireWakeLock() {
        val current = wakeLock
        if (current != null && current.isHeld) return
        val pm = getSystemService(PowerManager::class.java) ?: return
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CronosManager:Extraction").apply {
            setReferenceCounted(false)
            runCatching { acquire(6L * 60L * 60L * 1000L) }
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.let { wl ->
            runCatching { if (wl.isHeld) wl.release() }
        }
        wakeLock = null
    }

    companion object {
        fun start(context: Context) {
            context.startForegroundService(Intent(context, ExtractionService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, ExtractionService::class.java))
        }
    }
}
