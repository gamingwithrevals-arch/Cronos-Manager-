package com.cronosmanager.app.lan

import java.time.ZoneOffset
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

const val TRANSFER_BUFFER = 1024 * 1024
const val SOCKET_BUFFER = 4 * 1024 * 1024
const val DEFAULT_MAX_FTP_CONNECTIONS = 8

private val MLS_TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMddHHmmss", Locale.US).withZone(ZoneOffset.UTC)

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
) {
    private val reader = BufferedReader(InputStreamReader(control.getInputStream(), Charsets.UTF_8))
    private val writer = BufferedWriter(OutputStreamWriter(control.getOutputStream(), Charsets.UTF_8))
    private val dateFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM dd HH:mm", Locale.US)
    private var loggedIn = false
    private var failedAuthAttempts = 0
    private var cwd = "/"
    private var passive: ServerSocket? = null
    private var renameFrom: File? = null
    private var restartOffset = 0L

    fun run() {
        try {
            control.tcpNoDelay = true
            control.keepAlive = true
            control.soTimeout = 600_000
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
                if (child.name.startsWith(".cronos-part-") || child.name.startsWith(".cronos-bak-") || child.name.endsWith(".cronos-part")) {
                    continue
                }
                append(if (namesOnly) child.name else unixLine(child)).append("\r\n")
            }
        }.toString()
        data("Opening data connection for the listing", "Listing sent") { socket ->
            val output = socket.getOutputStream()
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
            ?.filterNot {
                it.name.startsWith(".cronos-part-") ||
                    it.name.startsWith(".cronos-bak-") ||
                    it.name.endsWith(".cronos-part")
            }
            ?.sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase(Locale.US) }))
            .orEmpty()
        data("Opening MLSD directory listing", "Listing complete") { socket ->
            val out = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8))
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
        data("Opening data connection for ${file.name}", "Download complete") { socket ->
            FileInputStream(file).use { input ->
                if (offset > 0L) input.channel.position(offset.coerceAtMost(file.length()))
                pump(input, socket.getOutputStream())
            }
        }
    }

    private fun store(argument: String) {
        restartOffset = 0L
        val file = target(argument)
        if (file == null || file.isDirectory || file.parentFile?.isDirectory != true) {
            reply(553, "Cannot write there")
            return
        }
        val part = File(file.parentFile, ".cronos-part-${System.nanoTime()}-${file.name}")
        data("Ready to receive ${file.name}", "Upload complete") { socket ->
            try {
                FileOutputStream(part).use { output ->
                    pump(socket.getInputStream(), output)
                }
                if (file.exists()) {
                    val backup = File(file.parentFile, ".cronos-bak-${System.nanoTime()}-${file.name}")
                    if (!file.renameTo(backup)) {
                        part.delete()
                        throw IllegalStateException("Could not safely replace ${file.name}")
                    }
                    if (!part.renameTo(file)) {
                        backup.renameTo(file)
                        part.delete()
                        throw IllegalStateException("Could not finalize ${file.name}")
                    }
                    backup.delete()
                } else if (!part.renameTo(file)) {
                    part.delete()
                    throw IllegalStateException("Could not finalize ${file.name}")
                }
            } catch (e: Exception) {
                part.delete()
                throw e
            }
        }
    }

    private fun openPassive() {
        closePassive()
        val bindAddr = control.localAddress
        val server = ServerSocket(0, 8, bindAddr)
        runCatching { server.receiveBufferSize = SOCKET_BUFFER }
        server.soTimeout = 15_000
        passive = server
        val address = (bindAddr as? Inet4Address)?.address ?: ByteArray(4)
        val ip = address.joinToString(",") { (it.toInt() and 0xff).toString() }
        val port = server.localPort
        reply(227, "Entering Passive Mode ($ip,${port shr 8},${port and 0xff})")
    }

    private fun closePassive() {
        runCatching { passive?.close() }
        passive = null
    }

    private fun data(opening: String, done: String, transfer: (Socket) -> Unit) {
        val server = passive
        passive = null
        if (server == null) {
            reply(425, "Use PASV first")
            return
        }
        reply(150, opening)
        try {
            server.use { listener ->
                listener.accept().use { socket ->
                    socket.soTimeout = 180_000
                    socket.tcpNoDelay = true
                    socket.keepAlive = true
                    runCatching { socket.sendBufferSize = SOCKET_BUFFER }
                    runCatching { socket.receiveBufferSize = SOCKET_BUFFER }
                    transfer(socket)
                }
            }
            reply(226, done)
        } catch (e: Exception) {
            reply(426, "Transfer stopped: ${e.message ?: "connection closed"}")
        }
    }

    private fun pump(input: InputStream, output: OutputStream) {
        val buffer = ByteArray(TRANSFER_BUFFER)
        while (true) {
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
    }
}
