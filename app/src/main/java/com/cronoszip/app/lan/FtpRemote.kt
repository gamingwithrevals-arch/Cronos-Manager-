package com.cronoszip.app.lan

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean
import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPReply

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

class FtpRemote(
    private val host: String,
    private val port: Int,
) : Closeable {
    private var client: FTPClient = newClient()

    private fun newClient(): FTPClient = FTPClient().apply {
        connectTimeout = 10_000
        defaultTimeout = 60_000
        controlEncoding = "UTF-8"
        setBufferSize(TRANSFER_BUFFER)
    }

    fun connect() {
        var lastError = IOException("Could not connect.")
        for (attempt in 1..3) {
            client = newClient()
            try {
                client.connect(host, port)
                client.setTcpNoDelay(true)
                client.setKeepAlive(true)
                if (!FTPReply.isPositiveCompletion(client.replyCode)) {
                    throw IOException("The other device did not answer. Check the IP and port.")
                }
                if (!client.login("anonymous", "")) {
                    throw IOException("The other device refused the connection.")
                }
                client.enterLocalPassiveMode()
                client.setFileType(FTP.BINARY_FILE_TYPE)
                return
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

    private fun <T> withRetry(cancelled: AtomicBoolean? = null, action: () -> T): T {
        var lastError: IOException? = null
        for (attempt in 1..3) {
            if (cancelled?.get() == true) throw IOException("Transfer cancelled.")
            try {
                return action()
            } catch (e: IOException) {
                if (cancelled?.get() == true) throw IOException("Transfer cancelled.")
                lastError = e
                if (attempt < 3) {
                    runCatching { reconnect() }
                    Thread.sleep(600L * attempt)
                }
            }
        }
        throw lastError ?: IOException("The transfer failed.")
    }

    fun currentDirectory(): String = client.printWorkingDirectory() ?: "/"

    fun list(dir: String): List<RemoteEntry> = withRetry {
        val files = client.listFiles(dir) ?: throw IOException("Could not read $dir")
        files
            .filter { it.name.isNotEmpty() && it.name != "." && it.name != ".." && !it.name.endsWith(".cronos-part") }
            .map { RemoteEntry(it.name, remoteJoin(dir, it.name), it.isDirectory, it.size) }
            .sortedWith(compareBy<RemoteEntry>({ !it.directory }, { it.name.lowercase() }))
    }

    fun download(
        remotePath: String,
        target: File,
        cancelled: AtomicBoolean,
        onChunk: (Long) -> Unit,
    ) = withRetry(cancelled) {
        val part = File(target.parentFile, "${target.name}.cronos-part")
        val input = client.retrieveFileStream(remotePath)
            ?: throw IOException("Could not read $remotePath")
        try {
            input.use { source ->
                BufferedOutputStream(FileOutputStream(part), TRANSFER_BUFFER).use { out ->
                    copy(source, out, cancelled, onChunk)
                }
            }
            if (!client.completePendingCommand()) {
                throw IOException("Download of $remotePath did not finish.")
            }
            if (target.exists()) target.delete()
            if (!part.renameTo(target)) {
                throw IOException("Could not save ${target.name}.")
            }
        } catch (e: Exception) {
            part.delete()
            runCatching { client.abort() }
            throw e
        }
    }

    fun upload(
        source: File,
        remotePath: String,
        cancelled: AtomicBoolean,
        onChunk: (Long) -> Unit,
    ) = withRetry(cancelled) {
        val output = client.storeFileStream(remotePath)
            ?: throw IOException("Could not write $remotePath")
        try {
            output.use { target ->
                BufferedInputStream(FileInputStream(source), TRANSFER_BUFFER).use { input ->
                    copy(input, target, cancelled, onChunk)
                }
            }
            if (!client.completePendingCommand()) {
                throw IOException("Upload of ${source.name} did not finish.")
            }
        } catch (e: Exception) {
            runCatching { client.abort() }
            throw e
        }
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

    private fun copy(
        input: InputStream,
        output: OutputStream,
        cancelled: AtomicBoolean,
        onChunk: (Long) -> Unit,
    ) {
        val buffer = ByteArray(TRANSFER_BUFFER)
        while (true) {
            if (cancelled.get()) throw IOException("Transfer cancelled.")
            val read = input.read(buffer)
            if (read < 0) break
            output.write(buffer, 0, read)
            onChunk(read.toLong())
        }
        output.flush()
    }

    override fun close() {
        runCatching { client.logout() }
        runCatching { client.disconnect() }
    }
}
