package com.cronosmanager.app.lan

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
) : Closeable {
    private val connectionLimit = maxConnections.coerceIn(1, 32)
    private val running = AtomicBoolean(false)
    private val activeConnections = AtomicInteger(0)
    private val uploadCoordinator = UploadCoordinator()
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
            try {
                pool.execute {
                    try {
                        FtpSession(
                            control = client,
                            root = root,
                            requiredPassword = password?.takeIf { it.isNotEmpty() },
                            readOnly = readOnly,
                            uploads = uploadCoordinator,
                        ).run()
                    } finally {
                        activeConnections.decrementAndGet()
                    }
                }
            } catch (_: Exception) {
                activeConnections.decrementAndGet()
                runCatching { client.close() }
            }
        }
    }

    override fun close() {
        if (!running.compareAndSet(true, false)) return
        runCatching { listener?.close() }
        workers?.shutdownNow()
        listener = null
        workers = null
    }
}

private class FtpSession(
    private val control: Socket,
    private val root: File,
    private val requiredPassword: String?,
    private val readOnly: Boolean,
    private val uploads: UploadCoordinator,
) {
    private val reader = BufferedReader(InputStreamReader(control.getInputStream(), Charsets.UTF_8))
    private val writer = BufferedWriter(OutputStreamWriter(control.getOutputStream(), Charsets.UTF_8))
    private val dateFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM dd HH:mm", Locale.US)
    private var loggedIn = false
    private var failedAuthAttempts = 0
    private var cwd = "/"
    private var passive: ServerSocketChannel? = null
    private var renameFrom: File? = null
    private var restartOffset = 0L

    fun run() {
        try {
            control.tcpNoDelay = true
            control.keepAlive = true
            control.soTimeout = CONTROL_IDLE_TIMEOUT_MS
            reply(220, "Cronos Manager LAN share ready")
            while (true) {
                val line = reader.readLine() ?: break
                val space = line.indexOf(' ')
                val command = (if (space < 0) line else line.substring(0, space)).uppercase(Locale.ROOT)
                val argument = if (space < 0) "" else line.substring(space + 1).trim()
                if (!handle(command, argument)) break
            }
        } catch (_: Exception) {
        } finally {
            closePassive()
            runCatching { control.close() }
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
            "FEAT" -> send("211-Features\r\n UTF8\r\n SIZE\r\n REST STREAM\r\n MLST type*;size*;modify*;perm*;\r\n211 End\r\n")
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
        data("Opening data connection for ${file.name}", "Download complete") { channel ->
            sendFileFast(file, offset, channel)
        }
    }

    /** Zero-copy kernel sendfile() via FileChannel.transferTo with seamless buffered fallback. */
    private fun sendFileFast(file: File, offset: Long, socketChannel: SocketChannel) {
        FileInputStream(file).use { input ->
            val fc = input.channel
            val total = fc.size()
            var pos = offset.coerceIn(0L, total)
            if (pos >= total) return
            var zeroReads = 0
            while (pos < total) {
                if (Thread.currentThread().isInterrupted) {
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
                    pump(input, socketChannel.socket().getOutputStream())
                    return
                }
                if (sent == 0L) {
                    zeroReads++
                    if (zeroReads >= 4) {
                        fc.position(pos)
                        pump(input, socketChannel.socket().getOutputStream())
                        return
                    }
                    Thread.yield()
                } else {
                    zeroReads = 0
                    pos += sent
                }
            }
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
        // Evict any stale half-open prior writer on this exact partial file so its lock & FD release cleanly.
        uploads.evictPrevious(partKey)
        if (offset > 0L && (!part.isFile || part.length() < offset)) {
            reply(550, "Cannot resume upload at offset $offset")
            return
        }
        data("Ready to receive ${file.name}", "Upload complete") { channel ->
            synchronized(uploads.lockFor(partKey)) {
                uploads.register(partKey, channel)
                try {
                    val append = offset > 0L
                    if (append && part.length() > offset) {
                        RandomAccessFile(part, "rw").use { it.setLength(offset) }
                    }
                    BufferedOutputStream(FileOutputStream(part, append), WRITE_COALESCE_BUFFER).use { output ->
                        pump(channel.socket().getInputStream(), output)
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
                } catch (e: Exception) {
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
                    channel.configureBlocking(true)
                    val socket = channel.socket()
                    socket.soTimeout = DATA_READ_TIMEOUT_MS
                    socket.tcpNoDelay = true
                    socket.keepAlive = true
                    runCatching { socket.sendBufferSize = SOCKET_BUFFER }
                    runCatching { socket.receiveBufferSize = SOCKET_BUFFER }
                    transfer(channel)
                }
            }
            reply(226, done)
        } catch (e: Exception) {
            reply(426, "Transfer stopped: ${e.message ?: "connection closed"}")
        } finally {
            runCatching { control.soTimeout = previousControlTimeout }
        }
    }

    private fun pump(input: InputStream, output: OutputStream) {
        val buffer = ByteArray(TRANSFER_BUFFER)
        while (true) {
            if (Thread.currentThread().isInterrupted) throw IOException("Transfer interrupted")
            val read = input.read(buffer)
            if (read < 0) break
            output.write(buffer, 0, read)
        }
        output.flush()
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
