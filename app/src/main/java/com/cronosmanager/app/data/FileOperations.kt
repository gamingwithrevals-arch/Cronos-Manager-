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

    private fun problemWith(name: String): String? = when {
        name.isBlank() -> "The name is empty."
        name == "." || name == ".." -> "That name is not allowed."
        name.contains('/') || name.contains('\\') -> "The name cannot contain a path separator."
        name.length > 240 -> "The name is too long."
        else -> null
    }
}
