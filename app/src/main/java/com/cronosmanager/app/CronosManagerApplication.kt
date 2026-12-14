package com.cronosmanager.app

import android.app.Application
import android.system.Os
import java.io.File
import kotlin.concurrent.thread

class CronosManagerApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        val stateDir = File(filesDir, "hatchzip-state").apply { mkdirs() }
        runCatching { Os.setenv("HATCHZIP_STATE_DIR", stateDir.absolutePath, true) }
        sweepOrphanedTempFiles()
    }

    private fun sweepOrphanedTempFiles() {
        val internalCache = cacheDir
        val externalCache = externalCacheDir
        thread(isDaemon = true, name = "cronos-cache-sweep") {
            val staleCutoff = System.currentTimeMillis() - 24L * 60L * 60L * 1000L
            runCatching {
                internalCache?.listFiles()?.forEach { entry ->
                    val name = entry.name
                    when {
                        // Orphaned transfer/APK staging folders or files from a previous killed session
                        name.startsWith("priv-transfer-") ||
                            name.startsWith("mount-transfer-") ||
                            name.startsWith("saf-to-priv-") ||
                            name.startsWith("cronos_align_") ||
                            name.startsWith("cronos_sign_") ||
                            name.startsWith("cronos_patch_align_") ||
                            name.startsWith("cronos_patch_sign_") -> {
                            entry.deleteRecursively()
                        }
                        // Prune stale cached SAF/incoming/privileged-open copies older than 24h
                        entry.isDirectory && (name == "saf" || name == "incoming" || name == "privileged-open") -> {
                            pruneOldFiles(entry, staleCutoff)
                        }
                    }
                }
                externalCache?.let { ext ->
                    val privOpen = File(ext, "privileged-open")
                    if (privOpen.isDirectory) pruneOldFiles(privOpen, staleCutoff)
                }
            }
        }
    }

    private fun pruneOldFiles(dir: File, cutoffMillis: Long) {
        dir.listFiles()?.forEach { child ->
            if (child.lastModified() < cutoffMillis) {
                child.deleteRecursively()
            }
        }
    }
}
