package com.cronosmanager.app.data.dmg

import android.os.StatFs
import com.cronosmanager.app.data.ArchiveConfig
import com.cronosmanager.app.data.CheckConfig
import com.cronosmanager.app.data.CheckData
import com.cronosmanager.app.data.EngineException
import com.cronosmanager.app.data.EntryData
import com.cronosmanager.app.data.ExtractConfig
import com.cronosmanager.app.data.ExtractSummary
import com.cronosmanager.app.data.ListData
import com.cronosmanager.app.data.NativeEvent
import com.cronosmanager.app.data.PlanData
import com.cronosmanager.app.data.TestSummary
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean

object IsoArchiveEngine {
    private val stopFlag = AtomicBoolean(false)
    private const val SECTOR_SIZE = 2048L
    private const val TRUNCATE_STEP_BYTES = 16L * 1024L * 1024L

    private data class IsoExtent(
        val offset: Long,
        val size: Long,
    )

    private data class IsoEntry(
        val path: String,
        val isDir: Boolean,
        val extents: List<IsoExtent>,
    ) {
        val totalSize: Long get() = extents.sumOf { it.size }
        val maxEnd: Long get() = extents.maxOfOrNull { it.offset + it.size } ?: 0L
    }

    private data class ParsedIso(
        val label: String,
        val entries: List<IsoEntry>,
    )

    fun isIso(path: String): Boolean = path.lowercase().endsWith(".iso")

    fun cancel() {
        stopFlag.set(true)
    }

    private inline fun <T> runIso(block: () -> T): T = try {
        block()
    } catch (e: EngineException) {
        throw e
    } catch (e: Throwable) {
        throw EngineException("ISO_ERROR", e.message ?: "Could not read this ISO image.")
    }

    private fun defaultOutput(archiveFile: File): File {
        val parent = archiveFile.parentFile ?: File("/storage/emulated/0/Download")
        val stem = archiveFile.nameWithoutExtension.ifBlank { "extracted_iso" }
        return File(parent, stem)
    }

    private fun freeSpaceFor(dir: File): Long {
        var cur: File? = dir
        while (cur != null && !cur.exists()) cur = cur.parentFile
        return runCatching { StatFs((cur ?: File("/storage/emulated/0")).absolutePath).availableBytes }
            .getOrDefault(0L)
    }

    private fun safeTarget(outDir: File, relPath: String): File? {
        val clean = relPath.trimStart('/')
        if (clean.isEmpty() || clean.split('/').any { it == ".." || it == "." || it.isEmpty() }) return null
        val target = File(outDir, clean)
        val outCanon = outDir.canonicalPath
        val targetCanon = target.canonicalPath
        if (targetCanon != outCanon && !targetCanon.startsWith(outCanon + File.separator)) return null
        return target
    }

    private fun uniqueBeside(file: File): File {
        val parent = file.parentFile ?: return file
        val name = file.name
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var n = 2
        while (true) {
            val cand = File(parent, "$stem ($n)$ext")
            if (!cand.exists()) return cand
            n++
        }
    }

    private fun le32(b: ByteArray, off: Int): Long =
        (b[off].toLong() and 0xFFL) or
            ((b[off + 1].toLong() and 0xFFL) shl 8) or
            ((b[off + 2].toLong() and 0xFFL) shl 16) or
            ((b[off + 3].toLong() and 0xFFL) shl 24)

    private fun isJolietEscape(sector: ByteArray): Boolean {
        return sector[88] == 0x25.toByte() && sector[89] == 0x2F.toByte() &&
            (sector[90] == 0x40.toByte() || sector[90] == 0x43.toByte() || sector[90] == 0x45.toByte())
    }

    private fun parseIso(file: File): ParsedIso {
        val fileLen = file.length()
        if (fileLen < 17L * SECTOR_SIZE) {
            throw EngineException("ISO_ERROR", "File is too small to be a valid ISO9660 image.")
        }
        RandomAccessFile(file, "r").use { raf ->
            val sec = ByteArray(SECTOR_SIZE.toInt())
            var pvdRootLba = -1L
            var pvdRootLen = 0L
            var jolietRootLba = -1L
            var jolietRootLen = 0L

            for (s in 16..64) {
                val pos = s * SECTOR_SIZE
                if (pos + SECTOR_SIZE > fileLen) break
                raf.seek(pos)
                raf.readFully(sec)
                if (sec[1] != 'C'.code.toByte() || sec[2] != 'D'.code.toByte() ||
                    sec[3] != '0'.code.toByte() || sec[4] != '0'.code.toByte() || sec[5] != '1'.code.toByte()
                ) {
                    continue
                }
                val type = sec[0].toInt() and 0xFF
                if (type == 255) break
                if (type == 1 && pvdRootLba < 0L) {
                    pvdRootLba = le32(sec, 156 + 2)
                    pvdRootLen = le32(sec, 156 + 10)
                } else if (type == 2 && isJolietEscape(sec) && jolietRootLba < 0L) {
                    jolietRootLba = le32(sec, 156 + 2)
                    jolietRootLen = le32(sec, 156 + 10)
                }
            }

            val useJoliet = jolietRootLba >= 0L && jolietRootLen > 0L
            val rootLba = if (useJoliet) jolietRootLba else pvdRootLba
            val rootLen = if (useJoliet) jolietRootLen else pvdRootLen
            if (rootLba < 0L || rootLen <= 0L) {
                throw EngineException("ISO_ERROR", "No ISO9660/Joliet filesystem found (pure UDF-only ISOs are not supported yet).")
            }

            val entries = ArrayList<IsoEntry>()
            val visitedDirs = HashSet<Long>()

            val chunkBuf = ByteArray(64 * 1024) // 32 ISO sectors (records never cross sector boundaries)

            fun walkDir(dirLba: Long, dirLen: Long, prefix: String, depth: Int) {
                if (depth > 64 || !visitedDirs.add(dirLba)) return
                val startPos = dirLba * SECTOR_SIZE
                if (startPos < 0L || startPos >= fileLen || dirLen <= 0L) return
                if (startPos + dirLen > fileLen) {
                    throw IllegalStateException("ISO directory '${prefix.ifEmpty { "/" }}' extends past end of image.")
                }

                // Coalesce multi-extent (>4 GiB) files in this directory
                val pendingExtents = LinkedHashMap<String, ArrayList<IsoExtent>>()
                val subDirs = ArrayList<Triple<Long, Long, String>>()

                var remaining = dirLen
                var chunkPos = startPos
                val sectorInt = SECTOR_SIZE.toInt()
                while (remaining > 0L) {
                    val toRead = minOf(remaining, chunkBuf.size.toLong()).toInt()
                    raf.seek(chunkPos)
                    raf.readFully(chunkBuf, 0, toRead)

                    var off = 0
                    while (off < toRead) {
                        val recLen = chunkBuf[off].toInt() and 0xFF
                        if (recLen == 0) {
                            val nextSec = ((off / sectorInt) + 1) * sectorInt
                            if (nextSec <= off) break
                            off = nextSec
                            continue
                        }
                        if (off + recLen > toRead || recLen < 34) break
                        val extentLba = le32(chunkBuf, off + 2)
                        val dataLen = le32(chunkBuf, off + 10)
                        val flags = chunkBuf[off + 25].toInt() and 0xFF
                        val nameLen = chunkBuf[off + 32].toInt() and 0xFF
                        if (nameLen > 0 && off + 33 + nameLen <= off + recLen) {
                            val isDot = nameLen == 1 && (chunkBuf[off + 33] == 0.toByte() || chunkBuf[off + 33] == 1.toByte())
                            if (!isDot) {
                                val rawName = if (useJoliet) {
                                    String(chunkBuf, off + 33, nameLen, StandardCharsets.UTF_16BE)
                                } else {
                                    String(chunkBuf, off + 33, nameLen, StandardCharsets.ISO_8859_1)
                                }
                                val cleanName = rawName.substringBefore(';').trimEnd('.')
                                if (cleanName.isNotEmpty()) {
                                    val fullPath = if (prefix.isEmpty()) cleanName else "$prefix/$cleanName"
                                    val isDir = (flags and 0x02) != 0
                                    if (isDir) {
                                        entries.add(IsoEntry(fullPath, true, emptyList()))
                                        subDirs.add(Triple(extentLba, dataLen, fullPath))
                                    } else {
                                        val list = pendingExtents.getOrPut(fullPath) { ArrayList(1) }
                                        list.add(IsoExtent(extentLba * SECTOR_SIZE, dataLen))
                                        val isMultiExtent = (flags and 0x80) != 0
                                        if (!isMultiExtent) {
                                            entries.add(IsoEntry(fullPath, false, list))
                                            pendingExtents.remove(fullPath)
                                        }
                                    }
                                }
                            }
                        }
                        off += recLen
                    }
                    chunkPos += toRead
                    remaining -= toRead
                }
                for ((fullPath, list) in pendingExtents) {
                    entries.add(IsoEntry(fullPath, false, list))
                }
                for ((subLba, subLen, subPath) in subDirs) {
                    walkDir(subLba, subLen, subPath, depth + 1)
                }
            }

            walkDir(rootLba, rootLen, "", 0)
            return ParsedIso(
                label = if (useJoliet) "ISO (Joliet)" else "ISO (ISO9660)",
                entries = entries,
            )
        }
    }

    fun check(config: CheckConfig): CheckData = runIso {
        val file = File(config.archive)
        if (!file.isFile) throw EngineException("NOT_FOUND", "ISO file not found: ${file.name}")
        val outDir = config.output?.takeIf { it.isNotBlank() }?.let(::File) ?: defaultOutput(file)
        val archiveSize = file.length()
        val parsed = parseIso(file)
        var totalBytes = 0L
        var largestEntry = 0L
        val existing = ArrayList<String>()
        val topSegments = HashSet<String>()
        for (e in parsed.entries) {
            val rel = e.path.trimStart('/')
            if (rel.isEmpty()) continue
            topSegments.add(rel.substringBefore('/'))
            if (!e.isDir) {
                val sz = e.totalSize
                totalBytes += sz
                if (sz > largestEntry) largestEntry = sz
                val dest = File(outDir, rel)
                if (dest.exists() && existing.size < 200) existing.add(rel)
            }
        }
        val inPlaceNeeds = minOf(totalBytes, maxOf(totalBytes - archiveSize, 0L) + largestEntry + TRUNCATE_STEP_BYTES)
        val needed = if (config.keepArchive) totalBytes else inPlaceNeeds
        val free = freeSpaceFor(outDir)
        val fits = free >= needed + config.keepFree
        val freeAfter = (free - totalBytes + if (config.keepArchive) 0L else archiveSize).coerceAtLeast(0L)
        CheckData(
            archive = file.absolutePath,
            displayName = file.name,
            format = parsed.label,
            archiveSize = archiveSize,
            entryCount = parsed.entries.size,
            uncompressedSize = totalBytes,
            totalSize = totalBytes,
            committedLen = 0L,
            encrypted = false,
            resuming = false,
            resumeKeepsArchive = false,
            orphan = false,
            output = outDir.absolutePath,
            existingFiles = existing,
            existingCount = existing.size,
            singleRoot = topSegments.size == 1,
            inPlaceRefusal = null,
            plan = PlanData(
                free = free,
                needed = needed,
                keepFree = config.keepFree,
                fits = fits,
                freeAfter = freeAfter,
                keepArchive = config.keepArchive,
                normalNeeds = totalBytes,
                inPlaceNeeds = inPlaceNeeds,
                either = true,
                reclaims = !config.keepArchive,
                solidBlockBound = false,
                archiveKeptWhole = false,
            ),
        )
    }

    fun list(config: ArchiveConfig): ListData = runIso {
        val file = File(config.archive)
        if (!file.isFile) throw EngineException("NOT_FOUND", "ISO file not found: ${file.name}")
        val parsed = parseIso(file)
        var totalBytes = 0L
        val maxEntries = 10_000
        val entries = ArrayList<EntryData>(minOf(parsed.entries.size, maxEntries))
        for (e in parsed.entries) {
            val sz = if (e.isDir) 0L else e.totalSize
            totalBytes += sz
            if (entries.size < maxEntries) {
                entries.add(
                    EntryData(
                        path = e.path.trimStart('/'),
                        size = sz,
                        kind = if (e.isDir) "dir" else "file",
                    ),
                )
            }
        }
        ListData(
            archive = file.absolutePath,
            displayName = file.name,
            format = parsed.label,
            archiveSize = file.length(),
            totalSize = totalBytes,
            entryCount = parsed.entries.size,
            encrypted = false,
            resuming = false,
            entries = entries,
            truncated = parsed.entries.size > maxEntries,
        )
    }

    fun test(config: ArchiveConfig, onEvent: (NativeEvent) -> Unit): TestSummary = runIso {
        stopFlag.set(false)
        val file = File(config.archive)
        if (!file.isFile) throw EngineException("NOT_FOUND", "ISO file not found: ${file.name}")
        val parsed = parseIso(file)
        val totalBytes = parsed.entries.filter { !it.isDir }.sumOf { it.totalSize }
        val fileLen = file.length()
        for (e in parsed.entries) {
            if (stopFlag.get()) throw EngineException("CANCELLED", "Verification cancelled.")
            if (!e.isDir) {
                for (ext in e.extents) {
                    if (ext.offset + ext.size > fileLen) {
                        throw EngineException("DAMAGED", "ISO image is truncated (entry '${e.path}' extends past EOF).")
                    }
                }
            }
        }
        onEvent(NativeEvent(type = "progress", done = totalBytes, total = totalBytes))
        TestSummary(entries = parsed.entries.size, bytes = totalBytes, archive = file.absolutePath)
    }

    fun extract(config: ExtractConfig, onEvent: (NativeEvent) -> Unit): ExtractSummary = runIso {
        stopFlag.set(false)
        val file = File(config.archive)
        if (!file.isFile) throw EngineException("NOT_FOUND", "ISO file not found: ${file.name}")
        val outDir = config.output?.takeIf { it.isNotBlank() }?.let(::File) ?: defaultOutput(file)
        val archiveLen = file.length()
        onEvent(NativeEvent(type = "phase", phase = "preparing", message = "Reading ISO9660/Joliet disc image…"))
        val parsed = parseIso(file)
        val filesOnly = parsed.entries.filter { !it.isDir }
        val dirsOnly = parsed.entries.filter { it.isDir }
        val totalBytes = filesOnly.sumOf { it.totalSize }
        val largestEntry = filesOnly.maxOfOrNull { it.totalSize } ?: 0L
        val inPlaceNeeds = minOf(totalBytes, maxOf(totalBytes - archiveLen, 0L) + largestEntry + TRUNCATE_STEP_BYTES)
        val needed = if (config.keepArchive) totalBytes else inPlaceNeeds
        val free = freeSpaceFor(outDir)
        if (free < needed + config.keepFree) {
            throw EngineException("NO_SPACE", "Not enough free space to extract this ISO safely.")
        }
        if (config.replace == "none") {
            if (filesOnly.any { File(outDir, it.path.trimStart('/')).exists() }) {
                throw EngineException("EXISTS", "Destination already contains files from this ISO.")
            }
        }

        outDir.mkdirs()
        for (d in dirsOnly) {
            safeTarget(outDir, d.path)?.mkdirs()
        }

        onEvent(
            NativeEvent(
                type = "phase",
                phase = "extracting",
                message = if (config.keepArchive) "Extracting ${parsed.label}…" else "Extracting ${parsed.label} in place…",
            ),
        )

        val orderedFiles = if (config.keepArchive) {
            filesOnly
        } else {
            filesOnly.sortedByDescending { it.maxEnd }
        }

        // Precompute suffix-max end offset of remaining files so tail truncation can NEVER cut an active extent
        val maxEndRemainingAfter = LongArray(orderedFiles.size)
        if (!config.keepArchive && orderedFiles.isNotEmpty()) {
            var runningMax = 0L
            for (i in orderedFiles.size - 1 downTo 0) {
                maxEndRemainingAfter[i] = runningMax
                if (orderedFiles[i].maxEnd > runningMax) {
                    runningMax = orderedFiles[i].maxEnd
                }
            }
        }

        val fallbackBuf = ByteArray(1024 * 1024)
        val transferChunk = 4L * 1024L * 1024L
        var doneBytes = 0L
        var committedBytes = 0L
        var extractedCount = 0
        var lastEmit = 0L

        fun emitProgress(current: String?) {
            val now = System.currentTimeMillis()
            if (now - lastEmit >= 90L || doneBytes >= totalBytes) {
                lastEmit = now
                onEvent(
                    NativeEvent(
                        type = "progress",
                        done = doneBytes,
                        total = totalBytes,
                        committed = committedBytes,
                        archiveSize = archiveLen,
                        current = current,
                    ),
                )
            }
        }

        val rafMode = if (config.keepArchive) "r" else "rw"
        var lastTruncated = archiveLen

        RandomAccessFile(file, rafMode).use { raf ->
            for (i in orderedFiles.indices) {
                val e = orderedFiles[i]
                if (stopFlag.get()) {
                    return@runIso ExtractSummary(
                        paused = true,
                        kept = config.keepArchive,
                        itemCount = extractedCount,
                        totalSize = totalBytes,
                        output = outDir.absolutePath,
                        archive = file.absolutePath,
                    )
                }
                val targetRaw = safeTarget(outDir, e.path) ?: continue
                val target = when {
                    !targetRaw.exists() -> targetRaw
                    config.replace == "skip" -> {
                        doneBytes += e.totalSize
                        emitProgress(e.path)
                        continue
                    }
                    config.replace == "both" -> uniqueBeside(targetRaw)
                    else -> targetRaw
                }
                target.parentFile?.mkdirs()
                val srcChannel = raf.channel
                FileOutputStream(target).use { fos ->
                    val dstChannel = fos.channel
                    for (ext in e.extents) {
                        var rem = ext.size
                        var pos = ext.offset
                        while (rem > 0L) {
                            if (stopFlag.get()) throw InterruptedException("Cancelled")
                            val chunk = minOf(transferChunk, rem)
                            val transferred = srcChannel.transferTo(pos, chunk, dstChannel)
                            if (transferred > 0L) {
                                pos += transferred
                                rem -= transferred
                                doneBytes += transferred
                                emitProgress(e.path)
                            } else {
                                val step = minOf(fallbackBuf.size.toLong(), rem).toInt()
                                raf.seek(pos)
                                val k = raf.read(fallbackBuf, 0, step)
                                if (k <= 0) throw EngineException("DAMAGED", "Unexpected EOF reading '${e.path}' from ISO.")
                                fos.write(fallbackBuf, 0, k)
                                pos += k
                                rem -= k
                                doneBytes += k
                                emitProgress(e.path)
                            }
                        }
                    }
                }
                extractedCount++
                if (!config.keepArchive) {
                    val safeLen = maxEndRemainingAfter[i].coerceAtMost(lastTruncated)
                    if (lastTruncated - safeLen >= TRUNCATE_STEP_BYTES) {
                        lastTruncated = safeLen
                        runCatching { raf.setLength(safeLen) }
                        committedBytes = (archiveLen - safeLen).coerceAtLeast(0L)
                        emitProgress(e.path)
                    }
                }
            }
            if (!config.keepArchive && lastTruncated > 0L) {
                runCatching { raf.setLength(0L) }
                committedBytes = archiveLen
            }
        }

        if (!config.keepArchive) {
            onEvent(NativeEvent(type = "phase", phase = "finishing", message = "Cleaning up emptied ISO…"))
            runCatching { file.delete() }
            committedBytes = archiveLen
        }

        onEvent(
            NativeEvent(
                type = "progress",
                done = totalBytes,
                total = totalBytes,
                committed = committedBytes,
                archiveSize = archiveLen,
            ),
        )

        ExtractSummary(
            paused = false,
            kept = config.keepArchive,
            itemCount = extractedCount,
            totalSize = totalBytes,
            output = outDir.absolutePath,
            archive = file.absolutePath,
        )
    }
}
