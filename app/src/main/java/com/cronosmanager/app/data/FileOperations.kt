package com.cronosmanager.app.data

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
    fun createFolder(parent: File, name: String): Result<File> = runCatching {
        problemWith(name)?.let { throw IllegalArgumentException(it) }
        if (!parent.isDirectory) throw IllegalStateException("The parent folder does not exist.")
        val target = File(parent, name)
        if (target.exists()) throw IllegalStateException("A file with that name already exists.")
        if (PrivilegedFileAccess.supports(target.absolutePath)) {
            PrivilegedFileAccess.createFolder(target.absolutePath).getOrThrow()
        } else if (!target.mkdirs()) {
            throw IllegalStateException("The folder could not be created.")
        }
        target
    }

    fun rename(file: File, name: String): Result<File> = runCatching {
        problemWith(name)?.let { throw IllegalArgumentException(it) }
        if (!file.exists() && !Files.isSymbolicLink(file.toPath())) {
            throw FileNotFoundException("The item no longer exists.")
        }
        if (file.name == name) return@runCatching file
        val target = File(file.parentFile, name)
        val caseOnlySameFile = file.name.equals(name, ignoreCase = true) &&
            target.exists() &&
            runCatching { Files.isSameFile(file.toPath(), target.toPath()) }.getOrDefault(false)
        if (target.exists() && !caseOnlySameFile) {
            throw IllegalStateException("A file with that name already exists.")
        }
        if (PrivilegedFileAccess.supports(file.absolutePath) || PrivilegedFileAccess.supports(target.absolutePath)) {
            PrivilegedFileAccess.rename(file.absolutePath, target.absolutePath).getOrThrow()
        } else if (caseOnlySameFile) {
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

    private fun problemWith(name: String): String? = when {
        name.isBlank() -> "The name is empty."
        name == "." || name == ".." -> "That name is not allowed."
        name.contains('/') || name.contains('\\') || name.contains('\u0000') -> "The name cannot contain a path separator."
        name.length > 240 -> "The name is too long."
        else -> null
    }
}
