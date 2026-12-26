package com.cronosmanager.app.data

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Environment
import android.util.LruCache
import androidx.core.graphics.drawable.toBitmap
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

data class InstalledApp(
    val packageName: String,
    val label: String,
    val versionName: String,
    val versionCode: Long,
    val isSystem: Boolean,
    val installTime: Long,
    val updateTime: Long,
    val sourcePaths: List<String>,
    val totalBytes: Long,
) {
    val isSplit: Boolean get() = sourcePaths.size > 1
}

data class AppExtraction(val folder: String, val files: Int, val bytes: Long)

object InstalledApps {
    private const val OUTPUT_FOLDER = "Cronos Apps"
    private const val BUFFER_SIZE = 1024 * 1024
    private const val CACHE_TTL_MS = 30_000L
    private val iconCacheLimit: Int =
        if (Runtime.getRuntime().maxMemory() < 256L * 1024L * 1024L) 64 else 128
    private val iconCache = object : LruCache<String, Bitmap>(iconCacheLimit) {}

    fun trimIconCache(evictAll: Boolean) {
        if (evictAll) {
            iconCache.evictAll()
        } else {
            iconCache.trimToSize(iconCacheLimit / 2)
        }
    }

    @Volatile
    private var cachedList: List<InstalledApp>? = null

    @Volatile
    private var cachedAt: Long = 0L

    fun cachedOrNull(): List<InstalledApp>? =
        cachedList?.takeIf { System.currentTimeMillis() - cachedAt < CACHE_TTL_MS }

    fun list(context: Context): List<InstalledApp> {
        val pm = context.packageManager
        val packages = queryPackages(pm)
        return packages.mapNotNull { toApp(pm, it) }
            .sortedBy { it.label.lowercase() }
            .also {
                cachedList = it
                cachedAt = System.currentTimeMillis()
            }
    }

    suspend fun listAsync(context: Context, forceRefresh: Boolean = false): List<InstalledApp> =
        withContext(Dispatchers.IO) {
            if (!forceRefresh) {
                cachedOrNull()?.let { return@withContext it }
            }
            val pm = context.packageManager
            val packages = queryPackages(pm)
            if (packages.isEmpty()) return@withContext emptyList()
            val chunkSize = (packages.size / 4).coerceAtLeast(32)
            val result = coroutineScope {
                packages.chunked(chunkSize).map { chunk ->
                    async(Dispatchers.IO) { chunk.mapNotNull { toApp(pm, it) } }
                }.awaitAll().flatten().sortedBy { it.label.lowercase() }
            }
            cachedList = result
            cachedAt = System.currentTimeMillis()
            result
        }

    private fun queryPackages(pm: PackageManager): List<PackageInfo> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.getInstalledPackages(0)
        }

    private fun toApp(pm: PackageManager, pkg: PackageInfo): InstalledApp? {
        val info: ApplicationInfo = pkg.applicationInfo ?: return null
        val source: String = info.sourceDir ?: return null
        val paths = ArrayList<String>(1 + (info.splitSourceDirs?.size ?: 0))
        paths.add(source)
        info.splitSourceDirs?.forEach { paths.add(it) }

        val isSystemApp = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
        val isUpdatedSystemApp = (info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
        val isUserApp = !isSystemApp || isUpdatedSystemApp

        return InstalledApp(
            packageName = info.packageName,
            label = pm.getApplicationLabel(info).toString(),
            versionName = pkg.versionName.orEmpty(),
            versionCode = versionCodeOf(pkg),
            isSystem = !isUserApp,
            installTime = pkg.firstInstallTime,
            updateTime = pkg.lastUpdateTime,
            sourcePaths = paths,
            totalBytes = paths.sumOf { File(it).length() },
        )
    }

    @Suppress("DEPRECATION")
    private fun versionCodeOf(pkg: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pkg.longVersionCode else pkg.versionCode.toLong()

    fun extract(app: InstalledApp, onBytes: (Long, Long) -> Unit): Result<AppExtraction> {
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), OUTPUT_FOLDER)
        val extension = if (app.isSplit) "apks" else "apk"
        val output = File(dir, "${baseName(app)}.$extension")
        return runCatching {
            if (!dir.isDirectory && !dir.mkdirs()) {
                throw IllegalStateException("Could not create ${dir.absolutePath}.")
            }
            app.sourcePaths.forEach { path ->
                if (!File(path).canRead()) {
                    throw IllegalStateException("Android does not allow reading ${File(path).name} for ${app.label}.")
                }
            }
            val total = app.totalBytes
            var done = 0L
            val buffer = ByteArray(BUFFER_SIZE)
            val report: (Int) -> Unit = { n ->
                done += n
                onBytes(done, total)
            }
            if (app.isSplit) {
                writeBundle(app.sourcePaths, output, buffer, report)
            } else {
                val primaryPath = app.sourcePaths.firstOrNull()
                    ?: throw IllegalStateException("No APK path found for ${app.label}.")
                copyFile(File(primaryPath), output, buffer, report)
            }
            AppExtraction(folder = output.absolutePath, files = app.sourcePaths.size, bytes = done)
        }.onFailure { output.delete() }
    }

    private fun writeBundle(paths: List<String>, output: File, buffer: ByteArray, report: (Int) -> Unit) {
        ZipOutputStream(BufferedOutputStream(FileOutputStream(output), BUFFER_SIZE)).use { zip ->
            zip.setLevel(Deflater.NO_COMPRESSION)
            paths.forEachIndexed { index, path ->
                val source = File(path)
                val entryName = if (index == 0) "base.apk" else source.name
                zip.putNextEntry(ZipEntry(entryName))
                FileInputStream(source).use { input -> pump(input, zip, buffer, report) }
                zip.closeEntry()
            }
        }
    }

    private fun copyFile(source: File, output: File, buffer: ByteArray, report: (Int) -> Unit) {
        FileInputStream(source).use { input ->
            FileOutputStream(output).use { out -> pump(input, out, buffer, report) }
        }
    }

    private fun pump(input: InputStream, output: OutputStream, buffer: ByteArray, report: (Int) -> Unit) {
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            output.write(buffer, 0, n)
            report(n)
        }
    }

    fun shareFileName(app: InstalledApp): String {
        val ext = if (app.isSplit) "apks" else "apk"
        return "${baseName(app)}.$ext"
    }

    /** Packs a split-APK app into a fast stored `.apks` bundle in cacheDir for Quick Share. */
    fun stageSplitBundleForShare(context: Context, app: InstalledApp): Result<File> = runCatching {
        val dir = File(context.cacheDir, "lan_share_stage").apply { mkdirs() }
        val output = File(dir, shareFileName(app))
        if (output.exists()) output.delete()
        app.sourcePaths.forEach { path ->
            if (!File(path).canRead()) {
                throw IllegalStateException("Android does not allow reading ${File(path).name} for ${app.label}.")
            }
        }
        val buffer = ByteArray(BUFFER_SIZE)
        writeBundle(app.sourcePaths, output, buffer) { }
        output
    }

    private fun baseName(app: InstalledApp): String {
        val label = app.label.replace(Regex("[^A-Za-z0-9._-]+"), "_").trim('_').ifEmpty { app.packageName }
        val version = app.versionName.replace(Regex("[^A-Za-z0-9._-]+"), "_").trim('_').ifEmpty { "unknown" }
        return "${label}_$version"
    }

    fun icon(context: Context, packageName: String, px: Int): Bitmap? {
        val cacheKey = "$packageName:$px"
        iconCache.get(cacheKey)?.let { return it }

        val pm = context.packageManager
        val appInfo = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(packageName, 0)
            }
        } catch (_: PackageManager.NameNotFoundException) {
            return null
        }

        val drawable: Drawable = try {
            appInfo.loadIcon(pm)
        } catch (_: Exception) {
            return null
        }

        val bitmap = try {
            drawable.toBitmap(px, px, Bitmap.Config.ARGB_8888)
        } catch (_: Exception) {
            return null
        }

        iconCache.put(cacheKey, bitmap)
        return bitmap
    }
}
