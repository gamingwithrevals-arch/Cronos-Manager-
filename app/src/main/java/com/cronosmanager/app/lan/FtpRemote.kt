package com.cronosmanager.app.lan

import java.util.Base64
import androidx.compose.runtime.Immutable
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.time.Duration
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.SocketFactory
import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPConnectionClosedException
import org.apache.commons.net.ftp.FTPReply

@Immutable
data class RemoteEntry(
    val name: String,
    val path: String,
    val directory: Boolean,
    val size: Long,
)

fun remoteJoin(dir: String, name: String): String =
    if (dir.endsWith("/")) dir + name else "$dir/$name"

fun remoteParent(path: String): String {
    if (path.isEmpty() || path == "/") return "/"
    val parent = path.trimEnd('/').substringBeforeLast('/', "")
    return if (parent.isEmpty()) "/" else parent
}

private class FastSocketFactory : SocketFactory() {
    private val delegate = getDefault()

    private fun tune(socket: Socket): Socket = socket.apply {
        runCatching { tcpNoDelay = true }
        runCatching { keepAlive = true }
        runCatching { sendBufferSize = SOCKET_BUFFER }
        runCatching { receiveBufferSize = SOCKET_BUFFER }
    }

    override fun createSocket(): Socket = tune(Socket())

    override fun createSocket(host: String, port: Int): Socket =
        tune(delegate.createSocket(host, port))

    override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
        tune(delegate.createSocket(host, port, localHost, localPort))

    override fun createSocket(host: InetAddress, port: Int): Socket =
        tune(delegate.createSocket(host, port))

    override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket =
        tune(delegate.createSocket(address, port, localAddress, localPort))
}

private data class ActiveBatchAnnouncement(
    val mode: String,
    val totalBytes: Long,
    val totalItems: Int,
    val title: String,
    var doneSoFar: Long,
)

class FtpRemote(
    private val host: String,
    private val port: Int,
    private val password: String = "",
    private val localDeviceName: String? = null,
) : Closeable {
    private val commandLock = Any()
    private val closed = AtomicBoolean(false)
    private var client: FTPClient = newClient()
    private var activeBatch: ActiveBatchAnnouncement? = null

    var peerDeviceName: String? = null
        private set

    private fun newClient(): FTPClient = FTPClient().apply {
        setSocketFactory(FastSocketFactory())
        connectTimeout = 10_000
        defaultTimeout = 45_000
        setDataTimeout(Duration.ofSeconds(45))
        controlEncoding = "UTF-8"
        setBufferSize(TRANSFER_BUFFER)
    }

    fun connect() = synchronized(commandLock) {
        closed.set(false)
        var lastError = IOException("Could not connect.")
        for (attempt in 1..3) {
            client = newClient()
            try {
                client.connect(host, port)
                client.soTimeout = 60_000
                client.setTcpNoDelay(true)
                client.setKeepAlive(true)
                if (!FTPReply.isPositiveCompletion(client.replyCode)) {
                    throw IOException("The other device did not answer. Check the IP and port.")
                }
                val user = if (password.isEmpty()) "anonymous" else "cronos"
                if (!client.login(user, password)) {
                    val msg = if (client.replyCode == 530) {
                        "Incorrect session PIN or password. Check the code shown on the sharing device."
                    } else {
                        "The other device refused the connection."
                    }
                    runCatching { client.disconnect() }
                    throw AuthRejectedException(msg)
                }
                client.enterLocalPassiveMode()
                client.setFileType(FTP.BINARY_FILE_TYPE)
                exchangeDeviceName()
                activeBatch?.let { sendBatchCommand(it) }
                return@synchronized
            } catch (e: AuthRejectedException) {
                throw e
            } catch (e: IOException) {
                lastError = e
                runCatching { client.disconnect() }
                if (attempt < 3) Thread.sleep(600L * attempt)
            }
        }
        throw lastError
    }

    private fun reconnect() {
        runCatching { client.disconnect() }
        connect()
    }

    private fun isTransientNetworkError(e: IOException): Boolean {
        if (e is AuthRejectedException) return false
        if (e is SocketException || e is SocketTimeoutException || e is EOFException || e is FTPConnectionClosedException) {
            return true
        }
        val msg = e.message?.lowercase().orEmpty()
        return msg.contains("broken pipe") ||
            msg.contains("connection reset") ||
            msg.contains("timed out") ||
            msg.contains("closed") ||
            msg.contains("unreachable") ||
            msg.contains("interrupted") ||
            msg.contains("incomplete") ||
            !client.isConnected
    }

    private fun sleepInterruptible(ms: Long, cancelled: AtomicBoolean?) {
        val deadline = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < deadline) {
            if (cancelled?.get() == true) throw IOException("Transfer cancelled.")
            Thread.sleep(50L)
        }
    }

    private fun <T> withRetry(cancelled: AtomicBoolean? = null, action: () -> T): T {
        var lastError: IOException? = null
        for (attempt in 1..3) {
            if (cancelled?.get() == true) throw IOException("Transfer cancelled.")
            try {
                return action()
            } catch (e: IOException) {
                if (cancelled?.get() == true) throw IOException("Transfer cancelled.")
                if (!isTransientNetworkError(e)) throw e
                lastError = e
                if (attempt < 3) {
                    runCatching { reconnect() }
                    sleepInterruptible(350L * attempt, cancelled)
                }
            }
        }
        throw lastError ?: IOException("The transfer failed.")
    }

    private fun exchangeDeviceName() {
        val cleanLocal = localDeviceName?.replace('\r', ' ')?.replace('\n', ' ')?.trim()?.take(48)
            ?.ifEmpty { null } ?: return
        runCatching {
            val code = client.sendCommand("SITE", "CRONOS DEVICE $cleanLocal")
            if (FTPReply.isPositiveCompletion(code)) {
                val reply = client.replyString?.trim().orEmpty()
                val remoteName = reply.substringAfter(' ', "").trim()
                if (remoteName.isNotEmpty() && !remoteName.equals("OK", ignoreCase = true)) {
                    peerDeviceName = remoteName
                }
            }
        }
    }

    private fun sendBatchCommand(batch: ActiveBatchAnnouncement) {
        val cleanTitle = batch.title.replace('\r', ' ').replace('\n', ' ').trim().take(80).ifEmpty { "Transfer" }
        runCatching {
            client.sendCommand(
                "SITE",
                "CRONOS XFER ${batch.mode} ${batch.totalBytes} ${batch.totalItems} ${batch.doneSoFar} $cleanTitle",
            )
        }
    }

    fun announceBatch(mode: String, totalBytes: Long, totalItems: Int, doneSoFar: Long, title: String) {
        val b = ActiveBatchAnnouncement(mode, totalBytes, totalItems, title, doneSoFar)
        activeBatch = b
        sendBatchCommand(b)
    }

    fun updateBatchProgress(doneSoFar: Long) {
        activeBatch?.doneSoFar = doneSoFar.coerceAtLeast(0L)
    }

    fun announceBatchDone() {
        activeBatch = null
        runCatching { client.sendCommand("SITE", "CRONOS DONE") }
    }

    /**
     * Lightweight keepalive probe (5 s timeout). Auto-heals a single transient Wi-Fi drop;
     * returns false once closed or if the peer has stopped Receive mode.
     */
    fun ping(): Boolean {
        if (closed.get()) return false
        return synchronized(commandLock) {
            if (closed.get()) return@synchronized false
            val alive = runCatching {
                if (!client.isConnected) return@runCatching false
                client.soTimeout = 5_000
                try {
                    client.sendNoOp()
                } finally {
                    runCatching { client.soTimeout = 60_000 }
                }
            }.getOrDefault(false)
            if (alive) return@synchronized true
            if (closed.get()) return@synchronized false
            runCatching {
                reconnect()
                !closed.get() && client.isConnected
            }.getOrDefault(false)
        }
    }

    fun sendText(text: String): Boolean {
        val rawBytes = text.toByteArray(Charsets.UTF_8)
        if (rawBytes.isEmpty() || rawBytes.size > 32 * 1024) return false
        val encoded = Base64.getEncoder().encodeToString(rawBytes)
        return synchronized(commandLock) {
            runCatching {
                withRetry {
                    val code = client.sendCommand("SITE", "CRONOS TEXT $encoded")
                    FTPReply.isPositiveCompletion(code)
                }
            }.getOrDefault(false)
        }
    }

    fun currentDirectory(): String = synchronized(commandLock) {
        withRetry { client.printWorkingDirectory() ?: "/" }
    }

    fun remoteSize(remotePath: String): Long = runCatching {
        val code = client.sendCommand("SIZE", remotePath)
        if (!FTPReply.isPositiveCompletion(code)) return@runCatching -1L
        val reply = client.replyString?.trim().orEmpty()
        reply.substringAfter(' ', "").trim().toLongOrNull() ?: -1L
    }.getOrDefault(-1L)

    fun list(dir: String): List<RemoteEntry> = synchronized(commandLock) {
        withRetry {
        val files = client.listFiles(dir) ?: throw IOException("Could not read $dir")
        files
            .filter {
                it.name.isNotEmpty() &&
                    it.name != "." &&
                    it.name != ".." &&
                    !it.name.startsWith(".cronos-part-") &&
                    !it.name.startsWith(".cronos-bak-") &&
                    !it.name.endsWith(".cronos-part") &&
                    !it.name.endsWith(".cronos-part.meta")
            }
            .map { RemoteEntry(it.name, remoteJoin(dir, it.name), it.isDirectory, it.size) }
            .sortedWith(compareBy<RemoteEntry>({ !it.directory }, { it.name.lowercase() }))
        }
    }

    /**
     * Resumable high-speed download:
     * - Streams into `<target>.cronos-part` with a 2 MB write-coalescing buffer (FUSE-friendly).
     * - Verifies a sidecar `.meta` tag (`remotePath|size`) so partial files never cross-contaminate.
     * - Auto-reconnects & resumes via FTP `REST <offset>` up to 8 times on Wi-Fi hiccups.
     * - Protects finished multi-GB files if a router drops the idle control socket right at 100%.
     */
    fun download(
        remotePath: String,
        target: File,
        expectedSize: Long = -1L,
        cancelled: AtomicBoolean,
        onResumeBaseline: (Long) -> Unit = {},
        onStatus: (String?) -> Unit = {},
        onFileBytes: (Long) -> Unit,
    ) {
        val part = partFileFor(target)
        val meta = metaFileFor(target)
        val remoteExpected = if (expectedSize > 0L) expectedSize else remoteSize(remotePath)
        val expectedSignature = "$remotePath|$remoteExpected"

        if (part.isFile) {
            val savedSig = runCatching { meta.takeIf { it.isFile }?.readText(Charsets.UTF_8)?.trim() }.getOrNull()
            val invalidSize = remoteExpected > 0L && part.length() > remoteExpected
            val mismatchedMeta = savedSig != null && savedSig != expectedSignature
            if (invalidSize || mismatchedMeta) {
                part.delete()
                meta.delete()
            }
        }
        if (remoteExpected > 0L) {
            runCatching { meta.writeText(expectedSignature, Charsets.UTF_8) }
        }

        val buffer = ByteArray(TRANSFER_BUFFER)
        var lastError: IOException? = null

        for (attempt in 1..MAX_TRANSFER_ATTEMPTS) {
            if (cancelled.get()) {
                part.delete()
                meta.delete()
                throw IOException("Transfer cancelled.")
            }

            var existing = if (part.isFile) part.length() else 0L
            if (remoteExpected > 0L && existing == remoteExpected) {
                if (remoteSize(remotePath) == remoteExpected) {
                    onResumeBaseline(existing)
                    finalizeDownload(part, meta, target)
                    onStatus(null)
                    return
                } else {
                    part.delete()
                    existing = 0L
                }
            }

            try {
                if (attempt > 1) {
                    onStatus("Reconnecting & resuming… (retry ${attempt - 1}/${MAX_TRANSFER_ATTEMPTS - 1})")
                    reconnect()
                } else if (existing > 0L) {
                    onStatus("Resuming partial download…")
                }

                client.restartOffset = existing
                var input = client.retrieveFileStream(remotePath)
                if (input == null && existing > 0L) {
                    // Server may not support REST; cleanly fall back to full download from byte 0.
                    client.restartOffset = 0L
                    part.delete()
                    existing = 0L
                    if (!client.isConnected) reconnect()
                    input = client.retrieveFileStream(remotePath)
                }
                if (input == null) {
                    throw SocketException("Could not open stream for $remotePath (FTP ${client.replyCode})")
                }

                onResumeBaseline(existing)
                if (existing == 0L) onStatus(null)

                var writtenTotal = existing
                var cleanEof = false
                try {
                    input.use { source ->
                        BufferedOutputStream(FileOutputStream(part, existing > 0L), WRITE_COALESCE_BUFFER).use { out ->
                            while (true) {
                                if (cancelled.get()) throw CancelledTransferException()
                                val read = source.read(buffer)
                                if (read < 0) {
                                    cleanEof = true
                                    break
                                }
                                out.write(buffer, 0, read)
                                writtenTotal += read
                                onFileBytes(writtenTotal)
                                if (existing > 0L && writtenTotal > existing) {
                                    onStatus(null)
                                    existing = 0L
                                }
                            }
                            out.flush()
                        }
                    }
                } catch (_: CancelledTransferException) {
                    part.delete()
                    meta.delete()
                    runCatching { client.abort() }
                    throw IOException("Transfer cancelled.")
                }

                val pendingOk = runCatching { client.completePendingCommand() }.getOrDefault(false)
                val onDisk = part.length()

                if (!pendingOk) {
                    // Protect completed multi-GB downloads if a router dropped the idle control NAT entry at 100%.
                    val recoveredAt100 = cleanEof && remoteExpected > 0L && onDisk == remoteExpected && runCatching {
                        reconnect()
                        remoteSize(remotePath) == remoteExpected
                    }.getOrDefault(false)
                    if (!recoveredAt100) {
                        throw SocketException("Transfer interrupted at $onDisk bytes.")
                    }
                }

                if (remoteExpected > 0L && onDisk < remoteExpected) {
                    throw SocketException("Incomplete download ($onDisk / $remoteExpected bytes).")
                }

                finalizeDownload(part, meta, target)
                onStatus(null)
                return
            } catch (e: IOException) {
                if (cancelled.get()) {
                    part.delete()
                    meta.delete()
                    runCatching { client.abort() }
                    throw IOException("Transfer cancelled.")
                }
                if (!isTransientNetworkError(e)) {
                    throw e
                }
                lastError = e
                runCatching { client.disconnect() }
                if (attempt < MAX_TRANSFER_ATTEMPTS) {
                    val waitMs = RETRY_BACKOFF_MS[(attempt - 1).coerceAtMost(RETRY_BACKOFF_MS.lastIndex)]
                    onStatus("Wi-Fi hiccup — resuming in ${waitMs / 1000}s (retry $attempt/${MAX_TRANSFER_ATTEMPTS - 1})")
                    sleepInterruptible(waitMs, cancelled)
                }
            }
        }

        val saved = if (part.isFile) part.length() else 0L
        val keepHint = if (saved > 0L) " Partial file kept — reconnect and tap Receive to resume." else ""
        throw IOException((lastError?.message ?: "Connection lost.") + keepHint, lastError)
    }

    private fun finalizeDownload(part: File, meta: File, target: File) {
        if (target.exists()) {
            val backup = File(target.parentFile, ".cronos-bak-${System.nanoTime()}-${target.name}")
            val backedUp = target.renameTo(backup)
            if (!backedUp && !target.delete()) {
                throw IOException("Could not replace ${target.name}.")
            }
            if (!part.renameTo(target)) {
                if (backedUp) backup.renameTo(target)
                throw IOException("Could not save ${target.name}.")
            }
            if (backedUp) backup.delete()
        } else if (!part.renameTo(target)) {
            throw IOException("Could not save ${target.name}.")
        }
        meta.delete()
    }

    /**
     * Resumable high-speed upload:
     * - Checks server `.cronos-part-<name>` via `SIZE` and resumes with `REST <offset>` on drops.
     * - Streams through a 2 MB buffered reader and auto-retries up to 8 times on Wi-Fi hiccups.
     */
    fun upload(
        source: File,
        remotePath: String,
        cancelled: AtomicBoolean,
        onResumeBaseline: (Long) -> Unit = {},
        onStatus: (String?) -> Unit = {},
        onFileBytes: (Long) -> Unit,
    ) {
        val totalSize = source.length()
        val remoteName = remotePath.substringAfterLast('/')
        val remotePartPath = remoteJoin(remoteParent(remotePath), ".cronos-part-$remoteName")
        val buffer = ByteArray(TRANSFER_BUFFER)
        var lastError: IOException? = null

        for (attempt in 1..MAX_TRANSFER_ATTEMPTS) {
            if (cancelled.get()) {
                runCatching { delete(remotePartPath) }
                throw IOException("Transfer cancelled.")
            }

            try {
                if (attempt > 1) {
                    onStatus("Reconnecting & resuming upload… (retry ${attempt - 1}/${MAX_TRANSFER_ATTEMPTS - 1})")
                    reconnect()
                    if (totalSize > 0L && remoteSize(remotePath) == totalSize) {
                        onResumeBaseline(totalSize)
                        onStatus(null)
                        return
                    }
                }

                val remoteExisting = remoteSize(remotePartPath).takeIf { it in 1L until totalSize } ?: 0L
                var offset = remoteExisting
                client.restartOffset = offset
                var output = client.storeFileStream(remotePath)
                if (output == null && offset > 0L) {
                    client.restartOffset = 0L
                    offset = 0L
                    if (!client.isConnected) reconnect()
                    output = client.storeFileStream(remotePath)
                }
                if (output == null) {
                    if (client.replyCode == 550 || client.replyCode == 553) {
                        throw IOException("The other device refused the upload (Read-only mode may be enabled).")
                    }
                    throw SocketException("Could not open upload stream for $remotePath (FTP ${client.replyCode})")
                }

                onResumeBaseline(offset)
                if (offset > 0L) onStatus("Resuming upload…") else onStatus(null)

                var sentTotal = offset
                var cleanEof = false
                try {
                    output.use { targetStream ->
                        FileInputStream(source).use { rawIn ->
                            if (offset > 0L) rawIn.channel.position(offset)
                            BufferedInputStream(rawIn, WRITE_COALESCE_BUFFER).use { input ->
                                while (true) {
                                    if (cancelled.get()) throw CancelledTransferException()
                                    val read = input.read(buffer)
                                    if (read < 0) {
                                        cleanEof = true
                                        break
                                    }
                                    targetStream.write(buffer, 0, read)
                                    sentTotal += read
                                    onFileBytes(sentTotal)
                                    if (offset > 0L && sentTotal > offset) {
                                        onStatus(null)
                                        offset = 0L
                                    }
                                }
                            }
                        }
                        targetStream.flush()
                    }
                } catch (_: CancelledTransferException) {
                    runCatching { client.abort() }
                    runCatching {
                        reconnect()
                        client.deleteFile(remotePartPath)
                    }
                    throw IOException("Transfer cancelled.")
                }

                val pendingOk = runCatching { client.completePendingCommand() }.getOrDefault(false)
                if (!pendingOk) {
                    val finalizedOnServer = cleanEof && totalSize > 0L && runCatching {
                        reconnect()
                        remoteSize(remotePath) == totalSize
                    }.getOrDefault(false)
                    if (!finalizedOnServer) {
                        throw SocketException("Upload of ${source.name} interrupted.")
                    }
                }
                onStatus(null)
                return
            } catch (e: IOException) {
                if (cancelled.get()) {
                    runCatching { client.abort() }
                    throw IOException("Transfer cancelled.")
                }
                if (!isTransientNetworkError(e)) {
                    throw e
                }
                lastError = e
                runCatching { client.disconnect() }
                if (attempt < MAX_TRANSFER_ATTEMPTS) {
                    val waitMs = RETRY_BACKOFF_MS[(attempt - 1).coerceAtMost(RETRY_BACKOFF_MS.lastIndex)]
                    onStatus("Wi-Fi hiccup — resuming upload in ${waitMs / 1000}s (retry $attempt/${MAX_TRANSFER_ATTEMPTS - 1})")
                    sleepInterruptible(waitMs, cancelled)
                }
            }
        }

        throw IOException(lastError?.message ?: "Upload failed after retries.", lastError)
    }

    fun mkdir(path: String) = withRetry {
        if (!client.makeDirectory(path)) throw IOException("Could not create folder $path")
    }

    fun delete(path: String) = withRetry {
        if (!client.deleteFile(path)) throw IOException("Could not delete $path")
    }

    fun removeDirectory(path: String) = withRetry {
        if (!client.removeDirectory(path)) throw IOException("Could not remove folder $path")
    }

    override fun close() {
        closed.set(true)
        val c = client
        runCatching { c.logout() }
        runCatching { c.disconnect() }
    }

    companion object {
        private const val MAX_TRANSFER_ATTEMPTS = 8
        private val RETRY_BACKOFF_MS = longArrayOf(1000L, 2000L, 3000L, 4000L, 6000L, 8000L, 10000L, 12000L)

        fun partFileFor(target: File): File = File(target.parentFile, "${target.name}.cronos-part")
        fun metaFileFor(target: File): File = File(target.parentFile, "${target.name}.cronos-part.meta")
    }
}

private class AuthRejectedException(message: String) : IOException(message)
private class CancelledTransferException : IOException("Transfer cancelled.")
