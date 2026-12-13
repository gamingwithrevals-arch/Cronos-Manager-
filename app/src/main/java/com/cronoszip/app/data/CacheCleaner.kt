package com.cronoszip.app.data

import android.app.usage.StorageStatsManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.os.storage.StorageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

data class AppCacheEntry(
    val packageName: String,
    val label: String,
    val cacheBytes: Long,
)

data class CacheScanReport(
    val totalCacheBytes: Long,
    val apps: List<AppCacheEntry>,
    val hasUsageAccess: Boolean,
)

data class CacheCleanResult(
    val freedBytes: Long,
    val beforeCacheBytes: Long,
    val afterCacheBytes: Long,
    val method: String,
)

object CacheCleaner {

    suspend fun scan(context: Context): CacheScanReport = withContext(Dispatchers.IO) {
        val usageGranted = hasUsageStatsPermission(context)
        if (!usageGranted || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return@withContext CacheScanReport(
                totalCacheBytes = 0L,
                apps = emptyList(),
                hasUsageAccess = usageGranted,
            )
        }
        val pm = context.packageManager
        val statsManager = context.getSystemService(StorageStatsManager::class.java)
            ?: return@withContext CacheScanReport(0L, emptyList(), true)
        val user = Process.myUserHandle()
        val packages = runCatching { pm.getInstalledApplications(PackageManager.MATCH_ALL) }
            .getOrElse { emptyList() }

        val entries = ArrayList<AppCacheEntry>()
        var total = 0L
        for (app in packages) {
            val cache = runCatching {
                val stats = statsManager.queryStatsForPackage(StorageManager.UUID_DEFAULT, app.packageName, user)
                stats.cacheBytes
            }.getOrDefault(0L)
            if (cache > 0L) {
                total += cache
                if (cache >= 512L * 1024L) {
                    val label = runCatching { pm.getApplicationLabel(app).toString() }
                        .getOrDefault(app.packageName)
                        .ifBlank { app.packageName }
                    entries.add(AppCacheEntry(app.packageName, label, cache))
                }
            }
        }
        entries.sortByDescending { it.cacheBytes }
        CacheScanReport(
            totalCacheBytes = total,
            apps = entries,
            hasUsageAccess = true,
        )
    }

    suspend fun cleanAll(context: Context, rootPath: String): Result<CacheCleanResult> = withContext(Dispatchers.IO) {
        runCatching {
            val status = PrivilegedFileAccess.detect(forceRefresh = true)
            val method = when {
                PrivilegedFileAccess.isRootActive() -> "Root"
                status.shizukuPermission -> "Shizuku"
                else -> throw SecurityException("Grant Shizuku or Root access first to trim app caches.")
            }

            val beforeSpace = readDeviceStorageSpace(context, rootPath)
            val beforeScan = scan(context)

            // Safe official Android PackageManager command: trims temporary app caches only.
            // Never touches user data, accounts, or app settings.
            PrivilegedFileAccess.runElevatedShell("pm trim-caches 4096G").getOrThrow()

            // Give Android's StorageStats a brief moment to settle after cache trim
            delay(500L)

            val afterSpace = readDeviceStorageSpace(context, rootPath)
            val afterScan = scan(context)

            val freedFromSpace = (afterSpace.free - beforeSpace.free).coerceAtLeast(0L)
            val freedFromStats = (beforeScan.totalCacheBytes - afterScan.totalCacheBytes).coerceAtLeast(0L)
            val freed = maxOf(freedFromSpace, freedFromStats)

            StorageAnalyzerCache.invalidate()

            CacheCleanResult(
                freedBytes = freed,
                beforeCacheBytes = beforeScan.totalCacheBytes,
                afterCacheBytes = afterScan.totalCacheBytes,
                method = method,
            )
        }
    }
}
