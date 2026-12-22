package com.cronosmanager.app.data

import android.content.Context
import android.os.Environment
import com.cronosmanager.app.engine.NativeBridge
import java.io.File
import java.util.ArrayDeque
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class InterruptedArchive(
    val archivePath: String,
    val archiveName: String,
    val journalPath: String,
    val modified: Long,
)

/** Detects interrupted in-place extraction journals (.hatchzip) and restores or resumes them. */
object HalfExtracted {
    private const val JOURNAL_SUFFIX = ".hatchzip"
    private const val LEGACY_JOURNAL_SUFFIX = ".hatchzip-journal"
    private const val DEFAULT_SUBFOLDER_DEPTH = 2
    private const val MAX_VISITED_DIRS = 250

    suspend fun scan(
        knownPaths: List<String> = emptyList(),
        extraRoots: List<File> = emptyList(),
    ): List<InterruptedArchive> = withContext(Dispatchers.IO) {
        val root = Environment.getExternalStorageDirectory()
        val deepDirs = buildList {
            add(File(root, "Download"))
            add(File(root, "Download/CronosManager"))
            add(File(root, "Documents"))
            add(File(root, "Games"))
            add(File(root, "Emulator Stuff"))
            addAll(extraRoots)
        }
        scanDirectories(
            knownPaths = knownPaths,
            shallowDirs = listOf(root),
            deepDirs = deepDirs,
            maxDepth = DEFAULT_SUBFOLDER_DEPTH,
            maxVisitedDirs = MAX_VISITED_DIRS,
        )
    }

    internal fun scanDirectories(
        knownPaths: List<String> = emptyList(),
        shallowDirs: List<File> = emptyList(),
        deepDirs: List<File> = emptyList(),
        maxDepth: Int = DEFAULT_SUBFOLDER_DEPTH,
        maxVisitedDirs: Int = MAX_VISITED_DIRS,
    ): List<InterruptedArchive> {
        val found = LinkedHashMap<String, InterruptedArchive>()
        val visited = HashSet<String>()

        fun inspectJournal(journal: File) {
            if (!journal.isFile) return
            val name = journal.name
            val suffix = when {
                name.endsWith(JOURNAL_SUFFIX) -> JOURNAL_SUFFIX
                name.endsWith(LEGACY_JOURNAL_SUFFIX) -> LEGACY_JOURNAL_SUFFIX
                else -> return
            }
            val archivePath = journal.absolutePath.removeSuffix(suffix)
            val archiveFile = File(archivePath)
            if (archiveFile.isFile) {
                val key = runCatching { archiveFile.canonicalPath }.getOrDefault(archivePath)
                val candidate = InterruptedArchive(
                    archivePath = archivePath,
                    archiveName = archiveFile.name,
                    journalPath = journal.absolutePath,
                    modified = journal.lastModified(),
                )
                val existing = found[key]
                if (existing == null || candidate.modified > existing.modified) {
                    found[key] = candidate
                }
            }
        }

        knownPaths.forEach { path ->
            if (path.isBlank()) return@forEach
            inspectJournal(File("$path$JOURNAL_SUFFIX"))
            inspectJournal(File("$path$LEGACY_JOURNAL_SUFFIX"))
        }

        shallowDirs.forEach { dir ->
            if (!dir.isDirectory) return@forEach
            val key = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
            if (visited.add(key)) {
                dir.listFiles()?.forEach { child ->
                    if (child.isFile) inspectJournal(child)
                }
            }
        }

        val queue = ArrayDeque<Pair<File, Int>>()
        deepDirs.forEach { dir ->
            if (dir.isDirectory) queue.addLast(dir to 0)
        }

        var scannedDirs = 0
        while (queue.isNotEmpty() && scannedDirs < maxVisitedDirs) {
            val (dir, depth) = queue.removeFirst()
            val key = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
            if (!visited.add(key)) continue
            scannedDirs++
            val children = dir.listFiles() ?: continue
            for (child in children) {
                if (child.isFile) {
                    inspectJournal(child)
                } else if (depth < maxDepth && child.isDirectory) {
                    val name = child.name
                    if (!name.startsWith(".") && !name.equals("Android", ignoreCase = true)) {
                        queue.addLast(child to (depth + 1))
                    }
                }
            }
        }

        return found.values.sortedByDescending { it.modified }
    }

    suspend fun restore(archivePath: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            if (!NativeBridge.loaded) {
                throw IllegalStateException("The extraction engine is not available in this build.")
            }
            val config = buildJsonObject { put("archive", archivePath) }.toString()
            val envelope = Json { ignoreUnknownKeys = true }
                .decodeFromString<ApiEnvelope>(NativeBridge.nativeRestore(config))
            if (!envelope.ok) {
                throw IllegalStateException(envelope.message.ifBlank { "Could not restore archive." })
            }
            envelope.message.ifBlank { "Archive restored to its original state." }
        }
    }

    suspend fun adoptAndRestore(archivePath: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            if (!NativeBridge.loaded) {
                throw IllegalStateException("The extraction engine is not available in this build.")
            }
            val config = buildJsonObject { put("archive", archivePath) }.toString()
            val json = Json { ignoreUnknownKeys = true }
            val adoptEnv = json.decodeFromString<ApiEnvelope>(NativeBridge.nativeAdoptJournal(config))
            if (!adoptEnv.ok) {
                throw IllegalStateException(adoptEnv.message.ifBlank { "Could not trust extraction state." })
            }
            val restoreEnv = json.decodeFromString<ApiEnvelope>(NativeBridge.nativeRestore(config))
            if (!restoreEnv.ok) {
                throw IllegalStateException(restoreEnv.message.ifBlank { "Could not restore archive." })
            }
            restoreEnv.message.ifBlank { "Archive restored to its original state." }
        }
    }

    fun externalRoots(context: Context): List<File> {
        val primary = runCatching { Environment.getExternalStorageDirectory().canonicalPath }.getOrNull()
        val roots = LinkedHashMap<String, File>()
        runCatching {
            context.getExternalFilesDirs(null)?.forEach { dir ->
                val path = dir?.absolutePath ?: return@forEach
                val idx = path.indexOf("/Android/data/")
                if (idx > 0) {
                    val root = File(path.substring(0, idx))
                    val canon = runCatching { root.canonicalPath }.getOrDefault(root.absolutePath)
                    if (canon != primary && root.isDirectory && root.canRead()) {
                        roots[canon] = root
                    }
                }
            }
        }
        return roots.values.toList()
    }
}
