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
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

object DmgArchiveEngine {
    private val stopFlag = AtomicBoolean(false)
    private const val TRUNCATE_STEP_BYTES = 16L * 1024L * 1024L
    private const val MAX_OPEN_OUTPUTS = 32
    private const val MAX_BATCH_RAM_BYTES = 64L * 1024L * 1024L

    private data class ChunkWrite(
        val target: File,
        val fileOff: Long,
        val inChunkOff: Long,
        val length: Long,
        val displayPath: String,
    )

    private class OutputRafCache(private val maxOpen: Int = MAX_OPEN_OUTPUTS) : Closeable {
        private val map = object : LinkedHashMap<String, RandomAccessFile>(maxOpen + 4, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, RandomAccessFile>): Boolean {
                if (size > maxOpen) {
                    runCatching { eldest.value.close() }
                    return true
                }
                return false
            }
        }

        fun get(file: File): RandomAccessFile {
            val key = file.absolutePath
            map[key]?.let { return it }
            file.parentFile?.mkdirs()
            val raf = RandomAccessFile(file, "rw")
            map[key] = raf
            return raf
        }

        override fun close() {
            for (raf in map.values) {
                runCatching { raf.close() }
            }
            map.clear()
        }
    }

    fun isDmg(path: String): Boolean = path.lowercase().endsWith(".dmg")

    private inline fun <T> runDmg(block: () -> T): T = try {
        block()
    } catch (e: EngineException) {
        throw e
    } catch (e: Throwable) {
        val root = if (e is ExecutionException) e.cause ?: e else e
        if (root is EngineException) throw root
        throw EngineException("DMG_ERROR", root.message ?: "Could not read this macOS DMG image.")
    }

    fun cancel() {
        stopFlag.set(true)
    }

    private fun defaultOutput(archiveFile: File): File {
        val parent = archiveFile.parentFile ?: File("/storage/emulated/0/Download")
        val stem = archiveFile.nameWithoutExtension.ifBlank { "extracted_dmg" }
        return File(parent, stem)
    }

    private fun collectAllItems(fs: ImageFs): List<ImageFs.Item> {
        val rootItems = runCatching { fs.itemsUnder("") }.getOrDefault(emptyList())
        if (rootItems.isNotEmpty()) return rootItems
        val bundles = runCatching { fs.bundles() }.getOrDefault(emptyList())
        if (bundles.isEmpty()) return emptyList()
        val out = ArrayList<ImageFs.Item>()
        for (b in bundles) {
            val bName = b.trim('/')
            out.add(
                ImageFs.Item(
                    path = bName,
                    isDir = true,
                    isSymlink = false,
                    size = 0L,
                    packed = false,
                    compressionType = 0,
                    ref = Unit,
                ),
            )
            for (child in fs.itemsUnder(b)) {
                out.add(
                    ImageFs.Item(
                        path = "$bName/${child.path.trimStart('/')}",
                        isDir = child.isDir,
                        isSymlink = child.isSymlink,
                        size = child.size,
                        packed = child.packed,
                        compressionType = child.compressionType,
                        ref = child.ref,
                        linkTarget = child.linkTarget,
                        aliasOf = child.aliasOf?.let { "$bName/${it.trimStart('/')}" },
                    ),
                )
            }
        }
        return out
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

    private fun freeSpaceFor(dir: File): Long {
        var cur: File? = dir
        while (cur != null && !cur.exists()) cur = cur.parentFile
        return runCatching { StatFs((cur ?: File("/storage/emulated/0")).absolutePath).availableBytes }
            .getOrDefault(0L)
    }

    fun check(config: CheckConfig): CheckData = runDmg {
        val file = File(config.archive)
        if (!file.isFile) throw EngineException("NOT_FOUND", "DMG file not found: ${file.name}")
        val outDir = config.output?.takeIf { it.isNotBlank() }?.let(::File) ?: defaultOutput(file)
        val archiveSize = file.length()
        return@runDmg DmgImage(file).use { dmg ->
            val part = dmg.mainPartition()
            val fs = ImageFs.open { pos, buf, off, len -> dmg.read(part, pos, buf, off, len) }
            val items = collectAllItems(fs)
            var totalBytes = 0L
            var packedBytes = 0L
            val existing = ArrayList<String>()
            val topSegments = HashSet<String>()
            for (item in items) {
                val rel = item.path.trimStart('/')
                if (rel.isEmpty()) continue
                topSegments.add(rel.substringBefore('/'))
                if (!item.isDir && !item.isSymlink) {
                    val sz = item.size.coerceAtLeast(0L)
                    totalBytes += sz
                    if (item.packed) packedBytes += sz
                }
                val dest = File(outDir, rel)
                if (!item.isDir && dest.exists() && existing.size < 200) {
                    existing.add(rel)
                }
            }
            val free = freeSpaceFor(outDir)
            val maxChunkOut = part.chunks.maxOfOrNull { it.sectors * DmgImage.SECTOR } ?: (4L * 1024L * 1024L)
            val inPlaceNeeds = minOf(
                totalBytes,
                maxOf(totalBytes - archiveSize, 0L) + packedBytes + maxChunkOut + TRUNCATE_STEP_BYTES,
            )
            val needed = if (config.keepArchive) totalBytes else inPlaceNeeds
            val fits = free >= needed + config.keepFree
            val freeAfter = (free - totalBytes + if (config.keepArchive) 0L else archiveSize).coerceAtLeast(0L)
            CheckData(
                archive = file.absolutePath,
                displayName = file.name,
                format = "dmg (${fs.kind})",
                archiveSize = archiveSize,
                entryCount = items.size,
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
    }

    fun list(config: ArchiveConfig): ListData = runDmg {
        val file = File(config.archive)
        if (!file.isFile) throw EngineException("NOT_FOUND", "DMG file not found: ${file.name}")
        return@runDmg DmgImage(file).use { dmg ->
            val part = dmg.mainPartition()
            val fs = ImageFs.open { pos, buf, off, len -> dmg.read(part, pos, buf, off, len) }
            val items = collectAllItems(fs)
            var totalBytes = 0L
            val maxEntries = 10_000
            val entries = ArrayList<EntryData>(minOf(items.size, maxEntries))
            for (item in items) {
                if (!item.isDir && !item.isSymlink) totalBytes += item.size.coerceAtLeast(0L)
                if (entries.size < maxEntries) {
                    entries.add(
                        EntryData(
                            path = item.path.trimStart('/'),
                            size = if (item.isDir) 0L else item.size.coerceAtLeast(0L),
                            kind = when {
                                item.isDir -> "dir"
                                item.isSymlink -> "symlink"
                                else -> "file"
                            },
                            target = item.linkTarget,
                        ),
                    )
                }
            }
            ListData(
                archive = file.absolutePath,
                displayName = file.name,
                format = "dmg (${fs.kind})",
                archiveSize = file.length(),
                totalSize = totalBytes,
                entryCount = items.size,
                encrypted = false,
                resuming = false,
                entries = entries,
                truncated = items.size > maxEntries,
            )
        }
    }

    fun test(config: ArchiveConfig, onEvent: (NativeEvent) -> Unit): TestSummary = runDmg {
        stopFlag.set(false)
        val file = File(config.archive)
        if (!file.isFile) throw EngineException("NOT_FOUND", "DMG file not found: ${file.name}")
        return@runDmg DmgImage(file).use { dmg ->
            val part = dmg.mainPartition()
            val fs = ImageFs.open { pos, buf, off, len -> dmg.read(part, pos, buf, off, len) }
            val items = collectAllItems(fs)
            val totalBytes = items.filter { !it.isDir && !it.isSymlink }.sumOf { it.size.coerceAtLeast(0L) }
            var lastEmit = 0L
            val ok = dmg.verifyChecksum(
                part = part,
                progress = { done, total ->
                    val now = System.currentTimeMillis()
                    if (now - lastEmit >= 100L || done >= total) {
                        lastEmit = now
                        onEvent(NativeEvent(type = "progress", done = done, total = total))
                    }
                },
                stop = { stopFlag.get() },
            )
            if (stopFlag.get()) throw EngineException("CANCELLED", "Verification cancelled.")
            if (ok == false) throw EngineException("DAMAGED", "DMG checksum verification failed — image is damaged.")
            TestSummary(entries = items.size, bytes = totalBytes, archive = file.absolutePath)
        }
    }

    fun extract(config: ExtractConfig, onEvent: (NativeEvent) -> Unit): ExtractSummary = runDmg {
        stopFlag.set(false)
        val file = File(config.archive)
        if (!file.isFile) throw EngineException("NOT_FOUND", "DMG file not found: ${file.name}")
        val outDir = config.output?.takeIf { it.isNotBlank() }?.let(::File) ?: defaultOutput(file)
        val archiveLen = file.length()

        onEvent(NativeEvent(type = "phase", phase = "preparing", message = "Reading macOS DMG volume…"))

        var extractedCount = 0
        var totalBytes = 0L
        var doneBytes = 0L
        var committedBytes = 0L

        DmgImage(file).use { dmg ->
            val part = dmg.mainPartition()
            val fs = ImageFs.open { pos, buf, off, len -> dmg.read(part, pos, buf, off, len) }
            val items = collectAllItems(fs)
            var packedBytes = 0L
            for (item in items) {
                if (!item.isDir && !item.isSymlink) {
                    val sz = item.size.coerceAtLeast(0L)
                    totalBytes += sz
                    if (item.packed) packedBytes += sz
                }
            }
            val maxChunkOut = part.chunks.maxOfOrNull { it.sectors * DmgImage.SECTOR } ?: (4L * 1024L * 1024L)
            val inPlaceNeeds = minOf(
                totalBytes,
                maxOf(totalBytes - archiveLen, 0L) + packedBytes + maxChunkOut + TRUNCATE_STEP_BYTES,
            )
            val needed = if (config.keepArchive) totalBytes else inPlaceNeeds
            val free = freeSpaceFor(outDir)
            if (free < needed + config.keepFree) {
                throw EngineException("NO_SPACE", "Not enough free space to extract this DMG safely.")
            }

            if (config.replace == "none") {
                val hasExisting = items.any { !it.isDir && File(outDir, it.path.trimStart('/')).exists() }
                if (hasExisting) {
                    throw EngineException("EXISTS", "Destination already contains files from this DMG.")
                }
            }

            outDir.mkdirs()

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

            onEvent(
                NativeEvent(
                    type = "phase",
                    phase = "extracting",
                    message = if (config.keepArchive) "Extracting ${fs.kind} (multi-core)…" else "Extracting ${fs.kind} in place (multi-core)…",
                ),
            )

            val aliasItems = ArrayList<Pair<ImageFs.Item, File>>()
            val sizedTargets = ArrayList<Pair<File, Long>>()
            val chunkWrites = HashMap<Int, ArrayList<ChunkWrite>>()
            val partChunks = part.chunks

            // Pass 1: Create folders, extract packed (decmpfs) files, and map all plain file pieces to DMG chunks
            for (item in items) {
                if (stopFlag.get()) {
                    return@runDmg ExtractSummary(
                        paused = true,
                        kept = true,
                        itemCount = extractedCount,
                        totalSize = totalBytes,
                        output = outDir.absolutePath,
                        archive = file.absolutePath,
                    )
                }
                val targetRaw = safeTarget(outDir, item.path) ?: continue
                if (item.isDir) {
                    targetRaw.mkdirs()
                    continue
                }
                if (item.isSymlink) continue
                val target = when {
                    !targetRaw.exists() -> targetRaw
                    config.replace == "skip" -> {
                        doneBytes += item.size.coerceAtLeast(0L)
                        emitProgress(item.path)
                        continue
                    }
                    config.replace == "both" -> uniqueBeside(targetRaw)
                    else -> targetRaw
                }
                target.parentFile?.mkdirs()

                if (item.aliasOf != null) {
                    aliasItems.add(item to target)
                    continue
                }

                if (item.packed) {
                    BufferedOutputStream(FileOutputStream(target), 256 * 1024).use { out ->
                        fs.unpackTo(item) { chunk, off, len ->
                            if (stopFlag.get()) throw InterruptedException("Cancelled")
                            out.write(chunk, off, len)
                            doneBytes += len.toLong()
                            emitProgress(item.path)
                        }
                    }
                    extractedCount++
                    emitProgress(item.path)
                } else {
                    val expectedSize = item.size.coerceAtLeast(0L)
                    if (expectedSize == 0L) {
                        FileOutputStream(target).close()
                        extractedCount++
                        continue
                    }
                    var maxWrittenEnd = 0L
                    val pieces = fs.pieces(item)
                    for ((partPos, length, fileOff) in pieces) {
                        var p = partPos
                        var rem = length
                        var fOff = fileOff
                        while (rem > 0L) {
                            val sector = p / DmgImage.SECTOR
                            val idx = findChunkIndex(partChunks, sector)
                            if (idx < 0) {
                                doneBytes += rem
                                break
                            }
                            val c = partChunks[idx]
                            val chunkStartByte = c.sector * DmgImage.SECTOR
                            val chunkEndByte = (c.sector + c.sectors) * DmgImage.SECTOR
                            val inChunk = p - chunkStartByte
                            val take = minOf(rem, chunkEndByte - p)
                            if (DmgImage.isStored(c.type)) {
                                chunkWrites.getOrPut(idx) { ArrayList() }.add(
                                    ChunkWrite(target, fOff, inChunk, take, item.path),
                                )
                                if (fOff + take > maxWrittenEnd) maxWrittenEnd = fOff + take
                            } else {
                                doneBytes += take
                            }
                            p += take
                            fOff += take
                            rem -= take
                        }
                    }
                    // Only record for final setLength if the file has trailing zero/sparse bytes
                    if (maxWrittenEnd < expectedSize) {
                        sizedTargets.add(target to expectedSize)
                    }
                    extractedCount++
                }
            }

            // Pass 2: Multi-core chunk decode + cached-FD write + batched 32 MiB tail truncation
            val storedIndices = if (config.keepArchive) {
                partChunks.indices
                    .filter { DmgImage.isStored(partChunks[it].type) && chunkWrites.containsKey(it) }
                    .sortedBy { partChunks[it].offset }
            } else {
                partChunks.indices
                    .filter { DmgImage.isStored(partChunks[it].type) }
                    .sortedByDescending { partChunks[it].offset + partChunks[it].length }
            }

            val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
            val batchSize = threads * 2
            val pool = Executors.newFixedThreadPool(threads)
            val workerReaders = ThreadLocal<Pair<FileSource, ChunkReader>>()
            val openedSources = java.util.Collections.synchronizedList(ArrayList<FileSource>())

            fun getWorkerReader(): ChunkReader {
                workerReaders.get()?.let { return it.second }
                val src = FileSource(file)
                openedSources.add(src)
                val reader = ChunkReader(src, partChunks)
                workerReaders.set(src to reader)
                return reader
            }

            val truncRaf = if (config.keepArchive) null else RandomAccessFile(file, "rw")
            try {
                OutputRafCache().use { outCache ->
                    var watermark = archiveLen
                    var lastTruncatedWatermark = archiveLen

                    var pos = 0
                    while (pos < storedIndices.size) {
                        if (stopFlag.get()) {
                            return@runDmg ExtractSummary(
                                paused = true,
                                kept = config.keepArchive,
                                itemCount = extractedCount,
                                totalSize = totalBytes,
                                output = outDir.absolutePath,
                                archive = file.absolutePath,
                            )
                        }

                        var end = pos
                        var batchRam = 0L
                        while (end < storedIndices.size && (end - pos) < batchSize) {
                            val idx = storedIndices[end]
                            val chunkBytes = if (chunkWrites[idx].isNullOrEmpty()) 0L else partChunks[idx].sectors * DmgImage.SECTOR
                            if (end > pos && batchRam + chunkBytes > MAX_BATCH_RAM_BYTES) break
                            batchRam += chunkBytes
                            end++
                        }
                        val batch = storedIndices.subList(pos, end)

                        // Decode all chunks in this batch in parallel across CPU cores
                        val futures = batch.map { idx ->
                            val writes = chunkWrites[idx]
                            if (writes.isNullOrEmpty()) {
                                null
                            } else {
                                val c = partChunks[idx]
                                pool.submit(Callable<ByteArray> {
                                    if (stopFlag.get()) return@Callable ByteArray(0)
                                    val reader = getWorkerReader()
                                    val chunkLen = (c.sectors * DmgImage.SECTOR).toInt()
                                    val outBuf = ByteArray(chunkLen)
                                    reader.read(c.sector * DmgImage.SECTOR, outBuf, 0, chunkLen)
                                    outBuf
                                })
                            }
                        }

                        // Write decoded chunks using cached FDs and batch tail truncation every 32 MiB
                        for (i in batch.indices) {
                            val idx = batch[i]
                            val c = partChunks[idx]
                            val writes = chunkWrites[idx]
                            val fut = futures[i]
                            if (fut != null && writes != null) {
                                val decoded = fut.get()
                                if (stopFlag.get()) {
                                    return@runDmg ExtractSummary(
                                        paused = true,
                                        kept = config.keepArchive,
                                        itemCount = extractedCount,
                                        totalSize = totalBytes,
                                        output = outDir.absolutePath,
                                        archive = file.absolutePath,
                                    )
                                }
                                for (w in writes) {
                                    val outRaf = outCache.get(w.target)
                                    val ch = outRaf.channel
                                    val bb = ByteBuffer.wrap(decoded, w.inChunkOff.toInt(), w.length.toInt())
                                    var writePos = w.fileOff
                                    while (bb.hasRemaining()) {
                                        writePos += ch.write(bb, writePos)
                                    }
                                    doneBytes += w.length
                                    emitProgress(w.displayPath)
                                }
                            }
                            if (!config.keepArchive && c.offset < watermark) {
                                watermark = c.offset
                                if (lastTruncatedWatermark - watermark >= TRUNCATE_STEP_BYTES) {
                                    lastTruncatedWatermark = watermark
                                    runCatching { truncRaf?.setLength(watermark) }
                                    committedBytes = (archiveLen - watermark).coerceAtLeast(0L)
                                    emitProgress(writes?.lastOrNull()?.displayPath)
                                }
                            }
                        }

                        pos = end
                    }

                    // Finalize any trailing-zero files
                    for ((target, expectedSize) in sizedTargets) {
                        val outRaf = outCache.get(target)
                        if (outRaf.length() < expectedSize) {
                            outRaf.setLength(expectedSize)
                        }
                    }

                    // Final tail truncation
                    if (!config.keepArchive && watermark < lastTruncatedWatermark) {
                        runCatching { truncRaf?.setLength(watermark) }
                        committedBytes = (archiveLen - watermark).coerceAtLeast(0L)
                    }
                }
            } finally {
                pool.shutdownNow()
                for (src in openedSources) {
                    runCatching { src.close() }
                }
                runCatching { truncRaf?.close() }
            }

            // Pass 3: Copy any hard-link aliases after their targets are fully written
            for ((item, target) in aliasItems) {
                val orig = item.aliasOf?.let { safeTarget(outDir, it) }
                if (orig != null && orig.isFile) {
                    orig.copyTo(target, overwrite = true)
                    doneBytes += item.size.coerceAtLeast(0L)
                    extractedCount++
                    emitProgress(item.path)
                }
            }
        }

        if (!config.keepArchive) {
            onEvent(NativeEvent(type = "phase", phase = "finishing", message = "Cleaning up emptied DMG…"))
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

        return@runDmg ExtractSummary(
            paused = false,
            kept = config.keepArchive,
            itemCount = extractedCount,
            totalSize = totalBytes,
            output = outDir.absolutePath,
            archive = file.absolutePath,
        )
    }

    private fun findChunkIndex(chunks: List<DmgImage.Chunk>, sector: Long): Int {
        var lo = 0
        var hi = chunks.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val c = chunks[mid]
            if (sector < c.sector) hi = mid - 1
            else if (sector >= c.sector + c.sectors) lo = mid + 1
            else return mid
        }
        return -1
    }
}
