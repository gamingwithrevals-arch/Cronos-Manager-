package com.cronosmanager.app.lan

import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.Socket
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FtpServerTest {

    private fun withTempRoot(block: (File) -> Unit) {
        val dir = Files.createTempDirectory("cronos-ftp-test").toFile()
        try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    private class RawFtpClient(port: Int) : AutoCloseable {
        val socket = Socket("127.0.0.1", port).apply { soTimeout = 5_000 }
        val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
        val writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8))

        fun readLine(): String = reader.readLine().orEmpty()

        fun command(cmd: String): String {
            writer.write("$cmd\r\n")
            writer.flush()
            return readLine()
        }

        override fun close() {
            runCatching { socket.close() }
        }
    }

    @Test
    fun rejectsWrongPasswordAndAcceptsSessionPin() = withTempRoot { root ->
        FtpServer(root = root, port = 0, password = "654321", readOnly = false).use { server ->
            server.start()
            RawFtpClient(server.boundPort).use { client ->
                assertTrue(client.readLine().startsWith("220"))
                assertTrue(client.command("USER cronos").startsWith("331"))
                assertTrue(client.command("PASS 000000").startsWith("530"))
                assertTrue(client.command("PWD").startsWith("530"))
                assertTrue(client.command("PASS 654321").startsWith("230"))
                assertTrue(client.command("PWD").startsWith("257"))
                assertTrue(client.command("QUIT").startsWith("221"))
            }
        }
    }

    @Test
    fun readOnlyModeBlocksWriteDeleteRenameAndMkdir() = withTempRoot { root ->
        val sample = File(root, "hello.txt").apply { writeText("hi") }
        FtpServer(root = root, port = 0, password = "112233", readOnly = true).use { server ->
            server.start()
            RawFtpClient(server.boundPort).use { client ->
                assertTrue(client.readLine().startsWith("220"))
                assertTrue(client.command("USER cronos").startsWith("331"))
                assertTrue(client.command("PASS 112233").startsWith("230"))
                assertTrue(client.command("SIZE hello.txt").startsWith("213"))
                assertTrue(client.command("DELE hello.txt").startsWith("550"))
                assertTrue(client.command("MKD newdir").startsWith("550"))
                assertTrue(client.command("RNFR hello.txt").startsWith("550"))
                assertTrue(client.command("STOR upload.bin").startsWith("550"))
                assertTrue(sample.exists())
                assertFalse(File(root, "newdir").exists())
            }
        }
    }

    @Test
    fun blocksDirectoryTraversalOutsideRoot() = withTempRoot { root ->
        FtpServer(root = root, port = 0, password = null, readOnly = false).use { server ->
            server.start()
            RawFtpClient(server.boundPort).use { client ->
                assertTrue(client.readLine().startsWith("220"))
                assertTrue(client.command("USER anonymous").startsWith("331"))
                assertTrue(client.command("PASS ").startsWith("230"))
                assertTrue(client.command("CWD ../../..").startsWith("550"))
                assertTrue(client.command("SIZE ../outside.txt").startsWith("550"))
            }
        }
    }

    @Test
    fun enforcesMaxConnectionLimit() = withTempRoot { root ->
        FtpServer(root = root, port = 0, password = null, maxConnections = 1).use { server ->
            server.start()
            RawFtpClient(server.boundPort).use { first ->
                assertTrue(first.readLine().startsWith("220"))
                RawFtpClient(server.boundPort).use { second ->
                    assertTrue(second.readLine().startsWith("421"))
                }
            }
        }
    }

    @Test
    fun zeroCopySendfileDownloadMatchesExactBytes() = withTempRoot { root ->
        val payload = ByteArray(3 * 1024 * 1024 + 137) { idx -> ((idx * 31 + 7) and 0xFF).toByte() }
        File(root, "big.bin").writeBytes(payload)
        val outDir = Files.createTempDirectory("cronos-ftp-out").toFile()
        try {
            FtpServer(root = root, port = 0, password = "246810", readOnly = true).use { server ->
                server.start()
                FtpRemote("127.0.0.1", server.boundPort, "246810").use { remote ->
                    remote.connect()
                    val target = File(outDir, "big.bin")
                    var lastReported = 0L
                    remote.download(
                        remotePath = "/big.bin",
                        target = target,
                        expectedSize = payload.size.toLong(),
                        cancelled = AtomicBoolean(false),
                    ) { bytes -> lastReported = bytes }
                    assertEquals(payload.size.toLong(), lastReported)
                    assertArrayEquals(payload, target.readBytes())
                    assertFalse(FtpRemote.partFileFor(target).exists())
                    assertFalse(FtpRemote.metaFileFor(target).exists())
                }
            }
        } finally {
            outDir.deleteRecursively()
        }
    }

    @Test
    fun resumesInterruptedDownloadFromRestOffset() = withTempRoot { root ->
        val payload = ByteArray(512 * 1024 + 55) { idx -> ((idx * 17 + 3) and 0xFF).toByte() }
        File(root, "game.rar").writeBytes(payload)
        val outDir = Files.createTempDirectory("cronos-ftp-resume-dl").toFile()
        try {
            val target = File(outDir, "game.rar")
            val partialLen = 200_000
            FtpRemote.partFileFor(target).writeBytes(payload.copyOfRange(0, partialLen))
            FtpRemote.metaFileFor(target).writeText("/game.rar|${payload.size}", Charsets.UTF_8)

            FtpServer(root = root, port = 0, password = null, readOnly = true).use { server ->
                server.start()
                FtpRemote("127.0.0.1", server.boundPort, "").use { remote ->
                    remote.connect()
                    var resumedAt = -1L
                    remote.download(
                        remotePath = "/game.rar",
                        target = target,
                        expectedSize = payload.size.toLong(),
                        cancelled = AtomicBoolean(false),
                        onResumeBaseline = { resumedAt = it },
                    ) { }
                    assertEquals(partialLen.toLong(), resumedAt)
                    assertArrayEquals(payload, target.readBytes())
                }
            }
        } finally {
            outDir.deleteRecursively()
        }
    }

    @Test
    fun resumesInterruptedUploadFromRestOffset() = withTempRoot { root ->
        val payload = ByteArray(512 * 1024 + 99) { idx -> ((idx * 13 + 11) and 0xFF).toByte() }
        val srcDir = Files.createTempDirectory("cronos-ftp-resume-ul").toFile()
        try {
            val src = File(srcDir, "upload.bin").apply { writeBytes(payload) }
            val partialLen = 180_000
            File(root, ".cronos-part-upload.bin").writeBytes(payload.copyOfRange(0, partialLen))

            FtpServer(root = root, port = 0, password = null, readOnly = false).use { server ->
                server.start()
                FtpRemote("127.0.0.1", server.boundPort, "").use { remote ->
                    remote.connect()
                    var resumedAt = -1L
                    remote.upload(
                        source = src,
                        remotePath = "/upload.bin",
                        cancelled = AtomicBoolean(false),
                        onResumeBaseline = { resumedAt = it },
                    ) { }
                    assertEquals(partialLen.toLong(), resumedAt)
                    val landed = File(root, "upload.bin")
                    assertTrue(landed.isFile)
                    assertArrayEquals(payload, landed.readBytes())
                    assertFalse(File(root, ".cronos-part-upload.bin").exists())
                }
            }
        } finally {
            srcDir.deleteRecursively()
        }
    }

    @Test
    fun reportsLiveServerTelemetryAndExchangesDeviceNames() = withTempRoot { root ->
        val payload = ByteArray(1024 * 1024 + 77) { idx -> (idx and 0xFF).toByte() }
        File(root, "movie.mkv").writeBytes(payload)
        val outDir = Files.createTempDirectory("cronos-ftp-telemetry").toFile()
        val activities = mutableListOf<LanServerActivity>()
        try {
            FtpServer(
                root = root,
                port = 0,
                password = null,
                readOnly = true,
                deviceName = "Samsung S25 Ultra",
                onActivity = { act -> synchronized(activities) { activities.add(act) } },
            ).use { server ->
                server.start()
                FtpRemote("127.0.0.1", server.boundPort, "", localDeviceName = "OnePlus 15").use { remote ->
                    remote.connect()
                    assertEquals("Samsung S25 Ultra", remote.peerDeviceName)
                    remote.announceBatch("COPY", payload.size.toLong(), 1, 0L, "movie.mkv")
                    val target = File(outDir, "movie.mkv")
                    remote.download(
                        remotePath = "/movie.mkv",
                        target = target,
                        expectedSize = payload.size.toLong(),
                        cancelled = AtomicBoolean(false),
                    ) { }
                    remote.announceBatchDone()
                    assertArrayEquals(payload, target.readBytes())
                }
            }
            val snapList = synchronized(activities) { activities.toList() }
            assertTrue(snapList.any { it.peerNames.contains("OnePlus 15") })
            assertTrue(snapList.any { it.activeTransfer?.title == "movie.mkv" && it.activeTransfer?.peerName == "OnePlus 15" })
            assertTrue(snapList.any { it.recentHistory.any { r -> r.title == "movie.mkv" && r.totalBytes == payload.size.toLong() } })
        } finally {
            outDir.deleteRecursively()
        }
    }

    @Test
    fun pingStaysAliveWhileConnectedAndDetectsPeerStop() = withTempRoot { root ->
        val server = FtpServer(root = root, port = 0, password = null, readOnly = true, deviceName = "Peer")
        server.start()
        val remote = FtpRemote("127.0.0.1", server.boundPort, "", localDeviceName = "Client")
        try {
            remote.connect()
            assertTrue(remote.ping())
            server.close()
            assertFalse(remote.ping())
        } finally {
            remote.close()
            runCatching { server.close() }
        }
    }
}
