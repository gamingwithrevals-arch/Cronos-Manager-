package com.cronosmanager.app.data

import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.content.Context
import android.os.Build
import android.os.Process
import android.os.StatFs
import android.os.storage.StorageManager
import android.provider.MediaStore
import com.cronosmanager.app.util.FileOpener
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

data class FolderMeasure(
    val bytes: Long,
    val files: Int,
    val folders: Int,
)

data class FileDetails(
    val path: String,
    val isDirectory: Boolean,
    val size: Long,
    val items: Int,
    val modified: Long,
    val hidden: Boolean,
    val readable: Boolean,
    val writable: Boolean,
    val mime: String,
)

data class BatchRenamePreview(
    val source: File,
    val targetName: String,
    val collision: Boolean,
)

data class DeviceStorageSpace(
    val total: Long,
    val free: Long,
    val fsTotal: Long,
    val fsFree: Long,
) {
    val used: Long get() = (total - free).coerceAtLeast(0L)
    val usedFraction: Float
        get() = if (total <= 0L) 0f else (used.toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f)
    val usedPercent: Int get() = (usedFraction * 100f).roundToInt().coerceIn(0, 100)
}

data class StorageCategoryStat(
    val key: String,
    val label: String,
    val bytes: Long,
    val browseCategory: String? = null,
    val isApps: Boolean = false,
    val isOther: Boolean = false,
)

data class StorageBreakdown(
    val totalScannedBytes: Long,
    val folderSizes: List<Pair<String, Long>>,
    val largeFiles: List<File>,
    val duplicateGroups: List<List<File>>,
    val totalDeviceBytes: Long = 0L,
    val usedDeviceBytes: Long = 0L,
    val freeDeviceBytes: Long = 0L,
    val hasUsageAccess: Boolean = false,
    val categories: List<StorageCategoryStat> = emptyList(),
    val deepScanned: Boolean = false,
)

object StorageAnalyzerCache {
    private const val TTL_MS = 60_000L
    private const val APPS_TTL_MS = 120_000L

    @Volatile
    private var cachedRoot: String? = null

    @Volatile
    private var cachedUsage: Boolean = false

    @Volatile
    private var cachedAt: Long = 0L

    @Volatile
    var report: StorageBreakdown? = null
        private set

    @Volatile
    var indexedFiles: List<Pair<File, Long>>? = null
        private set

    @Volatile
    var duplicates: List<List<File>>? = null
        private set

    @Volatile
    private var cachedAppsBytes: Long = -1L

    @Volatile
    private var cachedAppsUsage: Boolean = false

    @Volatile
    private var cachedAppsAt: Long = 0L

    fun getValidReport(rootPath: String, usageGranted: Boolean): StorageBreakdown? {
        val current = report ?: return null
        val fresh = System.currentTimeMillis() - cachedAt < TTL_MS
        return if (fresh && cachedRoot == rootPath && cachedUsage == usageGranted) current else null
    }

    fun getValidFiles(rootPath: String): List<Pair<File, Long>>? {
        val fresh = System.currentTimeMillis() - cachedAt < TTL_MS
        return if (fresh && cachedRoot == rootPath) indexedFiles else null
    }

    fun getValidDuplicates(rootPath: String): List<List<File>>? {
        val fresh = System.currentTimeMillis() - cachedAt < TTL_MS
        return if (fresh && cachedRoot == rootPath) duplicates else null
    }

    fun saveReport(
        rootPath: String,
        usageGranted: Boolean,
        breakdown: StorageBreakdown,
        files: List<Pair<File, Long>>? = null,
    ) {
        cachedRoot = rootPath
        cachedUsage = usageGranted
        cachedAt = System.currentTimeMillis()
        report = breakdown
        if (files != null) indexedFiles = files
    }

    fun saveDuplicates(rootPath: String, groups: List<List<File>>) {
        if (cachedRoot == rootPath) {
            duplicates = groups
            report = report?.copy(duplicateGroups = groups)
        }
    }

    fun getCachedAppsBytes(usageGranted: Boolean): Long? {
        val fresh = System.currentTimeMillis() - cachedAppsAt < APPS_TTL_MS
        return if (fresh && cachedAppsBytes >= 0L && cachedAppsUsage == usageGranted) cachedAppsBytes else null
    }

    fun saveAppsBytes(usageGranted: Boolean, bytes: Long) {
        cachedAppsBytes = bytes
        cachedAppsUsage = usageGranted
        cachedAppsAt = System.currentTimeMillis()
    }

    fun invalidate() {
        cachedAt = 0L
        report = null
        indexedFiles = null
        duplicates = null
    }
}

private val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "raw", "dng", "svg")
private val VIDEO_EXTS = setOf("mp4", "mkv", "webm", "avi", "mov", "3gp", "m4v", "flv", "ts", "wmv")
private val AUDIO_EXTS = setOf("mp3", "m4a", "flac", "ogg", "wav", "aac", "opus", "wma", "mid")
private val APK_EXTS = setOf("apk", "xapk", "apks", "apkm", "aab")
private val ARCHIVE_EXTS = setOf("zip", "7z", "tar", "gz", "tgz", "rar", "xz", "txz", "bz2", "tbz2", "tbz", "zst", "tzst", "z01", "pkg", "iso")
private val DOC_EXTS = setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "rtf", "odt", "ods", "odp", "csv", "md", "epub")

object FileTools {
    /** Instant metadata + direct item count without waiting for a recursive folder walk. */
    fun quickDetails(path: String): FileDetails? {
        val file = File(path)
        if (!file.exists()) return null
        val isDir = file.isDirectory
        return FileDetails(
            path = file.absolutePath,
            isDirectory = isDir,
            size = if (isDir) 0L else file.length().coerceAtLeast(0L),
            items = if (isDir) (file.list()?.size ?: 0) else 0,
            modified = file.lastModified(),
            hidden = file.name.startsWith("."),
            readable = file.canRead(),
            writable = file.canWrite(),
            mime = if (isDir) "Folder" else FileOpener.mimeFor(file.name),
        )
    }

    fun details(path: String): FileDetails? {
        val quick = quickDetails(path) ?: return null
        return if (quick.isDirectory) quick.copy(size = folderSize(File(path))) else quick
    }

    /**
     * Cancellable, live-streaming folder measurement. Immediately terminates when [isCancelled]
     * returns true (e.g. when the Properties sheet is closed) and throttles progress callbacks.
     */
    fun measureFolderStreaming(
        dir: File,
        isCancelled: () -> Boolean = { false },
        onProgress: (FolderMeasure) -> Unit = {},
    ): FolderMeasure {
        if (!dir.isDirectory || !dir.canRead()) return FolderMeasure(0L, 0, 0)
        val rootPath = dir.toPath()
        var totalBytes = 0L
        var fileCount = 0
        var folderCount = 0
        var lastReportAt = 0L
        runCatching {
            Files.walkFileTree(
                rootPath,
                object : SimpleFileVisitor<Path>() {
                    override fun preVisitDirectory(p: Path, attrs: BasicFileAttributes): FileVisitResult {
                        if (isCancelled()) return FileVisitResult.TERMINATE
                        if (attrs.isSymbolicLink) return FileVisitResult.SKIP_SUBTREE
                        if (p != rootPath) folderCount++
                        return FileVisitResult.CONTINUE
                    }

                    override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                        if (isCancelled()) return FileVisitResult.TERMINATE
                        if (!attrs.isSymbolicLink && attrs.isRegularFile) {
                            totalBytes += attrs.size().coerceAtLeast(0L)
                            fileCount++
                            val now = System.currentTimeMillis()
                            if (now - lastReportAt >= 110L) {
                                lastReportAt = now
                                onProgress(FolderMeasure(totalBytes, fileCount, folderCount))
                            }
                        }
                        return FileVisitResult.CONTINUE
                    }

                    override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult =
                        if (isCancelled()) FileVisitResult.TERMINATE else FileVisitResult.CONTINUE
                },
            )
        }
        val result = FolderMeasure(totalBytes, fileCount, folderCount)
        if (!isCancelled()) onProgress(result)
        return result
    }

    fun folderSize(dir: File): Long = measureFolderStreaming(dir).bytes

    fun createFile(dir: File, name: String): Result<File> = runCatching {
        val problem = nameProblem(name)
        if (problem != null) throw IllegalArgumentException(problem)
        if (!dir.isDirectory && !PrivilegedFileAccess.supports(dir.absolutePath)) {
            throw IllegalStateException("This folder does not exist.")
        }
        val target = File(dir, name)
        if (target.exists()) throw IllegalStateException("A file or folder with that name already exists.")
        if (PrivilegedFileAccess.supports(target.absolutePath)) {
            PrivilegedFileAccess.createFile(target.absolutePath).getOrThrow()
        } else if (!target.createNewFile()) {
            throw IllegalStateException("The file could not be created here.")
        }
        target
    }

    private fun nameProblem(name: String): String? = when {
        name.isBlank() -> "The name is empty."
        name == "." || name == ".." -> "That name is not allowed."
        name.contains('/') || name.contains('\\') -> "The name cannot contain a slash."
        name.length > 240 -> "The name is too long."
        else -> null
    }
}

fun readDeviceStorageSpace(context: Context, rootPath: String): DeviceStorageSpace {
    val stat = runCatching { StatFs(rootPath) }.getOrNull()
    val fsTotal = stat?.totalBytes ?: 0L
    val fsFree = stat?.availableBytes ?: 0L
    var total = fsTotal
    var free = fsFree
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val sm = context.getSystemService(StorageStatsManager::class.java)
        if (sm != null) {
            runCatching {
                val hwTotal = sm.getTotalBytes(StorageManager.UUID_DEFAULT)
                val hwFree = sm.getFreeBytes(StorageManager.UUID_DEFAULT)
                if (hwTotal >= fsTotal && hwTotal > 0L) {
                    total = hwTotal
                    free = hwFree.coerceIn(0L, hwTotal)
                }
            }
        }
    }
    return DeviceStorageSpace(total = total, free = free, fsTotal = fsTotal, fsFree = fsFree)
}

fun hasUsageStatsPermission(context: Context): Boolean {
    val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
    val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
    } else {
        @Suppress("DEPRECATION")
        appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
    }
    return mode == AppOpsManager.MODE_ALLOWED
}
private suspend fun queryInstalledAppsBytes(context: Context, usageGranted: Boolean): Long {
    StorageAnalyzerCache.getCachedAppsBytes(usageGranted)?.let { return it }
    val computed = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && usageGranted) {
            val statsManager = context.getSystemService(StorageStatsManager::class.java)
            if (statsManager != null) {
                val uids = runCatching {
                    context.packageManager.getInstalledApplications(0).map { it.uid }.distinct()
                }.getOrDefault(emptyList())
                val chunks = uids.chunked((uids.size / 6).coerceAtLeast(16))
                val total = coroutineScope {
                    chunks.map { chunk ->
                        async(Dispatchers.IO) {
                            var sum = 0L
                            for (uid in chunk) {
                                runCatching {
                                    val s = statsManager.queryStatsForUid(StorageManager.UUID_DEFAULT, uid)
                                    sum += s.appBytes + s.dataBytes + s.cacheBytes
                                }
                            }
                            sum
                        }
                    }.awaitAll().sum()
                }
                if (total > 0L) return@withContext total
            }
        }
        runCatching {
            var apkTotal = 0L
            context.packageManager.getInstalledApplications(0).forEach { app ->
                app.sourceDir?.let { apkTotal += runCatching { File(it).length() }.getOrDefault(0L) }
                app.splitSourceDirs?.forEach { split ->
                    apkTotal += runCatching { File(split).length() }.getOrDefault(0L)
                }
            }
            apkTotal
        }.getOrDefault(0L)
    }
    StorageAnalyzerCache.saveAppsBytes(usageGranted, computed)
    return computed
}

fun buildRenamePreview(
    files: List<File>,
    prefix: String,
    suffix: String,
    startIndex: Int = 1,
    findText: String = "",
    replaceText: String = "",
    keepExtension: Boolean = true,
    siblingNames: Set<String>? = null,
    isFileMap: Map<String, Boolean>? = null,
): List<BatchRenamePreview> {
    val rawSiblings = siblingNames ?: files.firstOrNull()?.parentFile?.list()?.toSet().orEmpty()
    // Exclude items being renamed in this same batch so shifted sequences (e.g. 02,03 -> 01,02)
    // do not trigger false conflicts; external siblings are checked case-insensitively for Android FUSE/exFAT.
    val batchSourceLower = files.mapTo(HashSet(files.size)) { it.name.lowercase(Locale.US) }
    val externalSiblingsLower = rawSiblings
        .map { it.lowercase(Locale.US) }
        .filterTo(HashSet()) { it !in batchSourceLower }
    val plannedLower = HashSet<String>(files.size)
    return files.mapIndexed { idx, file ->
        val treatAsFile = isFileMap?.get(file.absolutePath) ?: file.isFile
        val ext = if (keepExtension && treatAsFile && file.name.contains('.')) {
            "." + file.name.substringAfterLast('.')
        } else {
            ""
        }
        val rawBase = if (ext.isNotEmpty() && file.name.endsWith(ext, ignoreCase = true)) {
            file.name.dropLast(ext.length)
        } else {
            file.name
        }
        val replaced = if (findText.isNotEmpty()) rawBase.replace(findText, replaceText) else rawBase
        val numbered = if (startIndex >= 0) {
            "$prefix$replaced${suffix}_${String.format(Locale.US, "%02d", startIndex + idx)}$ext"
        } else {
            "$prefix$replaced$suffix$ext"
        }
        val clean = numbered.replace('/', '_').replace('\\', '_').trim().ifBlank { file.name }
        val cleanLower = clean.lowercase(Locale.US)
        val conflict = cleanLower in externalSiblingsLower || !plannedLower.add(cleanLower)
        BatchRenamePreview(source = file, targetName = clean, collision = conflict)
    }
}

private fun quickFileSignature(file: File): String? {
    if (!file.isFile || !file.canRead() || Files.isSymbolicLink(file.toPath())) return null
    return runCatching {
        val len = file.length()
        val digest = MessageDigest.getInstance("SHA-256")
        val chunk = ByteArray(8192)
        RandomAccessFile(file, "r").use { raf ->
            val first = raf.read(chunk, 0, minOf(chunk.size.toLong(), len).toInt())
            if (first > 0) digest.update(chunk, 0, first)
            if (len > chunk.size.toLong()) {
                raf.seek((len - chunk.size.toLong()).coerceAtLeast(0L))
                val last = raf.read(chunk)
                if (last > 0) digest.update(chunk, 0, last)
            }
        }
        digest.digest().joinToString("") { byte -> "%02x".format(Locale.US, byte.toInt() and 0xff) }
    }.getOrNull()
}

fun sha256File(file: File): String? {
    if (!file.isFile || !file.canRead() || Files.isSymbolicLink(file.toPath())) return null
    return runCatching {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            DigestInputStream(input, digest).use { hashed ->
                val buffer = ByteArray(1024 * 128)
                while (hashed.read(buffer) != -1) {
                }
            }
        }
        digest.digest().joinToString("") { byte -> "%02x".format(Locale.US, byte.toInt() and 0xff) }
    }.getOrNull()
}

private fun isTrashPath(path: String): Boolean {
    val name = path.substringAfterLast('/').lowercase(Locale.US)
    if (name.startsWith(".trashed-")) return true
    val lower = path.lowercase(Locale.US)
    return lower.contains("/.trash/") || lower.contains("/.recyclebin/") || lower.contains("/.trashbin/")
}

private class CategoryAccumulator {
    var totalBytes = 0L
    var imagesBytes = 0L
    var videosBytes = 0L
    var audioBytes = 0L
    var apkBytes = 0L
    var archiveBytes = 0L
    var docsBytes = 0L
    var trashBytes = 0L
    var otherBytes = 0L
    var androidPrivateBytes = 0L

    fun add(path: String, length: Long, insideAndroidPrivate: Boolean, isTrashedFlag: Boolean = false) {
        totalBytes += length
        if (insideAndroidPrivate) androidPrivateBytes += length
        if (isTrashedFlag || isTrashPath(path)) {
            trashBytes += length
            return
        }
        val name = path.substringAfterLast('/')
        val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
        when {
            ext in IMAGE_EXTS -> imagesBytes += length
            ext in VIDEO_EXTS -> videosBytes += length
            ext in AUDIO_EXTS -> audioBytes += length
            ext in APK_EXTS -> apkBytes += length
            ext in ARCHIVE_EXTS -> archiveBytes += length
            ext in DOC_EXTS -> docsBytes += length
            else -> otherBytes += length
        }
    }

    fun mergeFrom(other: CategoryAccumulator) {
        totalBytes += other.totalBytes
        imagesBytes += other.imagesBytes
        videosBytes += other.videosBytes
        audioBytes += other.audioBytes
        apkBytes += other.apkBytes
        archiveBytes += other.archiveBytes
        docsBytes += other.docsBytes
        trashBytes += other.trashBytes
        otherBytes += other.otherBytes
        androidPrivateBytes += other.androidPrivateBytes
    }

    fun buildCategories(
        space: DeviceStorageSpace,
        rawAppsBytes: Long,
        usageGranted: Boolean,
    ): List<StorageCategoryStat> {
        val appsBytes = if (usageGranted) {
            (rawAppsBytes - androidPrivateBytes).coerceAtLeast(0L)
        } else {
            rawAppsBytes
        }
        val systemBytes = (space.total - space.fsTotal).coerceAtLeast(0L)
        val accounted = imagesBytes + videosBytes + apkBytes + archiveBytes + docsBytes +
            audioBytes + appsBytes + systemBytes + trashBytes + otherBytes
        val extraOther = if (space.used > accounted) space.used - accounted else 0L
        val totalOtherBytes = otherBytes + extraOther
        return buildList {
            add(StorageCategoryStat("images", "Images", imagesBytes, browseCategory = "Images"))
            add(StorageCategoryStat("videos", "Videos", videosBytes, browseCategory = "Movies"))
            add(StorageCategoryStat("apks", "Installation files", apkBytes, browseCategory = "Apk"))
            add(StorageCategoryStat("archives", "Compressed files", archiveBytes, browseCategory = "Compress"))
            add(StorageCategoryStat("documents", "Documents", docsBytes, browseCategory = "Documents"))
            add(StorageCategoryStat("audio", "Audio files", audioBytes, browseCategory = "Music"))
            add(StorageCategoryStat("apps", "Apps", appsBytes, isApps = true))
            if (systemBytes > 0L) {
                add(StorageCategoryStat("system", "System", systemBytes))
            }
            add(StorageCategoryStat("other", "Other files", totalOtherBytes, isOther = true))
            if (trashBytes > 0L) {
                add(StorageCategoryStat("trash", "Recycle bin", trashBytes))
            }
        }
    }
}

suspend fun quickAnalyzeStorage(
    context: Context,
    root: File,
    largeThresholdBytes: Long = 100L * 1024L * 1024L,
): StorageBreakdown = withContext(Dispatchers.IO) {
    val rootPath = root.absolutePath
    val usageGranted = hasUsageStatsPermission(context)
    StorageAnalyzerCache.getValidReport(rootPath, usageGranted)?.let { return@withContext it }

    val space = readDeviceStorageSpace(context, rootPath)
    val (rawAppsBytes, mediaResult) = coroutineScope {
        val appsDeferred = async(Dispatchers.IO) { queryInstalledAppsBytes(context, usageGranted) }
        val mediaDeferred = async(Dispatchers.IO) { scanMediaStoreFast(context, rootPath, largeThresholdBytes) }
        appsDeferred.await() to mediaDeferred.await()
    }

    val (acc, folderMap, largeFiles) = mediaResult
    val categories = acc.buildCategories(space, rawAppsBytes, usageGranted)
    val breakdown = StorageBreakdown(
        totalScannedBytes = acc.totalBytes,
        folderSizes = folderMap.entries.map { it.key to it.value }.sortedByDescending { it.second },
        largeFiles = largeFiles,
        duplicateGroups = StorageAnalyzerCache.getValidDuplicates(rootPath).orEmpty(),
        totalDeviceBytes = space.total,
        usedDeviceBytes = space.used,
        freeDeviceBytes = space.free,
        hasUsageAccess = usageGranted,
        categories = categories,
        deepScanned = false,
    )
    StorageAnalyzerCache.saveReport(rootPath, usageGranted, breakdown)
    breakdown
}

private fun scanMediaStoreFast(
    context: Context,
    rootPath: String,
    largeThresholdBytes: Long,
): Triple<CategoryAccumulator, Map<String, Long>, List<File>> {
    val acc = CategoryAccumulator()
    val folderTotals = HashMap<String, Long>()
    val largePairs = ArrayList<Pair<String, Long>>()
    val prefix = rootPath.trimEnd('/') + "/"

    val projection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        arrayOf(
            MediaStore.Files.FileColumns.DATA,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.MediaColumns.IS_TRASHED,
        )
    } else {
        arrayOf(
            MediaStore.Files.FileColumns.DATA,
            MediaStore.Files.FileColumns.SIZE,
        )
    }

    val cursor = runCatching {
        context.contentResolver.query(
            MediaStore.Files.getContentUri("external"),
            projection,
            "${MediaStore.Files.FileColumns.SIZE} > 0",
            null,
            null,
        )
    }.getOrNull()

    cursor?.use { c ->
        val dataCol = 0
        val sizeCol = 1
        val trashCol = if (projection.size > 2) 2 else -1
        while (c.moveToNext()) {
            val path = c.getString(dataCol) ?: continue
            if (!path.startsWith(prefix)) continue
            val size = c.getLong(sizeCol)
            if (size <= 0L) continue
            val trashed = trashCol >= 0 && c.getInt(trashCol) == 1
            val rel = path.removePrefix(prefix)
            val slash = rel.indexOf('/')
            if (slash > 0) {
                val top = rel.substring(0, slash)
                folderTotals[top] = (folderTotals[top] ?: 0L) + size
            }
            val inAndroidPrivate = rel.startsWith("Android/data/", ignoreCase = true) ||
                rel.startsWith("Android/obb/", ignoreCase = true)
            acc.add(path, size, inAndroidPrivate, trashed)
            if (size >= largeThresholdBytes) {
                largePairs.add(path to size)
            }
        }
    }

    val largeFiles = largePairs
        .sortedByDescending { it.second }
        .asSequence()
        .map { File(it.first) }
        .filter { it.isFile }
        .take(50)
        .toList()

    return Triple(acc, folderTotals, largeFiles)
}

private data class FolderWalkResult(
    val name: String,
    val bytes: Long,
    val acc: CategoryAccumulator,
    val files: List<Pair<File, Long>>,
    val large: List<Pair<File, Long>>,
)

suspend fun deepAnalyzeStorage(
    context: Context,
    root: File,
    largeThresholdBytes: Long = 100L * 1024L * 1024L,
    forceRefresh: Boolean = false,
): Pair<StorageBreakdown, List<Pair<File, Long>>> = withContext(Dispatchers.IO) {
    val rootPath = root.absolutePath
    val usageGranted = hasUsageStatsPermission(context)
    if (!forceRefresh) {
        val cachedReport = StorageAnalyzerCache.getValidReport(rootPath, usageGranted)
        val cachedFiles = StorageAnalyzerCache.getValidFiles(rootPath)
        if (cachedReport != null && cachedReport.deepScanned && cachedFiles != null) {
            return@withContext cachedReport to cachedFiles
        }
    }

    val space = readDeviceStorageSpace(context, rootPath)
    val rootChildren = runCatching { root.listFiles() }.getOrNull().orEmpty()
    val job = coroutineContext[Job]
    val semaphore = Semaphore(6)

    val (rawAppsBytes, walkResults) = coroutineScope {
        val appsDeferred = async(Dispatchers.IO) { queryInstalledAppsBytes(context, usageGranted) }
        val topDirs = rootChildren.filter { it.isDirectory && !Files.isSymbolicLink(it.toPath()) }
        val dirDeferreds = topDirs.map { dir ->
            async(Dispatchers.IO) {
                semaphore.withPermit {
                    walkTopFolderFast(dir, largeThresholdBytes, job)
                }
            }
        }
        appsDeferred.await() to dirDeferreds.awaitAll()
    }

    val totalAcc = CategoryAccumulator()
    val topFolders = ArrayList<Pair<String, Long>>(walkResults.size)
    val allFiles = ArrayList<Pair<File, Long>>(8192)
    val allLarge = ArrayList<Pair<File, Long>>()

    for (res in walkResults) {
        totalAcc.mergeFrom(res.acc)
        topFolders.add(res.name to res.bytes)
        allFiles.addAll(res.files)
        allLarge.addAll(res.large)
    }

    for (child in rootChildren) {
        if (child.isFile && !Files.isSymbolicLink(child.toPath())) {
            val len = runCatching { child.length() }.getOrDefault(0L).coerceAtLeast(0L)
            totalAcc.add(child.absolutePath, len, false)
            allFiles.add(child to len)
            if (len >= largeThresholdBytes) allLarge.add(child to len)
        }
    }

    val largeFiles = allLarge
        .sortedByDescending { it.second }
        .take(50)
        .map { it.first }

    val categories = totalAcc.buildCategories(space, rawAppsBytes, usageGranted)
    val breakdown = StorageBreakdown(
        totalScannedBytes = totalAcc.totalBytes,
        folderSizes = topFolders.sortedByDescending { it.second },
        largeFiles = largeFiles,
        duplicateGroups = StorageAnalyzerCache.getValidDuplicates(rootPath).orEmpty(),
        totalDeviceBytes = space.total,
        usedDeviceBytes = space.used,
        freeDeviceBytes = space.free,
        hasUsageAccess = usageGranted,
        categories = categories,
        deepScanned = true,
    )
    StorageAnalyzerCache.saveReport(rootPath, usageGranted, breakdown, allFiles)
    breakdown to allFiles
}

private fun walkTopFolderFast(
    dir: File,
    largeThresholdBytes: Long,
    job: Job?,
): FolderWalkResult {
    val acc = CategoryAccumulator()
    val files = ArrayList<Pair<File, Long>>(256)
    val large = ArrayList<Pair<File, Long>>()
    var bytes = 0L
    val isAndroidRoot = dir.name.equals("Android", ignoreCase = true)
    val androidDataPath = if (isAndroidRoot) File(dir, "data").absolutePath else ""
    val androidObbPath = if (isAndroidRoot) File(dir, "obb").absolutePath else ""

    runCatching {
        Files.walkFileTree(
            dir.toPath(),
            object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(p: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (job?.isActive == false) return FileVisitResult.TERMINATE
                    if (attrs.isSymbolicLink) return FileVisitResult.SKIP_SUBTREE
                    return FileVisitResult.CONTINUE
                }

                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (job?.isActive == false) return FileVisitResult.TERMINATE
                    if (attrs.isSymbolicLink || !attrs.isRegularFile) return FileVisitResult.CONTINUE
                    val len = attrs.size().coerceAtLeast(0L)
                    val f = file.toFile()
                    val pathStr = f.absolutePath
                    val inPrivate = isAndroidRoot &&
                        (pathStr.startsWith(androidDataPath) || pathStr.startsWith(androidObbPath))
                    bytes += len
                    acc.add(pathStr, len, inPrivate)
                    files.add(f to len)
                    if (len >= largeThresholdBytes) large.add(f to len)
                    return FileVisitResult.CONTINUE
                }

                override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult =
                    FileVisitResult.CONTINUE
            },
        )
    }
    return FolderWalkResult(dir.name, bytes, acc, files, large)
}

suspend fun findDuplicateFiles(
    rootPath: String,
    files: List<Pair<File, Long>>,
    onProgress: suspend (String) -> Unit = {},
): List<List<File>> = withContext(Dispatchers.IO) {
    StorageAnalyzerCache.getValidDuplicates(rootPath)?.let { return@withContext it }

    val sameSizeBuckets = files
        .asSequence()
        .filter { it.second >= 1024L }
        .groupBy({ it.second }, { it.first })
        .values
        .filter { it.size > 1 }
        .toList()

    if (sameSizeBuckets.isEmpty()) {
        StorageAnalyzerCache.saveDuplicates(rootPath, emptyList())
        return@withContext emptyList()
    }

    onProgress("Pre-filtering duplicate candidates...")
    val nextBucket = AtomicInteger(0)
    val workerCount = minOf(4, sameSizeBuckets.size)
    val quickMatchedGroups = coroutineScope {
        (0 until workerCount).map {
            async(Dispatchers.IO) {
                val matched = ArrayList<List<File>>()
                while (true) {
                    ensureActive()
                    val idx = nextBucket.getAndIncrement()
                    if (idx >= sameSizeBuckets.size) break
                    val bucket = sameSizeBuckets[idx]
                    val byQuick = HashMap<String, MutableList<File>>(bucket.size)
                    for (file in bucket) {
                        ensureActive()
                        val sig = quickFileSignature(file) ?: continue
                        byQuick.getOrPut(sig) { mutableListOf() }.add(file)
                    }
                    for (group in byQuick.values) {
                        if (group.size > 1) matched.add(group)
                    }
                }
                matched
            }
        }.awaitAll().flatten()
    }

    val totalFullChecks = quickMatchedGroups.sumOf { it.size }
    var hashed = 0
    val duplicateGroups = ArrayList<List<File>>()
    for (group in quickMatchedGroups) {
        ensureActive()
        val byHash = HashMap<String, MutableList<File>>()
        for (file in group) {
            ensureActive()
            hashed++
            if (hashed % 5 == 1 || hashed == totalFullChecks) {
                onProgress("Verifying duplicates $hashed/$totalFullChecks...")
            }
            val hash = sha256File(file) ?: continue
            byHash.getOrPut(hash) { mutableListOf() }.add(file)
        }
        for (confirmed in byHash.values) {
            if (confirmed.size > 1) duplicateGroups.add(confirmed)
            if (duplicateGroups.size >= 30) break
        }
        if (duplicateGroups.size >= 30) break
    }

    StorageAnalyzerCache.saveDuplicates(rootPath, duplicateGroups)
    duplicateGroups
}
