package com.cronoszip.app.data

import com.cronoszip.app.util.FileOpener
import java.io.File
import java.io.IOException
import java.security.DigestInputStream
import java.security.MessageDigest
import java.nio.file.Files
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

data class StorageBreakdown(
    val totalScannedBytes: Long,
    val folderSizes: List<Pair<String, Long>>,
    val largeFiles: List<File>,
    val duplicateGroups: List<List<File>>,
)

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

fun sha256File(file: File): String? {
    if (!file.isFile || !file.canRead() || Files.isSymbolicLink(file.toPath())) return null
    return runCatching {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            DigestInputStream(input, digest).use { hashed ->
                val buffer = ByteArray(1024 * 128)
                while (hashed.read(buffer) != -1) {
                    // The digest is updated while data is read.
                }
            }
        }
        digest.digest().joinToString("") { byte -> "%02x".format(Locale.US, byte.toInt() and 0xff) }
    }.getOrNull()
}

suspend fun analyzeStorage(
    root: File,
    largeThresholdBytes: Long = 100L * 1024L * 1024L,
    onProgress: suspend (String) -> Unit = {},
): StorageBreakdown = withContext(Dispatchers.IO) {
    onProgress("Checking storage root...")
    if (!root.isDirectory || !root.canRead()) {
        onProgress("Storage root is not readable.")
        return@withContext StorageBreakdown(0L, emptyList(), emptyList(), emptyList())
    }

    val topFolders = mutableListOf<Pair<String, Long>>()
    val allFiles = mutableListOf<File>()
    var totalBytes = 0L
    var unreadableFolders = 0
    var scannedFiles = 0

    val rootChildren = runCatching { root.listFiles() }.getOrNull()
    if (rootChildren == null) {
        onProgress("Permission denied while reading storage root.")
        return@withContext StorageBreakdown(0L, emptyList(), emptyList(), emptyList())
    }

    for (child in rootChildren) {
        ensureActive()
        if (Files.isSymbolicLink(child.toPath())) continue
        if (child.isDirectory) {
            var folderBytes = 0L
            val pending = ArrayDeque<File>()
            pending.addLast(child)
            while (pending.isNotEmpty()) {
                ensureActive()
                val folder = pending.removeFirst()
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
                    if (entry.isDirectory) {
                        pending.addLast(entry)
                    } else if (entry.isFile) {
                        val length = runCatching { entry.length() }.getOrDefault(0L).coerceAtLeast(0L)
                        folderBytes += length
                        totalBytes += length
                        allFiles.add(entry)
                        scannedFiles++
                        if (scannedFiles % 100 == 0) {
                            onProgress("Scanning $scannedFiles files...")
                        }
                    }
                }
            }
            topFolders.add(child.name to folderBytes)
        } else if (child.isFile) {
            val length = runCatching { child.length() }.getOrDefault(0L).coerceAtLeast(0L)
            totalBytes += length
            allFiles.add(child)
            scannedFiles++
        }
    }

    onProgress("Sorting $scannedFiles files...")
    val large = allFiles.asSequence()
        .filter { it.isFile && it.canRead() }
        .sortedByDescending { runCatching { it.length() }.getOrDefault(0L) }
        .filter { runCatching { it.length() }.getOrDefault(0L) >= largeThresholdBytes }
        .take(50)
        .toList()

    val duplicateGroups = mutableListOf<List<File>>()
    val candidates = allFiles
        .filter { it.isFile && it.canRead() }
        .groupBy { runCatching { it.length() }.getOrDefault(0L) }
        .filterKeys { it >= 1024L }
        .filterValues { it.size > 1 }

    val totalDuplicateCandidates = candidates.values.sumOf { it.size }
    var hashedCandidates = 0
    for ((_, sameSizeFiles) in candidates) {
        ensureActive()
        val byHash = mutableMapOf<String, MutableList<File>>()
        for (file in sameSizeFiles) {
            ensureActive()
            hashedCandidates++
            onProgress("Checking duplicates $hashedCandidates/$totalDuplicateCandidates...")
            val hash = sha256File(file)
            if (hash != null) byHash.getOrPut(hash) { mutableListOf() }.add(file)
        }
        for (group in byHash.values) {
            if (group.size > 1) duplicateGroups.add(group)
            if (duplicateGroups.size >= 30) break
        }
        if (duplicateGroups.size >= 30) break
    }

    val suffix = if (unreadableFolders > 0) " ($unreadableFolders unreadable folders skipped)" else ""
    onProgress("Scan complete$suffix")
    StorageBreakdown(
        totalScannedBytes = totalBytes,
        folderSizes = topFolders.sortedByDescending { it.second },
        largeFiles = large,
        duplicateGroups = duplicateGroups,
    )
}
