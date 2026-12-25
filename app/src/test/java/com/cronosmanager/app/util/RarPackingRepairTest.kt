package com.cronosmanager.app.util

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.CRC32
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RarPackingRepairTest {

    private fun rar5Block(body: ByteArray, data: ByteArray = ByteArray(0)): ByteArray {
        val out = ByteArrayOutputStream()
        val sizeBytes = encodeVint(body.size.toLong())
        val crc = CRC32().apply {
            update(sizeBytes)
            update(body)
        }.value
        out.write((crc and 0xFFL).toInt())
        out.write(((crc ushr 8) and 0xFFL).toInt())
        out.write(((crc ushr 16) and 0xFFL).toInt())
        out.write(((crc ushr 24) and 0xFFL).toInt())
        out.write(sizeBytes)
        out.write(body)
        out.write(data)
        return out.toByteArray()
    }

    private fun encodeVint(value: Long): ByteArray {
        val out = ByteArrayOutputStream()
        var v = value
        while (true) {
            var b = (v and 0x7FL).toInt()
            v = v ushr 7
            if (v != 0L) b = b or 0x80
            out.write(b)
            if (v == 0L) break
        }
        return out.toByteArray()
    }

    private fun fakeFileBlock(payloadLen: Int): ByteArray {
        val body = ByteArrayOutputStream().apply {
            write(encodeVint(2L)) // HEAD_FILE
            write(encodeVint(2L)) // HFL_DATA
            write(encodeVint(payloadLen.toLong()))
            write(byteArrayOf(0, 0, 0, 0, 0))
        }.toByteArray()
        return rar5Block(body, ByteArray(payloadLen) { 0x42 })
    }

    @Test
    fun trimsCorruptedCrashTailAndAppendsEndarc() {
        val dir = Files.createTempDirectory("cronos-rar-repair-test").toFile()
        try {
            val sig = byteArrayOf(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07, 0x01, 0x00)
            val main = byteArrayOf(0xC5.toByte(), 0x1A, 0x33, 0x32, 0x03, 0x01, 0x00, 0x00)
            val endArc = byteArrayOf(0x19, 0xB2.toByte(), 0x3A, 0x35, 0x03, 0x05, 0x00, 0x00)
            val file1 = fakeFileBlock(128)
            val file2 = fakeFileBlock(256)
            val crashTail = ByteArray(91) { 0x7F }

            val work = File(dir, "Wolfenstein.rar.cronos-rar-packing")
            work.writeBytes(sig + main + file1 + file2 + crashTail)

            val res = RarPackingRepair.repairInPlace(work).getOrThrow()
            assertEquals(2, res.validEntries)
            assertEquals(crashTail.size.toLong(), res.trimmedBytes)
            assertEquals("Wolfenstein.rar", res.repairedFile.name)
            assertTrue(res.repairedFile.isFile)
            assertFalse(work.exists())

            val repairedBytes = res.repairedFile.readBytes()
            val expectedLen = sig.size + main.size + file1.size + file2.size + endArc.size
            assertEquals(expectedLen, repairedBytes.size)
            assertArrayEquals(endArc, repairedBytes.copyOfRange(repairedBytes.size - 8, repairedBytes.size))
        } finally {
            dir.deleteRecursively()
        }
    }
}
