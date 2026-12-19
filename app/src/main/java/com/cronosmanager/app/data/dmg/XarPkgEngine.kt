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
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.tukaani.xz.XZInputStream
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.InflaterInputStream

object XarPkgEngine {
    private val stopFlag = AtomicBoolean(false)

    private data class XarEntry(
        val path: String,
        val isDir: Boolean,
        val size: Long,
        val offset: Long,
        val length: Long,
        val encoding: String,
    )

    private data class ParsedXar(
        val heapOffset: Long,
        val entries: List<XarEntry>,
    )

    fun isMacXarPkg(path: String): Boolean {
        val low = path.lowercase()
        if (!low.endsWith(".pkg") && !low.endsWith(".xar")) return false
        val f = File(path)
        if (!f.isFile || f.length() < 28L) return false
        return runCatching {
            val magic = ByteArray(4)
            RandomAccessFile(f, "r").use { it.readFully(magic) }
            magic[0] == 'x'.code.toByte() &&
                magic[1] == 'a'.code.toByte() &&
                magic[2] == 'r'.code.toByte() &&
                magic[3] == '!'.code.toByte()
        }.getOrDefault(false)
    }

    fun cancel() {
        stopFlag.set(true)
    }

    private inline fun <T> runXar(block: () -> T): T = try {
        block()
    } catch (e: EngineException) {
        throw e
    } catch (e: Throwable) {
        throw EngineException("XAR_ERROR", e.message ?: "Could not read this macOS PKG (XAR) archive.")
    }

    private fun defaultOutput(archiveFile: File): File {
        val parent = archiveFile.parentFile ?: File("/storage/emulated/0/Download")
        val stem = archiveFile.nameWithoutExtension.ifBlank { "extracted_pkg" }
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

    private fun parseXar(file: File): ParsedXar {
        RandomAccessFile(file, "r").use { raf ->
            val hdr = ByteArray(28)
            raf.readFully(hdr)
            if (hdr[0] != 'x'.code.toByte() || hdr[1] != 'a'.code.toByte() ||
                hdr[2] != 'r'.code.toByte() || hdr[3] != '!'.code.toByte()
            ) {
                throw EngineException("XAR_ERROR", "Not a valid macOS XAR package.")
            }
            val headerSize = ((hdr[4].toInt() and 0xFF) shl 8) or (hdr[5].toInt() and 0xFF)
            val tocCompLen = readBe64(hdr, 8)
            if (headerSize < 28 || tocCompLen <= 0L || tocCompLen > 64L * 1024L * 1024L) {
                throw EngineException("XAR_ERROR", "Invalid XAR table of contents size.")
            }
            val tocComp = ByteArray(tocCompLen.toInt())
            raf.seek(headerSize.toLong())
            raf.readFully(tocComp)
            val tocXml = InflaterInputStream(ByteArrayInputStream(tocComp)).use { ins ->
                val maxTocBytes = 32 * 1024 * 1024
                val out = java.io.ByteArrayOutputStream()
                val tmp = ByteArray(64 * 1024)
                var total = 0
                while (true) {
                    val k = ins.read(tmp)
                    if (k < 0) break
                    total += k
                    if (total > maxTocBytes) {
                        throw EngineException("XAR_ERROR", "XAR table of contents exceeds 32 MiB safety limit.")
                    }
                    out.write(tmp, 0, k)
                }
                out.toByteArray()
            }
            val entries = parseTocXml(tocXml)
            return ParsedXar(heapOffset = headerSize.toLong() + tocCompLen, entries = entries)
        }
    }

    private fun readBe64(b: ByteArray, off: Int): Long {
        var v = 0L
        for (i in 0 until 8) {
            v = (v shl 8) or (b[off + i].toLong() and 0xFFL)
        }
        return v
    }

    private fun parseTocXml(xmlBytes: ByteArray): List<XarEntry> {
        val factory = XmlPullParserFactory.newInstance()
        val parser = factory.newPullParser()
        parser.setInput(ByteArrayInputStream(xmlBytes), "UTF-8")

        val out = ArrayList<XarEntry>()
        val dirStack = ArrayDeque<String>()
        var inFileDepth = 0
        var inData = false
        var currentName = ""
        var currentType = "file"
        var dataSize = 0L
        var dataOffset = 0L
        var dataLength = 0L
        var dataEncoding = "application/octet-stream"
        var currentTag = ""

        // Track nested <file> frames
        class FileFrame(
            var name: String = "",
            var type: String = "file",
            var size: Long = 0L,
            var offset: Long = 0L,
            var length: Long = 0L,
            var encoding: String = "application/octet-stream",
            var pushedDir: Boolean = false,
            var emitted: Boolean = false,
        )
        val frames = ArrayDeque<FileFrame>()

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    val tag = parser.name
                    currentTag = tag
                    when (tag) {
                        "file" -> {
                            // If parent frame is a directory and hasn't pushed its name yet, push it now
                            frames.lastOrNull()?.let { parent ->
                                if (!parent.pushedDir && parent.name.isNotEmpty()) {
                                    dirStack.addLast(parent.name)
                                    parent.pushedDir = true
                                    if (!parent.emitted) {
                                        out.add(XarEntry(dirStack.joinToString("/"), true, 0L, 0L, 0L, ""))
                                        parent.emitted = true
                                    }
                                }
                            }
                            frames.addLast(FileFrame())
                            inFileDepth++
                        }
                        "data" -> if (inFileDepth > 0) inData = true
                        "encoding" -> if (inData && frames.isNotEmpty()) {
                            val style = parser.getAttributeValue(null, "style")
                            if (!style.isNullOrBlank()) frames.last().encoding = style
                        }
                    }
                }
                XmlPullParser.TEXT -> {
                    val text = parser.text?.trim().orEmpty()
                    if (text.isNotEmpty() && frames.isNotEmpty()) {
                        val f = frames.last()
                        if (inData) {
                            when (currentTag) {
                                "size" -> f.size = text.toLongOrNull() ?: f.size
                                "offset" -> f.offset = text.toLongOrNull() ?: f.offset
                                "length" -> f.length = text.toLongOrNull() ?: f.length
                            }
                        } else {
                            when (currentTag) {
                                "name" -> if (f.name.isEmpty()) f.name = text
                                "type" -> f.type = text
                            }
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    val tag = parser.name
                    if (tag == "data") inData = false
                    if (tag == "file" && frames.isNotEmpty()) {
                        val f = frames.removeLast()
                        inFileDepth--
                        if (f.pushedDir) {
                            if (dirStack.isNotEmpty()) dirStack.removeLast()
                        } else if (f.name.isNotEmpty()) {
                            val fullPath = if (dirStack.isEmpty()) f.name else "${dirStack.joinToString("/")}/${f.name}"
                            val isDir = f.type.equals("directory", ignoreCase = true)
                            if (!f.emitted) {
                                out.add(XarEntry(fullPath, isDir, f.size, f.offset, f.length, f.encoding))
                            }
                        }
                    }
                    currentTag = ""
                }
            }
            event = parser.next()
        }
        return out
    }

    private fun openEntryStream(raf: RandomAccessFile, heapOffset: Long, entry: XarEntry): InputStream {
        val bounded = object : InputStream() {
            private var pos = heapOffset + entry.offset
            private var rem = entry.length
            override fun read(): Int {
                if (rem <= 0L) return -1
                raf.seek(pos)
                val b = raf.read()
                if (b >= 0) {
                    pos++
                    rem--
                }
                return b
            }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (rem <= 0L) return -1
                val step = minOf(len.toLong(), rem).toInt()
                raf.seek(pos)
                val k = raf.read(b, off, step)
                if (k > 0) {
                    pos += k
                    rem -= k
                }
                return k
            }
        }
        val buffered = BufferedInputStream(bounded, 256 * 1024)
        val enc = entry.encoding.lowercase()
        return when {
            enc.contains("zlib") || enc.contains("gzip") -> InflaterInputStream(buffered, java.util.zip.Inflater(), 64 * 1024)
            enc.contains("bzip2") -> BZip2CompressorInputStream(buffered)
            enc.contains("xz") || enc.contains("lzma") -> XZInputStream(buffered)
            else -> buffered
        }
    }

    fun check(config: CheckConfig): CheckData = runXar {
        val file = File(config.archive)
        if (!file.isFile) throw EngineException("NOT_FOUND", "PKG file not found: ${file.name}")
        val outDir = config.output?.takeIf { it.isNotBlank() }?.let(::File) ?: defaultOutput(file)
        val parsed = parseXar(file)
        var totalBytes = 0L
        val existing = ArrayList<String>()
        val topSegments = HashSet<String>()
        for (e in parsed.entries) {
            val rel = e.path.trimStart('/')
            if (rel.isEmpty()) continue
            topSegments.add(rel.substringBefore('/'))
            if (!e.isDir) totalBytes += e.size.coerceAtLeast(0L)
            val dest = File(outDir, rel)
            if (!e.isDir && dest.exists() && existing.size < 200) existing.add(rel)
        }
        val free = freeSpaceFor(outDir)
        val archiveSize = file.length()
        val largestEntry = parsed.entries.filter { !it.isDir }.maxOfOrNull { it.size.coerceAtLeast(0L) } ?: 0L
        val inPlaceNeeds = minOf(totalBytes, maxOf(totalBytes - archiveSize, 0L) + largestEntry)
        val needed = if (config.keepArchive) totalBytes else inPlaceNeeds
        val fits = free >= needed + config.keepFree
        val freeAfter = (free - totalBytes + if (config.keepArchive) 0L else archiveSize).coerceAtLeast(0L)
        CheckData(
            archive = file.absolutePath,
            displayName = file.name,
            format = "macOS PKG (XAR)",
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

    fun list(config: ArchiveConfig): ListData = runXar {
        val file = File(config.archive)
        if (!file.isFile) throw EngineException("NOT_FOUND", "PKG file not found: ${file.name}")
        val parsed = parseXar(file)
        var totalBytes = 0L
        val maxEntries = 10_000
        val entries = ArrayList<EntryData>(minOf(parsed.entries.size, maxEntries))
        for (e in parsed.entries) {
            if (!e.isDir) totalBytes += e.size.coerceAtLeast(0L)
            if (entries.size < maxEntries) {
                entries.add(
                    EntryData(
                        path = e.path.trimStart('/'),
                        size = if (e.isDir) 0L else e.size.coerceAtLeast(0L),
                        kind = if (e.isDir) "dir" else "file",
                    ),
                )
            }
        }
        ListData(
            archive = file.absolutePath,
            displayName = file.name,
            format = "macOS PKG (XAR)",
            archiveSize = file.length(),
            totalSize = totalBytes,
            entryCount = parsed.entries.size,
            encrypted = false,
            resuming = false,
            entries = entries,
            truncated = parsed.entries.size > maxEntries,
        )
    }

    fun test(config: ArchiveConfig, onEvent: (NativeEvent) -> Unit): TestSummary = runXar {
        stopFlag.set(false)
        val file = File(config.archive)
        if (!file.isFile) throw EngineException("NOT_FOUND", "PKG file not found: ${file.name}")
        val parsed = parseXar(file)
        val totalBytes = parsed.entries.filter { !it.isDir }.sumOf { it.size.coerceAtLeast(0L) }
        var doneBytes = 0L
        val buf = ByteArray(256 * 1024)
        var lastEmit = 0L
        RandomAccessFile(file, "r").use { raf ->
            for (e in parsed.entries) {
                if (e.isDir || e.length <= 0L) continue
                openEntryStream(raf, parsed.heapOffset, e).use { ins ->
                    while (true) {
                        if (stopFlag.get()) throw EngineException("CANCELLED", "Verification cancelled.")
                        val k = ins.read(buf)
                        if (k < 0) break
                        doneBytes += k
                        val now = System.currentTimeMillis()
                        if (now - lastEmit >= 100L || doneBytes >= totalBytes) {
                            lastEmit = now
                            onEvent(NativeEvent(type = "progress", done = doneBytes, total = totalBytes))
                        }
                    }
                }
            }
        }
        TestSummary(entries = parsed.entries.size, bytes = totalBytes, archive = file.absolutePath)
    }

    fun extract(config: ExtractConfig, onEvent: (NativeEvent) -> Unit): ExtractSummary = runXar {
        stopFlag.set(false)
        val file = File(config.archive)
        if (!file.isFile) throw EngineException("NOT_FOUND", "PKG file not found: ${file.name}")
        val outDir = config.output?.takeIf { it.isNotBlank() }?.let(::File) ?: defaultOutput(file)
        val archiveLen = file.length()
        onEvent(NativeEvent(type = "phase", phase = "preparing", message = "Reading macOS PKG (XAR) contents…"))
        val parsed = parseXar(file)
        val totalBytes = parsed.entries.filter { !it.isDir }.sumOf { it.size.coerceAtLeast(0L) }
        val largestEntry = parsed.entries.filter { !it.isDir }.maxOfOrNull { it.size.coerceAtLeast(0L) } ?: 0L
        val inPlaceNeeds = minOf(totalBytes, maxOf(totalBytes - archiveLen, 0L) + largestEntry)
        val needed = if (config.keepArchive) totalBytes else inPlaceNeeds
        val free = freeSpaceFor(outDir)
        if (free < needed + config.keepFree) {
            throw EngineException("NO_SPACE", "Not enough free space to extract this PKG safely.")
        }
        if (config.replace == "none") {
            if (parsed.entries.any { !it.isDir && File(outDir, it.path.trimStart('/')).exists() }) {
                throw EngineException("EXISTS", "Destination already contains files from this PKG.")
            }
        }
        outDir.mkdirs()
        onEvent(NativeEvent(type = "phase", phase = "extracting", message = "Extracting macOS PKG…"))
        val buf = ByteArray(1024 * 1024)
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
        val orderedEntries = if (config.keepArchive) {
            parsed.entries
        } else {
            val dirs = parsed.entries.filter { it.isDir }
            val files = parsed.entries.filter { !it.isDir }.sortedByDescending { it.offset + it.length }
            dirs + files
        }
        val rafMode = if (config.keepArchive) "r" else "rw"
        var watermark = archiveLen
        RandomAccessFile(file, rafMode).use { raf ->
            for (e in orderedEntries) {
                if (stopFlag.get()) {
                    return@runXar ExtractSummary(
                        paused = true,
                        kept = true,
                        itemCount = extractedCount,
                        totalSize = totalBytes,
                        output = outDir.absolutePath,
                        archive = file.absolutePath,
                    )
                }
                val targetRaw = safeTarget(outDir, e.path) ?: continue
                if (e.isDir) {
                    targetRaw.mkdirs()
                    continue
                }
                val target = when {
                    !targetRaw.exists() -> targetRaw
                    config.replace == "skip" -> {
                        doneBytes += e.size.coerceAtLeast(0L)
                        emitProgress(e.path)
                        continue
                    }
                    config.replace == "both" -> uniqueBeside(targetRaw)
                    else -> targetRaw
                }
                target.parentFile?.mkdirs()
                var entryWritten = 0L
                BufferedOutputStream(FileOutputStream(target), 256 * 1024).use { out ->
                    if (e.length > 0L) {
                        openEntryStream(raf, parsed.heapOffset, e).use { ins ->
                            while (true) {
                                if (stopFlag.get()) throw InterruptedException("Cancelled")
                                val k = ins.read(buf)
                                if (k < 0) break
                                out.write(buf, 0, k)
                                entryWritten += k
                                doneBytes += k
                                emitProgress(e.path)
                            }
                        }
                    }
                }
                if (e.size > 0L && entryWritten != e.size) {
                    throw EngineException(
                        "DAMAGED",
                        "Incomplete entry '${e.path}' ($entryWritten of ${e.size} bytes) — source PKG was not truncated.",
                    )
                }
                extractedCount++
                if (!config.keepArchive && e.length > 0L) {
                    val cutTo = parsed.heapOffset + e.offset
                    if (cutTo < watermark) {
                        watermark = cutTo
                        runCatching { raf.setLength(watermark) }
                        committedBytes = (archiveLen - watermark).coerceAtLeast(0L)
                    }
                }
                emitProgress(e.path)
            }
        }
        if (!config.keepArchive) {
            onEvent(NativeEvent(type = "phase", phase = "finishing", message = "Cleaning up source PKG…"))
            runCatching { file.delete() }
        }
        onEvent(
            NativeEvent(
                type = "progress",
                done = totalBytes,
                total = totalBytes,
                committed = if (config.keepArchive) 0L else archiveLen,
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
