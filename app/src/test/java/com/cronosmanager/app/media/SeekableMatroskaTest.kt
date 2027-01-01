package com.cronosmanager.app.media

import java.io.ByteArrayOutputStream
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SeekableMatroskaTest {

    private fun writeVintSize(out: ByteArrayOutputStream, size: Int) {
        when {
            size < 0x7F -> out.write(0x80 or size)
            size < 0x3FFF -> {
                out.write(0x40 or (size ushr 8))
                out.write(size and 0xFF)
            }
            else -> {
                out.write(0x20 or (size ushr 16))
                out.write((size ushr 8) and 0xFF)
                out.write(size and 0xFF)
            }
        }
    }

    private fun writeUInt(out: ByteArrayOutputStream, value: Long) {
        val bytes = mutableListOf<Int>()
        var v = value
        do {
            bytes.add((v and 0xFF).toInt())
            v = v ushr 8
        } while (v > 0L)
        for (i in bytes.lastIndex downTo 0) out.write(bytes[i])
    }

    private fun uintLen(value: Long): Int {
        var v = value
        var n = 0
        do {
            n++
            v = v ushr 8
        } while (v > 0L)
        return n
    }

    private fun writeCluster(out: ByteArrayOutputStream, timecodeMs: Long, payloadBytes: Int = 64) {
        val tcLen = uintLen(timecodeMs)
        val clusterBodySize = 1 + 1 + tcLen + payloadBytes
        out.write(byteArrayOf(0x1F, 0x43, 0xB6.toByte(), 0x75))
        writeVintSize(out, clusterBodySize)
        out.write(0xE7)
        writeVintSize(out, tcLen)
        writeUInt(out, timecodeMs)
        out.write(ByteArray(payloadBytes) { 0x55 })
    }

    private fun writeTrackEntry(trackNumber: Long, trackType: Long): ByteArray {
        val body = ByteArrayOutputStream()
        body.write(0xD7)
        writeVintSize(body, uintLen(trackNumber))
        writeUInt(body, trackNumber)
        body.write(0x83)
        writeVintSize(body, uintLen(trackType))
        writeUInt(body, trackType)
        val entry = ByteArrayOutputStream()
        entry.write(0xAE)
        writeVintSize(entry, body.size())
        entry.write(body.toByteArray())
        return entry.toByteArray()
    }

    private fun writeHeaderAndSegment(out: ByteArrayOutputStream, includeTracks: Boolean = true): Int {
        out.write(byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte(), 0x80.toByte()))
        out.write(byteArrayOf(0x18, 0x53, 0x80.toByte(), 0x67))
        out.write(byteArrayOf(0x01, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte()))
        val segDataStart = out.size()

        val scale = 1_000_000L
        val scaleLen = uintLen(scale)
        val infoBodySize = 3 + 1 + scaleLen
        out.write(byteArrayOf(0x15, 0x49, 0xA9.toByte(), 0x66))
        writeVintSize(out, infoBodySize)
        out.write(byteArrayOf(0x2A, 0xD7.toByte(), 0xB1.toByte()))
        writeVintSize(out, scaleLen)
        writeUInt(out, scale)

        if (includeTracks) {
            val tracksBody = ByteArrayOutputStream().apply {
                // Track 1 = Audio (type 2), Track 2 = Video (type 1)
                write(writeTrackEntry(1L, 2L))
                write(writeTrackEntry(2L, 1L))
            }.toByteArray()
            out.write(byteArrayOf(0x16, 0x54, 0xAE.toByte(), 0x6B))
            writeVintSize(out, tracksBody.size)
            out.write(tracksBody)
        }

        return segDataStart
    }

    private fun buildCuePoint(timeMs: Long, trackPositions: List<Pair<Long, Long>>): ByteArray {
        val body = ByteArrayOutputStream()
        body.write(0xB3)
        writeVintSize(body, uintLen(timeMs))
        writeUInt(body, timeMs)
        for ((trackNum, relOffset) in trackPositions) {
            val tp = ByteArrayOutputStream()
            tp.write(0xF7)
            writeVintSize(tp, uintLen(trackNum))
            writeUInt(tp, trackNum)
            tp.write(0xF1)
            writeVintSize(tp, uintLen(relOffset))
            writeUInt(tp, relOffset)
            body.write(0xB7)
            writeVintSize(body, tp.size())
            body.write(tp.toByteArray())
        }
        val cp = ByteArrayOutputStream()
        cp.write(0xBB)
        writeVintSize(cp, body.size())
        cp.write(body.toByteArray())
        return cp.toByteArray()
    }

    @Test
    fun tailCues_selectsVideoTrackAndResolvesExactBoundaries() {
        val out = ByteArrayOutputStream()
        val segStart = writeHeaderAndSegment(out, includeTracks = true)

        val videoClusters = mutableListOf<Pair<Long, Long>>()
        for (i in 0 until 5) {
            val timeMs = i * 10_000L
            val offset = out.size().toLong()
            videoClusters.add(timeMs to offset)
            writeCluster(out, timeMs, payloadBytes = 128)
        }

        // Append Cues with BOTH audio track (1, bogus offset 0) and video track (2, real offset)
        val cuesBody = ByteArrayOutputStream()
        for ((timeMs, absOffset) in videoClusters) {
            val relOffset = absOffset - segStart
            cuesBody.write(buildCuePoint(timeMs, listOf(1L to 0L, 2L to relOffset)))
        }
        val cuesBytes = cuesBody.toByteArray()
        out.write(byteArrayOf(0x1C, 0x53, 0xBB.toByte(), 0x6B))
        writeVintSize(out, cuesBytes.size)
        out.write(cuesBytes)

        val tmp = File.createTempFile("cronos_tail_cues_", ".mkv")
        try {
            tmp.writeBytes(out.toByteArray())
            val seekMap = MatroskaFallbackIndex.buildSeekMap(tmp, durationUs = 50_000_000L)
            assertNotNull(seekMap)
            assertTrue(seekMap!!.isSeekable)
            // Start boundary
            assertEquals(videoClusters[0].second, seekMap.getSeekPoints(0L).first.position)
            // Middle lookup
            val mid = seekMap.getSeekPoints(25_000_000L)
            assertEquals(20_000_000L, mid.first.timeUs)
            assertEquals(videoClusters[2].second, mid.first.position)
            // Exact duration boundary
            val end = seekMap.getSeekPoints(50_000_000L)
            assertEquals(40_000_000L, end.first.timeUs)
            assertEquals(videoClusters[4].second, end.first.position)
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun missingCues_returnsNullInsteadOfUnsafeApproximation() {
        val out = ByteArrayOutputStream()
        writeHeaderAndSegment(out, includeTracks = true)
        for (i in 0 until 10) {
            writeCluster(out, i * 5_000L, payloadBytes = 512)
        }

        val tmp = File.createTempFile("cronos_no_cues_", ".mkv")
        try {
            tmp.writeBytes(out.toByteArray())
            assertNull(MatroskaFallbackIndex.buildSeekMap(tmp, durationUs = 50_000_000L))
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun truncatedCues_rejectedCleanly() {
        val out = ByteArrayOutputStream()
        val segStart = writeHeaderAndSegment(out, includeTracks = true)
        val c0 = out.size().toLong()
        writeCluster(out, 0L, payloadBytes = 64)
        val c1 = out.size().toLong()
        writeCluster(out, 10_000L, payloadBytes = 64)

        val cuesBody = ByteArrayOutputStream().apply {
            write(buildCuePoint(0L, listOf(2L to (c0 - segStart))))
            write(buildCuePoint(10_000L, listOf(2L to (c1 - segStart))))
        }.toByteArray()

        // Claim Cues is 500 bytes longer than actual EOF
        out.write(byteArrayOf(0x1C, 0x53, 0xBB.toByte(), 0x6B))
        writeVintSize(out, cuesBody.size + 500)
        out.write(cuesBody)

        val tmp = File.createTempFile("cronos_trunc_cues_", ".mkv")
        try {
            tmp.writeBytes(out.toByteArray())
            assertNull(MatroskaFallbackIndex.buildSeekMap(tmp, durationUs = 20_000_000L))
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun invalidClusterOffsets_rejectedCleanly() {
        val out = ByteArrayOutputStream()
        writeHeaderAndSegment(out, includeTracks = true)
        writeCluster(out, 0L, payloadBytes = 128)
        writeCluster(out, 10_000L, payloadBytes = 128)

        // Point Cues to arbitrary non-Cluster bytes (+5 bytes off)
        val cuesBody = ByteArrayOutputStream().apply {
            write(buildCuePoint(0L, listOf(2L to 5L)))
            write(buildCuePoint(10_000L, listOf(2L to 25L)))
        }.toByteArray()
        out.write(byteArrayOf(0x1C, 0x53, 0xBB.toByte(), 0x6B))
        writeVintSize(out, cuesBody.size)
        out.write(cuesBody)

        val tmp = File.createTempFile("cronos_bad_offsets_", ".mkv")
        try {
            tmp.writeBytes(out.toByteArray())
            assertNull(MatroskaFallbackIndex.buildSeekMap(tmp, durationUs = 20_000_000L))
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun corruptFile_returnsNullGracefully() {
        val tmp = File.createTempFile("cronos_corrupt_", ".mkv")
        try {
            tmp.writeBytes(ByteArray(256) { 0x00 })
            assertNull(MatroskaFallbackIndex.buildSeekMap(tmp, durationUs = 60_000_000L))
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun subtitleSanitizer_stripsMarkupWhilePreservingLegitimateDialogue() {
        assertEquals(
            "[Joe] And by then, it was too late.",
            PlaybackEngine.sanitizeEmbeddedCueText("""[Joe] <span style="style2">And by then, it was too late.</span>"""),
        )
        assertEquals(
            "Line 1\nLine 2",
            PlaybackEngine.sanitizeEmbeddedCueText("<i>Line 1</i><br/><b>Line 2</b>"),
        )
        assertEquals(
            "x < y and y > z <3 {note}",
            PlaybackEngine.sanitizeEmbeddedCueText("x < y and y > z <3 {note}"),
        )
        assertEquals(
            "Clean ASS line",
            PlaybackEngine.sanitizeEmbeddedCueText("""{\an8\pos(100,200)}Clean ASS line"""),
        )
        assertEquals(
            """A & B "quoted" 'single' <tag>""",
            PlaybackEngine.sanitizeEmbeddedCueText("A &amp; B &quot;quoted&quot; &#39;single&#39; &lt;tag&gt;"),
        )
    }
}
