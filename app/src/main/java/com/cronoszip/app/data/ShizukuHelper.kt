package com.cronoszip.app.data

import android.content.pm.PackageManager
import rikka.shizuku.Shizuku

object ShizukuHelper {
    fun isRunning(): Boolean = Shizuku.pingBinder()

    fun hasPermission(): Boolean {
        if (!isRunning()) return false
        return Shizuku.isPreV11() ||
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }

    fun requestPermission(requestCode: Int = 4409) {
        if (isRunning() &&
            !Shizuku.isPreV11() &&
            Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED
        ) {
            Shizuku.requestPermission(requestCode)
        }
    }

    fun isProtectedAndroidSubdir(path: String): Boolean {
        val lower = path.lowercase()
        return lower.contains("/android/data") || lower.contains("/android/obb")
    }
}
