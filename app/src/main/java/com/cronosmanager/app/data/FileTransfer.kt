package com.cronosmanager.app.data

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.file.Files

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

object FileTransfer {
    private const val BUFFER_SIZE = 1024 * 1024

    @Volatile
    private var cancelled = false

    fun cancel() {
        cancelled = true
    }

    fun isCancelled(): Boolean = cancelled

    fun resetCancel() {
        cancelled = false
    }

    private class Tally {
        var bytes = 0L
        var items = 0
    }

    fun conflicts(paths: List<String>, destDir: File): List<String> =
        paths.map { File(it).name }.filter { File(destDir, it).exists() }

    fun run(
        kind: TransferKind,
        paths: List<String>,
        destDir: File?,
        onProgress: (TransferProgress) -> Unit,
    ): Result<Int> = run(kind, paths, destDir, ConflictPolicy.KeepBoth, onProgress)

    fun run(
        kind: TransferKind,
        paths: List<String>,
        destDir: File?,
        policy: ConflictPolicy,
        onProgress: (TransferProgress) -> Unit,
    ): Result<Int> = runCatching {
        cancelled = false
        val requestedSources = paths.map(::File)
        val requestedDestination = destDir
        if (
            requestedSources.any { PrivilegedFileAccess.supports(it.absolutePath) } ||
            (requestedDestination != null && PrivilegedFileAccess.supports(requestedDestination.absolutePath))
        ) {
            if (kind != TransferKind.Delete && requestedDestination != null) {
                val d = requestedDestination.absoluteFile.toPath().normalize()
                requestedSources.forEach { src ->
                    val s = src.absoluteFile.toPath().normalize()
                    if (d == s || d.startsWith(s)) {
                        throw IllegalArgumentException("A folder cannot be copied or moved into itself.")
                    }
                }
            }
            val title = when (kind) {
                TransferKind.Copy -> "Copying"
                TransferKind.Move -> "Moving"
                TransferKind.Delete -> "Deleting"
            }
            requestedSources.forEachIndexed { index, source ->
                checkCancel()
                onProgress(TransferProgress(title, source.name, 0L, 0L, index, requestedSources.size))
                if (kind == TransferKind.Delete) {
                    PrivilegedFileAccess.delete(source.absolutePath).getOrThrow()
                } else {
                    PrivilegedFileAccess.transfer(
                        kind = kind,
                        source = source.absolutePath,
                        destinationDirectory = requestedDestination?.absolutePath,
                        policy = policy,
                    ).getOrThrow()
                }
                onProgress(TransferProgress(title, source.name, 0L, 0L, index + 1, requestedSources.size))
            }
            return@runCatching requestedSources.size
        }
        val sources = paths.map { File(it) }.filter { it.exists() || Files.isSymbolicLink(it.toPath()) }
        val dest: File? = when (kind) {
            TransferKind.Delete -> null
            else -> destDir ?: throw IllegalArgumentException("Choose a destination folder.")
        }
        if (dest != null) {
            if (!dest.isDirectory) throw IllegalStateException("The destination folder does not exist.")
            val d = dest.absoluteFile.toPath().normalize()
            sources.forEach { src ->
                if (src.isDirectory) {
                    val s = src.absoluteFile.toPath().normalize()
                    if (d == s || d.startsWith(s)) {
                        throw IllegalArgumentException("A folder cannot be copied or moved into itself.")
                    }
                }
            }
        }

        val total = sources.sumOf { sizeOf(it) }
        val tally = Tally()
        val buffer = if (kind == TransferKind.Delete) ByteArray(0) else ByteArray(BUFFER_SIZE)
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
                onProgress(TransferProgress(title, current, tally.bytes, total, tally.items, sources.size))
            }
        }

        sources.forEach { src ->
            checkCancel()
            when (kind) {
                TransferKind.Copy -> place(src, dest ?: return@forEach, policy, move = false, tally = tally, buffer = buffer) { current -> report(current) }
                TransferKind.Move -> place(src, dest ?: return@forEach, policy, move = true, tally = tally, buffer = buffer) { current -> report(current) }
                TransferKind.Delete -> deleteTree(src, countBytes = true, tally = tally) { current -> report(current) }
            }
            tally.items++
            report(src.name, force = true)
        }
        tally.items
    }

    private fun place(
        src: File,
        dest: File,
        policy: ConflictPolicy,
        move: Boolean,
        tally: Tally,
        buffer: ByteArray,
        step: (String) -> Unit,
    ) {
        val existing = File(dest, src.name)
        val sameItem = existing.absoluteFile.toPath().normalize() == src.absoluteFile.toPath().normalize()
        val target: File = if (!existing.exists()) {
            existing
        } else if (sameItem) {
            if (move) return
            uniqueTarget(dest, src.name)
        } else {
            when (policy) {
                ConflictPolicy.Skip -> return
                ConflictPolicy.Replace -> {
                    deleteTree(existing, countBytes = false, tally = tally, step = step)
                    existing
                }
                ConflictPolicy.Merge -> {
                    if (src.isDirectory != existing.isDirectory) {
                        deleteTree(existing, countBytes = false, tally = tally, step = step)
                    }
                    existing
                }
                ConflictPolicy.KeepBoth -> uniqueTarget(dest, src.name)
            }
        }
        if (move && !target.exists() && src.renameTo(target)) {
            tally.bytes += sizeOf(target)
            return
        }
        copyTree(src, target, tally, buffer, step)
        if (move) deleteTree(src, countBytes = false, tally = tally, step = step)
    }

    private fun checkCancel() {
        if (cancelled) throw InterruptedException("Cancelled")
    }

    private fun copyTree(src: File, dst: File, tally: Tally, buffer: ByteArray, step: (String) -> Unit) {
        checkCancel()
        if (Files.isSymbolicLink(src.toPath())) return
        if (src.isDirectory) {
            if (dst.isFile) dst.delete()
            dst.mkdirs()
            src.listFiles()?.forEach { copyTree(it, File(dst, it.name), tally, buffer, step) }
        } else if (src.isFile) {
            if (dst.isDirectory) dst.deleteRecursively()
            step(src.name)
            val part = File(dst.parentFile, "${dst.name}.cronos-part")
            try {
                FileInputStream(src).use { input ->
                    FileOutputStream(part).use { output ->
                        while (true) {
                            checkCancel()
                            val n = input.read(buffer)
                            if (n < 0) break
                            output.write(buffer, 0, n)
                            tally.bytes += n
                            step(src.name)
                        }
                    }
                }
                if (dst.exists()) dst.delete()
                if (!part.renameTo(dst)) {
                    throw IllegalStateException("Could not finalize ${dst.name}.")
                }
            } catch (e: Throwable) {
                part.delete()
                throw e
            }
        }
    }

    private fun deleteTree(f: File, countBytes: Boolean, tally: Tally, step: (String) -> Unit) {
        checkCancel()
        if (f.isDirectory && !Files.isSymbolicLink(f.toPath())) {
            f.listFiles()?.forEach { deleteTree(it, countBytes, tally, step) }
        } else if (f.isFile && countBytes) {
            tally.bytes += f.length()
        }
        if (!f.delete() && f.exists()) throw IllegalStateException("Could not delete ${f.name}.")
        step(f.name)
    }

    fun sizeOf(f: File): Long {
        if (Files.isSymbolicLink(f.toPath())) return 0L
        if (f.isFile) return f.length()
        return f.walkTopDown()
            .onEnter { dir -> !Files.isSymbolicLink(dir.toPath()) }
            .filter { it.isFile && !Files.isSymbolicLink(it.toPath()) }
            .sumOf { it.length() }
    }

    private fun uniqueTarget(dir: File, name: String): File {
        var target = File(dir, name)
        if (!target.exists()) return target
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var index = 1
        while (target.exists()) {
            target = File(dir, "$base ($index)$ext")
            index++
        }
        return target
    }
}
