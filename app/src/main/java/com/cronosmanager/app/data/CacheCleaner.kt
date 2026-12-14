package com.cronosmanager.app.data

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
    val remainingApps: Int = 0,
)

data class SingleAppCleanResult(
    val freedBytes: Long,
    val remainingBytes: Long,
    val needsSystemSettings: Boolean,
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

    suspend fun cleanApp(
        context: Context,
        packageName: String,
        label: String = packageName,
    ): Result<SingleAppCleanResult> = withContext(Dispatchers.IO) {
        runCatching {
            if (!SAFE_PKG_REGEX.matches(packageName) || packageName == context.packageName) {
                throw IllegalArgumentException("Cannot clear cache for this package.")
            }
            val status = PrivilegedFileAccess.detect(forceRefresh = true)
            val isRoot = PrivilegedFileAccess.isRootActive()
            if (!isRoot && !status.shizukuPermission) {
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
                val extResult = cleanExternalCache(packageName)
                val privResult = if (isRoot) cleanPrivateCacheRoot(packageName) else null
                if (extResult.isFailure && (privResult == null || privResult.isFailure)) {
                    throw (privResult?.exceptionOrNull() ?: extResult.exceptionOrNull()
                        ?: IllegalStateException("Elevated cache clean command failed."))
                }
                delay(400L)
                val after = queryPackageCache(context, packageName)
                val freed = (before - after).coerceAtLeast(0L)
                StorageAnalyzerCache.invalidate()
                SingleAppCleanResult(
                    freedBytes = freed,
                    remainingBytes = after,
                    // On unrooted Shizuku, Android blocks direct deletion of /data/user/0/<pkg>/cache
                    needsSystemSettings = !isRoot && after >= 512L * 1024L,
                )
            } finally {
                _progress.value = null
            }
        }
    }

    suspend fun cleanAll(context: Context, rootPath: String): Result<CacheCleanResult> = withContext(Dispatchers.IO) {
        runCatching {
            val status = PrivilegedFileAccess.detect(forceRefresh = true)
            val isRoot = PrivilegedFileAccess.isRootActive()
            val method = when {
                isRoot -> "Root"
                status.shizukuPermission -> "Shizuku"
                else -> throw SecurityException("Grant Shizuku or Root access first to trim app caches.")
            }

            val beforeSpace = readDeviceStorageSpace(context, rootPath)
            val beforeScan = scan(context)
            val ownPkg = context.packageName

            val targetApps = beforeScan.apps.filter {
                it.packageName != ownPkg && SAFE_PKG_REGEX.matches(it.packageName)
            }
            // Steps: external/root per-app + global pm trim-caches + async settle polling
            val totalSteps = targetApps.size + 2
            var freedRunning = 0L

            try {
                // Stage 1: Clear public /Android/data/<pkg>/cache (and private /data/user/0/<pkg>/cache if Root)
                var succeededCommands = 0
                var lastError: Throwable? = null
                targetApps.forEachIndexed { index, app ->
                    _progress.value = CacheCleanProgress(
                        running = true,
                        currentLabel = app.label,
                        doneCount = index,
                        totalCount = totalSteps,
                        freedSoFar = freedRunning,
                    )
                    val beforeApp = queryPackageCache(context, app.packageName)
                    cleanExternalCache(app.packageName)
                        .onSuccess { succeededCommands++ }
                        .onFailure { lastError = it }
                    if (isRoot) {
                        cleanPrivateCacheRoot(app.packageName)
                            .onSuccess { succeededCommands++ }
                            .onFailure { lastError = it }
                    }
                    val afterApp = queryPackageCache(context, app.packageName)
                    freedRunning += (beforeApp - afterApp).coerceAtLeast(0L)
                }

                // Stage 2: Global system trim-caches (SD Maid SE Shizuku method)
                _progress.value = CacheCleanProgress(
                    running = true,
                    currentLabel = "System trim-caches",
                    doneCount = targetApps.size,
                    totalCount = totalSteps,
                    freedSoFar = freedRunning,
                )
                val trimResult = PrivilegedFileAccess.runElevatedShell(
                    script = "pm trim-caches 99999999999999 >/dev/null 2>&1 || pm trim-caches 4096G >/dev/null 2>&1",
                    timeoutMillis = 12_000L,
                )
                trimResult
                    .onSuccess { succeededCommands++ }
                    .onFailure { lastError = it }
                if (succeededCommands == 0 && lastError != null) {
                    throw IllegalStateException(
                        lastError?.message ?: "Elevated cache cleanup commands failed via $method.",
                    )
                }

                // Stage 3: Poll StorageStats because pm trim-caches executes asynchronously in Android
                _progress.value = CacheCleanProgress(
                    running = true,
                    currentLabel = "Waiting for Android to release cache…",
                    doneCount = targetApps.size + 1,
                    totalCount = totalSteps,
                    freedSoFar = freedRunning,
                )
                var latestScan = scan(context)
                var bestTotal = latestScan.totalCacheBytes
                for (attempt in 1..6) {
                    delay(700L)
                    val nextScan = scan(context)
                    if (nextScan.totalCacheBytes < bestTotal) {
                        bestTotal = nextScan.totalCacheBytes
                        latestScan = nextScan
                        val deltaNow = (beforeScan.totalCacheBytes - bestTotal).coerceAtLeast(freedRunning)
                        _progress.value = CacheCleanProgress(
                            running = true,
                            currentLabel = "Releasing cache…",
                            doneCount = targetApps.size + 1,
                            totalCount = totalSteps,
                            freedSoFar = deltaNow,
                        )
                    } else if (attempt >= 2) {
                        break
                    }
                }

                val afterSpace = readDeviceStorageSpace(context, rootPath)
                val freedFromSpace = (afterSpace.free - beforeSpace.free).coerceAtLeast(0L)
                val freedFromStats = (beforeScan.totalCacheBytes - latestScan.totalCacheBytes).coerceAtLeast(0L)
                val freed = maxOf(freedFromSpace, freedFromStats, freedRunning)

                val clearedApps = (beforeScan.apps.size - latestScan.apps.size).coerceAtLeast(0)
                StorageAnalyzerCache.invalidate()

                CacheCleanResult(
                    freedBytes = freed,
                    beforeCacheBytes = beforeScan.totalCacheBytes,
                    afterCacheBytes = latestScan.totalCacheBytes,
                    method = method,
                    clearedApps = clearedApps,
                    remainingApps = latestScan.apps.size,
                )
            } finally {
                _progress.value = null
            }
        }
    }

    private fun cleanExternalCache(packageName: String): Result<String> {
        val cacheDir = "/storage/emulated/0/Android/data/$packageName/cache"
        val codeCacheDir = "/storage/emulated/0/Android/data/$packageName/code_cache"
        val script = buildString {
            appendLine("err=0")
            appendLine("if [ -d '$cacheDir' ]; then find '$cacheDir' -mindepth 1 -maxdepth 1 -exec rm -rf {} + || err=1; fi")
            appendLine("if [ -d '$codeCacheDir' ]; then find '$codeCacheDir' -mindepth 1 -maxdepth 1 -exec rm -rf {} + || err=1; fi")
            appendLine("exit \$err")
        }
        return PrivilegedFileAccess.runElevatedShell(script = script, timeoutMillis = 5_000L)
    }

    private fun cleanPrivateCacheRoot(packageName: String): Result<String> {
        val cacheDir = "/data/user/0/$packageName/cache"
        val codeCacheDir = "/data/user/0/$packageName/code_cache"
        val script = buildString {
            appendLine("err=0")
            appendLine("if [ -d '$cacheDir' ]; then find '$cacheDir' -mindepth 1 -maxdepth 1 -exec rm -rf {} + || err=1; fi")
            appendLine("if [ -d '$codeCacheDir' ]; then find '$codeCacheDir' -mindepth 1 -maxdepth 1 -exec rm -rf {} + || err=1; fi")
            appendLine("exit \$err")
        }
        return PrivilegedFileAccess.runElevatedShell(script = script, timeoutMillis = 5_000L)
    }

    private fun queryPackageCache(context: Context, packageName: String): Long {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !hasUsageStatsPermission(context)) return 0L
        val statsManager = context.getSystemService(StorageStatsManager::class.java) ?: return 0L
        return runCatching {
            statsManager.queryStatsForPackage(StorageManager.UUID_DEFAULT, packageName, Process.myUserHandle()).cacheBytes
        }.getOrDefault(0L)
    }
}
