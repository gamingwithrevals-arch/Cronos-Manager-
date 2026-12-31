package com.cronosmanager.app.pdf

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.cronosmanager.app.data.SafStorage
import com.cronosmanager.app.data.SafTree
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

data class PdfCommitResult(
    val outputLocation: String,
    val displayName: String,
    val sizeBytes: Long,
)

class PdfSafPartialWriteException(
    message: String,
    val createdUri: Uri,
    val cleanupSucceeded: Boolean,
    cause: Throwable? = null,
) : IOException(message, cause)

/**
 * Storage & SAF bridge for isolated PDF operations.
 *
 * Reuses Cronos Manager's existing SafStorage / SafTree infrastructure:
 * - Never modifies or deletes original source files.
 * - Stages SAF inputs into a scoped cacheDir/pdf_work/<uuid>/ directory because
 *   PDFBox and PdfRenderer require random-access seeking.
 * - Resolves duplicate filenames cleanly without overwriting existing files.
 * - Handles partial SAF writes honestly: attempts DocumentsContract / SafTree deletion
 *   on error/cancellation and explicitly reports if the provider refused cleanup.
 */
object PdfStorageBridge {
    private const val WORK_ROOT_NAME = "pdf_work"
    private const val STREAM_BUFFER_BYTES = 64 * 1024

    /** Creates an isolated temporary work directory and guarantees recursive cleanup in `finally`. */
    inline fun <T> withScopedWorkDir(cacheDir: File, block: (File) -> T): T {
        val workRoot = File(cacheDir, WORK_ROOT_NAME)
        val workDir = File(workRoot, UUID.randomUUID().toString())
        if (!workDir.isDirectory && !workDir.mkdirs()) {
            throw IOException("Could not create temporary PDF workspace: ${workDir.absolutePath}")
        }
        return try {
            block(workDir)
        } finally {
            workDir.deleteRecursively()
        }
    }

    /** Sweeps stale PDF work directories left behind by unexpected process kills. */
    fun sweepStaleWorkDirs(cacheDir: File, maxAgeMs: Long = 24L * 60L * 60L * 1000L) {
        val workRoot = File(cacheDir, WORK_ROOT_NAME)
        if (!workRoot.isDirectory) return
        val cutoff = System.currentTimeMillis() - maxAgeMs
        workRoot.listFiles()?.forEach { entry ->
            if (entry.lastModified() < cutoff) {
                entry.deleteRecursively()
            }
        }
    }

    private fun existsOrSymlink(file: File): Boolean =
        file.exists() || Files.isSymbolicLink(file.toPath())

    /** Splits a filename into (stem, dotExtension) for clean duplicate numbering. */
    internal fun splitStemAndExt(fileName: String): Pair<String, String> {
        val dot = fileName.lastIndexOf('.')
        return if (dot > 0 && dot < fileName.length - 1) {
            fileName.substring(0, dot) to fileName.substring(dot)
        } else {
            fileName to ""
        }
    }

    /** Pure-JVM duplicate resolver against an existing set of display names (case-insensitive). */
    fun resolveUniqueNameInSet(desiredName: String, existingNames: Set<String>): String {
        val lowerExisting = existingNames.mapTo(HashSet(existingNames.size)) { it.lowercase() }
        if (desiredName.lowercase() !in lowerExisting) return desiredName
        val (stem, ext) = splitStemAndExt(desiredName)
        var counter = 1
        while (counter < 10_000) {
            val candidate = "$stem ($counter)$ext"
            if (candidate.lowercase() !in lowerExisting) return candidate
            counter++
        }
        return "${stem}_${System.currentTimeMillis()}$ext"
    }

    /** Picks a non-colliding local File inside [destDir] without ever overwriting existing files or symlinks. */
    fun resolveUniqueLocalFile(destDir: File, desiredName: String): File {
        val direct = File(destDir, desiredName)
        if (!existsOrSymlink(direct)) return direct
        val (stem, ext) = splitStemAndExt(desiredName)
        var counter = 1
        while (counter < 10_000) {
            val candidate = File(destDir, "$stem ($counter)$ext")
            if (!existsOrSymlink(candidate)) return candidate
            counter++
        }
        return File(destDir, "${stem}_${System.currentTimeMillis()}$ext")
    }

    /**
     * Prepares a readable local File for [sourceLocation]:
     * - Local filesystem path: returns the File directly (read-only).
     * - SAF content:// URI: streams into [workDir] in 64 KB chunks with cancellation checks.
     */
    fun stageInputForReading(
        context: Context,
        sourceLocation: String,
        workDir: File,
        cancelFlag: AtomicBoolean = AtomicBoolean(false),
    ): File {
        if (cancelFlag.get()) throw PdfException.Cancelled()
        if (!SafStorage.isSaf(sourceLocation)) {
            val local = File(sourceLocation)
            if (!local.isFile) {
                throw IOException("Source file not found: $sourceLocation")
            }
            return local
        }
        val uri = Uri.parse(sourceLocation)
        val staged = File(workDir, "in_${UUID.randomUUID()}.pdf")
        val input = SafTree.openInput(context, uri).getOrElse { err ->
            throw IOException("Could not open SAF source: ${err.message ?: sourceLocation}", err)
        }
        try {
            input.use { ins ->
                FileOutputStream(staged).use { out ->
                    val buf = ByteArray(STREAM_BUFFER_BYTES)
                    while (true) {
                        if (cancelFlag.get()) throw PdfException.Cancelled()
                        val read = ins.read(buf)
                        if (read <= 0) break
                        out.write(buf, 0, read)
                    }
                    out.flush()
                }
            }
            return staged
        } catch (e: Throwable) {
            staged.delete()
            throw e
        }
    }

    /**
     * Commits a validated [stagedOutput] file to either a local directory or a SAF document-tree directory.
     * Never overwrites existing files; cleans up partial SAF files on failure and reports honestly if
     * the storage provider refuses deletion.
     */
    fun commitOutput(
        context: Context,
        stagedOutput: File,
        destDirLocation: String,
        desiredFileName: String,
        mimeType: String = "application/pdf",
        cancelFlag: AtomicBoolean = AtomicBoolean(false),
    ): PdfCommitResult {
        if (cancelFlag.get()) throw PdfException.Cancelled()
        if (!stagedOutput.isFile) {
            throw IOException("Staged output file is missing: ${stagedOutput.name}")
        }
        val sizeBytes = stagedOutput.length()
        return if (!SafStorage.isSaf(destDirLocation)) {
            commitToLocalDir(stagedOutput, File(destDirLocation), desiredFileName, sizeBytes, cancelFlag)
        } else {
            commitToSafDir(context, stagedOutput, Uri.parse(destDirLocation), desiredFileName, mimeType, sizeBytes, cancelFlag)
        }
    }

    private fun commitToLocalDir(
        stagedOutput: File,
        destDir: File,
        desiredFileName: String,
        sizeBytes: Long,
        cancelFlag: AtomicBoolean,
    ): PdfCommitResult {
        if (cancelFlag.get()) throw PdfException.Cancelled()
        if (!destDir.isDirectory && !destDir.mkdirs()) {
            throw IOException("Destination folder does not exist: ${destDir.absolutePath}")
        }
        val target = resolveUniqueLocalFile(destDir, desiredFileName)
        // Prefer atomic same-filesystem rename; fall back to staged temp copy + rename across volumes
        if (stagedOutput.renameTo(target)) {
            return PdfCommitResult(target.absolutePath, target.name, sizeBytes)
        }
        val tempInDest = resolveUniqueLocalFile(destDir, ".${target.name}.cronos-pdf-part")
        try {
            FileInputStream(stagedOutput).use { ins ->
                FileOutputStream(tempInDest).use { out ->
                    val buf = ByteArray(STREAM_BUFFER_BYTES)
                    while (true) {
                        if (cancelFlag.get()) throw PdfException.Cancelled()
                        val read = ins.read(buf)
                        if (read <= 0) break
                        out.write(buf, 0, read)
                    }
                    out.flush()
                    runCatching { out.fd.sync() }
                }
            }
            if (existsOrSymlink(target)) {
                throw IOException("Destination file already exists: ${target.name}")
            }
            if (!tempInDest.renameTo(target)) {
                throw IOException("Could not finalize output file: ${target.name}")
            }
            return PdfCommitResult(target.absolutePath, target.name, sizeBytes)
        } catch (e: Throwable) {
            tempInDest.delete()
            throw e
        }
    }

    private fun commitToSafDir(
        context: Context,
        stagedOutput: File,
        destDirUri: Uri,
        desiredFileName: String,
        mimeType: String,
        sizeBytes: Long,
        cancelFlag: AtomicBoolean,
    ): PdfCommitResult {
        if (cancelFlag.get()) throw PdfException.Cancelled()
        val treeUri = SafTree.treeUriOf(destDirUri) ?: destDirUri
        val parentDocId = runCatching { DocumentsContract.getDocumentId(destDirUri) }
            .getOrElse { DocumentsContract.getTreeDocumentId(treeUri) }
        val existingNames = SafTree.list(context, treeUri, parentDocId)
            .getOrDefault(emptyList())
            .mapTo(HashSet()) { it.name }
        val uniqueName = resolveUniqueNameInSet(desiredFileName, existingNames)

        val createdUri = SafTree.createFile(context, destDirUri, uniqueName, mimeType).getOrElse { err ->
            throw IOException("Could not create '$uniqueName' in selected storage: ${err.message}", err)
        }

        try {
            val outStream = SafTree.openOutput(context, createdUri).getOrElse { err ->
                throw IOException("Could not open SAF output stream for '$uniqueName': ${err.message}", err)
            }
            FileInputStream(stagedOutput).use { ins ->
                outStream.use { out ->
                    val buf = ByteArray(STREAM_BUFFER_BYTES)
                    while (true) {
                        if (cancelFlag.get()) throw PdfException.Cancelled()
                        val read = ins.read(buf)
                        if (read <= 0) break
                        out.write(buf, 0, read)
                    }
                    out.flush()
                }
            }
            return PdfCommitResult(createdUri.toString(), uniqueName, sizeBytes)
        } catch (e: Throwable) {
            val cleaned = runCatching {
                DocumentsContract.deleteDocument(context.contentResolver, createdUri)
            }.getOrDefault(false)
            if (e is PdfException.Cancelled) {
                throw e
            }
            val detail = if (cleaned) {
                "Save to storage failed (${e.message ?: "I/O error"}). Incomplete file was removed; original file was not modified."
            } else {
                "Save to storage failed (${e.message ?: "I/O error"}) and the storage provider could not remove the incomplete file '$uniqueName'. Original file was not modified."
            }
            throw PdfSafPartialWriteException(detail, createdUri, cleaned, e)
        }
    }
}
