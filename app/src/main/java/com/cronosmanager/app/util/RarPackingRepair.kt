package com.cronosmanager.app.util

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.zip.CRC32

data class RarRepairResult(
    val repairedFile: File,
    val validEntries: Int,
    val trimmedBytes: Long,
)

/**
 * Pure-Kotlin recovery tool for interrupted RAR5 shrink-in-place archives (`*.rar.cronos-rar-packing`).
 *
 * Walks every RAR5 header from byte 0 verifying its IEEE CRC-32 and data length, cleanly truncates
 * only the unfinished trailing block left by an OS kill/crash, appends the standard 8-byte RAR5
 * ENDARC marker, fsyncs, and renames the file to a standard `.rar` ready for extraction.
 */
object RarPackingRepair {
    const val PACKING_SUFFIX = ".rar.cronos-rar-packing"

    private val RAR5_SIGNATURE = byteArrayOf(
        0x52, 0x61, 0x72, 0x21, 0x1A, 0x07, 0x01, 0x00,
    )
    // Plain RAR5 End-of-Archive Header: CRC32(03 05 00 00) + [size=3, type=5, flags=0, end_flags=0]
    private val RAR5_END_HEADER = byteArrayOf(
        0x19, 0xB2.toByte(), 0x3A, 0x35, 0x03, 0x05, 0x00, 0x00,
    )
    private const val MAX_HEADER_BYTES = 2 * 1024 * 1024

    fun isInterruptedRarPacking(name: String): Boolean =
        name.endsWith(PACKING_SUFFIX, ignoreCase = true)

    fun repairInPlace(workFile: File): Result<RarRepairResult> = runCatching {
        if (!workFile.isFile) throw IOException("File not found.")
        val origLen = workFile.length()
        if (origLen < 16L) throw IOException("This file is too small to be a RAR5 archive.")

        var validEntries = 0
        var lastValidEnd = 8L
        var sawMain = false
        var endedCleanlyWithEndarc = false

        RandomAccessFile(workFile, "rw").use { raf ->
            val sig = ByteArray(8)
            raf.seek(0L)
            raf.readFully(sig)
            if (!sig.contentEquals(RAR5_SIGNATURE)) {
                throw IOException("Not a valid RAR5 archive header.")
            }

            var pos = 8L
            val crcBuf = ByteArray(16)
            val crc = CRC32()
            while (pos < origLen) {
                if (origLen - pos < 6L) break
                raf.seek(pos)
                val storedCrc = readU32Le(raf)
                crc.reset()

                val vintRes = readVintFromRaf(raf, crcBuf) ?: break
                val hdrSizeLong = vintRes.value
                val vintLen = vintRes.bytesRead
                if (hdrSizeLong <= 0L || hdrSizeLong > MAX_HEADER_BYTES.toLong()) break
                val hdrSize = hdrSizeLong.toInt()
                val headerTotal = 4L + vintLen.toLong() + hdrSize.toLong()
                if (pos + headerTotal > origLen) break

                val body = ByteArray(hdrSize)
                raf.readFully(body)
                crc.update(crcBuf, 0, vintLen)
                crc.update(body, 0, hdrSize)
                if (crc.value != storedCrc) break

                val cursor = IntArray(1)
                val htype = readVintSlice(body, cursor) ?: break
                val hflags = readVintSlice(body, cursor) ?: break
                if ((hflags and 0x0001L) != 0L) {
                    if (readVintSlice(body, cursor) == null) break
                }
                val dataSize = if ((hflags and 0x0002L) != 0L) {
                    readVintSlice(body, cursor) ?: break
                } else {
                    0L
                }
                if (dataSize < 0L) break

                val nextPos = pos + headerTotal + dataSize
                if (nextPos < pos || nextPos > origLen) break

                if (!sawMain) {
                    if (htype != 1L) throw IOException("RAR5 main header is missing or damaged.")
                    sawMain = true
                    lastValidEnd = nextPos
                    pos = nextPos
                    continue
                }

                if (htype == 5L) {
                    lastValidEnd = nextPos
                    endedCleanlyWithEndarc = (nextPos == origLen)
                    break
                }

                if (htype == 2L) {
                    validEntries++
                }
                lastValidEnd = nextPos
                pos = nextPos
            }

            if (!sawMain || validEntries == 0) {
                throw IOException("No complete files were committed in this interrupted archive.")
            }

            val trimmed = (origLen - lastValidEnd).coerceAtLeast(0L)
            if (!endedCleanlyWithEndarc) {
                raf.setLength(lastValidEnd)
                raf.seek(lastValidEnd)
                raf.write(RAR5_END_HEADER)
            }
            raf.fd.sync()

            val target = chooseRepairedTarget(workFile)
            val finalFile = if (workFile.renameTo(target)) target else workFile
            RarRepairResult(
                repairedFile = finalFile,
                validEntries = validEntries,
                trimmedBytes = trimmed,
            )
        }
    }

    private fun chooseRepairedTarget(workFile: File): File {
        val parent = workFile.parentFile ?: File(".")
        val baseName = workFile.name.removeSuffix(".cronos-rar-packing")
            .removeSuffix(".CRONOS-RAR-PACKING")
        val direct = File(parent, if (baseName.endsWith(".rar", ignoreCase = true)) baseName else "$baseName.rar")
        if (!direct.exists()) return direct
        val stem = direct.name.removeSuffix(".rar").removeSuffix(".RAR")
        val first = File(parent, "$stem.recovered.rar")
        if (!first.exists()) return first
        for (i in 2..999) {
            val cand = File(parent, "$stem.recovered-$i.rar")
            if (!cand.exists()) return cand
        }
        return File(parent, "$stem.recovered-${System.currentTimeMillis()}.rar")
    }

    private data class VintRead(val value: Long, val bytesRead: Int)

    private fun readU32Le(raf: RandomAccessFile): Long {
        val b0 = raf.read()
        val b1 = raf.read()
        val b2 = raf.read()
        val b3 = raf.read()
        if ((b0 or b1 or b2 or b3) < 0) throw IOException("Unexpected EOF")
        return (b0.toLong() and 0xFFL) or
            ((b1.toLong() and 0xFFL) shl 8) or
            ((b2.toLong() and 0xFFL) shl 16) or
            ((b3.toLong() and 0xFFL) shl 24)
    }

    private fun readVintFromRaf(raf: RandomAccessFile, outBuf: ByteArray): VintRead? {
        var value = 0L
        var shift = 0
        var count = 0
        while (shift < 64 && count < outBuf.size) {
            val raw = raf.read()
            if (raw < 0) return null
            val b = raw and 0xFF
            outBuf[count] = b.toByte()
            count++
            value = value or ((b.toLong() and 0x7FL) shl shift)
            if ((b and 0x80) == 0) {
                return VintRead(value, count)
            }
            shift += 7
        }
        return null
    }

    private fun readVintSlice(buf: ByteArray, cursor: IntArray): Long? {
        var value = 0L
        var shift = 0
        while (cursor[0] < buf.size && shift < 64) {
            val b = buf[cursor[0]].toInt() and 0xFF
            cursor[0]++
            value = value or ((b.toLong() and 0x7FL) shl shift)
            if ((b and 0x80) == 0) return value
            shift += 7
        }
        return null
    }
}
