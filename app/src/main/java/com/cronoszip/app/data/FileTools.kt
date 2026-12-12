package com.cronoszip.app.data

import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.content.Context
import android.os.Build
import android.os.Process
import android.os.StatFs
import android.os.storage.StorageManager
import com.cronoszip.app.util.FileOpener
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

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
)

private val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "raw", "dng", "svg")
private val VIDEO_EXTS = setOf("mp4", "mkv", "webm", "avi", "mov", "3gp", "m4v", "flv", "ts", "wmv")
private val AUDIO_EXTS = setOf("mp3", "m4a", "flac", "ogg", "wav", "aac", "opus", "wma", "mid")
private val APK_EXTS = setOf("apk", "xapk", "apks", "apkm", "aab")
private val ARCHIVE_EXTS = setOf("zip", "7z", "tar", "gz", "tgz", "rar", "xz", "bz2", "tbz2", "zst", "pkg", "iso")
private val DOC_EXTS = setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "rtf", "odt", "ods", "odp", "csv", "md", "epub")

object FileTools {
    fun details(path: String): FileDetails? {
        val file = File(path)
        if (!file.exists()) return null
        val isDir = file.isDirectory
        return FileDetails(
            path = file.absolutePath,
            isDirectory = isDir,
            size = if (isDir) folderSize(file) else file.length(),
            items = if (isDir) (file.list()?.size ?: 0) else 0,
            modified = file.lastModified(),
            hidden = file.name.startsWith("."),
            readable = file.canRead(),
            writable = file.canWrite(),
            mime = if (isDir) "Folder" else FileOpener.mimeFor(file.name),
        )
    }

    fun folderSize(dir: File): Long {
        if (!dir.isDirectory || !dir.canRead()) return 0L
        var total = 0L
        val pending = ArrayDeque<File>()
        pending.addLast(dir)
        while (pending.isNotEmpty()) {
            val folder = pending.removeFirst()
            val children = runCatching { folder.listFiles() }.getOrNull() ?: continue
            for (child in children) {
                if (Files.isSymbolicLink(child.toPath())) continue
                if (child.isDirectory) {
                    pending.addLast(child)
                } else if (child.isFile) {
                    total += runCatching { child.length() }.getOrDefault(0L).coerceAtLeast(0L)
                }
            }
        }
        return total
    }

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

private fun queryInstalledAppsBytes(context: Context, usageGranted: Boolean): Long {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && usageGranted) {
        val statsManager = context.getSystemService(StorageStatsManager::class.java)
        if (statsManager != null) {
            val uids = runCatching {
                context.packageManager.getInstalledApplications(0).map { it.uid }.distinct()
            }.getOrDefault(emptyList())
            var total = 0L
            for (uid in uids) {
                runCatching {
                    val s = statsManager.queryStatsForUid(StorageManager.UUID_DEFAULT, uid)
                    total += s.appBytes + s.dataBytes + s.cacheBytes
                }
            }
            if (total > 0L) return total
        }
    }
    return runCatching {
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

fun buildRenamePreview(
    files: List<File>,
    prefix: String,
    suffix: String,
    startIndex: Int = 1,
    findText: String = "",
    replaceText: String = "",
    keepExtension: Boolean = true,
): List<BatchRenamePreview> {
    val siblingNames = files.firstOrNull()?.parentFile?.list()?.toSet().orEmpty()
    val planned = mutableSetOf<String>()
    return files.mapIndexed { idx, file ->
        val ext = if (keepExtension && file.isFile && file.name.contains('.')) {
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
        val conflict = clean != file.name && (clean in siblingNames || clean in planned)
        planned.add(clean)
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

private fun isTrashFile(file: File): Boolean {
    val name = file.name.lowercase(Locale.US)
    if (name.startsWith(".trashed-")) return true
    val path = file.absolutePath.lowercase(Locale.US)
    return path.contains("/.trash/") || path.contains("/.recyclebin/") || path.contains("/.trashbin/")
}

suspend fun analyzeStorage(
    root: File,
    largeThresholdBytes: Long = 100L * 1024L * 1024L,
    context: Context? = null,
    onProgress: suspend (String) -> Unit = {},
): StorageBreakdown = withContext(Dispatchers.IO) {
    onProgress("Checking storage stats...")
    val fsStat = runCatching { StatFs(root.absolutePath) }.getOrNull()
    val fsTotal = fsStat?.totalBytes ?: 0L
    val fsFree = fsStat?.availableBytes ?: 0L
    val usageGranted = context?.let { hasUsageStatsPermission(it) } ?: false

    var totalDeviceBytes = fsTotal
    var freeDeviceBytes = fsFree
    if (context != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val sm = context.getSystemService(StorageStatsManager::class.java)
        if (sm != null) {
            runCatching {
                val hwTotal = sm.getTotalBytes(StorageManager.UUID_DEFAULT)
                val hwFree = sm.getFreeBytes(StorageManager.UUID_DEFAULT)
                if (hwTotal >= fsTotal && hwTotal > 0L) {
                    totalDeviceBytes = hwTotal
                    freeDeviceBytes = hwFree.coerceIn(0L, hwTotal)
                }
            }
        }
    }
    val usedDeviceBytes = (totalDeviceBytes - freeDeviceBytes).coerceAtLeast(0L)

    if (!root.isDirectory || !root.canRead()) {
        onProgress("Storage root is not readable.")
        return@withContext StorageBreakdown(
            totalScannedBytes = 0L,
            folderSizes = emptyList(),
            largeFiles = emptyList(),
            duplicateGroups = emptyList(),
            totalDeviceBytes = totalDeviceBytes,
            usedDeviceBytes = usedDeviceBytes,
            freeDeviceBytes = freeDeviceBytes,
            hasUsageAccess = usageGranted,
        )
    }

    val topFolders = mutableListOf<Pair<String, Long>>()
    val allFiles = mutableListOf<File>()
    var totalBytes = 0L
    var unreadableFolders = 0
    var scannedFiles = 0

    var imagesBytes = 0L
    var videosBytes = 0L
    var audioBytes = 0L
    var apkBytes = 0L
    var archiveBytes = 0L
    var docsBytes = 0L
    var trashBytes = 0L
    var otherScannedBytes = 0L
    var androidAppSubdirBytes = 0L

    fun classifyFile(entry: File, length: Long, insideAndroidPrivate: Boolean) {
        if (insideAndroidPrivate) {
            androidAppSubdirBytes += length
        }
        if (isTrashFile(entry)) {
            trashBytes += length
            return
        }
        val ext = entry.name.substringAfterLast('.', "").lowercase(Locale.US)
        when {
            ext in IMAGE_EXTS -> imagesBytes += length
            ext in VIDEO_EXTS -> videosBytes += length
            ext in AUDIO_EXTS -> audioBytes += length
            ext in APK_EXTS -> apkBytes += length
            ext in ARCHIVE_EXTS -> archiveBytes += length
            ext in DOC_EXTS -> docsBytes += length
            else -> otherScannedBytes += length
        }
    }

    val rootChildren = runCatching { root.listFiles() }.getOrNull()
    if (rootChildren == null) {
        onProgress("Permission denied while reading storage root.")
        return@withContext StorageBreakdown(
            totalScannedBytes = 0L,
            folderSizes = emptyList(),
            largeFiles = emptyList(),
            duplicateGroups = emptyList(),
            totalDeviceBytes = totalDeviceBytes,
            usedDeviceBytes = usedDeviceBytes,
            freeDeviceBytes = freeDeviceBytes,
            hasUsageAccess = usageGranted,
        )
    }

    for (child in rootChildren) {
        ensureActive()
        if (Files.isSymbolicLink(child.toPath())) continue
        if (child.isDirectory) {
            var folderBytes = 0L
            val pending = ArrayDeque<Pair<File, Boolean>>()
            pending.addLast(child to false)
            while (pending.isNotEmpty()) {
                ensureActive()
                val (folder, inAndroidPrivate) = pending.removeFirst()
                val isAndroidFolder = folder.name.equals("Android", ignoreCase = true)
                val children = try {
                    folder.listFiles()
                } catch (_: SecurityException) {
                    unreadableFolders++
                    null
                } catch (_: IOException) {
                    unreadableFolders++
                    null
                }
                if (children == null) continue

                for (entry in children) {
                    ensureActive()
                    if (Files.isSymbolicLink(entry.toPath())) continue
                    val nextPrivate = inAndroidPrivate ||
                        (isAndroidFolder && (entry.name.equals("data", ignoreCase = true) || entry.name.equals("obb", ignoreCase = true)))
                    if (entry.isDirectory) {
                        pending.addLast(entry to nextPrivate)
                    } else if (entry.isFile) {
                        val length = runCatching { entry.length() }.getOrDefault(0L).coerceAtLeast(0L)
                        folderBytes += length
                        totalBytes += length
                        classifyFile(entry, length, nextPrivate)
                        allFiles.add(entry)
                        scannedFiles++
                        if (scannedFiles % 200 == 0) {
                            onProgress("Scanning $scannedFiles files...")
                        }
                    }
                }
            }
            topFolders.add(child.name to folderBytes)
        } else if (child.isFile) {
            val length = runCatching { child.length() }.getOrDefault(0L).coerceAtLeast(0L)
            totalBytes += length
            classifyFile(child, length, false)
            allFiles.add(child)
            scannedFiles++
        }
    }

    onProgress("Calculating app & system storage...")
    val rawAppsBytes = context?.let { queryInstalledAppsBytes(it, usageGranted) } ?: 0L
    val appsBytes = if (usageGranted) {
        (rawAppsBytes - androidAppSubdirBytes).coerceAtLeast(0L)
    } else {
        rawAppsBytes
    }
    val systemBytes = (totalDeviceBytes - fsTotal).coerceAtLeast(0L)
    val accounted = imagesBytes + videosBytes + apkBytes + archiveBytes + docsBytes +
        audioBytes + appsBytes + systemBytes + trashBytes + otherScannedBytes
    val extraOther = if (usedDeviceBytes > accounted) usedDeviceBytes - accounted else 0L
    val totalOtherBytes = otherScannedBytes + extraOther

    val categories = buildList {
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

    onProgress("Finding large files & duplicates...")
    val large = allFiles.asSequence()
        .filter { it.isFile && it.canRead() }
        .map { it to runCatching { it.length() }.getOrDefault(0L) }
        .filter { it.second >= largeThresholdBytes }
        .sortedByDescending { it.second }
        .map { it.first }
        .take(50)
        .toList()

    val duplicateGroups = mutableListOf<List<File>>()
    val candidates = allFiles
        .filter { it.isFile && it.canRead() }
        .groupBy { runCatching { it.length() }.getOrDefault(0L) }
        .filterKeys { it >= 1024L }
        .filterValues { it.size > 1 }

    val quickMatchedGroups = mutableListOf<List<File>>()
    for ((_, sameSizeFiles) in candidates) {
        ensureActive()
        val byQuick = mutableMapOf<String, MutableList<File>>()
        for (file in sameSizeFiles) {
            ensureActive()
            val sig = quickFileSignature(file) ?: continue
            byQuick.getOrPut(sig) { mutableListOf() }.add(file)
        }
        byQuick.values.filter { it.size > 1 }.forEach { quickMatchedGroups.add(it) }
    }

    val totalFullChecks = quickMatchedGroups.sumOf { it.size }
    var hashedCandidates = 0
    for (group in quickMatchedGroups) {
        ensureActive()
        val byHash = mutableMapOf<String, MutableList<File>>()
        for (file in group) {
            ensureActive()
            hashedCandidates++
            onProgress("Verifying duplicates $hashedCandidates/$totalFullChecks...")
            val hash = sha256File(file)
            if (hash != null) byHash.getOrPut(hash) { mutableListOf() }.add(file)
        }
        for (confirmed in byHash.values) {
            if (confirmed.size > 1) duplicateGroups.add(confirmed)
            if (duplicateGroups.size >= 30) break
        }
        if (duplicateGroups.size >= 30) break
    }

    val suffix = if (unreadableFolders > 0) " ($unreadableFolders protected folders skipped)" else ""
    onProgress("Scan complete$suffix")
    StorageBreakdown(
        totalScannedBytes = totalBytes,
        folderSizes = topFolders.sortedByDescending { it.second },
        largeFiles = large,
        duplicateGroups = duplicateGroups,
        totalDeviceBytes = totalDeviceBytes,
        usedDeviceBytes = usedDeviceBytes,
        freeDeviceBytes = freeDeviceBytes,
        hasUsageAccess = usageGranted,
        categories = categories,
    )
}
