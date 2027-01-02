package com.cronosmanager.app

import com.cronosmanager.app.util.clearArchiveSignatureCache
import com.cronosmanager.app.ui.screens.clearFolderSizeCache
import com.cronosmanager.app.ui.components.MotionPrefs
import com.cronosmanager.app.data.StorageAnalyzerCache
import com.cronosmanager.app.data.FileScan
import com.cronosmanager.app.util.CrashLog
import com.cronosmanager.app.data.AppPrefs
import com.cronosmanager.app.download.DownloadManager
import android.app.Application
import android.content.ComponentCallbacks2
import android.system.Os
import com.cronosmanager.app.ui.screens.trimFileThumbCache
import com.cronosmanager.app.data.InstalledApps
import java.io.File
import kotlin.concurrent.thread

class CronosManagerApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        AppPrefs.load(this)
        MotionPrefs.syncFromSystem(this)
        CrashLog.install(this)
        val stateDir = File(filesDir, "hatchzip-state").apply { mkdirs() }
        runCatching { Os.setenv("HATCHZIP_STATE_DIR", stateDir.absolutePath, true) }
        DownloadManager.init(this)
        sweepOrphanedTempFiles()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            val evictAll = level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
            trimFileThumbCache(evictAll)
            InstalledApps.trimIconCache(evictAll)
            if (evictAll) {
                FileScan.clearCaches()
                StorageAnalyzerCache.invalidate()
                clearFolderSizeCache()
                clearArchiveSignatureCache()
            }
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        trimFileThumbCache(evictAll = true)
        InstalledApps.trimIconCache(evictAll = true)
        FileScan.clearCaches()
        StorageAnalyzerCache.invalidate()
        clearFolderSizeCache()
        clearArchiveSignatureCache()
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
                            name.startsWith("cronos_patch_sign_") ||
                            name.startsWith("archive_paste_") ||
                            name.startsWith("doc_view_") -> {
                            entry.deleteRecursively()
                        }
                        // Prune stale cached SAF/incoming/privileged-open copies older than 24h
                        entry.isDirectory && (name == "saf" || name == "incoming" || name == "privileged-open" || name == "archive_preview" || name == "lan_share_stage") -> {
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
