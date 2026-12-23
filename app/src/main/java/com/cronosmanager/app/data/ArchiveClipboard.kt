package com.cronosmanager.app.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ArchivePickClip(
    val archivePath: String,
    val archiveName: String,
    val password: String?,
    val nameEncoding: String?,
    val entries: List<String>,
)

/** Holds entries copied out of an archive so the user can paste them into any folder in Files. */
object ArchiveClipboard {
    private val _clip = MutableStateFlow<ArchivePickClip?>(null)
    val clip = _clip.asStateFlow()

    fun set(
        archivePath: String,
        archiveName: String,
        password: String?,
        nameEncoding: String?,
        entries: List<String>,
    ) {
        val clean = entries.map { it.trim().trimStart('/') }.filter { it.isNotEmpty() }.distinct()
        if (clean.isEmpty()) return
        _clip.value = ArchivePickClip(
            archivePath = archivePath,
            archiveName = archiveName,
            password = password,
            nameEncoding = nameEncoding,
            entries = clean,
        )
    }

    fun removeEntry(entry: String) {
        val current = _clip.value ?: return
        val remaining = current.entries.filterNot { it == entry }
        _clip.value = if (remaining.isEmpty()) null else current.copy(entries = remaining)
    }

    fun clear() {
        _clip.value = null
    }
}
