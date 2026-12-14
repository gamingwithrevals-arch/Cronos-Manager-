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
    val clearedApps: Int = 0,
)

object CacheCleaner {

    private val SAFE_PKG_REGEX = Regex("^[a-zA-Z0-9._]+$")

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

    suspend fun cleanApp(context: Context, packageName: String): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            if (!SAFE_PKG_REGEX.matches(packageName) || packageName == context.packageName) {
                throw IllegalArgumentException("Cannot clear cache for this package.")
            }
            val status = PrivilegedFileAccess.detect(forceRefresh = true)
            if (!PrivilegedFileAccess.isRootActive() && !status.shizukuPermission) {
                throw SecurityException("Grant Shizuku or Root access first.")
            }
            val before = queryPackageCache(context, packageName)
            val script = buildString {
                appendLine("cmd package clear --cache-only '$packageName' >/dev/null 2>&1 || pm clear --cache-only '$packageName' >/dev/null 2>&1 || true")
                appendLine("if [ -d '/storage/emulated/0/Android/data/$packageName/cache' ]; then rm -rf '/storage/emulated/0/Android/data/$packageName/cache/'* '/storage/emulated/0/Android/data/$packageName/cache/'.[!.]* 2>/dev/null || true; fi")
                appendLine("true")
            }
            PrivilegedFileAccess.runElevatedShell(script).getOrThrow()
            delay(350L)
            val after = queryPackageCache(context, packageName)
            StorageAnalyzerCache.invalidate()
            (before - after).coerceAtLeast(0L)
        }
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
            val ownPkg = context.packageName

            // Collect valid target packages (excluding our own app so we never interrupt ourselves)
            val targetPkgs = beforeScan.apps
                .map { it.packageName }
                .filter { it != ownPkg && SAFE_PKG_REGEX.matches(it) }

            // 3-stage safe cache clean in a single elevated shell script:
            // 1) Global pm trim-caches (internal system cache)
            // 2) Per-app cmd package clear --cache-only (Android 14+ stubborn app caches)
            // 3) External /Android/data/<pkg>/cache/* cleanup (only cache folder, never app data)
            val script = buildString {
                appendLine("pm trim-caches 999999999999 >/dev/null 2>&1 || pm trim-caches 4096G >/dev/null 2>&1 || true")
                for (pkg in targetPkgs) {
                    appendLine("cmd package clear --cache-only '$pkg' >/dev/null 2>&1 || pm clear --cache-only '$pkg' >/dev/null 2>&1 || true")
                    appendLine("if [ -d '/storage/emulated/0/Android/data/$pkg/cache' ]; then rm -rf '/storage/emulated/0/Android/data/$pkg/cache/'* '/storage/emulated/0/Android/data/$pkg/cache/'.[!.]* 2>/dev/null || true; fi")
                }
                appendLine("true")
            }

            PrivilegedFileAccess.runElevatedShell(script).getOrThrow()

            // Give Android's StorageStats a brief moment to settle after cache trim
            delay(650L)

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
                clearedApps = targetPkgs.size,
            )
        }
    }

    private fun queryPackageCache(context: Context, packageName: String): Long {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !hasUsageStatsPermission(context)) return 0L
        val statsManager = context.getSystemService(StorageStatsManager::class.java) ?: return 0L
        return runCatching {
            statsManager.queryStatsForPackage(StorageManager.UUID_DEFAULT, packageName, Process.myUserHandle()).cacheBytes
        }.getOrDefault(0L)
    }
}
