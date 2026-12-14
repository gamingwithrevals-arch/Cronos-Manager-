package com.cronosmanager.app.data

import android.os.Environment
import com.cronosmanager.app.engine.NativeBridge
import java.io.File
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

    suspend fun scan(knownPaths: List<String> = emptyList()): List<InterruptedArchive> = withContext(Dispatchers.IO) {
        val found = LinkedHashMap<String, InterruptedArchive>()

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
                found[archivePath] = InterruptedArchive(
                    archivePath = archivePath,
                    archiveName = archiveFile.name,
                    journalPath = journal.absolutePath,
                    modified = journal.lastModified(),
                )
            }
        }

        knownPaths.forEach { path ->
            inspectJournal(File("$path$JOURNAL_SUFFIX"))
            inspectJournal(File("$path$LEGACY_JOURNAL_SUFFIX"))
        }

        val root = Environment.getExternalStorageDirectory()
        val scanDirs = listOf(
            root,
            File(root, "Download"),
            File(root, "Download/CronosManager"),
            File(root, "Documents"),
            File(root, "Games"),
            File(root, "Emulator Stuff"),
        )
        scanDirs.filter { it.isDirectory }.forEach { dir ->
            dir.listFiles()?.forEach { inspectJournal(it) }
        }

        found.values.sortedByDescending { it.modified }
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
}
