package com.cronosmanager.app.data

import java.util.concurrent.atomic.AtomicLong
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.FileNotFoundException
import java.nio.file.Files

object FileClipboard {
    var path by mutableStateOf<String?>(null)
    var cut by mutableStateOf(false)

    fun clear() {
        path = null
        cut = false
    }
}

object FileOperations {
    private val tempSeq = AtomicLong(0L)

    fun createFolder(parent: File, name: String): Result<File> = runCatching {
        problemWith(name)?.let { throw IllegalArgumentException(it) }
        val target = File(parent, name)
        if (PrivilegedFileAccess.supports(target.absolutePath)) {
            PrivilegedFileAccess.createFolder(target.absolutePath).getOrThrow()
            return@runCatching target
        }
        if (!parent.isDirectory) throw IllegalStateException("The parent folder does not exist.")
        if (target.exists()) throw IllegalStateException("A file with that name already exists.")
        if (!target.mkdirs()) {
            throw IllegalStateException("The folder could not be created.")
        }
        target
    }

    fun rename(file: File, name: String): Result<File> = runCatching {
        problemWith(name)?.let { throw IllegalArgumentException(it) }
        if (file.name == name) return@runCatching file
        val target = File(file.parentFile, name)
        if (PrivilegedFileAccess.supports(file.absolutePath) || PrivilegedFileAccess.supports(target.absolutePath)) {
            PrivilegedFileAccess.rename(file.absolutePath, target.absolutePath).getOrThrow()
            return@runCatching target
        }
        if (!file.exists() && !Files.isSymbolicLink(file.toPath())) {
            throw FileNotFoundException("The item no longer exists.")
        }
        val caseOnlySameFile = file.name.equals(name, ignoreCase = true) &&
            target.exists() &&
            runCatching { Files.isSameFile(file.toPath(), target.toPath()) }.getOrDefault(false)
        if (target.exists() && !caseOnlySameFile) {
            throw IllegalStateException("A file with that name already exists.")
        }
        if (caseOnlySameFile) {
            var temp = File(file.parentFile, ".cronos-case-${System.nanoTime()}-${file.name}")
            var attempt = 0
            while (temp.exists() && attempt < 32) {
                temp = File(file.parentFile, ".cronos-case-${System.nanoTime()}-$attempt-${file.name}")
                attempt++
            }
            if (!file.renameTo(temp)) {
                throw IllegalStateException("The item could not be renamed.")
            }
            if (!temp.renameTo(target)) {
                temp.renameTo(file)
                throw IllegalStateException("The item could not be renamed.")
            }
        } else if (!file.renameTo(target)) {
            throw IllegalStateException("The item could not be renamed.")
        }
        target
    }

    private val COMPOUND_EXTENSIONS = listOf(
        ".tar.gz",
        ".tar.xz",
        ".tar.bz2",
        ".tar.zst",
        ".tar.lz4",
        ".tar.lz",
        ".tar.br",
    )

    private val SPLIT_RAR_PART_REGEX = Regex("(?i)(\\.part\\d+\\.rar)$")

    /**
     * Splits a filename into `(base, ext)` while preserving:
     * - dotted folder names (`com.openai.chatgpt` -> `("com.openai.chatgpt", "")`)
     * - hidden dotfiles (`.gitignore` -> `(".gitignore", "")`)
     * - compound extensions (`backup.tar.gz` -> `("backup", ".tar.gz")`, `game.part1.rar` -> `("game", ".part1.rar")`)
     */
    fun splitNameForUnique(name: String, isDirectory: Boolean): Pair<String, String> {
        if (isDirectory || name.isEmpty()) return name to ""
        val lower = name.lowercase()
        for (compound in COMPOUND_EXTENSIONS) {
            if (lower.endsWith(compound) && name.length > compound.length) {
                val cut = name.length - compound.length
                return name.substring(0, cut) to name.substring(cut)
            }
        }
        val rarMatch = SPLIT_RAR_PART_REGEX.find(name)
        if (rarMatch != null && rarMatch.range.first > 0) {
            val cut = rarMatch.range.first
            return name.substring(0, cut) to name.substring(cut)
        }
        val dot = name.lastIndexOf('.')
        return if (dot > 0 && dot < name.lastIndex) {
            name.substring(0, dot) to name.substring(dot)
        } else {
            name to ""
        }
    }

    /**
     * Generates a guaranteed non-colliding sibling path in [dir] without overwriting any existing
     * file, directory, symlink, or case-insensitive twin.
     */
    fun uniqueTargetIn(
        dir: File,
        name: String,
        isDirectory: Boolean,
        reservedLower: MutableSet<String>? = null,
    ): File {
        val existingLower = dir.list()?.mapTo(HashSet()) { it.lowercase() } ?: HashSet()
        fun isTaken(candidateName: String): Boolean {
            val low = candidateName.lowercase()
            if (low in existingLower) return true
            if (reservedLower != null && low in reservedLower) return true
            val f = File(dir, candidateName)
            return f.exists() || Files.isSymbolicLink(f.toPath())
        }
        if (!isTaken(name)) {
            reservedLower?.add(name.lowercase())
            return File(dir, name)
        }
        val (base, ext) = splitNameForUnique(name, isDirectory)
        var index = 1
        while (true) {
            val candidateName = "$base ($index)$ext"
            if (!isTaken(candidateName)) {
                reservedLower?.add(candidateName.lowercase())
                return File(dir, candidateName)
            }
            index++
        }
    }

    /**
     * Resolves an archive-relative path safely inside [baseDir], blocking `..`, `.`, empty
     * segments, backslashes, NUL bytes, Windows drive prefixes, and symlink/canonical escapes.
     */
    fun resolveSafeChild(baseDir: File, relativePath: String): File? {
        if (relativePath.isBlank() || relativePath.contains('\u0000') || relativePath.contains('\\')) {
            return null
        }
        val clean = relativePath.trimStart('/')
        if (clean.isEmpty()) return null
        val parts = clean.split('/')
        if (parts.any { it.isEmpty() || it == "." || it == ".." }) return null
        val first = parts[0]
        if (first.length >= 2 && first[0].isLetter() && first[1] == ':') return null
        val outCanon = runCatching { baseDir.canonicalFile }.getOrNull() ?: return null
        val target = File(outCanon, clean)
        val targetCanon = runCatching { target.canonicalFile }.getOrNull() ?: return null
        val outPath = outCanon.path
        val targetPath = targetCanon.path
        val prefix = if (outPath.endsWith(File.separator)) outPath else outPath + File.separator
        if (!targetPath.startsWith(prefix)) return null
        var cursor: File? = target.parentFile
        while (cursor != null && cursor != outCanon) {
            if (Files.isSymbolicLink(cursor.toPath())) return null
            cursor = cursor.parentFile
        }
        return target
    }

    /**
     * True when [destDir] resides on Android shared/external storage backed by MediaProvider FUSE,
     * FAT32, or exFAT — where `: * ? " < > |`, control chars, and trailing dots/spaces cause
     * `open(O_CREAT)` to fail with `EPERM (Operation not permitted)`.
     */
    fun requiresFatSafeNames(destDir: File): Boolean {
        val raw = destDir.absolutePath
        val canon = runCatching { destDir.canonicalPath }.getOrDefault(raw)
        fun isAndroidShared(p: String): Boolean =
            p == "/sdcard" ||
                p.startsWith("/sdcard/") ||
                p == "/storage/self/primary" ||
                p.startsWith("/storage/self/primary/") ||
                p.startsWith("/storage/emulated/") ||
                (p.startsWith("/storage/") && !p.startsWith("/storage/self")) ||
                p.startsWith("/mnt/media_rw/")
        return isAndroidShared(raw) || isAndroidShared(canon)
    }

    /** True if any segment of [path] contains FAT/FUSE-illegal characters (`: * ? " < > |` or control chars). */
    fun hasFatIllegalChar(path: String): Boolean {
        for (ch in path) {
            if (ch.code < 0x20 || ch.code == 0x7F || ch == ':' || ch == '*' || ch == '?' || ch == '"' || ch == '<' || ch == '>' || ch == '|') {
                return true
            }
        }
        return false
    }

    /**
     * Converts a POSIX/SAF filename (e.g. `Wolfenstein II: The New Colossus`) into a valid
     * Android FUSE / FAT32 / exFAT name matching AOSP `FileUtils.buildValidFatFilename` rules,
     * while preserving extensions, hidden dotfiles (`.nomedia`), spaces, Unicode, and <= 240 UTF-8 bytes.
     */
    fun sanitizeFatFilename(name: String, isDirectory: Boolean): String {
        val sb = StringBuilder(name.length)
        for (ch in name) {
            val illegal = ch.code < 0x20 || ch.code == 0x7F ||
                ch == '"' || ch == '*' || ch == '/' || ch == ':' ||
                ch == '<' || ch == '>' || ch == '?' || ch == '\\' || ch == '|'
            sb.append(if (illegal) '_' else ch)
        }
        // Strip trailing dots/spaces (rejected by FAT/FUSE) without stripping leading dots on dotfiles
        var cleaned = sb.toString()
        while (cleaned.length > 1 && (cleaned.endsWith(' ') || cleaned.endsWith('.'))) {
            cleaned = cleaned.dropLast(1)
        }
        if (cleaned.isBlank() || cleaned == "." || cleaned == "..") {
            cleaned = "_"
        }
        return truncateUtf8PreservingExtension(cleaned, isDirectory, maxBytes = 240)
    }

    fun resolveLocalDestinationName(destDir: File, name: String, isDirectory: Boolean): String =
        if (requiresFatSafeNames(destDir)) sanitizeFatFilename(name, isDirectory) else name

    /**
     * Short, constant-length temporary staging name ending in `.cronos-part` so even 255-byte
     * filenames never fail with `ENAMETOOLONG` and temp names never embed special characters.
     */
    fun tempPartName(): String =
        ".cronos-${System.nanoTime().toString(36)}-${tempSeq.incrementAndGet().toString(36)}.cronos-part"

    private fun boundedPrefixedName(tag: String, targetName: String): String {
        val prefix = "$tag${System.nanoTime()}${tempSeq.incrementAndGet()}-"
        val budget = (240 - prefix.toByteArray(Charsets.UTF_8).size).coerceAtLeast(16)
        val safeTail = truncateUtf8PreservingExtension(sanitizeFatFilename(targetName, isDirectory = false), isDirectory = false, maxBytes = budget)
        return "$prefix$safeTail"
    }

    /** Bounded `.cronos-bak-<digits>-<name>` filename guaranteed <= 240 UTF-8 bytes and FAT-safe. */
    fun boundedBackupName(targetName: String): String = boundedPrefixedName(".cronos-bak-", targetName)

    /** Bounded `.cronos-stage-<digits>-<name>` filename guaranteed <= 240 UTF-8 bytes and FAT-safe. */
    fun boundedStageName(targetName: String): String = boundedPrefixedName(".cronos-stage-", targetName)

    private fun truncateUtf8PreservingExtension(name: String, isDirectory: Boolean, maxBytes: Int): String {
        if (name.toByteArray(Charsets.UTF_8).size <= maxBytes) return name
        val (base, ext) = splitNameForUnique(name, isDirectory)
        val extBytes = ext.toByteArray(Charsets.UTF_8).size
        val keepExt = ext.isNotEmpty() && extBytes < maxBytes - 8
        val budget = if (keepExt) maxBytes - extBytes else maxBytes
        val source = if (keepExt) base else name
        val out = StringBuilder()
        var used = 0
        var i = 0
        while (i < source.length) {
            val cp = source.codePointAt(i)
            val chStr = String(Character.toChars(cp))
            val b = chStr.toByteArray(Charsets.UTF_8).size
            if (used + b > budget) break
            out.append(chStr)
            used += b
            i += Character.charCount(cp)
        }
        val trimmedBase = out.toString().trimEnd(' ', '.').ifEmpty { "_" }
        return if (keepExt) "$trimmedBase$ext" else trimmedBase
    }

    private fun problemWith(name: String): String? = when {
        name.isBlank() -> "The name is empty."
        name == "." || name == ".." -> "That name is not allowed."
        name.contains('/') || name.contains('\\') || name.contains('\u0000') -> "The name cannot contain a path separator."
        name.length > 240 -> "The name is too long."
        else -> null
    }
}
