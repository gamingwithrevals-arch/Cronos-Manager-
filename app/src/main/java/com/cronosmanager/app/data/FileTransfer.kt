package com.cronosmanager.app.data

import java.nio.file.LinkOption
import kotlinx.coroutines.CancellationException
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

data class TransferProgress(
    val title: String,
    val current: String,
    val doneBytes: Long,
    val totalBytes: Long,
    val doneItems: Int,
    val totalItems: Int,
)

enum class TransferKind { Copy, Move, Delete }

enum class ConflictPolicy { Merge, Replace, Skip, KeepBoth }

/** Fast bounded preflight preview of what pasting into a destination will actually touch. */
data class ConflictScan(
    val names: List<String>,
    val hasFolders: Boolean = false,
    val matchingFiles: Int = -1,
    val newFiles: Int = -1,
    val incompatibleCount: Int = 0,
    val sampleMatchingFiles: List<String> = emptyList(),
    val sampleIncompatible: List<String> = emptyList(),
    val requiredBytes: Long = 0L,
    val availableBytes: Long = -1L,
    val destinationWritable: Boolean = true,
    val scanComplete: Boolean = false,
    val canAutoMergeSafely: Boolean = false,
) {
    val hasIncompatible: Boolean get() = incompatibleCount > 0
    val insufficientSpace: Boolean get() = requiredBytes > 0L && availableBytes >= 0L && requiredBytes > availableBytes
}

/** Records a single item that could not be transferred so users can inspect or retry it. */
data class TransferFailure(
    val path: String,
    val name: String,
    val reason: String,
)

/** Detailed final counts for every file operation; never reports success if anything failed. */
data class TransferSummary(
    val addedFiles: Int = 0,
    val replacedFiles: Int = 0,
    val skippedFiles: Int = 0,
    val completedTopLevel: Int = 0,
    val failedItems: List<TransferFailure> = emptyList(),
    val cancelled: Boolean = false,
    val movedItems: Int = 0,
) {
    val hasFailures: Boolean get() = failedItems.isNotEmpty()
    val isFullSuccess: Boolean get() = !cancelled && failedItems.isEmpty()

    fun formatMessage(kind: TransferKind): String {
        val verb = when (kind) {
            TransferKind.Copy -> "Copied"
            TransferKind.Move -> "Moved"
            TransferKind.Delete -> "Deleted"
        }
        val parts = ArrayList<String>(5)
        if (movedItems > 0) parts.add("$movedItems moved")
        if (addedFiles > 0) parts.add("$addedFiles added")
        if (replacedFiles > 0) parts.add("$replacedFiles replaced")
        if (skippedFiles > 0) parts.add("$skippedFiles skipped")
        if (failedItems.isNotEmpty()) parts.add("${failedItems.size} failed")

        if (cancelled) {
            val donePart = if (parts.isNotEmpty()) " (${parts.joinToString(", ")})" else ""
            return "Cancelled$donePart. Tap Paste to finish remaining items."
        }
        if (failedItems.isNotEmpty()) {
            val first = failedItems.first()
            val stats = if (parts.isNotEmpty()) parts.joinToString(", ") else "${failedItems.size} failed"
            return "Incomplete ($stats) — ${first.name}: ${first.reason}"
        }
        if (kind == TransferKind.Delete) {
            val n = completedTopLevel.coerceAtLeast(addedFiles)
            return "Deleted $n ${if (n == 1) "item" else "items"}."
        }
        if (movedItems == 0 && addedFiles == 0 && replacedFiles == 0 && skippedFiles > 0) {
            return "Skipped $skippedFiles ${if (skippedFiles == 1) "file" else "files"} (already exist)."
        }
        if (kind == TransferKind.Move && addedFiles == 0 && replacedFiles == 0 && skippedFiles == 0) {
            val n = movedItems.coerceAtLeast(completedTopLevel)
            return "Moved $n ${if (n == 1) "item" else "items"}."
        }
        if (parts.isEmpty()) {
            return "$verb $completedTopLevel ${if (completedTopLevel == 1) "item" else "items"}."
        }
        return "$verb: ${parts.joinToString(", ")}."
    }
}

object FileTransfer {
    private const val BUFFER_SIZE = 1024 * 1024

    private val activeToken = AtomicReference(AtomicBoolean(false))

    fun beginOperation(): AtomicBoolean {
        val token = AtomicBoolean(false)
        activeToken.set(token)
        return token
    }

    fun cancel() {
        activeToken.get().set(true)
    }

    fun isCancelled(token: AtomicBoolean? = null): Boolean =
        (token?.get() == true) || activeToken.get().get()

    private class Tally {
        var bytes = 0L
        var items = 0
        var movedItems = 0
        var addedFiles = 0
        var replacedFiles = 0
        var skippedFiles = 0
    }

    /** Lazily allocates the 1 MiB stream-copy buffer only when a byte-copy fallback actually runs. */
    private class CopyBuffer {
        private var data: ByteArray? = null
        fun get(): ByteArray = data ?: ByteArray(BUFFER_SIZE).also { data = it }
    }

    private class FatalDestinationException(message: String, cause: Throwable? = null) : IOException(message, cause)

    fun conflicts(paths: List<String>, destDir: File): List<String> =
        paths.map { File(it).name }.filter { resolveExistingChild(destDir, it) != null }

    private fun resolveExistingChild(dir: File, name: String): File? {
        val exact = File(dir, name)
        if (exact.exists() || Files.isSymbolicLink(exact.toPath())) return exact
        val match = dir.list()?.firstOrNull { it.equals(name, ignoreCase = true) } ?: return null
        return File(dir, match)
    }

    /**
     * Full path-based preflight scan before modifying the destination:
     * - Compares complete relative destination paths recursively (never bare filenames).
     * - Detects file-vs-directory conflicts explicitly (`incompatibleCount`).
     * - Validates destination writability and available free space.
     * - Sets `canAutoMergeSafely = true` ONLY when folders match with 0 colliding files,
     *   0 incompatible items, writable destination, and sufficient space.
     */
    fun inspectConflicts(
        paths: List<String>,
        destDir: File,
        move: Boolean = false,
        maxEntries: Int = 3_000,
    ): ConflictScan {
        val destWritable = destDir.isDirectory && destDir.canWrite()
        val availableBytes = if (destDir.exists()) runCatching { destDir.usableSpace }.getOrDefault(-1L) else -1L
        val topConflicts = ArrayList<String>()
        var hasFolders = false
        var allFolderOnFolder = true
        var matchingFiles = 0
        var newFiles = 0
        var incompatibleCount = 0
        var requiredBytes = 0L
        var visited = 0
        var capped = false
        val sampleMatches = ArrayList<String>(4)
        val sampleIncompatible = ArrayList<String>(4)

        fun addSizeIfNeeded(f: File, countBytes: Boolean) {
            if (countBytes && f.isFile && !Files.isSymbolicLink(f.toPath())) {
                requiredBytes = saturatingAdd(requiredBytes, f.length().coerceAtLeast(0L))
            }
        }

        fun countNewTree(node: File, countBytes: Boolean) {
            if (capped) return
            if (Files.isSymbolicLink(node.toPath())) return
            if (node.isFile) {
                newFiles++
                addSizeIfNeeded(node, countBytes)
                return
            }
            if (!node.isDirectory) return
            for (sub in node.walkTopDown().onEnter { !Files.isSymbolicLink(it.toPath()) }) {
                visited++
                if (visited > maxEntries) {
                    capped = true
                    return
                }
                if (sub.isFile && !Files.isSymbolicLink(sub.toPath())) {
                    newFiles++
                    addSizeIfNeeded(sub, countBytes)
                }
            }
        }

        fun scanDirPair(srcDir: File, dstDir: File, relPrefix: String, countBytes: Boolean) {
            if (capped) return
            if (Files.isSymbolicLink(srcDir.toPath()) || Files.isSymbolicLink(dstDir.toPath())) {
                allFolderOnFolder = false
                incompatibleCount++
                if (sampleIncompatible.size < 3) sampleIncompatible.add(relPrefix.ifEmpty { srcDir.name })
                return
            }
            val children = srcDir.listFiles() ?: return
            val dstNames = dstDir.list()?.associateBy { it.lowercase() }.orEmpty()
            for (child in children) {
                visited++
                if (visited > maxEntries) {
                    capped = true
                    return
                }
                val relPath = if (relPrefix.isEmpty()) child.name else "$relPrefix/${child.name}"
                val matchedDstName = dstNames[child.name.lowercase()]
                val dstChild = matchedDstName?.let { File(dstDir, it) }
                if (dstChild == null || (!dstChild.exists() && !Files.isSymbolicLink(dstChild.toPath()))) {
                    countNewTree(child, countBytes)
                } else if (child.isDirectory && dstChild.isDirectory) {
                    scanDirPair(child, dstChild, relPath, countBytes)
                } else if (child.isFile && dstChild.isFile) {
                    matchingFiles++
                    addSizeIfNeeded(child, countBytes)
                    if (sampleMatches.size < 3) sampleMatches.add(relPath)
                } else {
                    allFolderOnFolder = false
                    incompatibleCount++
                    if (sampleIncompatible.size < 3) sampleIncompatible.add(relPath)
                }
            }
        }

        val destTopNames = destDir.list()?.associateBy { it.lowercase() }.orEmpty()
        for (rawPath in paths) {
            val src = File(rawPath)
            val itemSameVol = move && destDir.isDirectory && isSameVolume(src, destDir)
            val countBytes = !itemSameVol
            val matchedTop = destTopNames[src.name.lowercase()]
            val dst = matchedTop?.let { File(destDir, it) } ?: File(destDir, src.name)
            val collides = dst.exists() || Files.isSymbolicLink(dst.toPath())
            if (!collides) {
                // Non-conflicting same-volume moves relocate via O(1) rename with 0 additional bytes needed.
                if (countBytes) {
                    countNewTree(src, countBytes = true)
                } else if (src.isFile) {
                    newFiles++
                }
                continue
            }
            topConflicts.add(src.name)
            if (src.isDirectory && dst.isDirectory) {
                hasFolders = true
                scanDirPair(src, dst, src.name, countBytes)
            } else if (src.isFile && dst.isFile) {
                allFolderOnFolder = false
                matchingFiles++
                addSizeIfNeeded(src, countBytes)
                if (sampleMatches.size < 3) sampleMatches.add(src.name)
            } else {
                allFolderOnFolder = false
                if (src.isDirectory || dst.isDirectory) hasFolders = true
                incompatibleCount++
                if (sampleIncompatible.size < 3) sampleIncompatible.add(src.name)
            }
        }

        val insufficient = requiredBytes > 0L && availableBytes >= 0L && requiredBytes > availableBytes
        val canAutoMerge = topConflicts.isNotEmpty() &&
            hasFolders &&
            allFolderOnFolder &&
            destWritable &&
            !insufficient &&
            !capped &&
            matchingFiles == 0 &&
            incompatibleCount == 0

        return ConflictScan(
            names = topConflicts,
            hasFolders = hasFolders,
            matchingFiles = matchingFiles,
            newFiles = newFiles,
            incompatibleCount = incompatibleCount,
            sampleMatchingFiles = sampleMatches,
            sampleIncompatible = sampleIncompatible,
            requiredBytes = requiredBytes,
            availableBytes = availableBytes,
            destinationWritable = destWritable,
            scanComplete = !capped,
            canAutoMergeSafely = canAutoMerge,
        )
    }

    fun run(
        kind: TransferKind,
        paths: List<String>,
        destDir: File?,
        onProgress: (TransferProgress) -> Unit,
    ): Result<Int> = run(kind, paths, destDir, ConflictPolicy.KeepBoth, onProgress = onProgress)

    fun run(
        kind: TransferKind,
        paths: List<String>,
        destDir: File?,
        policy: ConflictPolicy,
        cancelToken: AtomicBoolean? = null,
        onCompletedPath: ((String) -> Unit)? = null,
        onProgress: (TransferProgress) -> Unit,
    ): Result<Int> {
        val summary = runDetailed(kind, paths, destDir, policy, cancelToken, onCompletedPath, onProgress)
        return when {
            summary.cancelled -> Result.failure(InterruptedException("Cancelled"))
            summary.hasFailures -> Result.failure(IllegalStateException(summary.failedItems.first().reason))
            else -> Result.success(summary.completedTopLevel)
        }
    }

    /**
     * Executes Copy/Move/Delete with preflight revalidation, per-item failure isolation,
     * atomic writes, safe folder merging, and accurate added/replaced/skipped/failed counts.
     */
    fun runDetailed(
        kind: TransferKind,
        paths: List<String>,
        destDir: File?,
        policy: ConflictPolicy,
        cancelToken: AtomicBoolean? = null,
        onCompletedPath: ((String) -> Unit)? = null,
        onProgress: (TransferProgress) -> Unit,
    ): TransferSummary {
        val token = cancelToken ?: beginOperation()
        val requestedSources = paths.map(::File)
        val requestedDestination = destDir
        val failures = ArrayList<TransferFailure>()
        val tally = Tally()

        if (
            requestedSources.any { PrivilegedFileAccess.supports(it.absolutePath) } ||
            (requestedDestination != null && PrivilegedFileAccess.supports(requestedDestination.absolutePath))
        ) {
            return runPrivilegedDetailed(
                kind = kind,
                requestedSources = requestedSources,
                requestedDestination = requestedDestination,
                policy = policy,
                token = token,
                onCompletedPath = onCompletedPath,
                onProgress = onProgress,
            )
        }

        val dest: File? = when (kind) {
            TransferKind.Delete -> null
            else -> {
                if (destDir == null) {
                    return TransferSummary(
                        failedItems = listOf(TransferFailure("", "Destination", "Choose a destination folder.")),
                    )
                }
                destDir
            }
        }

        if (dest != null) {
            if (!dest.exists() || !dest.isDirectory) {
                return TransferSummary(
                    failedItems = listOf(TransferFailure(dest.absolutePath, dest.name, "The destination folder is no longer available.")),
                )
            }
            if (!dest.canWrite()) {
                return TransferSummary(
                    failedItems = listOf(TransferFailure(dest.absolutePath, dest.name, "No write permission for ${dest.name}.")),
                )
            }
            val d = runCatching { dest.canonicalFile.toPath() }.getOrElse { dest.absoluteFile.toPath().normalize() }
            for (src in requestedSources) {
                if (src.isDirectory) {
                    val s = runCatching { src.canonicalFile.toPath() }.getOrElse { src.absoluteFile.toPath().normalize() }
                    if (d == s || d.startsWith(s)) {
                        return TransferSummary(
                            failedItems = listOf(TransferFailure(src.absolutePath, src.name, "A folder cannot be copied or moved into itself.")),
                        )
                    }
                }
            }
        }

        val sameVolMovePaths = if (kind == TransferKind.Move && dest != null) {
            requestedSources
                .filter { src -> isSameVolume(src, dest) }
                .mapTo(HashSet()) { it.absolutePath }
        } else {
            emptySet()
        }

        val sourceSizes = HashMap<String, Long>(requestedSources.size)
        val total = try {
            when (kind) {
                TransferKind.Delete -> 0L
                else -> {
                    var sum = 0L
                    for (src in requestedSources) {
                        checkCancel(token)
                        if (src.absolutePath in sameVolMovePaths) continue
                        if (src.exists() && !Files.isSymbolicLink(src.toPath())) {
                            val sz = sizeOfCancellable(src, token)
                            sourceSizes[src.absolutePath] = sz
                            sum = saturatingAdd(sum, sz)
                        }
                    }
                    sum
                }
            }
        } catch (_: InterruptedException) {
            return TransferSummary(cancelled = true)
        }

        if (dest != null && total > 0L && policy != ConflictPolicy.Skip) {
            val usable = runCatching { dest.usableSpace }.getOrDefault(-1L)
            if (usable >= 0L && total > usable) {
                return TransferSummary(
                    failedItems = listOf(
                        TransferFailure(
                            dest.absolutePath,
                            dest.name,
                            "Not enough free space in ${dest.name}.",
                        ),
                    ),
                )
            }
        }

        val buffer = CopyBuffer()
        val title = when (kind) {
            TransferKind.Copy -> "Copying"
            TransferKind.Move -> "Moving"
            TransferKind.Delete -> "Deleting"
        }
        var lastReport = 0L
        fun report(current: String, force: Boolean = false) {
            val now = System.currentTimeMillis()
            if (force || now - lastReport > 120) {
                lastReport = now
                onProgress(TransferProgress(title, current, tally.bytes, total, tally.items, requestedSources.size))
            }
        }

        for (src in requestedSources) {
            if (isCancelled(token)) {
                return TransferSummary(
                    addedFiles = tally.addedFiles,
                    replacedFiles = tally.replacedFiles,
                    skippedFiles = tally.skippedFiles,
                    completedTopLevel = tally.items,
                    failedItems = failures,
                    cancelled = true,
                    movedItems = tally.movedItems,
                )
            }
            if (!src.exists() && !Files.isSymbolicLink(src.toPath())) {
                failures.add(TransferFailure(src.absolutePath, src.name, "Item no longer exists."))
                continue
            }
            if (dest != null) {
                if (!dest.exists() || !dest.isDirectory) {
                    failures.add(TransferFailure(src.absolutePath, src.name, "Destination storage was disconnected."))
                    break
                }
                if (!dest.canWrite()) {
                    failures.add(TransferFailure(src.absolutePath, src.name, "Destination is read-only or permission was revoked."))
                    break
                }
            }

            val knownSize = sourceSizes[src.absolutePath]
            val itemFailures = ArrayList<TransferFailure>()
            try {
                val completed = when (kind) {
                    TransferKind.Copy -> place(src, dest ?: continue, policy, move = false, knownSize = knownSize, tally = tally, buffer = buffer, token = token, failures = itemFailures) { current -> report(current) }
                    TransferKind.Move -> place(src, dest ?: continue, policy, move = true, knownSize = knownSize, tally = tally, buffer = buffer, token = token, failures = itemFailures) { current -> report(current) }
                    TransferKind.Delete -> {
                        deleteTree(src, countBytes = false, tally = tally, token = token) { current -> report(current) }
                        true
                    }
                }
                if (itemFailures.isNotEmpty()) {
                    failures.addAll(itemFailures)
                } else if (completed) {
                    tally.items++
                    onCompletedPath?.invoke(src.absolutePath)
                }
            } catch (_: InterruptedException) {
                return TransferSummary(
                    addedFiles = tally.addedFiles,
                    replacedFiles = tally.replacedFiles,
                    skippedFiles = tally.skippedFiles,
                    completedTopLevel = tally.items,
                    failedItems = failures,
                    cancelled = true,
                    movedItems = tally.movedItems,
                )
            } catch (fatal: FatalDestinationException) {
                failures.add(TransferFailure(src.absolutePath, src.name, fatal.message ?: "Destination storage error."))
                break
            } catch (err: CancellationException) {
                throw err
            } catch (err: Error) {
                throw err
            } catch (err: Exception) {
                val msg = friendlyErrorMessage(err)
                failures.add(TransferFailure(src.absolutePath, src.name, msg))
                if (isNoSpaceError(err)) break
            }
            report(src.name, force = true)
        }

        return TransferSummary(
            addedFiles = tally.addedFiles,
            replacedFiles = tally.replacedFiles,
            skippedFiles = tally.skippedFiles,
            completedTopLevel = tally.items,
            failedItems = failures,
            cancelled = false,
            movedItems = tally.movedItems,
        )
    }

    private fun runPrivilegedDetailed(
        kind: TransferKind,
        requestedSources: List<File>,
        requestedDestination: File?,
        policy: ConflictPolicy,
        token: AtomicBoolean,
        onCompletedPath: ((String) -> Unit)?,
        onProgress: (TransferProgress) -> Unit,
    ): TransferSummary {
        if (kind != TransferKind.Delete && requestedDestination != null) {
            val d = runCatching { requestedDestination.canonicalFile.toPath() }
                .getOrElse { requestedDestination.absoluteFile.toPath().normalize() }
            for (src in requestedSources) {
                val s = runCatching { src.canonicalFile.toPath() }
                    .getOrElse { src.absoluteFile.toPath().normalize() }
                if (d == s || d.startsWith(s)) {
                    return TransferSummary(
                        failedItems = listOf(TransferFailure(src.absolutePath, src.name, "A folder cannot be copied or moved into itself.")),
                    )
                }
            }
        }
        val title = when (kind) {
            TransferKind.Copy -> "Copying"
            TransferKind.Move -> "Moving"
            TransferKind.Delete -> "Deleting"
        }
        var completed = 0
        var skipped = 0
        val failures = ArrayList<TransferFailure>()
        requestedSources.forEachIndexed { index, source ->
            if (isCancelled(token)) {
                return TransferSummary(
                    addedFiles = completed,
                    skippedFiles = skipped,
                    completedTopLevel = completed,
                    failedItems = failures,
                    cancelled = true,
                )
            }
            onProgress(TransferProgress(title, "${source.name} (elevated…)", 0L, 0L, index, requestedSources.size))
            try {
                val performed = if (kind == TransferKind.Delete) {
                    PrivilegedFileAccess.delete(source.absolutePath, cancelToken = token).getOrThrow()
                    true
                } else {
                    PrivilegedFileAccess.transfer(
                        kind = kind,
                        source = source.absolutePath,
                        destinationDirectory = requestedDestination?.absolutePath,
                        policy = policy,
                        cancelToken = token,
                    ).getOrThrow()
                }
                if (performed) {
                    completed++
                    onCompletedPath?.invoke(source.absolutePath)
                } else {
                    skipped++
                }
            } catch (_: InterruptedException) {
                return TransferSummary(
                    addedFiles = completed,
                    skippedFiles = skipped,
                    completedTopLevel = completed,
                    failedItems = failures,
                    cancelled = true,
                )
            } catch (err: CancellationException) {
                throw err
            } catch (err: Error) {
                throw err
            } catch (err: Exception) {
                failures.add(TransferFailure(source.absolutePath, source.name, friendlyErrorMessage(err)))
            }
            onProgress(TransferProgress(title, source.name, 0L, 0L, index + 1, requestedSources.size))
        }
        return TransferSummary(
            addedFiles = if (policy == ConflictPolicy.Replace) 0 else completed,
            replacedFiles = if (policy == ConflictPolicy.Replace) completed else 0,
            skippedFiles = skipped,
            completedTopLevel = completed,
            failedItems = failures,
            cancelled = false,
        )
    }

    private fun place(
        src: File,
        dest: File,
        policy: ConflictPolicy,
        move: Boolean,
        knownSize: Long?,
        tally: Tally,
        buffer: CopyBuffer,
        token: AtomicBoolean,
        failures: MutableList<TransferFailure>,
        step: (String) -> Unit,
    ): Boolean {
        val existing = resolveExistingChild(dest, src.name)
        val targetDefault = existing ?: File(dest, src.name)
        val sameItem = targetDefault.absoluteFile.toPath().normalize() == src.absoluteFile.toPath().normalize()
        if (existing != null && (existing.exists() || Files.isSymbolicLink(existing.toPath()))) {
            if (sameItem) {
                if (move) return false
                val target = FileOperations.uniqueTargetIn(dest, src.name, isDirectory = src.isDirectory)
                copyWithRollback(src, target, tally, buffer, token, step, overwrite = false, keepBoth = true, failures = failures)
                return failures.isEmpty()
            }
            when (policy) {
                ConflictPolicy.Skip -> {
                    if (src.isDirectory && existing.isDirectory) {
                        if (move) {
                            mergeMoveTree(src, existing, overwrite = false, tally = tally, buffer = buffer, token = token, failures = failures, step = step)
                        } else {
                            copyWithRollback(src, existing, tally, buffer, token, step, overwrite = false, keepBoth = false, failures = failures)
                        }
                        return failures.isEmpty()
                    }
                    tally.skippedFiles++
                    return false
                }
                ConflictPolicy.Replace, ConflictPolicy.Merge -> {
                    if (src.isDirectory && existing.isDirectory) {
                        if (move) {
                            mergeMoveTree(src, existing, overwrite = true, tally = tally, buffer = buffer, token = token, failures = failures, step = step)
                        } else {
                            copyWithRollback(src, existing, tally, buffer, token, step, overwrite = true, keepBoth = false, failures = failures)
                        }
                        return failures.isEmpty()
                    }
                    if (src.isDirectory != existing.isDirectory) {
                        val msg = if (existing.isDirectory) {
                            "Cannot replace folder '${existing.name}' with a file — choose Keep both to rename."
                        } else {
                            "Cannot replace file '${existing.name}' with a folder — choose Keep both to rename."
                        }
                        failures.add(TransferFailure(src.absolutePath, src.name, msg))
                        return false
                    }
                    val staged = File(dest, ".cronos-replace-${System.nanoTime()}-${src.name}")
                    try {
                        if (move && src.renameTo(staged)) {
                            if (knownSize != null) tally.bytes += knownSize
                            tally.replacedFiles++
                        } else {
                            if (move) ensureCopyFallbackSpace(src, dest, token)
                            copyFileAtomic(src, staged, tally, buffer, token, step, countAsReplaced = true, allowOverwrite = false)
                        }
                        swapReplace(staged, existing)
                        if (move && src.exists()) {
                            deleteTree(src, countBytes = false, tally = tally, token = token, step = step)
                        }
                        return true
                    } catch (e: Throwable) {
                        if (move && !src.exists() && staged.exists()) {
                            staged.renameTo(src)
                        } else {
                            runCatching { staged.deleteRecursively() }
                        }
                        throw e
                    }
                }
                ConflictPolicy.KeepBoth -> {
                    val target = FileOperations.uniqueTargetIn(dest, src.name, isDirectory = src.isDirectory)
                    if (move && !target.exists() && src.renameTo(target)) {
                        if (knownSize != null) tally.bytes += knownSize
                        tally.movedItems++
                        return true
                    }
                    if (move) ensureCopyFallbackSpace(src, dest, token)
                    copyWithRollback(src, target, tally, buffer, token, step, overwrite = false, keepBoth = true, failures = failures)
                    if (move && failures.isEmpty()) {
                        deleteTree(src, countBytes = false, tally = tally, token = token, step = step)
                    }
                    return failures.isEmpty()
                }
            }
        }
        val freshTarget = File(dest, src.name)
        if (move && src.renameTo(freshTarget)) {
            if (knownSize != null) tally.bytes += knownSize
            tally.movedItems++
            return true
        }
        if (move) ensureCopyFallbackSpace(src, dest, token)
        copyWithRollback(src, freshTarget, tally, buffer, token, step, overwrite = true, keepBoth = false, failures = failures)
        if (move && failures.isEmpty()) {
            deleteTree(src, countBytes = false, tally = tally, token = token, step = step)
        }
        return failures.isEmpty()
    }

    private fun swapReplace(staged: File, target: File) {
        val backup = File(target.parentFile, FileOperations.boundedBackupName(target.name))
        if (!target.renameTo(backup)) throw IllegalStateException("Could not safely replace ${target.name}.")
        if (!staged.renameTo(target)) {
            if (!backup.renameTo(target)) {
                throw IllegalStateException("Could not finalize ${target.name}; the original is preserved at ${backup.name}.")
            }
            throw IllegalStateException("Could not finalize ${target.name}. The original was restored.")
        }
        runCatching { backup.deleteRecursively() }
    }

    private fun mergeMoveTree(
        src: File,
        dst: File,
        overwrite: Boolean,
        tally: Tally,
        buffer: CopyBuffer,
        token: AtomicBoolean,
        failures: MutableList<TransferFailure>,
        step: (String) -> Unit,
    ) {
        checkCancel(token)
        if (Files.isSymbolicLink(src.toPath())) {
            failures.add(TransferFailure(src.absolutePath, src.name, "Symbolic links are not supported for file transfers."))
            return
        }
        if (Files.isSymbolicLink(dst.toPath())) {
            failures.add(TransferFailure(src.absolutePath, src.name, "Cannot merge a folder into a symbolic link."))
            return
        }
        val children = src.listFiles()
            ?: throw IllegalStateException("Could not read folder ${src.name}.")
        for (child in children) {
            checkCancel(token)
            val existingChild = resolveExistingChild(dst, child.name)
            val dstChild = existingChild ?: File(dst, child.name)
            if (existingChild == null) {
                if (child.renameTo(dstChild)) {
                    tally.movedItems++
                    step(child.name)
                } else {
                    ensureCopyFallbackSpace(child, dst, token)
                    val childFailures = ArrayList<TransferFailure>()
                    copyWithRollback(child, dstChild, tally, buffer, token, step, overwrite = true, keepBoth = false, failures = childFailures)
                    if (childFailures.isEmpty()) {
                        deleteTree(child, countBytes = false, tally = tally, token = token, step = step)
                    } else {
                        failures.addAll(childFailures)
                    }
                }
            } else if (child.isDirectory && dstChild.isDirectory) {
                mergeMoveTree(child, dstChild, overwrite, tally, buffer, token, failures, step)
            } else if (child.isDirectory != dstChild.isDirectory) {
                if (overwrite) {
                    val msg = if (dstChild.isDirectory) {
                        "Cannot replace folder '${dstChild.name}' with a file — choose Keep both to rename."
                    } else {
                        "Cannot replace file '${dstChild.name}' with a folder — choose Keep both to rename."
                    }
                    failures.add(TransferFailure(child.absolutePath, child.name, msg))
                } else {
                    tally.skippedFiles++
                }
            } else if (overwrite) {
                val staged = File(dst, ".cronos-replace-${System.nanoTime()}-${child.name}")
                try {
                    if (child.renameTo(staged)) {
                        tally.replacedFiles++
                        step(child.name)
                    } else {
                        ensureCopyFallbackSpace(child, dst, token)
                        copyFileAtomic(child, staged, tally, buffer, token, step, countAsReplaced = true, allowOverwrite = false)
                    }
                    swapReplace(staged, dstChild)
                    if (child.exists()) {
                        deleteTree(child, countBytes = false, tally = tally, token = token, step = step)
                    }
                } catch (e: Throwable) {
                    if (!child.exists() && staged.exists()) {
                        staged.renameTo(child)
                    } else {
                        runCatching { staged.deleteRecursively() }
                    }
                    throw e
                }
            } else {
                tally.skippedFiles++
            }
        }
        if (failures.isEmpty() && src.listFiles()?.isEmpty() == true) {
            runCatching { src.delete() }
        }
    }

    private fun copyWithRollback(
        src: File,
        dst: File,
        tally: Tally,
        buffer: CopyBuffer,
        token: AtomicBoolean,
        step: (String) -> Unit,
        overwrite: Boolean = true,
        keepBoth: Boolean = false,
        failures: MutableList<TransferFailure> = ArrayList(),
    ) {
        val created = ArrayList<File>()
        try {
            copyTree(src, dst, tally, buffer, token, created, step, overwrite, keepBoth, failures)
        } catch (e: Throwable) {
            for (item in created.asReversed()) {
                runCatching { item.deleteRecursively() }
            }
            throw e
        }
    }

    private fun checkCancel(token: AtomicBoolean) {
        if (isCancelled(token)) throw InterruptedException("Cancelled")
    }

    private fun copyTree(
        src: File,
        dst: File,
        tally: Tally,
        buffer: CopyBuffer,
        token: AtomicBoolean,
        created: MutableList<File>,
        step: (String) -> Unit,
        overwrite: Boolean = true,
        keepBoth: Boolean = false,
        failures: MutableList<TransferFailure> = ArrayList(),
    ) {
        checkCancel(token)
        if (Files.isSymbolicLink(src.toPath())) {
            failures.add(TransferFailure(src.absolutePath, src.name, "Symbolic links are not supported for file transfers."))
            return
        }
        if (src.isDirectory && Files.isSymbolicLink(dst.toPath())) {
            failures.add(TransferFailure(src.absolutePath, src.name, "Cannot merge a folder into a symbolic link."))
            return
        }
        if (src.isDirectory) {
            if (dst.isFile) {
                if (keepBoth) {
                    val uniqueDir = FileOperations.uniqueTargetIn(dst.parentFile ?: return, dst.name, isDirectory = true)
                    copyTree(src, uniqueDir, tally, buffer, token, created, step, overwrite = false, keepBoth = true, failures = failures)
                } else if (!overwrite) {
                    tally.skippedFiles++
                } else {
                    failures.add(TransferFailure(src.absolutePath, src.name, "Cannot replace file '${dst.name}' with a folder — choose Keep both to rename."))
                }
                return
            }
            val existedBefore = dst.exists()
            if (!dst.isDirectory && !dst.mkdirs()) {
                throw FatalDestinationException("Could not create folder ${dst.name}.")
            }
            if (!existedBefore) created.add(dst)
            val children = src.listFiles()
                ?: throw IllegalStateException("Could not read folder ${src.name}.")
            for (child in children) {
                val existingChild = resolveExistingChild(dst, child.name)
                val targetChild = existingChild ?: File(dst, child.name)
                copyTree(child, targetChild, tally, buffer, token, created, step, overwrite, keepBoth, failures)
            }
        } else if (src.isFile) {
            if (dst.isDirectory) {
                if (keepBoth) {
                    val uniqueFile = FileOperations.uniqueTargetIn(dst.parentFile ?: return, src.name, isDirectory = false)
                    copyFileAtomic(src, uniqueFile, tally, buffer, token, step, countAsReplaced = false, allowOverwrite = false, created = created)
                } else if (!overwrite) {
                    tally.bytes += src.length().coerceAtLeast(0L)
                    tally.skippedFiles++
                    step(src.name)
                } else {
                    failures.add(TransferFailure(src.absolutePath, src.name, "Cannot replace folder '${dst.name}' with a file — choose Keep both to rename."))
                }
                return
            }
            val existedBefore = dst.exists()
            if (existedBefore && keepBoth) {
                val uniqueFile = FileOperations.uniqueTargetIn(dst.parentFile ?: return, src.name, isDirectory = false)
                copyFileAtomic(src, uniqueFile, tally, buffer, token, step, countAsReplaced = false, allowOverwrite = false, created = created)
                return
            }
            if (existedBefore && !overwrite) {
                tally.bytes += src.length().coerceAtLeast(0L)
                tally.skippedFiles++
                step(src.name)
                return
            }
            copyFileAtomic(src, dst, tally, buffer, token, step, countAsReplaced = existedBefore, allowOverwrite = overwrite, created = created)
        }
    }

    private fun copyFileAtomic(
        src: File,
        dst: File,
        tally: Tally,
        buffer: CopyBuffer,
        token: AtomicBoolean,
        step: (String) -> Unit,
        countAsReplaced: Boolean,
        allowOverwrite: Boolean,
        created: MutableList<File>? = null,
    ) {
        val parent = dst.parentFile ?: throw FatalDestinationException("Destination parent folder is missing.")
        if (!parent.exists() || !parent.isDirectory) {
            throw FatalDestinationException("Destination folder was disconnected.")
        }
        step(src.name)
        val part = File(parent, FileOperations.tempPartName())
        try {
            var expectedLen = 0L
            var writtenLen = 0L
            FileInputStream(src).use { input ->
                FileOutputStream(part).use { rawOut ->
                    val inCh = input.channel
                    val outCh = rawOut.channel
                    val totalLen = inCh.size()
                    expectedLen = totalLen
                    var pos = 0L
                    var zeroCount = 0
                    var fallback = false
                    while (pos < totalLen) {
                        checkCancel(token)
                        val chunk = minOf(8L * 1024L * 1024L, totalLen - pos)
                        val sent = runCatching { inCh.transferTo(pos, chunk, outCh) }.getOrDefault(-1L)
                        if (sent < 0L) {
                            fallback = true
                            break
                        }
                        if (sent == 0L) {
                            zeroCount++
                            if (zeroCount >= 4) {
                                fallback = true
                                break
                            }
                            Thread.yield()
                        } else {
                            zeroCount = 0
                            pos += sent
                            writtenLen += sent
                            tally.bytes += sent
                            step(src.name)
                        }
                    }
                    if (fallback && pos < totalLen) {
                        inCh.position(pos)
                        outCh.position(pos)
                        val ioBuf = buffer.get()
                        BufferedOutputStream(rawOut, 2 * 1024 * 1024).use { bufOut ->
                            while (true) {
                                checkCancel(token)
                                val n = input.read(ioBuf)
                                if (n < 0) break
                                bufOut.write(ioBuf, 0, n)
                                writtenLen += n
                                tally.bytes += n
                                step(src.name)
                            }
                            bufOut.flush()
                        }
                    }
                    runCatching { rawOut.fd.sync() }
                }
            }
            val actualLen = part.length()
            if (writtenLen != expectedLen || actualLen != expectedLen) {
                throw IOException("Incomplete write for ${src.name} (wrote $actualLen of $expectedLen bytes).")
            }
            var finalTarget = dst
            if (finalTarget.exists() || Files.isSymbolicLink(finalTarget.toPath())) {
                if (!allowOverwrite) {
                    finalTarget = FileOperations.uniqueTargetIn(parent, dst.name, isDirectory = false)
                    if (!part.renameTo(finalTarget)) {
                        throw IllegalStateException("Could not finalize ${finalTarget.name}.")
                    }
                    tally.addedFiles++
                } else {
                    if (finalTarget.isDirectory) {
                        throw IllegalStateException("Cannot replace folder '${finalTarget.name}' with a file.")
                    }
                    val backup = File(parent, FileOperations.boundedBackupName(finalTarget.name))
                    if (!finalTarget.renameTo(backup)) throw IllegalStateException("Could not safely replace ${finalTarget.name}.")
                    if (!part.renameTo(finalTarget)) {
                        if (!backup.renameTo(finalTarget)) {
                            throw IllegalStateException("Could not finalize ${finalTarget.name}; the original is preserved at ${backup.name}.")
                        }
                        throw IllegalStateException("Could not finalize ${finalTarget.name}. The original was restored.")
                    }
                    runCatching { backup.deleteRecursively() }
                    tally.replacedFiles++
                }
            } else {
                if (!part.renameTo(finalTarget)) {
                    throw IllegalStateException("Could not finalize ${finalTarget.name}.")
                }
                if (countAsReplaced) tally.replacedFiles++ else tally.addedFiles++
                created?.add(finalTarget)
            }
            val srcMtime = src.lastModified()
            if (srcMtime > 0L) runCatching { finalTarget.setLastModified(srcMtime) }
        } catch (e: Throwable) {
            runCatching { part.delete() }
            if (isNoSpaceError(e)) {
                throw FatalDestinationException("Not enough free space in ${parent.name}.", e)
            }
            throw e
        }
    }

    private fun isNoSpaceError(err: Throwable): Boolean {
        var cur: Throwable? = err
        while (cur != null) {
            val msg = cur.message?.lowercase().orEmpty()
            if ("enospc" in msg || "no space left" in msg || "not enough free space" in msg) return true
            cur = cur.cause
        }
        return false
    }

    private fun friendlyErrorMessage(err: Throwable): String {
        val raw = err.message.orEmpty()
        return when {
            isNoSpaceError(err) -> "Not enough free space on destination storage."
            raw.contains("EACCES", ignoreCase = true) || raw.contains("Permission denied", ignoreCase = true) ->
                "Permission denied."
            raw.contains("EROFS", ignoreCase = true) || raw.contains("Read-only", ignoreCase = true) ->
                "Destination storage is read-only."
            raw.contains("ENODEV", ignoreCase = true) || raw.contains("EIO", ignoreCase = true) ->
                "Storage device was disconnected or had an I/O error."
            raw.isNotBlank() -> raw
            else -> "Transfer failed."
        }
    }

    private fun deleteTree(f: File, countBytes: Boolean, tally: Tally, token: AtomicBoolean, step: (String) -> Unit) {
        checkCancel(token)
        if (f.isDirectory && !Files.isSymbolicLink(f.toPath())) {
            val children = f.listFiles()
                ?: throw IllegalStateException("Could not read folder ${f.name}.")
            children.forEach { deleteTree(it, countBytes, tally, token, step) }
        } else if (f.isFile && countBytes) {
            tally.bytes += f.length()
        }
        if (!f.delete() && f.exists()) throw IllegalStateException("Could not delete ${f.name}.")
        step(f.name)
    }

    private fun ensureCopyFallbackSpace(src: File, destDir: File, token: AtomicBoolean) {
        val usable = runCatching { destDir.usableSpace }.getOrDefault(-1L)
        if (usable < 0L) return
        val needed = sizeOfCancellable(src, token)
        if (needed > usable) {
            throw FatalDestinationException(
                "Instant move was rejected by storage, and there is not enough free space for a copy fallback.",
            )
        }
    }

    /**
     * Authoritative same-volume check for local moves:
     * 1. Compares POSIX kernel `st_dev` via `Files.getAttribute(..., "unix:dev")` (uses `stat`/`lstat`
     *    directly — never reads `/proc/mounts`, which fails under Android 11+ SELinux/FUSE).
     * 2. Falls back to `Files.getFileStore` on non-POSIX filesystems (e.g. Windows JVM).
     * 3. Falls back to canonical Android storage-mount-root comparison only if both fail.
     */
    internal fun saturatingAdd(a: Long, b: Long): Long {
        if (a <= 0L) return b.coerceAtLeast(0L)
        if (b <= 0L) return a
        return if (Long.MAX_VALUE - a < b) Long.MAX_VALUE else a + b
    }

    internal fun isSameVolume(src: File, destDir: File): Boolean {
        val srcPath = src.toPath()
        val srcIsLink = runCatching { Files.isSymbolicLink(srcPath) }.getOrDefault(false)
        if ((!src.exists() && !srcIsLink) || !destDir.isDirectory) return false

        val srcDev = runCatching {
            val attr = if (srcIsLink) {
                Files.getAttribute(srcPath, "unix:dev", LinkOption.NOFOLLOW_LINKS)
            } else {
                Files.getAttribute(srcPath, "unix:dev")
            }
            (attr as? Number)?.toLong()
        }.getOrNull()
        val destDev = runCatching {
            (Files.getAttribute(destDir.toPath(), "unix:dev") as? Number)?.toLong()
        }.getOrNull()
        if (srcDev != null && destDev != null) {
            return srcDev == destDev
        }

        val storeMatch = runCatching {
            Files.getFileStore(srcPath) == Files.getFileStore(destDir.toPath())
        }.getOrNull()
        if (storeMatch != null) return storeMatch

        val srcCanon = runCatching { src.canonicalPath }.getOrNull() ?: return false
        val destCanon = runCatching { destDir.canonicalPath }.getOrNull() ?: return false
        val srcRoot = storageMountRootOf(srcCanon) ?: return false
        val destRoot = storageMountRootOf(destCanon) ?: return false
        return srcRoot == destRoot
    }

    /**
     * Classifies canonical Android filesystem paths into distinct mount roots.
     * Keeps `/storage/emulated/<user>/Android/data` and `/obb` separate from shared internal
     * storage and keeps each `/storage/<volume-id>` (SD card / USB OTG) distinct.
     */
    internal fun storageMountRootOf(canonicalPath: String): String? {
        val norm = canonicalPath.trimEnd('/')
        if (norm.isEmpty()) return null
        if (norm == "/sdcard" || norm.startsWith("/sdcard/")) {
            val suffix = norm.removePrefix("/sdcard")
            return storageMountRootOf("/storage/emulated/0$suffix")
        }
        if (norm.startsWith("/storage/emulated/")) {
            val rest = norm.removePrefix("/storage/emulated/")
            val userId = rest.substringBefore('/')
            if (userId.isEmpty()) return null
            val base = "/storage/emulated/$userId"
            return when {
                norm == "$base/Android/data" || norm.startsWith("$base/Android/data/") -> "$base/Android/data"
                norm == "$base/Android/obb" || norm.startsWith("$base/Android/obb/") -> "$base/Android/obb"
                else -> base
            }
        }
        if (norm.startsWith("/storage/")) {
            val vol = norm.removePrefix("/storage/").substringBefore('/')
            if (vol.isNotEmpty() && vol != "self") return "/storage/$vol"
        }
        if (norm == "/data" || norm.startsWith("/data/")) return "/data"
        return null
    }

    /**
     * Drops any selected local path whose ancestor directory is also in [paths], preventing
     * overlapping copy/move operations from ripping a subfolder out of a parent before moving it.
     */
    internal fun deduplicateNestedLocalPaths(paths: List<String>): List<String> {
        if (paths.size <= 1) return paths
        val resolved = paths.map { raw ->
            val norm = runCatching { File(raw).canonicalFile.toPath() }
                .getOrElse { File(raw).absoluteFile.toPath().normalize() }
            raw to norm
        }
        val seen = LinkedHashSet<String>()
        val result = ArrayList<String>(paths.size)
        for ((raw, norm) in resolved) {
            val coveredByAncestor = resolved.any { (otherRaw, otherNorm) ->
                otherNorm != norm && norm.startsWith(otherNorm) && File(otherRaw).isDirectory
            }
            val key = norm.toString()
            if (!coveredByAncestor && seen.add(key)) {
                result.add(raw)
            }
        }
        return result
    }

    private fun sizeOfCancellable(f: File, token: AtomicBoolean): Long {
        checkCancel(token)
        if (Files.isSymbolicLink(f.toPath())) return 0L
        if (f.isFile) return f.length().coerceAtLeast(0L)
        var sum = 0L
        var visited = 0
        for (item in f.walkTopDown().onEnter { dir -> !Files.isSymbolicLink(dir.toPath()) }) {
            if ((++visited and 0xFF) == 0) checkCancel(token)
            if (item.isFile && !Files.isSymbolicLink(item.toPath())) {
                sum = saturatingAdd(sum, item.length().coerceAtLeast(0L))
            }
        }
        return sum
    }

    fun sizeOf(f: File): Long {
        if (Files.isSymbolicLink(f.toPath())) return 0L
        if (f.isFile) return f.length()
        return f.walkTopDown()
            .onEnter { dir -> !Files.isSymbolicLink(dir.toPath()) }
            .filter { it.isFile && !Files.isSymbolicLink(it.toPath()) }
            .sumOf { it.length() }
    }
}
