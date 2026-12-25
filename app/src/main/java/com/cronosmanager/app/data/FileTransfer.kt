package com.cronosmanager.app.data

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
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
    }

    fun conflicts(paths: List<String>, destDir: File): List<String> =
        paths.map { File(it).name }.filter { File(destDir, it).exists() }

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
    ): Result<Int> = runCatching {
        val token = cancelToken ?: beginOperation()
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
            var completed = 0
            requestedSources.forEachIndexed { index, source ->
                checkCancel(token)
                // Show explicit indeterminate state during single-item elevated transfers
                onProgress(TransferProgress(title, "${source.name} (elevated…)", 0L, 0L, index, requestedSources.size))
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
                }
                onProgress(TransferProgress(title, source.name, 0L, 0L, index + 1, requestedSources.size))
            }
            return@runCatching completed
        }
        val sources = requestedSources
        val missing = sources.filterNot { it.exists() || Files.isSymbolicLink(it.toPath()) }
        if (missing.isNotEmpty()) {
            val names = missing.joinToString { it.name }
            throw IllegalStateException("Selected items no longer exist: $names")
        }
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

        val sameStoreMove = kind == TransferKind.Move &&
            dest != null &&
            policy != ConflictPolicy.Merge &&
            sources.all { src -> isSameFileStore(src, dest) }

        val sourceSizes = HashMap<String, Long>(sources.size)
        val total = when {
            kind == TransferKind.Delete || sameStoreMove -> 0L
            else -> {
                var sum = 0L
                for (src in sources) {
                    checkCancel(token)
                    val sz = sizeOfCancellable(src, token)
                    sourceSizes[src.absolutePath] = sz
                    sum += sz
                }
                sum
            }
        }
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
            checkCancel(token)
            val knownSize = sourceSizes[src.absolutePath]
            val completed = when (kind) {
                TransferKind.Copy -> place(src, dest ?: return@forEach, policy, move = false, knownSize = knownSize, tally = tally, buffer = buffer, token = token) { current -> report(current) }
                TransferKind.Move -> place(src, dest ?: return@forEach, policy, move = true, knownSize = knownSize, tally = tally, buffer = buffer, token = token) { current -> report(current) }
                TransferKind.Delete -> {
                    deleteTree(src, countBytes = false, tally = tally, token = token) { current -> report(current) }
                    true
                }
            }
            if (completed) {
                tally.items++
                onCompletedPath?.invoke(src.absolutePath)
            }
            report(src.name, force = true)
        }
        tally.items
    }

    private fun place(
        src: File,
        dest: File,
        policy: ConflictPolicy,
        move: Boolean,
        knownSize: Long?,
        tally: Tally,
        buffer: ByteArray,
        token: AtomicBoolean,
        step: (String) -> Unit,
    ): Boolean {
        val existing = File(dest, src.name)
        val sameItem = existing.absoluteFile.toPath().normalize() == src.absoluteFile.toPath().normalize()
        if (existing.exists()) {
            if (sameItem) {
                if (move) return false
                val target = uniqueTarget(dest, src.name)
                copyWithRollback(src, target, tally, buffer, token, step)
                return true
            }
            when (policy) {
                ConflictPolicy.Skip -> return false
                ConflictPolicy.Replace -> {
                    // Stage into sibling temp path first so destination is never lost if copy fails or is cancelled
                    val staged = File(dest, ".cronos-replace-${System.nanoTime()}-${src.name}")
                    try {
                        if (move && src.renameTo(staged)) {
                            if (knownSize != null) tally.bytes += knownSize
                        } else {
                            copyWithRollback(src, staged, tally, buffer, token, step)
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
                ConflictPolicy.Merge -> {
                    if (src.isDirectory != existing.isDirectory) {
                        val staged = File(dest, ".cronos-replace-${System.nanoTime()}-${src.name}")
                        try {
                            copyWithRollback(src, staged, tally, buffer, token, step)
                            swapReplace(staged, existing)
                            if (move) deleteTree(src, countBytes = false, tally = tally, token = token, step = step)
                            return true
                        } catch (e: Throwable) {
                            runCatching { staged.deleteRecursively() }
                            throw e
                        }
                    }
                    copyWithRollback(src, existing, tally, buffer, token, step)
                    if (move) deleteTree(src, countBytes = false, tally = tally, token = token, step = step)
                    return true
                }
                ConflictPolicy.KeepBoth -> {
                    val target = uniqueTarget(dest, src.name)
                    if (move && src.renameTo(target)) {
                        if (knownSize != null) tally.bytes += knownSize
                        return true
                    }
                    copyWithRollback(src, target, tally, buffer, token, step)
                    if (move) deleteTree(src, countBytes = false, tally = tally, token = token, step = step)
                    return true
                }
            }
        }
        if (move && src.renameTo(existing)) {
            if (knownSize != null) tally.bytes += knownSize
            return true
        }
        copyWithRollback(src, existing, tally, buffer, token, step)
        if (move) deleteTree(src, countBytes = false, tally = tally, token = token, step = step)
        return true
    }

    private fun swapReplace(staged: File, target: File) {
        val backup = File(target.parentFile, ".cronos-bak-${System.nanoTime()}-${target.name}")
        if (!target.renameTo(backup)) throw IllegalStateException("Could not safely replace ${target.name}.")
        if (!staged.renameTo(target)) {
            if (!backup.renameTo(target)) {
                throw IllegalStateException("Could not finalize ${target.name}; the original is preserved at ${backup.name}.")
            }
            throw IllegalStateException("Could not finalize ${target.name}. The original was restored.")
        }
        runCatching { backup.deleteRecursively() }
    }

    private fun copyWithRollback(
        src: File,
        dst: File,
        tally: Tally,
        buffer: ByteArray,
        token: AtomicBoolean,
        step: (String) -> Unit,
    ) {
        val created = ArrayList<File>()
        try {
            copyTree(src, dst, tally, buffer, token, created, step)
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
        buffer: ByteArray,
        token: AtomicBoolean,
        created: MutableList<File>,
        step: (String) -> Unit,
    ) {
        checkCancel(token)
        if (Files.isSymbolicLink(src.toPath())) {
            throw IllegalArgumentException("Symbolic links are not supported for file transfers.")
        }
        if (src.isDirectory && Files.isSymbolicLink(dst.toPath())) {
            throw IllegalArgumentException("Cannot merge a folder into a symbolic link.")
        }
        if (src.isDirectory) {
            if (dst.isFile) {
                val staged = File(dst.parentFile, ".cronos-replace-${System.nanoTime()}-${dst.name}")
                if (!staged.mkdir()) throw IllegalStateException("Could not stage folder ${src.name}.")
                try {
                    copyTree(src, staged, tally, buffer, token, ArrayList(), step)
                    swapReplace(staged, dst)
                } catch (e: Throwable) {
                    runCatching { staged.deleteRecursively() }
                    throw e
                }
                return
            }
            val existedBefore = dst.exists()
            if (!dst.isDirectory && !dst.mkdirs()) {
                throw IllegalStateException("Could not create folder ${dst.name}.")
            }
            if (!existedBefore) created.add(dst)
            val children = src.listFiles()
                ?: throw IllegalStateException("Could not read folder ${src.name}.")
            children.forEach { copyTree(it, File(dst, it.name), tally, buffer, token, created, step) }
        } else if (src.isFile) {
            val existedBefore = dst.exists()
            step(src.name)
            val part = File(dst.parentFile, "${dst.name}.${System.nanoTime()}.cronos-part")
            try {
                FileInputStream(src).use { input ->
                    FileOutputStream(part).use { rawOut ->
                        val inCh = input.channel
                        val outCh = rawOut.channel
                        val totalLen = inCh.size()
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
                                tally.bytes += sent
                                step(src.name)
                            }
                        }
                        if (fallback && pos < totalLen) {
                            inCh.position(pos)
                            outCh.position(pos)
                            BufferedOutputStream(rawOut, 2 * 1024 * 1024).use { bufOut ->
                                while (true) {
                                    checkCancel(token)
                                    val n = input.read(buffer)
                                    if (n < 0) break
                                    bufOut.write(buffer, 0, n)
                                    tally.bytes += n
                                    step(src.name)
                                }
                                bufOut.flush()
                            }
                        }
                    }
                }
                if (dst.exists()) {
                    val backup = File(dst.parentFile, ".cronos-bak-${System.nanoTime()}-${dst.name}")
                    if (!dst.renameTo(backup)) throw IllegalStateException("Could not safely replace ${dst.name}.")
                    if (!part.renameTo(dst)) {
                        if (!backup.renameTo(dst)) {
                            throw IllegalStateException("Could not finalize ${dst.name}; the original is preserved at ${backup.name}.")
                        }
                        throw IllegalStateException("Could not finalize ${dst.name}. The original was restored.")
                    }
                    runCatching { backup.deleteRecursively() }
                } else {
                    if (!part.renameTo(dst)) {
                        throw IllegalStateException("Could not finalize ${dst.name}.")
                    }
                }
                val srcMtime = src.lastModified()
                if (srcMtime > 0L) runCatching { dst.setLastModified(srcMtime) }
                if (!existedBefore) created.add(dst)
            } catch (e: Throwable) {
                part.delete()
                throw e
            }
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

    private fun isSameFileStore(src: File, destDir: File): Boolean = runCatching {
        Files.getFileStore(src.toPath()) == Files.getFileStore(destDir.toPath())
    }.getOrDefault(false)

    private fun sizeOfCancellable(f: File, token: AtomicBoolean): Long {
        checkCancel(token)
        if (Files.isSymbolicLink(f.toPath())) return 0L
        if (f.isFile) return f.length().coerceAtLeast(0L)
        var sum = 0L
        var visited = 0
        for (item in f.walkTopDown().onEnter { dir -> !Files.isSymbolicLink(dir.toPath()) }) {
            if ((++visited and 0xFF) == 0) checkCancel(token)
            if (item.isFile && !Files.isSymbolicLink(item.toPath())) {
                sum += item.length().coerceAtLeast(0L)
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
