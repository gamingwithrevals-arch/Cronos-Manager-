package com.cronosmanager.app.lan

import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.Socket
import java.nio.file.Files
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
}
