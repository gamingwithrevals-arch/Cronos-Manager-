package com.cronosmanager.app.data

import android.app.usage.StorageStatsManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.os.storage.StorageManager
import com.cronosmanager.app.service.CacheCleanerAccessibilityService
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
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
    private val cleanScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cancelRequested = AtomicBoolean(false)

    private val _progress = MutableStateFlow<CacheCleanProgress?>(null)
    val progress: StateFlow<CacheCleanProgress?> = _progress.asStateFlow()

    fun cancel() {
        cancelRequested.set(true)
        CacheCleanerAccessibilityService.cancel()
    }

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
    ): Result<SingleAppCleanResult> {
        val appContext = context.applicationContext
        return cleanScope.async {
            runCatching {
                cancelRequested.set(false)
                if (!SAFE_PKG_REGEX.matches(packageName) || packageName == appContext.packageName) {
                    throw IllegalArgumentException("Cannot clear cache for this package.")
                }
                val status = PrivilegedFileAccess.detect(forceRefresh = true)
                val isRoot = PrivilegedFileAccess.isRootActive()
                val hasShizuku = status.shizukuPermission
                val hasAccessibility = CacheCleanerAccessibilityService.isConnected()
                if (!isRoot && !hasShizuku && !hasAccessibility) {
                    if (CacheCleanerAccessibilityService.isEnabledInSettings(appContext)) {
                        throw IllegalStateException("Accessibility service is disconnected. Toggle Cronos Cache Cleaner off and back on in Android Accessibility Settings.")
                    }
                    throw SecurityException("Grant Shizuku, Root, or Accessibility access first.")
                }

                _progress.value = CacheCleanProgress(
                    running = true,
                    currentLabel = label,
                    doneCount = 0,
                    totalCount = 1,
                    freedSoFar = 0L,
                )

                try {
                    val before = queryPackageCache(appContext, packageName)
                    if (isRoot || hasShizuku) {
                        cleanPackagesBatchElevated(listOf(packageName), includePrivateRoot = isRoot)
                    }
                    delay(250L)
                    var after = queryPackageCache(appContext, packageName)
                    if (!isRoot && hasAccessibility && after >= 256L * 1024L && !cancelRequested.get()) {
                        CacheCleanerAccessibilityService.cleanPackages(
                            context = appContext,
                            packages = listOf(packageName to label),
                        ) { _, _, appLabel ->
                            _progress.value = CacheCleanProgress(
                                running = true,
                                currentLabel = "Auto-clearing $appLabel",
                                doneCount = 0,
                                totalCount = 1,
                                freedSoFar = (before - after).coerceAtLeast(0L),
                            )
                        }
                        delay(400L)
                        after = queryPackageCache(appContext, packageName)
                    }
                    val freed = (before - after).coerceAtLeast(0L)
                    StorageAnalyzerCache.invalidate()
                    SingleAppCleanResult(
                        freedBytes = freed,
                        remainingBytes = after,
                        needsSystemSettings = !isRoot && !hasAccessibility && after >= 512L * 1024L,
                    )
                } finally {
                    _progress.value = null
                }
            }
        }.await()
    }

    suspend fun cleanAll(context: Context, rootPath: String): Result<CacheCleanResult> {
        val appContext = context.applicationContext
        return cleanScope.async {
            runCatching {
                cancelRequested.set(false)
                val status = PrivilegedFileAccess.detect(forceRefresh = true)
                val isRoot = PrivilegedFileAccess.isRootActive()
                val hasShizuku = status.shizukuPermission
                val hasAccessibility = CacheCleanerAccessibilityService.isConnected()
                val accEnabledInSettings = CacheCleanerAccessibilityService.isEnabledInSettings(appContext)

                val method = when {
                    isRoot -> "Root"
                    hasShizuku && hasAccessibility -> "Shizuku + Accessibility"
                    hasShizuku -> "Shizuku"
                    hasAccessibility -> "Accessibility"
                    accEnabledInSettings -> throw IllegalStateException(
                        "Accessibility service is disconnected. Toggle Cronos Cache Cleaner off and back on in Android Accessibility Settings.",
                    )
                    else -> throw SecurityException("Grant Shizuku, Root, or Accessibility access first to clean app caches.")
                }

                val beforeSpace = readDeviceStorageSpace(appContext, rootPath)
                val beforeScan = scan(appContext)
                val ownPkg = appContext.packageName

                val targetApps = beforeScan.apps.filter {
                    it.packageName != ownPkg && SAFE_PKG_REGEX.matches(it.packageName)
                }

                try {
                    // Stage 1: Single batched Shizuku / Root pass (10x faster than spawning a shell per app)
                    if (isRoot || hasShizuku) {
                        _progress.value = CacheCleanProgress(
                            running = true,
                            currentLabel = "Trimming caches via ${if (isRoot) "Root" else "Shizuku"}…",
                            doneCount = 0,
                            totalCount = 3,
                            freedSoFar = 0L,
                        )
                        val pkgNames = targetApps.map { it.packageName }
                        if (pkgNames.isNotEmpty()) {
                            cleanPackagesBatchElevated(pkgNames, includePrivateRoot = isRoot)
                        }

                        // Stage 2: Android system trim-caches (valid G suffix + internal volume for Android 14/15/16)
                        _progress.value = CacheCleanProgress(
                            running = true,
                            currentLabel = "Running Android trim-caches…",
                            doneCount = 1,
                            totalCount = 3,
                            freedSoFar = 0L,
                        )
                        val trimScript =
                            "cmd package trim-caches 99999G internal 2>/dev/null || " +
                                "pm trim-caches 99999G internal 2>/dev/null || " +
                                "pm trim-caches 99999G 2>/dev/null || true\necho OK"
                        val trimRes = PrivilegedFileAccess.runElevatedShell(
                            script = trimScript,
                            timeoutMillis = 15_000L,
                        )
                        if (trimRes.isFailure && !hasAccessibility) {
                            throw IllegalStateException(
                                trimRes.exceptionOrNull()?.message ?: "Shizuku trim-caches failed.",
                            )
                        }
                    }

                    // Stage 3: Poll StorageStats so Android commits async trim-caches deletions
                    var latestScan = scan(appContext)
                    if ((isRoot || hasShizuku) && !cancelRequested.get()) {
                        _progress.value = CacheCleanProgress(
                            running = true,
                            currentLabel = "Waiting for Android to release cache…",
                            doneCount = 2,
                            totalCount = 3,
                            freedSoFar = (beforeScan.totalCacheBytes - latestScan.totalCacheBytes).coerceAtLeast(0L),
                        )
                        var bestTotal = latestScan.totalCacheBytes
                        for (attempt in 1..5) {
                            if (cancelRequested.get()) break
                            delay(650L)
                            val nextScan = scan(appContext)
                            if (nextScan.totalCacheBytes < bestTotal) {
                                bestTotal = nextScan.totalCacheBytes
                                latestScan = nextScan
                                _progress.value = CacheCleanProgress(
                                    running = true,
                                    currentLabel = "Releasing cache…",
                                    doneCount = 2,
                                    totalCount = 3,
                                    freedSoFar = (beforeScan.totalCacheBytes - bestTotal).coerceAtLeast(0L),
                                )
                            } else if (attempt >= 2) {
                                break
                            }
                        }
                    }

                    // Stage 4: SD Maid SE-style Accessibility Automation for leftover private caches (system apps & sandboxed caches)
                    if (!isRoot && hasAccessibility && !cancelRequested.get()) {
                        val leftovers = latestScan.apps
                            .filter { it.packageName != ownPkg && it.cacheBytes >= 512L * 1024L }
                            .map { it.packageName to it.label }
                        if (leftovers.isNotEmpty()) {
                            val freedBeforeAcc = (beforeScan.totalCacheBytes - latestScan.totalCacheBytes).coerceAtLeast(0L)
                            CacheCleanerAccessibilityService.cleanPackages(
                                context = appContext,
                                packages = leftovers,
                            ) { idx, tot, appLabel ->
                                _progress.value = CacheCleanProgress(
                                    running = true,
                                    currentLabel = "Auto-clearing $appLabel",
                                    doneCount = idx,
                                    totalCount = tot,
                                    freedSoFar = freedBeforeAcc,
                                )
                            }
                            delay(600L)
                            latestScan = scan(appContext)
                        }
                    }

                    val afterSpace = readDeviceStorageSpace(appContext, rootPath)
                    val freedFromSpace = (afterSpace.free - beforeSpace.free).coerceAtLeast(0L)
                    val freedFromStats = (beforeScan.totalCacheBytes - latestScan.totalCacheBytes).coerceAtLeast(0L)
                    val freed = maxOf(freedFromSpace, freedFromStats)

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
        }.await()
    }

    private fun cleanPackagesBatchElevated(packages: List<String>, includePrivateRoot: Boolean): Result<String> {
        val script = buildString {
            for (pkg in packages) {
                if (!SAFE_PKG_REGEX.matches(pkg)) continue
                appendLine("if [ -d '/storage/emulated/0/Android/data/$pkg/cache' ]; then rm -rf '/storage/emulated/0/Android/data/$pkg/cache'/* '/storage/emulated/0/Android/data/$pkg/cache'/.[!.]* 2>/dev/null || true; fi")
                appendLine("if [ -d '/storage/emulated/0/Android/data/$pkg/code_cache' ]; then rm -rf '/storage/emulated/0/Android/data/$pkg/code_cache'/* '/storage/emulated/0/Android/data/$pkg/code_cache'/.[!.]* 2>/dev/null || true; fi")
                if (includePrivateRoot) {
                    appendLine("if [ -d '/data/user/0/$pkg/cache' ]; then rm -rf '/data/user/0/$pkg/cache'/* '/data/user/0/$pkg/cache'/.[!.]* 2>/dev/null || true; fi")
                    appendLine("if [ -d '/data/user/0/$pkg/code_cache' ]; then rm -rf '/data/user/0/$pkg/code_cache'/* '/data/user/0/$pkg/code_cache'/.[!.]* 2>/dev/null || true; fi")
                }
            }
            appendLine("echo OK")
        }
        return PrivilegedFileAccess.runElevatedShell(script = script, timeoutMillis = 20_000L)
    }

    private fun queryPackageCache(context: Context, packageName: String): Long {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !hasUsageStatsPermission(context)) return 0L
        val statsManager = context.getSystemService(StorageStatsManager::class.java) ?: return 0L
        return runCatching {
            statsManager.queryStatsForPackage(StorageManager.UUID_DEFAULT, packageName, Process.myUserHandle()).cacheBytes
        }.getOrDefault(0L)
    }
}
