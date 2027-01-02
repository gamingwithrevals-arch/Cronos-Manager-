package com.cronosmanager.app

import com.cronosmanager.app.ui.components.MotionPrefs
import android.content.Intent
import android.graphics.Color
import android.hardware.usb.UsbManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.cronosmanager.app.data.AppIconManager
import com.cronosmanager.app.data.VolumeMonitor
import com.cronosmanager.app.download.DownloadNavigationBridge
import com.cronosmanager.app.download.DownloadService
import com.cronosmanager.app.ui.CronosApp
import com.cronosmanager.app.ui.screens.BrowseRequest
import com.cronosmanager.app.ui.screens.BrowseRequests
import androidx.compose.runtime.LaunchedEffect
import com.cronosmanager.app.ui.theme.CronosManagerTheme
import com.cronosmanager.app.ui.theme.IsLightTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIncomingIntent(intent)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContent {
            CronosManagerTheme {
                val light = IsLightTheme
                LaunchedEffect(light) {
                    val style = if (light) {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    }
                    enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                }
                CronosApp()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.action == DownloadService.ACTION_OPEN_DOWNLOADS ||
            intent.getBooleanExtra(DownloadService.EXTRA_OPEN_DOWNLOADS, false)
        ) {
            intent.removeExtra(DownloadService.EXTRA_OPEN_DOWNLOADS)
            if (intent.action == DownloadService.ACTION_OPEN_DOWNLOADS) {
                intent.action = null
            }
            DownloadNavigationBridge.requestOpen()
            return
        }
        if (intent.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) {
            val volumes = VolumeMonitor.listRemovableVolumes(this)
            val usbVol = volumes.firstOrNull { it.isUsb } ?: volumes.firstOrNull()
            BrowseRequests.pending = BrowseRequest(folder = usbVol?.path)
        }
    }

    override fun onResume() {
        super.onResume()
        MotionPrefs.syncFromSystem(this)
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            AppIconManager.applyPendingIfNeeded(this)
        }
    }
}
