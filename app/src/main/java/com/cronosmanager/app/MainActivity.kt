package com.cronosmanager.app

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
import com.cronosmanager.app.ui.CronosApp
import com.cronosmanager.app.ui.screens.BrowseRequest
import com.cronosmanager.app.ui.screens.BrowseRequests
import com.cronosmanager.app.ui.theme.CronosManagerTheme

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
        if (intent?.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) {
            val usbVol = VolumeMonitor.listRemovableVolumes(this).firstOrNull { it.isUsb }
                ?: VolumeMonitor.listRemovableVolumes(this).firstOrNull()
            BrowseRequests.pending = BrowseRequest(folder = usbVol?.path)
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            AppIconManager.applyPendingIfNeeded(this)
        }
    }
}
