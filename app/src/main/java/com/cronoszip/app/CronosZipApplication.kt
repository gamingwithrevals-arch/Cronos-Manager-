package com.cronoszip.app

import android.app.Application
import android.system.Os
import java.io.File

class CronosZipApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        val stateDir = File(filesDir, "hatchzip-state").apply { mkdirs() }
        runCatching { Os.setenv("HATCHZIP_STATE_DIR", stateDir.absolutePath, true) }
    }
}
