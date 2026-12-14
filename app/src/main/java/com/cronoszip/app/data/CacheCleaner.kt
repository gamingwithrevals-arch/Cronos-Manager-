package com.cronoszip.app.data

import android.app.usage.StorageStatsManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.os.storage.StorageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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

data class CacheCleanProgress(
    val running: Boolean,
    val currentLabel: String,
    val doneCount: Int,
    val totalCount: Int,
    val freedSoFar: Long,
) {
    val fraction: Float
        get() = if (totalCount <= 0) 0f else (doneCount.toFloat() / totalCount.toFloat()).coerceIn(0f, 1f)
}

data class CacheCleanResult(
    val freedBytes: Long,
    val beforeCacheBytes: Long,
    val afterCacheBytes: Long,
    val method: String,
    val clearedApps: Int = 0,
    val skippedApps: Int = 0,
)

object CacheCleaner {

    private val SAFE_PKG_REGEX = Regex("^[a-zA-Z0-9._]+$")
    private val _progress = MutableStateFlow<CacheCleanProgress?>(null)
    val progress: StateFlow<CacheCleanProgress?> = _progress.asStateFlow()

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

    suspend fun cleanApp(context: Context, packageName: String, label: String = packageName): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            if (!SAFE_PKG_REGEX.matches(packageName) || packageName == context.packageName) {
                throw IllegalArgumentException("Cannot clear cache for this package.")
            }
            val status = PrivilegedFileAccess.detect(forceRefresh = true)
            if (!PrivilegedFileAccess.isRootActive() && !status.shizukuPermission) {
                throw SecurityException("Grant Shizuku or Root access first.")
            }

            _progress.value = CacheCleanProgress(
                running = true,
                currentLabel = label,
                doneCount = 0,
                totalCount = 1,
                freedSoFar = 0L,
            )

            try {
                val before = queryPackageCache(context, packageName)
                cleanSinglePackageFast(packageName)
                delay(300L)
                val after = queryPackageCache(context, packageName)
                val freed = (before - after).coerceAtLeast(0L)
                _progress.value = CacheCleanProgress(
                    running = false,
                    currentLabel = label,
                    doneCount = 1,
                    totalCount = 1,
                    freedSoFar = freed,
                )
                StorageAnalyzerCache.invalidate()
                freed
            } finally {
                _progress.value = null
            }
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

            val targetApps = beforeScan.apps.filter {
                it.packageName != ownPkg && SAFE_PKG_REGEX.matches(it.packageName)
            }
            val totalSteps = targetApps.size + 1

            var freedRunning = 0L
            var clearedCount = 0
            var skippedCount = 0

            try {
                // Step 1: Global system cache trim (fast, capped timeout so it never hangs)
                _progress.value = CacheCleanProgress(
                    running = true,
                    currentLabel = "System cache trim",
                    doneCount = 0,
                    totalCount = totalSteps,
                    freedSoFar = 0L,
                )
                PrivilegedFileAccess.runElevatedShell(
                    script = "pm trim-caches 4096G >/dev/null 2>&1 || true",
                    timeoutMillis = 10_000L,
                )

                // Step 2: App-by-app safe cache cleanup with live progress and per-app timeout
                targetApps.forEachIndexed { index, app ->
                    _progress.value = CacheCleanProgress(
                        running = true,
                        currentLabel = app.label,
                        doneCount = index + 1,
                        totalCount = totalSteps,
                        freedSoFar = freedRunning,
                    )
                    val beforeApp = queryPackageCache(context, app.packageName)
                    val ok = cleanSinglePackageFast(app.packageName)
                    val afterApp = queryPackageCache(context, app.packageName)
                    val delta = (beforeApp - afterApp).coerceAtLeast(0L)
                    freedRunning += delta
                    if (ok || delta > 0L) clearedCount++ else skippedCount++
                }

                _progress.value = CacheCleanProgress(
                    running = true,
                    currentLabel = "Finishing…",
                    doneCount = totalSteps,
                    totalCount = totalSteps,
                    freedSoFar = freedRunning,
                )
                delay(400L)

                val afterSpace = readDeviceStorageSpace(context, rootPath)
                val afterScan = scan(context)

                val freedFromSpace = (afterSpace.free - beforeSpace.free).coerceAtLeast(0L)
                val freedFromStats = (beforeScan.totalCacheBytes - afterScan.totalCacheBytes).coerceAtLeast(0L)
                val freed = maxOf(freedFromSpace, freedFromStats, freedRunning)

                StorageAnalyzerCache.invalidate()

                CacheCleanResult(
                    freedBytes = freed,
                    beforeCacheBytes = beforeScan.totalCacheBytes,
                    afterCacheBytes = afterScan.totalCacheBytes,
                    method = method,
                    clearedApps = clearedCount,
                    skippedApps = skippedCount,
                )
            } finally {
                _progress.value = null
            }
        }
    }

    private fun cleanSinglePackageFast(packageName: String): Boolean {
        // 1) Clear external /Android/data/<pkg>/cache only (fast 6s cap, never touches app data)
        val extOk = PrivilegedFileAccess.runElevatedShell(
            script = "if [ -d '/storage/emulated/0/Android/data/$packageName/cache' ]; then rm -rf '/storage/emulated/0/Android/data/$packageName/cache/'* '/storage/emulated/0/Android/data/$packageName/cache/'.[!.]* 2>/dev/null || true; fi",
            timeoutMillis = 6_000L,
        ).isSuccess

        // 2) Clear internal app cache via Android's cache-only command (fast 5s cap)
        val pmOk = PrivilegedFileAccess.runElevatedShell(
            script = "pm clear --cache-only '$packageName' >/dev/null 2>&1 || true",
            timeoutMillis = 5_000L,
        ).isSuccess

        return extOk || pmOk
    }

    private fun queryPackageCache(context: Context, packageName: String): Long {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !hasUsageStatsPermission(context)) return 0L
        val statsManager = context.getSystemService(StorageStatsManager::class.java) ?: return 0L
        return runCatching {
            statsManager.queryStatsForPackage(StorageManager.UUID_DEFAULT, packageName, Process.myUserHandle()).cacheBytes
        }.getOrDefault(0L)
    }
}
