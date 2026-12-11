package com.cronoszip.app.data

import com.cronoszip.app.util.FileOpener
import com.cronoszip.app.util.computeFileChecksums
import java.io.File
import java.nio.file.Files
import java.util.Locale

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
    private const val SIZE_FILE_LIMIT = 200_000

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
        var total = 0L
        var seen = 0
        dir.walkTopDown()
            .onEnter { folder -> !Files.isSymbolicLink(folder.toPath()) }
            .forEach { entry ->
                if (seen >= SIZE_FILE_LIMIT) return@forEach
                if (entry.isFile && !Files.isSymbolicLink(entry.toPath())) {
                    total += entry.length()
                    seen++
                }
            }
        return total
    }

    fun createFile(dir: File, name: String): Result<File> = runCatching {
        val problem = nameProblem(name)
        if (problem != null) throw IllegalArgumentException(problem)
        if (!dir.isDirectory) throw IllegalStateException("This folder does not exist.")
        val target = File(dir, name)
        if (target.exists()) throw IllegalStateException("A file or folder with that name already exists.")
        if (!target.createNewFile()) throw IllegalStateException("The file could not be created here.")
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

fun analyzeStorage(root: File, largeThresholdBytes: Long = 100L * 1024L * 1024L): StorageBreakdown {
    if (!root.isDirectory) {
        return StorageBreakdown(0L, emptyList(), emptyList(), emptyList())
    }
    val topFolders = mutableListOf<Pair<String, Long>>()
    val allFiles = mutableListOf<File>()
    var totalBytes = 0L

    root.listFiles()?.forEach { child ->
        if (Files.isSymbolicLink(child.toPath())) return@forEach
        if (child.isDirectory) {
            val sz = FileTools.folderSize(child)
            topFolders.add(child.name to sz)
            totalBytes += sz
            child.walkTopDown()
                .onEnter { d -> !Files.isSymbolicLink(d.toPath()) }
                .filter { it.isFile && !Files.isSymbolicLink(it.toPath()) }
                .forEach { allFiles.add(it) }
        } else if (child.isFile) {
            val len = child.length()
            totalBytes += len
            allFiles.add(child)
        }
    }

    val large = allFiles.filter { it.length() >= largeThresholdBytes }
        .sortedByDescending { it.length() }
        .take(50)

    val duplicates = allFiles
        .filter { it.length() >= 1024L }
        .groupBy { it.length() }
        .values
        .filter { it.size > 1 }
        .flatMap { sameSizeGroup ->
            sameSizeGroup
                .groupBy { f -> runCatching { computeFileChecksums(f)?.sha256 }.getOrNull().orEmpty() }
                .filterKeys { it.isNotEmpty() }
                .values
                .filter { it.size > 1 }
        }
        .take(30)

    return StorageBreakdown(
        totalScannedBytes = totalBytes,
        folderSizes = topFolders.sortedByDescending { it.second },
        largeFiles = large,
        duplicateGroups = duplicates,
    )
}
