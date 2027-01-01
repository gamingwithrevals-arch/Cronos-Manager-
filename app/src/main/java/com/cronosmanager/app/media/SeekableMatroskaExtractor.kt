package com.cronosmanager.app.media

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.SeekPoint
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.mkv.MatroskaExtractor
import java.io.File
import java.io.RandomAccessFile

/**
 * Wraps Media3's [MatroskaExtractor] for local files.
 *
 * When Media3 emits a seekable [SeekMap], it is forwarded untouched with zero overhead.
 * When Media3 emits [SeekMap.Unseekable] (e.g. WEB-DL MKVs whose Cues element sits at the
 * end of the file without a primary SeekHead reference), this wrapper attempts a strictly
 * validated tail-Cues parse on ExoPlayer's background loader thread:
 *  - Parses Segment header, TimecodeScale, and Tracks (identifying the primary video track).
 *  - Scans the tail window for a complete, non-truncated Matroska Cues element (0x1C53BB6B).
 *  - Rejects unknown-size VINTs, truncated Cues, wrong-track cues, non-monotonic timestamps,
 *    out-of-range offsets, and unverified Cluster targets.
 *  - Verifies that sampled Cue byte offsets actually land on a Cluster header (0x1F43B675)
 *    whose Cluster Timecode (0xE7) is consistent with the Cue timestamp.
 *
 * If Cues are genuinely absent or invalid, this wrapper does NOT fabricate an approximate
 * seek map — it forwards Media3's [SeekMap.Unseekable] so the UI reports the limitation honestly.
 */
@OptIn(UnstableApi::class)
class SeekableMatroskaExtractor(
    private val delegate: MatroskaExtractor,
    private val localFile: File,
) : Extractor {

    override fun sniff(input: ExtractorInput): Boolean = delegate.sniff(input)

    override fun init(output: ExtractorOutput) {
        val interceptingOutput = object : ExtractorOutput {
            override fun track(id: Int, type: Int): TrackOutput = output.track(id, type)

            override fun endTracks() = output.endTracks()

            override fun seekMap(seekMap: SeekMap) {
                if (seekMap.isSeekable) {
                    output.seekMap(seekMap)
                    return
                }
                val durationUs = seekMap.durationUs
                val fallback = if (durationUs > 0L && durationUs != C.TIME_UNSET && localFile.isFile && localFile.canRead()) {
                    MatroskaFallbackIndex.buildSeekMap(localFile, durationUs)
                } else {
                    null
                }
                output.seekMap(fallback ?: seekMap)
            }
        }
        delegate.init(interceptingOutput)
    }

    override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int =
        delegate.read(input, seekPosition)

    override fun seek(position: Long, timeUs: Long) = delegate.seek(position, timeUs)

    override fun release() = delegate.release()
}

/**
 * Pure-Kotlin EBML / Matroska tail-Cues parser (zero extra dependencies).
 * All I/O executes on ExoPlayer's background loader thread, never on the Main thread.
 */
@OptIn(UnstableApi::class)
internal object MatroskaFallbackIndex {
    private const val ID_TIMECODE_SCALE = 0x2AD7B1L
    private const val ID_TRACK_ENTRY = 0xAEL
    private const val ID_TRACK_NUMBER = 0xD7L
    private const val ID_TRACK_TYPE = 0x83L
    private const val TRACK_TYPE_VIDEO = 1L

    private const val ID_CUE_POINT = 0xBBL
    private const val ID_CUE_TIME = 0xB3L
    private const val ID_CUE_TRACK_POSITIONS = 0xB7L
    private const val ID_CUE_TRACK = 0xF7L
    private const val ID_CUE_CLUSTER_POSITION = 0xF1L

    private const val DEFAULT_TIMECODE_SCALE_NS = 1_000_000L
    private const val HEADER_SCAN_BYTES = 256 * 1024
    private const val TAIL_CUES_SCAN_BYTES = 4 * 1024 * 1024
    private const val MAX_CUE_POINTS = 65_536

    data class HeaderMeta(
        val segmentDataStart: Long,
        val timecodeScaleNs: Long,
        val primaryVideoTrackNumber: Long?,
    )

    fun buildSeekMap(file: File, durationUs: Long): SeekMap? {
        if (durationUs <= 0L || !file.isFile || !file.canRead()) return null
        val fileLength = file.length()
        if (fileLength < 64L) return null

        return runCatching {
            val meta = readHeaderMeta(file, fileLength) ?: return null
            tryBuildTailCueSeekMap(file, fileLength, meta, durationUs)
        }.getOrNull()
    }

    internal fun readHeaderMeta(file: File, fileLength: Long): HeaderMeta? {
        val readLen = minOf(fileLength, HEADER_SCAN_BYTES.toLong()).toInt()
        val buf = ByteArray(readLen)
        RandomAccessFile(file, "r").use { raf ->
            raf.readFully(buf, 0, readLen)
        }

        val segIdx = findFourByteId(buf, 0, readLen, 0x18, 0x53, 0x80, 0x67)
        if (segIdx < 0) return null
        val segSizeVint = readEbmlVint(buf, segIdx + 4, readLen, maskLeadingBit = true, allowUnknownSize = true)
            ?: return null
        val segmentDataStart = (segIdx + 4 + segSizeVint.length).toLong()

        var timecodeScaleNs = DEFAULT_TIMECODE_SCALE_NS
        val infoIdx = findFourByteId(buf, segmentDataStart.toInt(), readLen, 0x15, 0x49, 0xA9, 0x66)
        if (infoIdx >= 0) {
            val infoSize = readEbmlVint(buf, infoIdx + 4, readLen, maskLeadingBit = true, allowUnknownSize = false)
            if (infoSize != null && infoSize.value > 0L) {
                val infoStart = infoIdx + 4 + infoSize.length
                val infoEnd = minOf(readLen.toLong(), infoStart.toLong() + infoSize.value).toInt()
                var pos = infoStart
                while (pos < infoEnd) {
                    val id = readEbmlVint(buf, pos, infoEnd, maskLeadingBit = false, allowUnknownSize = false) ?: break
                    val sz = readEbmlVint(buf, pos + id.length, infoEnd, maskLeadingBit = true, allowUnknownSize = false) ?: break
                    val dataStart = pos + id.length + sz.length
                    val dataEnd = (dataStart.toLong() + sz.value).toInt()
                    if (sz.value < 0L || dataEnd > infoEnd) break
                    if (id.value == ID_TIMECODE_SCALE && sz.value in 1L..8L) {
                        val parsed = readUnsignedBigEndian(buf, dataStart, sz.value.toInt())
                        if (parsed > 0L) timecodeScaleNs = parsed
                        break
                    }
                    pos = dataEnd
                }
            }
        }

        // Parse Tracks (0x1654AE6B) to identify the primary video track number
        var videoTrackNumber: Long? = null
        val tracksIdx = findFourByteId(buf, segmentDataStart.toInt(), readLen, 0x16, 0x54, 0xAE, 0x6B)
        if (tracksIdx >= 0) {
            val tracksSize = readEbmlVint(buf, tracksIdx + 4, readLen, maskLeadingBit = true, allowUnknownSize = false)
            if (tracksSize != null && tracksSize.value > 0L) {
                val tStart = tracksIdx + 4 + tracksSize.length
                val tEnd = minOf(readLen.toLong(), tStart.toLong() + tracksSize.value).toInt()
                var pos = tStart
                while (pos < tEnd && videoTrackNumber == null) {
                    val id = readEbmlVint(buf, pos, tEnd, maskLeadingBit = false, allowUnknownSize = false) ?: break
                    val sz = readEbmlVint(buf, pos + id.length, tEnd, maskLeadingBit = true, allowUnknownSize = false) ?: break
                    val dStart = pos + id.length + sz.length
                    val dEnd = (dStart.toLong() + sz.value).toInt()
                    if (sz.value < 0L || dEnd > tEnd) break
                    if (id.value == ID_TRACK_ENTRY) {
                        videoTrackNumber = parseVideoTrackNumber(buf, dStart, dEnd)
                    }
                    pos = dEnd
                }
            }
        }

        return HeaderMeta(
            segmentDataStart = segmentDataStart,
            timecodeScaleNs = timecodeScaleNs,
            primaryVideoTrackNumber = videoTrackNumber,
        )
    }

    private fun parseVideoTrackNumber(buf: ByteArray, start: Int, end: Int): Long? {
        var trackNum = -1L
        var trackType = -1L
        var pos = start
        while (pos < end) {
            val id = readEbmlVint(buf, pos, end, maskLeadingBit = false, allowUnknownSize = false) ?: break
            val sz = readEbmlVint(buf, pos + id.length, end, maskLeadingBit = true, allowUnknownSize = false) ?: break
            val dStart = pos + id.length + sz.length
            val dEnd = (dStart.toLong() + sz.value).toInt()
            if (sz.value < 0L || dEnd > end) break
            when (id.value) {
                ID_TRACK_NUMBER -> if (sz.value in 1L..8L) trackNum = readUnsignedBigEndian(buf, dStart, sz.value.toInt())
                ID_TRACK_TYPE -> if (sz.value in 1L..8L) trackType = readUnsignedBigEndian(buf, dStart, sz.value.toInt())
            }
            pos = dEnd
        }
        return if (trackType == TRACK_TYPE_VIDEO && trackNum > 0L) trackNum else null
    }

    internal fun tryBuildTailCueSeekMap(
        file: File,
        fileLength: Long,
        meta: HeaderMeta,
        durationUs: Long,
    ): SeekMap? {
        val tailStart = (fileLength - TAIL_CUES_SCAN_BYTES).coerceAtLeast(meta.segmentDataStart)
        val tailLen = (fileLength - tailStart).toInt()
        if (tailLen < 16) return null

        val buf = ByteArray(tailLen)
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(tailStart)
            raf.readFully(buf, 0, tailLen)
        }

        // Collect all candidate Cues (0x1C53BB6B) positions in the tail, testing from last to first
        val candidates = ArrayList<Int>()
        var cursor = 0
        while (cursor <= tailLen - 4) {
            val found = findFourByteId(buf, cursor, tailLen, 0x1C, 0x53, 0xBB, 0x6B)
            if (found < 0) break
            candidates.add(found)
            cursor = found + 4
        }
        if (candidates.isEmpty()) return null

        for (cuesIdx in candidates.asReversed()) {
            val map = parseValidatedCuesElement(file, fileLength, buf, tailLen, cuesIdx, meta, durationUs)
            if (map != null) return map
        }
        return null
    }

    private fun parseValidatedCuesElement(
        file: File,
        fileLength: Long,
        buf: ByteArray,
        tailLen: Int,
        cuesIdx: Int,
        meta: HeaderMeta,
        durationUs: Long,
    ): SeekMap? {
        val cuesSize = readEbmlVint(buf, cuesIdx + 4, tailLen, maskLeadingBit = true, allowUnknownSize = false)
            ?: return null
        val cuesStart = cuesIdx + 4 + cuesSize.length
        val cuesEndLong = cuesStart.toLong() + cuesSize.value
        // Reject truncated or incomplete Cues elements — never emit a partial index silently
        if (cuesSize.value <= 0L || cuesEndLong > tailLen.toLong()) return null
        val cuesEnd = cuesEndLong.toInt()

        val timesList = ArrayList<Long>()
        val offsetsList = ArrayList<Long>()
        var lastTimeUs = -1L
        var lastOffset = -1L
        var pos = cuesStart

        while (pos < cuesEnd) {
            val id = readEbmlVint(buf, pos, cuesEnd, maskLeadingBit = false, allowUnknownSize = false) ?: return null
            val sz = readEbmlVint(buf, pos + id.length, cuesEnd, maskLeadingBit = true, allowUnknownSize = false) ?: return null
            val dataStart = pos + id.length + sz.length
            val dataEndLong = dataStart.toLong() + sz.value
            if (sz.value < 0L || dataEndLong > cuesEnd.toLong()) return null
            val dataEnd = dataEndLong.toInt()

            if (id.value == ID_CUE_POINT) {
                val parsed = parseCuePoint(buf, dataStart, dataEnd, meta, fileLength, durationUs)
                if (parsed != null) {
                    val (timeUs, bytePos) = parsed
                    // Enforce strictly increasing timestamps and non-decreasing file offsets
                    if (timeUs > lastTimeUs && bytePos >= lastOffset) {
                        timesList.add(timeUs)
                        offsetsList.add(bytePos)
                        lastTimeUs = timeUs
                        lastOffset = bytePos
                        if (timesList.size >= MAX_CUE_POINTS) break
                    }
                }
            }
            pos = dataEnd
        }

        if (timesList.size < 2) return null

        // Verify first, middle, and last Cue points actually land on validated Cluster headers
        // whose Cluster Timecode is consistent with the Cue timestamp
        val sampleIndices = intArrayOf(0, timesList.size / 2, timesList.lastIndex)
        for (idx in sampleIndices) {
            if (!verifyClusterAt(file, offsetsList[idx], timesList[idx], meta.timecodeScaleNs)) {
                return null
            }
        }

        return MatroskaCueSeekMap(
            timesUs = timesList.toLongArray(),
            offsets = offsetsList.toLongArray(),
            durationUs = durationUs,
        )
    }

    private fun parseCuePoint(
        buf: ByteArray,
        start: Int,
        end: Int,
        meta: HeaderMeta,
        fileLength: Long,
        durationUs: Long,
    ): Pair<Long, Long>? {
        var cueTimeTicks = -1L
        var matchedClusterRelPos = -1L
        var fallbackClusterRelPos = -1L
        var pos = start
        while (pos < end) {
            val id = readEbmlVint(buf, pos, end, maskLeadingBit = false, allowUnknownSize = false) ?: return null
            val sz = readEbmlVint(buf, pos + id.length, end, maskLeadingBit = true, allowUnknownSize = false) ?: return null
            val dStart = pos + id.length + sz.length
            val dEndLong = dStart.toLong() + sz.value
            if (sz.value < 0L || dEndLong > end.toLong()) return null
            val dEnd = dEndLong.toInt()

            when (id.value) {
                ID_CUE_TIME -> if (sz.value in 1L..8L) {
                    cueTimeTicks = readUnsignedBigEndian(buf, dStart, sz.value.toInt())
                }
                ID_CUE_TRACK_POSITIONS -> {
                    val tp = parseCueTrackPosition(buf, dStart, dEnd)
                    if (tp != null) {
                        val (trackNum, relPos) = tp
                        if (fallbackClusterRelPos < 0L) fallbackClusterRelPos = relPos
                        if (meta.primaryVideoTrackNumber != null && trackNum == meta.primaryVideoTrackNumber && matchedClusterRelPos < 0L) {
                            matchedClusterRelPos = relPos
                        }
                    }
                }
            }
            pos = dEnd
        }

        val chosenRelPos = if (meta.primaryVideoTrackNumber != null) {
            matchedClusterRelPos
        } else {
            fallbackClusterRelPos
        }
        if (cueTimeTicks < 0L || chosenRelPos < 0L) return null

        val absPos = meta.segmentDataStart + chosenRelPos
        if (absPos < meta.segmentDataStart || absPos >= fileLength - 8L) return null
        val timeUs = ticksToUs(cueTimeTicks, meta.timecodeScaleNs)
        if (timeUs < 0L || timeUs > durationUs + 5_000_000L) return null
        return timeUs to absPos
    }

    private fun parseCueTrackPosition(buf: ByteArray, start: Int, end: Int): Pair<Long, Long>? {
        var trackNum = -1L
        var clusterPos = -1L
        var pos = start
        while (pos < end) {
            val id = readEbmlVint(buf, pos, end, maskLeadingBit = false, allowUnknownSize = false) ?: return null
            val sz = readEbmlVint(buf, pos + id.length, end, maskLeadingBit = true, allowUnknownSize = false) ?: return null
            val dStart = pos + id.length + sz.length
            val dEndLong = dStart.toLong() + sz.value
            if (sz.value < 0L || dEndLong > end.toLong()) return null
            val dEnd = dEndLong.toInt()
            when (id.value) {
                ID_CUE_TRACK -> if (sz.value in 1L..8L) trackNum = readUnsignedBigEndian(buf, dStart, sz.value.toInt())
                ID_CUE_CLUSTER_POSITION -> if (sz.value in 1L..8L) clusterPos = readUnsignedBigEndian(buf, dStart, sz.value.toInt())
            }
            pos = dEnd
        }
        return if (clusterPos >= 0L) (trackNum to clusterPos) else null
    }

    /**
     * Verifies that [offset] points to an actual Matroska Cluster header (0x1F43B675) and that,
     * if a Cluster Timecode (0xE7) immediately follows, its timestamp is <= [expectedCueTimeUs] + 1s.
     */
    internal fun verifyClusterAt(
        file: File,
        offset: Long,
        expectedCueTimeUs: Long,
        timecodeScaleNs: Long,
    ): Boolean {
        if (offset < 0L) return false
        return runCatching {
            val hdr = ByteArray(32)
            val bytesRead: Int
            RandomAccessFile(file, "r").use { raf ->
                val len = raf.length()
                if (offset + 8L > len) return false
                raf.seek(offset)
                bytesRead = raf.read(hdr, 0, minOf(hdr.size.toLong(), len - offset).toInt())
            }
            if (bytesRead < 8) return false
            if ((hdr[0].toInt() and 0xFF) != 0x1F ||
                (hdr[1].toInt() and 0xFF) != 0x43 ||
                (hdr[2].toInt() and 0xFF) != 0xB6 ||
                (hdr[3].toInt() and 0xFF) != 0x75
            ) {
                return false
            }
            val clusterSize = readEbmlVint(hdr, 4, bytesRead, maskLeadingBit = true, allowUnknownSize = true)
                ?: return false
            val childPos = 4 + clusterSize.length
            if (childPos + 3 <= bytesRead && (hdr[childPos].toInt() and 0xFF) == 0xE7) {
                val tcSize = readEbmlVint(hdr, childPos + 1, bytesRead, maskLeadingBit = true, allowUnknownSize = false)
                    ?: return false
                if (tcSize.value !in 1L..8L || childPos + 1 + tcSize.length + tcSize.value.toInt() > bytesRead) {
                    return false
                }
                val clusterTicks = readUnsignedBigEndian(hdr, childPos + 1 + tcSize.length, tcSize.value.toInt())
                val clusterTimeUs = ticksToUs(clusterTicks, timecodeScaleNs)
                // Cluster timecode must not jump far ahead of the cue's timestamp
                if (clusterTimeUs > expectedCueTimeUs + 1_000_000L) return false
            }
            true
        }.getOrDefault(false)
    }

    internal fun ticksToUs(ticks: Long, timecodeScaleNs: Long): Long {
        if (ticks <= 0L || timecodeScaleNs <= 0L) return 0L
        return (ticks / 1000L) * timecodeScaleNs + ((ticks % 1000L) * timecodeScaleNs) / 1000L
    }

    private data class EbmlVint(val value: Long, val length: Int)

    private fun readEbmlVint(
        buf: ByteArray,
        offset: Int,
        limit: Int,
        maskLeadingBit: Boolean,
        allowUnknownSize: Boolean,
    ): EbmlVint? {
        if (offset < 0 || offset >= limit) return null
        val first = buf[offset].toInt() and 0xFF
        if (first == 0) return null
        var mask = 0x80
        var len = 1
        while (len <= 8 && (first and mask) == 0) {
            mask = mask ushr 1
            len++
        }
        if (len > 8 || offset + len > limit) return null
        var value = if (maskLeadingBit) (first and (mask - 1)).toLong() else first.toLong()
        for (i in 1 until len) {
            value = (value shl 8) or (buf[offset + i].toInt() and 0xFF).toLong()
        }
        if (maskLeadingBit && !allowUnknownSize) {
            val allOnes = (1L shl (7 * len)) - 1L
            if (value == allOnes) return null
        }
        return EbmlVint(value, len)
    }

    private fun readUnsignedBigEndian(buf: ByteArray, offset: Int, len: Int): Long {
        var v = 0L
        for (i in 0 until len) {
            v = (v shl 8) or (buf[offset + i].toInt() and 0xFF).toLong()
        }
        return v
    }

    private fun findFourByteId(
        buf: ByteArray,
        start: Int,
        end: Int,
        b0: Int,
        b1: Int,
        b2: Int,
        b3: Int,
    ): Int {
        val last = minOf(end, buf.size) - 4
        var i = start.coerceAtLeast(0)
        while (i <= last) {
            if ((buf[i].toInt() and 0xFF) == b0 &&
                (buf[i + 1].toInt() and 0xFF) == b1 &&
                (buf[i + 2].toInt() and 0xFF) == b2 &&
                (buf[i + 3].toInt() and 0xFF) == b3
            ) {
                return i
            }
            i++
        }
        return -1
    }

    private class MatroskaCueSeekMap(
        private val timesUs: LongArray,
        private val offsets: LongArray,
        private val durationUs: Long,
    ) : SeekMap {
        override fun isSeekable(): Boolean = true

        override fun getDurationUs(): Long = durationUs

        override fun getSeekPoints(timeUs: Long): SeekMap.SeekPoints {
            val target = timeUs.coerceIn(0L, durationUs)
            var lo = 0
            var hi = timesUs.lastIndex
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                if (timesUs[mid] <= target) lo = mid + 1 else hi = mid - 1
            }
            val idx = hi.coerceIn(0, timesUs.lastIndex)
            val first = SeekPoint(timesUs[idx], offsets[idx])
            return if (first.timeUs == target || idx >= timesUs.lastIndex) {
                SeekMap.SeekPoints(first)
            } else {
                SeekMap.SeekPoints(first, SeekPoint(timesUs[idx + 1], offsets[idx + 1]))
            }
        }
    }
}
