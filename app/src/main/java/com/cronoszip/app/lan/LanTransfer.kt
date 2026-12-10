package com.cronoszip.app.lan

import android.os.Environment
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

data class LanProgress(
    val title: String,
    val currentFile: String,
    val doneBytes: Long,
    val totalBytes: Long,
    val speedBytesPerSec: Double,
    val doneItems: Int,
    val totalItems: Int,
) {
    val fraction: Float
        get() = when {
            totalBytes > 0L -> (doneBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            totalItems > 0 -> (doneItems.toFloat() / totalItems.toFloat()).coerceIn(0f, 1f)
            else -> 0f
        }

    val etaSeconds: Long
        get() = if (totalBytes > doneBytes && speedBytesPerSec > 1024.0) {
            ((totalBytes - doneBytes) / speedBytesPerSec).toLong()
        } else {
            0L
        }
}

object LanTransfer {
    private val cancelled = AtomicBoolean(false)

    fun cancel() {
        cancelled.set(true)
    }

    fun inbox(): File =
        File(Environment.getExternalStorageDirectory(), "Download/CronosManager").apply { mkdirs() }

    fun receive(
        remote: FtpRemote,
        entries: List<RemoteEntry>,
        move: Boolean,
        destinationDir: File = inbox(),
        onProgress: (LanProgress) -> Unit,
    ): Int {
        cancelled.set(false)
        destinationDir.mkdirs()
        val totalBytes = entries.sumOf { remoteSize(remote, it) }
        val tracker = SpeedTracker(
            title = if (move) "Moving to phone" else "Receiving",
            totalBytes = totalBytes,
            totalItems = entries.size,
            onProgress = onProgress,
        )

        var done = 0
        for (entry in entries) {
            checkCancel()
            tracker.currentFile = entry.name
            tracker.emit(force = true)
            downloadTree(remote, entry, destinationDir, tracker)
            if (move) deleteRemote(remote, entry)
            done++
            tracker.doneItems = done
            tracker.emit(force = true)
        }
        return done
    }

    fun send(
        remote: FtpRemote,
        local: File,
        remoteDir: String,
        move: Boolean,
        onProgress: (LanProgress) -> Unit,
    ) {
        cancelled.set(false)
        val totalBytes = localSize(local)
        val tracker = SpeedTracker(
            title = if (move) "Moving to device" else "Sending",
            totalBytes = totalBytes,
            totalItems = 1,
            onProgress = onProgress,
        )
        tracker.currentFile = local.name
        tracker.emit(force = true)

        uploadTree(remote, local, remoteDir, tracker)
        if (move && !local.deleteRecursively()) {
            throw IOException("Sent, but the original could not be removed.")
        }
        tracker.doneItems = 1
        tracker.emit(force = true)
    }

    private fun downloadTree(
        remote: FtpRemote,
        entry: RemoteEntry,
        destinationDir: File,
        tracker: SpeedTracker,
    ): File {
        checkCancel()
        val target = uniqueLocal(destinationDir, entry.name)
        if (entry.directory) {
            target.mkdirs()
            for (child in remote.list(entry.path)) {
                downloadTree(remote, child, target, tracker)
            }
        } else {
            tracker.currentFile = entry.name
            remote.download(entry.path, target, cancelled) { chunk ->
                tracker.addBytes(chunk)
            }
        }
        return target
    }

    private fun uploadTree(
        remote: FtpRemote,
        local: File,
        remoteDir: String,
        tracker: SpeedTracker,
    ): String {
        checkCancel()
        val target = remoteJoin(remoteDir, uniqueRemoteName(remote, remoteDir, local.name))
        if (local.isDirectory) {
            remote.mkdir(target)
            local.listFiles()?.sortedBy { it.name }?.forEach { child ->
                uploadTree(remote, child, target, tracker)
            }
        } else {
            tracker.currentFile = local.name
            remote.upload(local, target, cancelled) { chunk ->
                tracker.addBytes(chunk)
            }
        }
        return target
    }

    private fun deleteRemote(remote: FtpRemote, entry: RemoteEntry) {
        checkCancel()
        if (entry.directory) {
            for (child in remote.list(entry.path)) deleteRemote(remote, child)
            remote.removeDirectory(entry.path)
        } else {
            remote.delete(entry.path)
        }
    }

    private fun remoteSize(remote: FtpRemote, entry: RemoteEntry): Long {
        if (!entry.directory) return entry.size.coerceAtLeast(0L)
        return runCatching {
            remote.list(entry.path).sumOf { remoteSize(remote, it) }
        }.getOrDefault(0L)
    }

    private fun localSize(file: File): Long {
        if (file.isFile) return file.length()
        return file.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    private fun checkCancel() {
        if (cancelled.get()) throw IOException("Transfer cancelled.")
    }

    /** Keeps extension intact: "game.zip" -> "game (2).zip". */
    private fun uniqueLocal(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var n = 2
        while (candidate.exists()) {
            candidate = File(dir, "$base ($n)$ext")
            n++
        }
        return candidate
    }

    private fun uniqueRemoteName(remote: FtpRemote, dir: String, name: String): String {
        val taken = remote.list(dir).map { it.name }.toSet()
        if (name !in taken) return name
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var n = 2
        while ("$base ($n)$ext" in taken) n++
        return "$base ($n)$ext"
    }

    private class SpeedTracker(
        private val title: String,
        private val totalBytes: Long,
        private val totalItems: Int,
        private val onProgress: (LanProgress) -> Unit,
    ) {
        var currentFile: String = ""
        var doneBytes: Long = 0L
        var doneItems: Int = 0
        private val startedAt = System.nanoTime()
        private var lastEmitMs = 0L

        fun addBytes(chunk: Long) {
            doneBytes += chunk
            emit(force = false)
        }

        fun emit(force: Boolean) {
            val now = System.currentTimeMillis()
            if (!force && now - lastEmitMs < 120L) return
            lastEmitMs = now
            val elapsedSec = ((System.nanoTime() - startedAt) / 1_000_000_000.0).coerceAtLeast(0.05)
            val speed = doneBytes / elapsedSec
            onProgress(
                LanProgress(
                    title = title,
                    currentFile = currentFile,
                    doneBytes = doneBytes,
                    totalBytes = totalBytes,
                    speedBytesPerSec = speed,
                    doneItems = doneItems,
                    totalItems = totalItems,
                ),
            )
        }
    }
}
