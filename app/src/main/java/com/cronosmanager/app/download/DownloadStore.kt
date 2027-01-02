package com.cronosmanager.app.download

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Single serialized persistence owner for Cronos Download Manager state.
 *
 * Guarantees:
 *  - All reads/writes run on a dedicated single-threaded IO dispatcher (no concurrent file races).
 *  - `state.json`, `state.json.tmp`, and `state.json.bak` live in the exact same directory on
 *    internal app storage (same-filesystem atomic move guarantee where supported).
 *  - Writes `state.json.tmp` -> `fd.sync()` -> preserves `state.json.bak` -> `ATOMIC_MOVE`
 *    (with safe `REPLACE_EXISTING` fallback if `ATOMIC_MOVE` is unsupported on the device FS).
 *  - On startup, falls back to `state.json.bak` if `state.json` is missing or corrupt, and
 *    reconciles persisted items against actual on-disk partial/staging files.
 */
class DownloadStore(
    private val stateDir: File,
    private val stagingDir: File,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val ioDispatcher = Dispatchers.IO.limitedParallelism(1)

    private val stateFile: File get() = File(stateDir, "state.json")
    private val tmpFile: File get() = File(stateDir, "state.json.tmp")
    private val bakFile: File get() = File(stateDir, "state.json.bak")

    suspend fun loadAndReconcile(): List<DownloadItem> = withContext(ioDispatcher) {
        stateDir.mkdirs()
        stagingDir.mkdirs()
        if (tmpFile.exists()) {
            runCatching { tmpFile.delete() }
        }

        val rawItems = readPayload(stateFile)?.items
            ?: readPayload(bakFile)?.also { restored ->
                runCatching { writePayloadSync(restored) }
            }?.items
            ?: emptyList()

        val reconciled = rawItems.map(::reconcileItem)
        sweepOrphanedStagingFiles(reconciled)

        if (reconciled != rawItems) {
            runCatching { writePayloadSync(DownloadStorePayload(items = reconciled)) }
        }
        reconciled
    }

    suspend fun save(items: List<DownloadItem>) = withContext(ioDispatcher) {
        writePayloadSync(DownloadStorePayload(items = items))
    }

    internal fun writePayloadSync(payload: DownloadStorePayload) {
        stateDir.mkdirs()
        val encoded = json.encodeToString(payload).toByteArray(StandardCharsets.UTF_8)

        // Step 1: Write and fsync state.json.tmp
        FileOutputStream(tmpFile).use { fos ->
            fos.write(encoded)
            fos.flush()
            fos.fd.sync()
        }

        // Step 2: Preserve last valid state.json as state.json.bak before modifying state.json
        if (stateFile.isFile && stateFile.length() > 0L) {
            runCatching {
                val existingBytes = stateFile.readBytes()
                FileOutputStream(bakFile).use { fos ->
                    fos.write(existingBytes)
                    fos.flush()
                    fos.fd.sync()
                }
            }
        }

        // Step 3: Atomic replace (with safe same-directory fallback when ATOMIC_MOVE is unsupported)
        val tmpPath = tmpFile.toPath()
        val targetPath = stateFile.toPath()
        try {
            Files.move(
                tmpPath,
                targetPath,
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmpPath, targetPath, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: UnsupportedOperationException) {
            Files.move(tmpPath, targetPath, StandardCopyOption.REPLACE_EXISTING)
        } catch (io: IOException) {
            if (!tmpFile.renameTo(stateFile)) {
                throw io
            }
        }
    }

    private fun readPayload(file: File): DownloadStorePayload? {
        if (!file.isFile || file.length() <= 0L) return null
        return runCatching {
            val text = file.readText(StandardCharsets.UTF_8)
            json.decodeFromString<DownloadStorePayload>(text)
        }.getOrNull()
    }

    private fun reconcileItem(item: DownloadItem): DownloadItem {
        return when (item.status) {
            DownloadStatus.PROBING, DownloadStatus.RUNNING -> {
                val partialFile = resolvePartialFile(item)
                val maxCommitted = item.segments.maxOfOrNull { it.committedOffset } ?: item.downloadedBytes
                val partialValid = partialFile != null && partialFile.isFile && partialFile.length() >= maxCommitted
                if (partialValid) {
                    item.copy(status = DownloadStatus.PAUSED)
                } else {
                    item.copy(
                        status = DownloadStatus.PAUSED,
                        downloadedBytes = 0L,
                        segments = emptyList(),
                    )
                }
            }
            DownloadStatus.PAUSED -> {
                val partialFile = resolvePartialFile(item)
                val maxCommitted = item.segments.maxOfOrNull { it.committedOffset } ?: item.downloadedBytes
                if (maxCommitted > 0L && (partialFile == null || !partialFile.isFile || partialFile.length() < maxCommitted)) {
                    item.copy(downloadedBytes = 0L, segments = emptyList())
                } else {
                    item
                }
            }
            DownloadStatus.FINALIZING -> {
                val stage = item.stagingPath?.let(::File)
                if (stage != null && stage.isFile && (item.totalBytes <= 0L || stage.length() == item.totalBytes)) {
                    // Ready for interrupted-copy recovery on resume
                    item.copy(status = DownloadStatus.PAUSED)
                } else {
                    item.copy(
                        status = DownloadStatus.FAILED,
                        errorCode = DownloadErrorCode.FINALIZATION_FAILED,
                        errorMessage = "Staging file missing after interruption — retry download",
                    )
                }
            }
            else -> item
        }
    }

    private fun resolvePartialFile(item: DownloadItem): File? {
        item.stagingPath?.let { return File(it) }
        return if (!item.isSafDestination && item.destinationDir.isNotBlank()) {
            File(item.destinationDir, "${item.fileName}.cronospart")
        } else {
            null
        }
    }

    private fun sweepOrphanedStagingFiles(items: List<DownloadItem>) {
        if (!stagingDir.isDirectory) return
        val referenced = items
            .filter { it.status != DownloadStatus.COMPLETED && it.status != DownloadStatus.CANCELLED }
            .mapNotNull { it.stagingPath?.let { p -> File(p).name } }
            .toSet()
        stagingDir.listFiles()?.forEach { f ->
            if (f.isFile && f.name !in referenced) {
                runCatching { f.delete() }
            }
        }
    }
}
