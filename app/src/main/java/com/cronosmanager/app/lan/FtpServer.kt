package com.cronosmanager.app.lan

import java.util.Base64
import androidx.compose.runtime.Immutable
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.io.RandomAccessFile
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.StandardSocketOptions
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

const val TRANSFER_BUFFER = 1024 * 1024
const val WRITE_COALESCE_BUFFER = 2 * 1024 * 1024
const val SOCKET_BUFFER = 4 * 1024 * 1024
const val DEFAULT_MAX_FTP_CONNECTIONS = 8
private const val SENDFILE_CHUNK = 8L * 1024L * 1024L

private val MLS_TIME_FMT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyyMMddHHmmss", Locale.US).withZone(ZoneOffset.UTC)

enum class LanTransferMode(val serverLabel: String) {
    SendingCopy("Sending (Copy)"),
    SendingMove("Moving out"),
    Receiving("Receiving"),
    ReceivingMove("Receiving (Move)"),
}

@Immutable
data class ServerTransferSnapshot(
    val mode: LanTransferMode,
    val title: String,
    val currentFile: String,
    val peerName: String,
    val peerIp: String,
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

@Immutable
data class ServerTransferRecord(
    val mode: LanTransferMode,
    val title: String,
    val peerName: String,
    val totalBytes: Long,
    val durationSec: Long,
    val timestampMs: Long,
)

@Immutable
data class ReceivedTextMessage(
    val id: Long,
    val text: String,
    val peerName: String,
    val timestampMs: Long,
)

@Immutable
data class LanServerActivity(
    val connectedPeers: Int = 0,
    val peerNames: List<String> = emptyList(),
    val activeTransfer: ServerTransferSnapshot? = null,
    val recentHistory: List<ServerTransferRecord> = emptyList(),
    val receivedTexts: List<ReceivedTextMessage> = emptyList(),
)

/** Tracks active peers, live transfer telemetry, and recent session history with ~150ms throttling. */
private class ServerActivityTracker(
    private val onActivity: ((LanServerActivity) -> Unit)?,
) {
    private val lock = Any()
    private val peers = LinkedHashMap<Int, Pair<String, String>>()
    private var activeSessionId: Int = -1
    private var activeSnapshot: ServerTransferSnapshot? = null
    private val history = ArrayDeque<ServerTransferRecord>()
    private val texts = ArrayDeque<ReceivedTextMessage>()
    private var nextTextId: Long = 1L
    private var lastPublishNs: Long = 0L

    fun onPeerConnected(sessionId: Int, ip: String) {
        synchronized(lock) {
            peers[sessionId] = ip to ip
            emitLocked(force = true)
        }
    }

    fun onPeerNamed(sessionId: Int, ip: String, name: String) {
        val clean = name.trim().take(48).ifEmpty { ip }
        synchronized(lock) {
            peers[sessionId] = ip to clean
            activeSnapshot?.let { cur ->
                if (activeSessionId == sessionId) {
                    activeSnapshot = cur.copy(peerName = clean)
                }
            }
            emitLocked(force = true)
        }
    }

    fun onPeerDisconnected(sessionId: Int) {
        synchronized(lock) {
            peers.remove(sessionId)
            if (activeSessionId == sessionId) {
                activeSessionId = -1
                activeSnapshot = null
            }
            emitLocked(force = true)
        }
    }

    fun updateTransfer(sessionId: Int, snapshot: ServerTransferSnapshot, force: Boolean = false) {
        synchronized(lock) {
            activeSessionId = sessionId
            activeSnapshot = snapshot
            emitLocked(force = force)
        }
    }

    fun finishTransfer(sessionId: Int, record: ServerTransferRecord?) {
        synchronized(lock) {
            if (record != null && record.totalBytes > 0L) {
                history.addFirst(record)
                while (history.size > 10) history.removeLast()
            }
            if (activeSessionId == sessionId) {
                activeSessionId = -1
                activeSnapshot = null
            }
            emitLocked(force = true)
        }
    }

    fun addReceivedText(peerName: String, text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        synchronized(lock) {
            texts.addFirst(
                ReceivedTextMessage(
                    id = nextTextId++,
                    text = clean,
                    peerName = peerName,
                    timestampMs = System.currentTimeMillis(),
                ),
            )
            while (texts.size > 6) texts.removeLast()
            emitLocked(force = true)
        }
    }

    fun clearAll() {
        synchronized(lock) {
            peers.clear()
            activeSessionId = -1
            activeSnapshot = null
            emitLocked(force = true)
        }
    }

    private fun emitLocked(force: Boolean) {
        val cb = onActivity ?: return
        val now = System.nanoTime()
        if (!force && (now - lastPublishNs) < 160_000_000L) return
        lastPublishNs = now
        val distinctPeers = peers.values.map { it.second }.distinct()
        val snapshot = LanServerActivity(
            connectedPeers = distinctPeers.size,
            peerNames = distinctPeers,
            activeTransfer = activeSnapshot,
            recentHistory = history.toList(),
            receivedTexts = texts.toList(),
        )
        runCatching { cb(snapshot) }
    }
}

/** Coordinates per-file upload ownership so a resumed upload safely evicts any dead prior socket before writing. */
private class UploadCoordinator {
    private val locks = ConcurrentHashMap<String, Any>()
    private val activeChannels = ConcurrentHashMap<String, SocketChannel>()

    fun lockFor(path: String): Any = locks.computeIfAbsent(path) { Any() }

    fun evictPrevious(path: String) {
        activeChannels.remove(path)?.let { old -> runCatching { old.close() } }
    }

    fun register(path: String, channel: SocketChannel) {
        activeChannels[path] = channel
    }

    fun unregister(path: String, channel: SocketChannel) {
        activeChannels.remove(path, channel)
    }
}

class FtpServer(
    private val root: File,
    private val port: Int,
    private val password: String? = null,
    private val readOnly: Boolean = false,
    maxConnections: Int = DEFAULT_MAX_FTP_CONNECTIONS,
    private val deviceName: String = "Cronos Device",
    onActivity: ((LanServerActivity) -> Unit)? = null,
) : Closeable {
    private val connectionLimit = maxConnections.coerceIn(1, 32)
    private val running = AtomicBoolean(false)
    private val activeConnections = AtomicInteger(0)
    private val nextSessionId = AtomicInteger(1)
    private val uploadCoordinator = UploadCoordinator()
    private val activityTracker = ServerActivityTracker(onActivity)
    private val activeSessions = ConcurrentHashMap.newKeySet<FtpSession>()
    private var listener: ServerSocket? = null
    private var workers: ExecutorService? = null

    val boundPort: Int
        get() = listener?.localPort ?: port

    fun start() {
        check(running.compareAndSet(false, true)) { "Server is already running" }
        val server = ServerSocket()
        server.reuseAddress = true
        server.bind(InetSocketAddress(port))
        val pool = Executors.newFixedThreadPool(connectionLimit) { runnable ->
            Thread(runnable, "ftp-worker").apply { isDaemon = true }
        }
        listener = server
        workers = pool
        Thread({ acceptLoop(server, pool) }, "ftp-accept").apply {
            isDaemon = true
            start()
        }
    }

    private fun acceptLoop(server: ServerSocket, pool: ExecutorService) {
        while (running.get()) {
            val client = try {
                server.accept()
            } catch (_: Exception) {
                break
            }
            val current = activeConnections.incrementAndGet()
            if (current > connectionLimit) {
                activeConnections.decrementAndGet()
                runCatching {
                    client.getOutputStream().write("421 Too many active connections. Try again later.\r\n".toByteArray(Charsets.UTF_8))
                    client.getOutputStream().flush()
                }
                runCatching { client.close() }
                continue
            }
            val sessionId = nextSessionId.getAndIncrement()
            val session = FtpSession(
                sessionId = sessionId,
                control = client,
                root = root,
                requiredPassword = password?.takeIf { it.isNotEmpty() },
                readOnly = readOnly,
                serverDeviceName = deviceName,
                uploads = uploadCoordinator,
                activity = activityTracker,
                serverRunning = running,
            )
            activeSessions.add(session)
            if (!running.get()) {
                activeSessions.remove(session)
                activeConnections.decrementAndGet()
                session.shutdown()
                break
            }
            try {
                pool.execute {
                    try {
                        session.run()
                    } finally {
                        activeSessions.remove(session)
                        activeConnections.decrementAndGet()
                    }
                }
            } catch (_: Exception) {
                activeSessions.remove(session)
                activeConnections.decrementAndGet()
                session.shutdown()
            }
        }
    }

    override fun close() {
        if (!running.compareAndSet(true, false)) return
        runCatching { listener?.close() }
        val snapshot = activeSessions.toList()
        activeSessions.clear()
        snapshot.forEach { it.shutdown() }
        workers?.shutdownNow()
        activityTracker.clearAll()
        listener = null
        workers = null
    }
}

private data class AnnouncedBatch(
    val mode: LanTransferMode,
    val totalBytes: Long,
    val totalItems: Int,
    val title: String,
    var completedBytes: Long,
    var completedItems: Int,
    val startedAtNs: Long = System.nanoTime(),
)

private class FtpSession(
    private val sessionId: Int,
    private val control: Socket,
    private val root: File,
    private val requiredPassword: String?,
    private val readOnly: Boolean,
    private val serverDeviceName: String,
    private val uploads: UploadCoordinator,
    private val activity: ServerActivityTracker,
    private val serverRunning: AtomicBoolean,
) {
    private val reader = BufferedReader(InputStreamReader(control.getInputStream(), Charsets.UTF_8))
    private val writer = BufferedWriter(OutputStreamWriter(control.getOutputStream(), Charsets.UTF_8))
    private val dateFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM dd HH:mm", Locale.US)
    private val peerIp: String = control.inetAddress?.hostAddress ?: "Peer"
    private var peerName: String = peerIp
    private var loggedIn = false
    private var failedAuthAttempts = 0
    private var cwd = "/"
    @Volatile
    private var passive: ServerSocketChannel? = null
    @Volatile
    private var activeDataChannel: SocketChannel? = null
    private var renameFrom: File? = null
    private var restartOffset = 0L

    private var activeBatch: AnnouncedBatch? = null
    private var speedSampleNs: Long = System.nanoTime()
    private var speedSampleBytes: Long = 0L
    private var smoothedSpeed: Double = 0.0

    fun shutdown() {
        runCatching { activeDataChannel?.close() }
        activeDataChannel = null
        closePassive()
        runCatching { control.close() }
    }

    fun run() {
        try {
            control.tcpNoDelay = true
            control.keepAlive = true
            control.soTimeout = CONTROL_IDLE_TIMEOUT_MS
            reply(220, "Cronos Manager LAN share ready")
            while (serverRunning.get()) {
                val line = reader.readLine() ?: break
                if (!serverRunning.get()) break
                val space = line.indexOf(' ')
                val command = (if (space < 0) line else line.substring(0, space)).uppercase(Locale.ROOT)
                val argument = if (space < 0) "" else line.substring(space + 1).trim()
                if (!handle(command, argument)) break
            }
        } catch (_: Exception) {
        } finally {
            activeBatch = null
            activity.onPeerDisconnected(sessionId)
            shutdown()
        }
    }

    private fun handle(command: String, argument: String): Boolean {
        when (command) {
            "USER" -> {
                if (requiredPassword == null) {
                    reply(331, "Anonymous login allowed")
                } else {
                    reply(331, "Session PIN required")
                }
            }
            "PASS" -> {
                if (requiredPassword == null || constantTimeEquals(argument, requiredPassword)) {
                    loggedIn = true
                    failedAuthAttempts = 0
                    activity.onPeerConnected(sessionId, peerIp)
                    reply(230, "Logged in")
                } else {
                    loggedIn = false
                    failedAuthAttempts += 1
                    if (failedAuthAttempts >= MAX_FAILED_LOGINS) {
                        reply(421, "Too many failed login attempts")
                        return false
                    }
                    reply(530, "Incorrect session PIN or password")
                }
            }
            "QUIT" -> {
                reply(221, "Goodbye")
                return false
            }
            "SYST" -> reply(215, "UNIX Type: L8")
            "FEAT" -> send("211-Features\r\n UTF8\r\n SIZE\r\n REST STREAM\r\n MLST type*;size*;modify*;perm*;\r\n SITE CRONOS\r\n211 End\r\n")
            "NOOP", "TYPE", "OPTS" -> reply(200, "OK")
            else -> if (!loggedIn) reply(530, "Please log in first") else authorised(command, argument)
        }
        return true
    }

    private fun authorised(command: String, argument: String) {
        when (command) {
            "PWD", "XPWD" -> reply(257, "\"$cwd\" is the current folder")
            "CWD", "CDUP" -> {
                val virtual = normalize(if (command == "CDUP") ".." else argument)
                val dir = virtual?.let { target(it) }
                if (virtual != null && dir != null && dir.isDirectory) {
                    cwd = virtual
                    reply(250, "Folder changed")
                } else {
                    reply(550, "No such folder")
                }
            }
            "PASV" -> openPassive()
            "REST" -> {
                val pos = argument.toLongOrNull()
                if (pos != null && pos >= 0L) {
                    restartOffset = pos
                    reply(350, "Restarting at $pos")
                } else {
                    reply(501, "Invalid offset")
                }
            }
            "SITE" -> handleSite(argument)
            "LIST", "NLST" -> listFolder(namesOnly = command == "NLST", argument = argument)
            "MLSD" -> listMlsd(argument)
            "MLST" -> replyMlst(argument)
            "RETR" -> retrieve(argument)
            "STOR" -> {
                if (readOnly) {
                    reply(550, "Read-only mode is enabled")
                } else {
                    store(argument)
                }
            }
            "DELE" -> {
                if (readOnly) {
                    reply(550, "Read-only mode is enabled")
                } else {
                    val file = target(argument)
                    if (file != null && file.isFile && file.delete()) reply(250, "Deleted")
                    else reply(550, "Could not delete that file")
                }
            }
            "MKD", "XMKD" -> {
                if (readOnly) {
                    reply(550, "Read-only mode is enabled")
                } else {
                    val dir = target(argument)
                    if (dir != null && !dir.exists() && dir.mkdir()) reply(257, "\"$argument\" created")
                    else reply(550, "Could not create that folder")
                }
            }
            "RMD", "XRMD" -> {
                if (readOnly) {
                    reply(550, "Read-only mode is enabled")
                } else {
                    val dir = target(argument)
                    val empty = dir != null && dir.isDirectory && dir.list()?.isEmpty() == true
                    if (dir != null && empty && dir.delete()) reply(250, "Folder removed")
                    else reply(550, "Could not remove the folder (it must be empty)")
                }
            }
            "RNFR" -> {
                if (readOnly) {
                    reply(550, "Read-only mode is enabled")
                } else {
                    val file = target(argument)
                    if (file != null && file.exists()) {
                        renameFrom = file
                        reply(350, "Ready for the new name")
                    } else {
                        reply(550, "No such file or folder")
                    }
                }
            }
            "RNTO" -> {
                if (readOnly) {
                    renameFrom = null
                    reply(550, "Read-only mode is enabled")
                } else {
                    val from = renameFrom
                    val to = target(argument)
                    renameFrom = null
                    if (from != null && to != null && !to.exists() && from.renameTo(to)) reply(250, "Renamed")
                    else reply(553, "Could not rename")
                }
            }
            "SIZE" -> {
                val file = target(argument)
                if (file != null && file.isFile) reply(213, file.length().toString())
                else reply(550, "No such file")
            }
            else -> reply(502, "Command not supported")
        }
    }

    /** Optional Cronos-to-Cronos telemetry extension; standard FTP clients ignore it harmlessly. */
    private fun handleSite(argument: String) {
        val trimmed = argument.trim()
        if (!trimmed.startsWith("CRONOS", ignoreCase = true)) {
            reply(502, "Command not supported")
            return
        }
        val rest = trimmed.drop(6).trim()
        val sp = rest.indexOf(' ')
        val sub = (if (sp < 0) rest else rest.substring(0, sp)).uppercase(Locale.ROOT)
        val payload = if (sp < 0) "" else rest.substring(sp + 1).trim()
        when (sub) {
            "DEVICE" -> {
                val safeName = sanitizeSingleLine(payload).ifEmpty { peerIp }
                peerName = safeName
                activity.onPeerNamed(sessionId, peerIp, safeName)
                reply(200, sanitizeSingleLine(serverDeviceName).ifEmpty { "Cronos Device" })
            }
            "XFER" -> {
                val parts = payload.split(' ', limit = 5)
                if (parts.size < 5) {
                    reply(501, "Invalid transfer metadata")
                    return
                }
                val mode = when (parts[0].uppercase(Locale.ROOT)) {
                    "MOVE" -> LanTransferMode.SendingMove
                    "UPLOAD" -> LanTransferMode.Receiving
                    "UPLOAD_MOVE" -> LanTransferMode.ReceivingMove
                    else -> LanTransferMode.SendingCopy
                }
                val totalBytes = parts[1].toLongOrNull()?.coerceAtLeast(0L) ?: 0L
                val totalItems = parts[2].toIntOrNull()?.coerceAtLeast(1) ?: 1
                val doneSoFar = parts[3].toLongOrNull()?.coerceAtLeast(0L) ?: 0L
                val title = sanitizeSingleLine(parts[4]).ifEmpty { "Transfer" }
                activeBatch = AnnouncedBatch(
                    mode = mode,
                    totalBytes = totalBytes,
                    totalItems = totalItems,
                    title = title,
                    completedBytes = doneSoFar,
                    completedItems = 0,
                )
                resetSpeedWindow(doneSoFar)
                activity.updateTransfer(
                    sessionId = sessionId,
                    snapshot = ServerTransferSnapshot(
                        mode = mode,
                        title = title,
                        currentFile = title,
                        peerName = peerName,
                        peerIp = peerIp,
                        doneBytes = doneSoFar,
                        totalBytes = totalBytes,
                        speedBytesPerSec = 0.0,
                        doneItems = 0,
                        totalItems = totalItems,
                    ),
                    force = true,
                )
                reply(200, "OK")
            }
            "DONE" -> {
                val batch = activeBatch
                activeBatch = null
                val record = batch?.let { b ->
                    val dur = ((System.nanoTime() - b.startedAtNs) / 1_000_000_000L).coerceAtLeast(1L)
                    ServerTransferRecord(
                        mode = b.mode,
                        title = b.title,
                        peerName = peerName,
                        totalBytes = b.totalBytes.coerceAtLeast(b.completedBytes),
                        durationSec = dur,
                        timestampMs = System.currentTimeMillis(),
                    )
                }
                activity.finishTransfer(sessionId, record)
                reply(200, "OK")
            }
            "TEXT" -> {
                if (payload.isEmpty() || payload.length > 48_000) {
                    reply(501, "Invalid text payload")
                    return
                }
                val decoded = runCatching {
                    String(Base64.getDecoder().decode(payload), Charsets.UTF_8)
                }.getOrNull()
                if (decoded.isNullOrBlank()) {
                    reply(501, "Invalid base64 text")
                    return
                }
                activity.addReceivedText(peerName, decoded)
                reply(200, "Text received")
            }
            else -> reply(502, "Command not supported")
        }
    }

    private fun resetSpeedWindow(initialBytes: Long) {
        speedSampleNs = System.nanoTime()
        speedSampleBytes = initialBytes
        smoothedSpeed = 0.0
    }

    private fun sampleSpeed(currentTotalBytes: Long): Double {
        val now = System.nanoTime()
        val dt = now - speedSampleNs
        if (dt >= 150_000_000L) {
            val delta = currentTotalBytes - speedSampleBytes
            if (delta >= 0L) {
                val instant = delta * 1_000_000_000.0 / dt.toDouble()
                smoothedSpeed = if (smoothedSpeed <= 0.0) instant else smoothedSpeed * 0.65 + instant * 0.35
            }
            speedSampleNs = now
            speedSampleBytes = currentTotalBytes
        }
        return smoothedSpeed
    }

    private fun publishProgress(
        fallbackMode: LanTransferMode,
        fileName: String,
        fileBytesDone: Long,
        fileTotalBytes: Long,
        force: Boolean = false,
    ) {
        val batch = activeBatch
        val done = if (batch != null) batch.completedBytes + fileBytesDone else fileBytesDone
        val total = if (batch != null && batch.totalBytes > 0L) batch.totalBytes else fileTotalBytes
        val speed = sampleSpeed(done)
        activity.updateTransfer(
            sessionId = sessionId,
            snapshot = ServerTransferSnapshot(
                mode = batch?.mode ?: fallbackMode,
                title = batch?.title ?: fileName,
                currentFile = fileName,
                peerName = peerName,
                peerIp = peerIp,
                doneBytes = done,
                totalBytes = total,
                speedBytesPerSec = speed,
                doneItems = batch?.completedItems ?: 0,
                totalItems = batch?.totalItems ?: 1,
            ),
            force = force,
        )
    }

    private fun isInternalTempName(name: String): Boolean =
        name.startsWith(".cronos-part-") ||
            name.startsWith(".cronos-bak-") ||
            name.endsWith(".cronos-part") ||
            name.endsWith(".cronos-part.meta")

    private fun listFolder(namesOnly: Boolean, argument: String) {
        val path = if (argument.isBlank() || argument.startsWith("-")) cwd else argument
        val folder = target(path)
        if (folder == null || !folder.isDirectory) {
            reply(550, "No such folder")
            return
        }
        val children = folder.listFiles()
        if (children == null) {
            reply(550, "Cannot read this folder. Turn on All files access on the sharing phone.")
            return
        }
        val sorted = children.sortedBy { it.name.lowercase(Locale.ROOT) }
        val text = StringBuilder(sorted.size * 72).apply {
            for (child in sorted) {
                if (isInternalTempName(child.name)) continue
                append(if (namesOnly) child.name else unixLine(child)).append("\r\n")
            }
        }.toString()
        data("Opening data connection for the listing", "Listing sent") { channel ->
            val output = channel.socket().getOutputStream()
            output.write(text.toByteArray(Charsets.UTF_8))
            output.flush()
        }
    }

    private fun listMlsd(argument: String) {
        val cleanArg = argument.trim()
        val dir = if (cleanArg.isEmpty()) target(cwd) else target(cleanArg)
        if (dir == null || !dir.isDirectory) {
            reply(550, "No such folder")
            return
        }
        val entries = dir.listFiles()
            ?.filterNot { isInternalTempName(it.name) }
            ?.sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase(Locale.US) }))
            .orEmpty()
        data("Opening MLSD directory listing", "Listing complete") { channel ->
            val out = BufferedWriter(OutputStreamWriter(channel.socket().getOutputStream(), Charsets.UTF_8))
            for (item in entries) {
                out.write(formatMlsFact(item, item.name))
                out.write("\r\n")
            }
            out.flush()
        }
    }

    private fun replyMlst(argument: String) {
        val cleanArg = argument.trim()
        val file = if (cleanArg.isEmpty()) target(cwd) else target(cleanArg)
        if (file == null || !file.exists()) {
            reply(550, "No such file or folder")
            return
        }
        val display = if (cleanArg.isEmpty()) cwd else file.name
        send("250-Listing $display\r\n ${formatMlsFact(file, display)}\r\n250 End\r\n")
    }

    private fun formatMlsFact(item: File, name: String): String {
        val type = if (item.isDirectory) "dir" else "file"
        val sizePart = if (item.isDirectory) "" else "size=${item.length().coerceAtLeast(0L)};"
        val mod = MLS_TIME_FMT.format(Instant.ofEpochMilli(item.lastModified().coerceAtLeast(0L)))
        val perm = when {
            item.isDirectory && readOnly -> "el"
            item.isDirectory -> "cdeflmp"
            readOnly -> "r"
            else -> "adfrw"
        }
        return "type=$type;${sizePart}modify=$mod;perm=$perm; $name"
    }

    private fun retrieve(argument: String) {
        val offset = restartOffset
        restartOffset = 0L
        val file = target(argument)
        if (file == null || !file.isFile) {
            reply(550, "No such file")
            return
        }
        val fileSize = file.length().coerceAtLeast(0L)
        val startedNs = System.nanoTime()
        val hasBatch = activeBatch != null
        if (!hasBatch) resetSpeedWindow(offset.coerceIn(0L, fileSize))
        var bytesTransferredThisCall = 0L
        data("Opening data connection for ${file.name}", "Download complete") { channel ->
            try {
                bytesTransferredThisCall = sendFileFast(file, offset, channel) { filePos ->
                    val delta = if (hasBatch) (filePos - offset).coerceAtLeast(0L) else filePos
                    publishProgress(LanTransferMode.SendingCopy, file.name, delta, fileSize)
                }
                val batch = activeBatch
                if (batch != null) {
                    batch.completedBytes += bytesTransferredThisCall
                    batch.completedItems += 1
                    publishProgress(batch.mode, file.name, 0L, fileSize, force = true)
                } else {
                    val dur = ((System.nanoTime() - startedNs) / 1_000_000_000L).coerceAtLeast(1L)
                    activity.finishTransfer(
                        sessionId,
                        ServerTransferRecord(
                            mode = LanTransferMode.SendingCopy,
                            title = file.name,
                            peerName = peerName,
                            totalBytes = fileSize,
                            durationSec = dur,
                            timestampMs = System.currentTimeMillis(),
                        ),
                    )
                }
            } catch (e: Exception) {
                if (activeBatch == null) {
                    activity.finishTransfer(sessionId, null)
                }
                throw e
            }
        }
    }

    /** Zero-copy kernel sendfile() via FileChannel.transferTo with seamless buffered fallback. */
    private fun sendFileFast(
        file: File,
        offset: Long,
        socketChannel: SocketChannel,
        onPosition: (Long) -> Unit,
    ): Long {
        FileInputStream(file).use { input ->
            val fc = input.channel
            val total = fc.size()
            val startPos = offset.coerceIn(0L, total)
            var pos = startPos
            if (pos >= total) {
                onPosition(pos)
                return 0L
            }
            var zeroReads = 0
            while (pos < total) {
                if (!serverRunning.get() || Thread.currentThread().isInterrupted) {
                    throw IOException("Transfer interrupted")
                }
                val chunk = minOf(SENDFILE_CHUNK, total - pos)
                val sent = try {
                    fc.transferTo(pos, chunk, socketChannel)
                } catch (_: UnsupportedOperationException) {
                    -1L
                }
                if (sent < 0L) {
                    fc.position(pos)
                    val copied = pump(input, socketChannel.socket().getOutputStream()) { added ->
                        onPosition(pos + added)
                    }
                    return (pos - startPos) + copied
                }
                if (sent == 0L) {
                    zeroReads++
                    if (zeroReads >= 4) {
                        fc.position(pos)
                        val copied = pump(input, socketChannel.socket().getOutputStream()) { added ->
                            onPosition(pos + added)
                        }
                        return (pos - startPos) + copied
                    }
                    Thread.yield()
                } else {
                    zeroReads = 0
                    pos += sent
                    onPosition(pos)
                }
            }
            return pos - startPos
        }
    }

    private fun store(argument: String) {
        val offset = restartOffset
        restartOffset = 0L
        val file = target(argument)
        if (file == null || file.isDirectory || file.parentFile?.isDirectory != true) {
            reply(553, "Cannot write there")
            return
        }
        val part = File(file.parentFile, ".cronos-part-${file.name}")
        val partKey = part.absolutePath
        uploads.evictPrevious(partKey)
        if (offset > 0L && (!part.isFile || part.length() < offset)) {
            reply(550, "Cannot resume upload at offset $offset")
            return
        }
        val startedNs = System.nanoTime()
        val hasBatch = activeBatch != null
        if (!hasBatch) resetSpeedWindow(offset)
        data("Ready to receive ${file.name}", "Upload complete") { channel ->
            synchronized(uploads.lockFor(partKey)) {
                uploads.register(partKey, channel)
                try {
                    val append = offset > 0L
                    if (append && part.length() > offset) {
                        RandomAccessFile(part, "rw").use { it.setLength(offset) }
                    }
                    val receivedNow = BufferedOutputStream(FileOutputStream(part, append), WRITE_COALESCE_BUFFER).use { output ->
                        pump(channel.socket().getInputStream(), output) { writtenNow ->
                            val delta = if (hasBatch) writtenNow else offset + writtenNow
                            publishProgress(LanTransferMode.Receiving, file.name, delta, 0L)
                        }
                    }
                    if (file.exists()) {
                        val backup = File(file.parentFile, ".cronos-bak-${System.nanoTime()}-${file.name}")
                        if (!file.renameTo(backup)) {
                            throw IllegalStateException("Could not safely replace ${file.name}")
                        }
                        if (!part.renameTo(file)) {
                            backup.renameTo(file)
                            throw IllegalStateException("Could not finalize ${file.name}")
                        }
                        backup.delete()
                    } else if (!part.renameTo(file)) {
                        throw IllegalStateException("Could not finalize ${file.name}")
                    }
                    val batch = activeBatch
                    if (batch != null) {
                        batch.completedBytes += receivedNow
                        batch.completedItems += 1
                        publishProgress(batch.mode, file.name, 0L, 0L, force = true)
                    } else {
                        val dur = ((System.nanoTime() - startedNs) / 1_000_000_000L).coerceAtLeast(1L)
                        activity.finishTransfer(
                            sessionId,
                            ServerTransferRecord(
                                mode = LanTransferMode.Receiving,
                                title = file.name,
                                peerName = peerName,
                                totalBytes = file.length(),
                                durationSec = dur,
                                timestampMs = System.currentTimeMillis(),
                            ),
                        )
                    }
                } catch (e: Exception) {
                    if (activeBatch == null) {
                        activity.finishTransfer(sessionId, null)
                    }
                    if (part.isFile && part.length() == 0L) {
                        part.delete()
                    }
                    throw e
                } finally {
                    uploads.unregister(partKey, channel)
                }
            }
        }
    }

    private fun openPassive() {
        closePassive()
        val bindAddr = control.localAddress
        val server = ServerSocketChannel.open()
        try {
            server.setOption(StandardSocketOptions.SO_REUSEADDR, true)
            runCatching { server.setOption(StandardSocketOptions.SO_RCVBUF, SOCKET_BUFFER) }
            server.bind(InetSocketAddress(bindAddr, 0), 8)
            server.configureBlocking(false)
            passive = server
            val address = (bindAddr as? Inet4Address)?.address ?: ByteArray(4)
            val ip = address.joinToString(",") { (it.toInt() and 0xff).toString() }
            val port = (server.localAddress as InetSocketAddress).port
            reply(227, "Entering Passive Mode ($ip,${port shr 8},${port and 0xff})")
        } catch (e: Exception) {
            runCatching { server.close() }
            reply(425, "Could not open passive port: ${e.message ?: "error"}")
        }
    }

    private fun closePassive() {
        runCatching { passive?.close() }
        passive = null
    }

    private fun acceptWithTimeout(listener: ServerSocketChannel, timeoutMs: Long): SocketChannel {
        Selector.open().use { selector ->
            listener.register(selector, SelectionKey.OP_ACCEPT)
            val ready = selector.select(timeoutMs)
            if (ready <= 0) {
                throw SocketTimeoutException("Timed out waiting for data connection")
            }
            return listener.accept() ?: throw SocketTimeoutException("Data connection closed")
        }
    }

    private fun data(opening: String, done: String, transfer: (SocketChannel) -> Unit) {
        val server = passive
        passive = null
        if (server == null) {
            reply(425, "Use PASV first")
            return
        }
        reply(150, opening)
        val previousControlTimeout = runCatching { control.soTimeout }.getOrDefault(CONTROL_IDLE_TIMEOUT_MS)
        runCatching { control.soTimeout = 0 }
        try {
            server.use { listener ->
                acceptWithTimeout(listener, DATA_ACCEPT_TIMEOUT_MS).use { channel ->
                    activeDataChannel = channel
                    try {
                        if (!serverRunning.get()) throw IOException("Server stopped")
                        channel.configureBlocking(true)
                        val socket = channel.socket()
                        socket.soTimeout = DATA_READ_TIMEOUT_MS
                        socket.tcpNoDelay = true
                        socket.keepAlive = true
                        runCatching { socket.sendBufferSize = SOCKET_BUFFER }
                        runCatching { socket.receiveBufferSize = SOCKET_BUFFER }
                        transfer(channel)
                    } finally {
                        activeDataChannel = null
                    }
                }
            }
            reply(226, done)
        } catch (e: Exception) {
            reply(426, "Transfer stopped: ${e.message ?: "connection closed"}")
        } finally {
            runCatching { control.soTimeout = previousControlTimeout }
        }
    }

    private fun pump(input: InputStream, output: OutputStream, onWritten: ((Long) -> Unit)? = null): Long {
        val buffer = ByteArray(TRANSFER_BUFFER)
        var total = 0L
        while (true) {
            if (!serverRunning.get() || Thread.currentThread().isInterrupted) throw IOException("Transfer interrupted")
            val read = input.read(buffer)
            if (read < 0) break
            output.write(buffer, 0, read)
            total += read
            onWritten?.invoke(total)
        }
        output.flush()
        return total
    }

    private fun normalize(path: String): String? {
        val full = when {
            path.startsWith("/") -> path
            cwd == "/" -> "/$path"
            else -> "$cwd/$path"
        }
        val parts = ArrayList<String>()
        for (segment in full.split('/')) {
            when (segment) {
                "", "." -> Unit
                ".." -> if (parts.isEmpty()) return null else parts.removeAt(parts.size - 1)
                else -> parts.add(segment)
            }
        }
        return "/" + parts.joinToString("/")
    }

    private fun target(path: String): File? {
        val virtual = normalize(path) ?: return null
        val file = File(root, virtual.trimStart('/'))
        return try {
            val base = root.canonicalPath
            val real = file.canonicalPath
            if (real == base || real.startsWith("$base/")) file else null
        } catch (_: Exception) {
            null
        }
    }

    private fun unixLine(file: File): String {
        val type = if (file.isDirectory) "d" else "-"
        val perms = if (file.isDirectory) "rwxr-xr-x" else if (readOnly) "r--r--r--" else "rw-r--r--"
        val size = if (file.isDirectory) 4096L else file.length()
        val date = Instant.ofEpochMilli(file.lastModified()).atZone(ZoneId.systemDefault()).format(dateFormat)
        return "$type$perms 1 owner group ${size.toString().padStart(12)} $date ${file.name}"
    }

    private fun sanitizeSingleLine(text: String): String =
        text.replace('\r', ' ').replace('\n', ' ').trim()

    private fun reply(code: Int, message: String) = send("$code $message\r\n")

    private fun send(text: String) {
        writer.write(text)
        writer.flush()
    }

    private fun constantTimeEquals(a: String, b: String): Boolean =
        MessageDigest.isEqual(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))

    companion object {
        private const val MAX_FAILED_LOGINS = 5
        private const val CONTROL_IDLE_TIMEOUT_MS = 600_000
        private const val DATA_ACCEPT_TIMEOUT_MS = 15_000L
        private const val DATA_READ_TIMEOUT_MS = 60_000
    }
}
