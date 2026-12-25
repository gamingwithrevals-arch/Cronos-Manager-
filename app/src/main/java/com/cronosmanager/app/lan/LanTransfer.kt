package com.cronosmanager.app.lan

import android.os.Environment
import android.os.StatFs
import com.cronosmanager.app.util.formatBytes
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
    val statusNote: String? = null,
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
    private const val FREE_SPACE_CUSHION_BYTES = 256L * 1024L * 1024L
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
        val alreadyOnDisk = trees.sumOf { existingPartialBytes(it, destinationDir) }
        val remainingNeeded = (totalBytes - alreadyOnDisk).coerceAtLeast(0L)
        if (remainingNeeded > 0L) {
            val available = runCatching { StatFs(destinationDir.absolutePath).availableBytes }.getOrDefault(Long.MAX_VALUE)
            if (available < remainingNeeded + FREE_SPACE_CUSHION_BYTES) {
                throw IOException(
                    "Not enough free space on this phone (need ${formatBytes(remainingNeeded)}, have ${formatBytes(available)} free).",
                )
            }
        }

        val batchTitle = if (trees.size == 1) trees.first().entry.name else "${trees.size} items"
        val tracker = SpeedTracker(
            title = if (move) "Moving to phone" else "Receiving",
            totalBytes = totalBytes,
            totalItems = trees.size,
            onProgress = onProgress,
        )

        remote.announceBatch(
            mode = if (move) "MOVE" else "COPY",
            totalBytes = totalBytes,
            totalItems = trees.size,
            doneSoFar = alreadyOnDisk,
            title = batchTitle,
        )
        var done = 0
        try {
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
            remote.announceBatchDone()
            return done
        } catch (e: Exception) {
            runCatching { remote.announceBatchDone() }
            throw e
        }
    }

    fun send(
        remote: FtpRemote,
        local: File,
        remoteDir: String,
        move: Boolean,
        onProgress: (LanProgress) -> Unit,
    ) {
        sendBatch(
            remote = remote,
            locals = listOf(local),
            remoteDir = remoteDir,
            move = move,
            onProgress = onProgress,
        )
    }

    fun sendBatch(
        remote: FtpRemote,
        locals: List<File>,
        remoteDir: String,
        move: Boolean,
        remoteNames: Map<String, String> = emptyMap(),
        onProgress: (LanProgress) -> Unit,
    ): Int {
        cancelled.set(false)
        if (locals.isEmpty()) return 0
        ensureRemoteDir(remote, remoteDir)
        val totalBytes = locals.sumOf { localSize(it) }
        val firstDisplayName = remoteNames[locals.first().absolutePath] ?: locals.first().name
        val batchTitle = if (locals.size == 1) firstDisplayName else "${locals.size} items"
        val tracker = SpeedTracker(
            title = if (move) "Moving to device" else "Sending",
            totalBytes = totalBytes,
            totalItems = locals.size,
            onProgress = onProgress,
        )
        tracker.currentFile = firstDisplayName
        tracker.emit(force = true)

        val existingTop = runCatching { remote.list(remoteDir).map { it.name }.toMutableSet() }.getOrDefault(mutableSetOf())
        remote.announceBatch(
            mode = if (move) "UPLOAD_MOVE" else "UPLOAD",
            totalBytes = totalBytes,
            totalItems = locals.size,
            doneSoFar = 0L,
            title = batchTitle,
        )
        var done = 0
        try {
            for (local in locals) {
                checkCancel()
                val overrideName = remoteNames[local.absolutePath]
                val placed = uploadTree(remote, local, remoteDir, existingTop, overrideName, tracker)
                existingTop.add(placed.substringAfterLast('/'))
                if (move && !local.deleteRecursively()) {
                    throw IOException("Sent ${local.name}, but the original could not be removed.")
                }
                done++
                tracker.doneItems = done
                tracker.emit(force = true)
            }
            remote.announceBatchDone()
            return done
        } catch (e: Exception) {
            runCatching { remote.announceBatchDone() }
            throw e
        }
    }

    private fun ensureRemoteDir(remote: FtpRemote, remoteDir: String) {
        val clean = remoteDir.trim().trimEnd('/')
        if (clean.isEmpty() || clean == "/") return
        var acc = ""
        for (seg in clean.trimStart('/').split('/')) {
            if (seg.isBlank()) continue
            acc = "$acc/$seg"
            runCatching { remote.mkdir(acc) }
        }
    }

    private fun existingPartialBytes(node: RemoteTreeNode, destinationDir: File): Long {
        val target = uniqueLocal(destinationDir, node.entry.name)
        if (node.entry.directory) {
            val existingDir = File(destinationDir, node.entry.name)
            return if (existingDir.isDirectory) node.children.sumOf { existingPartialBytes(it, existingDir) } else 0L
        }
        val part = FtpRemote.partFileFor(target)
        val meta = FtpRemote.metaFileFor(target)
        if (!part.isFile || !meta.isFile) return 0L
        val expectedSig = "${node.entry.path}|${node.entry.size}"
        val savedSig = runCatching { meta.readText(Charsets.UTF_8).trim() }.getOrNull()
        return if (savedSig == expectedSig) part.length().coerceAtMost(node.entry.size.coerceAtLeast(0L)) else 0L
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
            tracker.beginFile(entry.name)
            remote.download(
                remotePath = entry.path,
                target = target,
                expectedSize = entry.size,
                cancelled = cancelled,
                onResumeBaseline = { baseline -> tracker.setResumeBaseline(baseline) },
                onStatus = { status -> tracker.setStatus(status) },
                onFileBytes = { fileBytes -> tracker.updateFileBytes(fileBytes); remote.updateBatchProgress(tracker.currentTotalBytes()) },
            )
            tracker.finishFile(target.length().coerceAtLeast(entry.size.coerceAtLeast(0L)))
        }
        return target
    }

    private fun uploadTree(
        remote: FtpRemote,
        local: File,
        remoteDir: String,
        existingNames: Set<String>?,
        overrideName: String?,
        tracker: SpeedTracker,
    ): String {
        checkCancel()
        val desiredName = overrideName?.takeIf { it.isNotBlank() } ?: local.name
        val finalName = if (existingNames != null) uniqueName(existingNames, desiredName) else desiredName
        val target = remoteJoin(remoteDir, finalName)
        if (local.isDirectory) {
            remote.mkdir(target)
            val children = local.listFiles()
                ?: throw IOException("Could not read folder ${local.name}.")
            children.sortedBy { it.name }.forEach { child ->
                uploadTree(remote, child, target, null, null, tracker)
            }
        } else {
            tracker.beginFile(finalName)
            remote.upload(
                source = local,
                remotePath = target,
                cancelled = cancelled,
                onResumeBaseline = { baseline -> tracker.setResumeBaseline(baseline) },
                onStatus = { status -> tracker.setStatus(status) },
                onFileBytes = { fileBytes -> tracker.updateFileBytes(fileBytes); remote.updateBatchProgress(tracker.currentTotalBytes()) },
            )
            tracker.finishFile(local.length().coerceAtLeast(0L))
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
        var doneItems: Int = 0
        private var statusNote: String? = null
        private var completedFilesBytes: Long = 0L
        private var currentFileBytes: Long = 0L
        private var lastEmitNs = System.nanoTime()
        private var lastSampleBytes = 0L
        private var smoothedSpeed = 0.0

        private val totalDoneBytes: Long
            get() = completedFilesBytes + currentFileBytes

        fun currentTotalBytes(): Long = totalDoneBytes

        fun beginFile(name: String) {
            currentFile = name
            currentFileBytes = 0L
            statusNote = null
            lastEmitNs = System.nanoTime()
            lastSampleBytes = totalDoneBytes
            emit(force = true)
        }

        /** Sets resume offset cleanly without creating a fake multi-GB/s speed spike. */
        fun setResumeBaseline(offsetBytes: Long) {
            currentFileBytes = offsetBytes.coerceAtLeast(0L)
            lastEmitNs = System.nanoTime()
            lastSampleBytes = totalDoneBytes
            emit(force = true)
        }

        fun setStatus(note: String?) {
            if (statusNote != note) {
                statusNote = note
                emit(force = true)
            }
        }

        fun updateFileBytes(bytes: Long) {
            currentFileBytes = bytes.coerceAtLeast(0L)
            emit(force = false)
        }

        fun finishFile(finalSize: Long) {
            completedFilesBytes += finalSize.coerceAtLeast(currentFileBytes)
            currentFileBytes = 0L
            statusNote = null
            emit(force = true)
        }

        fun emit(force: Boolean) {
            val nowNs = System.nanoTime()
            val deltaNs = nowNs - lastEmitNs
            if (!force && deltaNs < 120_000_000L) return
            val done = totalDoneBytes
            if (deltaNs >= 120_000_000L) {
                val deltaBytes = done - lastSampleBytes
                if (deltaBytes >= 0L) {
                    val instant = deltaBytes * 1_000_000_000.0 / deltaNs.toDouble()
                    smoothedSpeed = if (smoothedSpeed <= 0.0) instant else smoothedSpeed * 0.65 + instant * 0.35
                }
                lastEmitNs = nowNs
                lastSampleBytes = done
            }
            onProgress(
                LanProgress(
                    title = title,
                    currentFile = currentFile,
                    doneBytes = done,
                    totalBytes = totalBytes,
                    speedBytesPerSec = smoothedSpeed,
                    doneItems = doneItems,
                    totalItems = totalItems,
                    statusNote = statusNote,
                ),
            )
        }
    }
}
