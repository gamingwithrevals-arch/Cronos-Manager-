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
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean

object DmgArchiveEngine {
    private val stopFlag = AtomicBoolean(false)

    fun isDmg(path: String): Boolean = path.lowercase().endsWith(".dmg")

    private inline fun <T> runDmg(block: () -> T): T = try {
        block()
    } catch (e: EngineException) {
        throw e
    } catch (e: Throwable) {
        throw EngineException("DMG_ERROR", e.message ?: "Could not read this macOS DMG image.")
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
        return@runDmg DmgImage(file).use { dmg ->
            val part = dmg.mainPartition()
            val fs = ImageFs.open { pos, buf, off, len -> dmg.read(part, pos, buf, off, len) }
            val items = collectAllItems(fs)
            var totalBytes = 0L
            val existing = ArrayList<String>()
            val topSegments = HashSet<String>()
            for (item in items) {
                val rel = item.path.trimStart('/')
                if (rel.isEmpty()) continue
                topSegments.add(rel.substringBefore('/'))
                if (!item.isDir && !item.isSymlink) totalBytes += item.size.coerceAtLeast(0L)
                val dest = File(outDir, rel)
                if (!item.isDir && dest.exists() && existing.size < 200) {
                    existing.add(rel)
                }
            }
            val free = freeSpaceFor(outDir)
            val needed = totalBytes
            val fits = free >= needed + config.keepFree
            val freeAfter = (free - needed + if (config.keepArchive) 0L else file.length()).coerceAtLeast(0L)
            CheckData(
                archive = file.absolutePath,
                displayName = file.name,
                format = "dmg (${fs.kind})",
                archiveSize = file.length(),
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
                    inPlaceNeeds = totalBytes,
                    either = true,
                    reclaims = !config.keepArchive,
                    solidBlockBound = false,
                    archiveKeptWhole = true,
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

        DmgImage(file).use { dmg ->
            val part = dmg.mainPartition()
            val fs = ImageFs.open { pos, buf, off, len -> dmg.read(part, pos, buf, off, len) }
            val items = collectAllItems(fs)
            totalBytes = items.filter { !it.isDir && !it.isSymlink }.sumOf { it.size.coerceAtLeast(0L) }

            val free = freeSpaceFor(outDir)
            if (free < totalBytes + config.keepFree) {
                throw EngineException("NO_SPACE", "Not enough free space to extract this DMG safely.")
            }

            if (config.replace == "none") {
                val hasExisting = items.any { !it.isDir && File(outDir, it.path.trimStart('/')).exists() }
                if (hasExisting) {
                    throw EngineException("EXISTS", "Destination already contains files from this DMG.")
                }
            }

            outDir.mkdirs()
            onEvent(NativeEvent(type = "phase", phase = "extracting", message = "Extracting ${fs.kind} volume…"))

            val buf = ByteArray(1024 * 1024) // 1 MiB high-speed streaming buffer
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
                            committed = 0L,
                            archiveSize = archiveLen,
                            current = current,
                        ),
                    )
                }
            }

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
                if (item.isSymlink) {
                    // Symlinks inside macOS app bundles are skipped safely on Android shared storage
                    continue
                }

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
                    val orig = safeTarget(outDir, item.aliasOf)
                    if (orig != null && orig.isFile) {
                        orig.copyTo(target, overwrite = true)
                        doneBytes += item.size.coerceAtLeast(0L)
                        extractedCount++
                        emitProgress(item.path)
                        continue
                    }
                }

                BufferedOutputStream(FileOutputStream(target), 256 * 1024).use { out ->
                    if (item.packed) {
                        fs.unpackTo(item) { chunk, off, len ->
                            if (stopFlag.get()) throw InterruptedException("Cancelled")
                            out.write(chunk, off, len)
                            doneBytes += len.toLong()
                            emitProgress(item.path)
                        }
                    } else {
                        val pieces = fs.pieces(item).sortedBy { it.third }
                        var written = 0L
                        for ((partPos, length, fileOff) in pieces) {
                            if (stopFlag.get()) throw InterruptedException("Cancelled")
                            while (written < fileOff) {
                                val gap = minOf(buf.size.toLong(), fileOff - written).toInt()
                                buf.fill(0, 0, gap)
                                out.write(buf, 0, gap)
                                written += gap
                                doneBytes += gap
                            }
                            var rem = length
                            var srcPos = partPos
                            while (rem > 0L) {
                                if (stopFlag.get()) throw InterruptedException("Cancelled")
                                val step = minOf(buf.size.toLong(), rem).toInt()
                                dmg.read(part, srcPos, buf, 0, step)
                                out.write(buf, 0, step)
                                srcPos += step
                                rem -= step
                                written += step
                                doneBytes += step
                                emitProgress(item.path)
                            }
                        }
                        while (written < item.size) {
                            val gap = minOf(buf.size.toLong(), item.size - written).toInt()
                            buf.fill(0, 0, gap)
                            out.write(buf, 0, gap)
                            written += gap
                            doneBytes += gap
                        }
                    }
                }
                extractedCount++
                emitProgress(item.path)
            }
        }

        if (!config.keepArchive) {
            onEvent(NativeEvent(type = "phase", phase = "finishing", message = "Cleaning up source DMG…"))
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

        return@runDmg ExtractSummary(
            paused = false,
            kept = config.keepArchive,
            itemCount = extractedCount,
            totalSize = totalBytes,
            output = outDir.absolutePath,
            archive = file.absolutePath,
        )
    }
}
