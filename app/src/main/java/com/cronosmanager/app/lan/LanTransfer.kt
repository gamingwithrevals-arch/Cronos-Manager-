package com.cronosmanager.app.lan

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

private data class RemoteTreeNode(
    val entry: RemoteEntry,
    val children: List<RemoteTreeNode>,
    val totalBytes: Long,
)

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
        val trees = entries.map { buildRemoteTree(remote, it) }
        val totalBytes = trees.sumOf { it.totalBytes }
        val tracker = SpeedTracker(
            title = if (move) "Moving to phone" else "Receiving",
            totalBytes = totalBytes,
            totalItems = trees.size,
            onProgress = onProgress,
        )

        var done = 0
        for (node in trees) {
            checkCancel()
            tracker.currentFile = node.entry.name
            tracker.emit(force = true)
            downloadNode(remote, node, destinationDir, tracker)
            if (move) deleteNode(remote, node)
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

        val existingTop = runCatching { remote.list(remoteDir).map { it.name }.toSet() }.getOrDefault(emptySet())
        uploadTree(remote, local, remoteDir, existingTop, tracker)
        if (move && !local.deleteRecursively()) {
            throw IOException("Sent, but the original could not be removed.")
        }
        tracker.doneItems = 1
        tracker.emit(force = true)
    }

    private fun buildRemoteTree(remote: FtpRemote, entry: RemoteEntry): RemoteTreeNode {
        checkCancel()
        if (!entry.directory) {
            return RemoteTreeNode(entry, emptyList(), entry.size.coerceAtLeast(0L))
        }
        val children = remote.list(entry.path)
            .map { buildRemoteTree(remote, it) }
        return RemoteTreeNode(entry, children, children.sumOf { it.totalBytes })
    }

    private fun downloadNode(
        remote: FtpRemote,
        node: RemoteTreeNode,
        destinationDir: File,
        tracker: SpeedTracker,
    ): File {
        checkCancel()
        val entry = node.entry
        val target = uniqueLocal(destinationDir, entry.name)
        if (entry.directory) {
            target.mkdirs()
            for (child in node.children) {
                downloadNode(remote, child, target, tracker)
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
        existingNames: Set<String>?,
        tracker: SpeedTracker,
    ): String {
        checkCancel()
        val finalName = if (existingNames != null) uniqueName(existingNames, local.name) else local.name
        val target = remoteJoin(remoteDir, finalName)
        if (local.isDirectory) {
            remote.mkdir(target)
            val children = local.listFiles()
                ?: throw IOException("Could not read folder ${local.name}.")
            children.sortedBy { it.name }.forEach { child ->
                uploadTree(remote, child, target, null, tracker)
            }
        } else {
            tracker.currentFile = local.name
            remote.upload(local, target, cancelled) { chunk ->
                tracker.addBytes(chunk)
            }
        }
        return target
    }

    private fun deleteNode(remote: FtpRemote, node: RemoteTreeNode) {
        checkCancel()
        if (node.entry.directory) {
            for (child in node.children) deleteNode(remote, child)
            remote.removeDirectory(node.entry.path)
        } else {
            remote.delete(node.entry.path)
        }
    }

    private fun localSize(file: File): Long {
        if (file.isFile) return file.length()
        return file.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    private fun checkCancel() {
        if (cancelled.get()) throw IOException("Transfer cancelled.")
    }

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

    private fun uniqueName(taken: Set<String>, name: String): String {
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
        private var lastEmitNs = System.nanoTime()
        private var lastSampleBytes = 0L
        private var smoothedSpeed = 0.0

        fun addBytes(chunk: Long) {
            doneBytes += chunk
            emit(force = false)
        }

        fun emit(force: Boolean) {
            val nowNs = System.nanoTime()
            val deltaNs = nowNs - lastEmitNs
            if (!force && deltaNs < 120_000_000L) return
            if (deltaNs >= 120_000_000L) {
                val deltaBytes = doneBytes - lastSampleBytes
                if (deltaBytes >= 0L) {
                    val instant = deltaBytes * 1_000_000_000.0 / deltaNs.toDouble()
                    smoothedSpeed = if (smoothedSpeed <= 0.0) instant else smoothedSpeed * 0.65 + instant * 0.35
                }
                lastEmitNs = nowNs
                lastSampleBytes = doneBytes
            }
            onProgress(
                LanProgress(
                    title = title,
                    currentFile = currentFile,
                    doneBytes = doneBytes,
                    totalBytes = totalBytes,
                    speedBytesPerSec = smoothedSpeed,
                    doneItems = doneItems,
                    totalItems = totalItems,
                ),
            )
        }
    }
}
