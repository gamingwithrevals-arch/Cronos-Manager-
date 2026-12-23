package com.cronosmanager.app.util

import android.system.Os
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Resolves external ACTION_VIEW / ACTION_SEND URIs to real local paths when possible, or caches stream copies. */
object UriResolver {
    private const val COPY_BUFFER_SIZE = 256 * 1024
    private const val CACHE_TTL_MS = 24L * 60 * 60 * 1000

    suspend fun resolveToLocalFile(context: Context, uri: Uri): File? {
        if (uri.scheme == "file") {
            return uri.path?.let { File(it) }?.takeIf { it.isFile }
        }
        resolveExternalStoragePath(uri)?.takeIf { it.isFile }?.let { return it }
        resolveMediaStorePath(context, uri)?.takeIf { it.isFile }?.let { return it }
        resolveFileProviderPath(uri)?.takeIf { it.isFile }?.let { return it }
        resolveDescriptorRealPath(context, uri)?.takeIf { it.isFile && it.canRead() }?.let { return it }

        val displayName = queryDisplayName(context, uri)
            ?.replace(Regex("[\\\\/:*?\"<>|]"), "_")
            ?.takeIf { it.isNotBlank() }
            ?: "incoming_archive.zip"

        val dir = File(context.cacheDir, "incoming").apply { mkdirs() }
        pruneOldCache(dir)

        val target = File(dir, "${System.currentTimeMillis()}_$displayName")
        val coroutineContext = currentCoroutineContext()
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(target).use { output ->
                    val buffer = ByteArray(COPY_BUFFER_SIZE)
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                    }
                }
            } ?: return null
            target.takeIf { it.isFile && it.length() > 0L }
        } catch (cancelled: CancellationException) {
            target.delete()
            throw cancelled
        } catch (_: Exception) {
            target.delete()
            null
        }
    }

    private fun pruneOldCache(dir: File) {
        val cutoff = System.currentTimeMillis() - CACHE_TTL_MS
        dir.listFiles()?.forEach { file ->
            if (file.isFile && file.lastModified() < cutoff) {
                file.delete()
            }
        }
    }

    private fun resolveExternalStoragePath(uri: Uri): File? {
        if (uri.authority != "com.android.externalstorage.documents") return null
        val docId = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull() ?: return null
        val parts = docId.split(":", limit = 2)
        if (parts.size != 2) return null
        val volume = parts[0]
        val relPath = parts[1]
        return if (volume.equals("primary", ignoreCase = true)) {
            File(Environment.getExternalStorageDirectory(), relPath)
        } else {
            File("/storage/$volume", relPath)
        }
    }

    private fun resolveMediaStorePath(context: Context, uri: Uri): File? {
        val cursor = runCatching {
            context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)
        }.getOrNull() ?: return null
        return cursor.use { c ->
            if (!c.moveToFirst()) return null
            val idx = c.getColumnIndex(MediaStore.MediaColumns.DATA)
            if (idx < 0) return null
            val path = c.getString(idx)?.takeIf { it.isNotBlank() } ?: return null
            File(path)
        }
    }

    private fun resolveFileProviderPath(uri: Uri): File? {
        val rawPath = uri.path ?: return null
        val storageRoot = Environment.getExternalStorageDirectory()
        // Direct /storage/emulated/0/... embedded inside FileProvider URI
        val storageIdx = rawPath.indexOf("/storage/")
        if (storageIdx >= 0) {
            File(rawPath.substring(storageIdx)).takeIf { it.isFile }?.let { return it }
        }
        // Common FileProvider mount prefixes used by browsers and file managers
        val prefixes = listOf(
            "/external_files/",
            "/external_storage_root/",
            "/external/",
            "/root/",
            "/my_downloads/",
        )
        for (prefix in prefixes) {
            val idx = rawPath.indexOf(prefix)
            if (idx >= 0) {
                val tail = rawPath.substring(idx + prefix.length).trimStart('/')
                if (tail.isNotEmpty()) {
                    val candidate = if (prefix == "/root/") File("/$tail") else File(storageRoot, tail)
                    if (candidate.isFile) return candidate
                }
            }
        }
        return null
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? {
        val cursor = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        }.getOrNull() ?: return uri.lastPathSegment
        return cursor.use { c ->
            if (c.moveToFirst()) c.getString(0) else uri.lastPathSegment
        }
    }

    /** Zero-copy backing-path lookup via /proc/self/fd/<fd> so huge external archives open instantly without caching. */
    private fun resolveDescriptorRealPath(context: Context, uri: Uri): File? = runCatching {
        context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
            val link = Os.readlink("/proc/self/fd/${pfd.fd}")
            if (link.isNullOrBlank() || link.startsWith("/proc/") || link.contains("(deleted)")) {
                return@use null
            }
            val candidate = File(link)
            if (candidate.isFile && candidate.canRead()) candidate else null
        }
    }.getOrNull()
}
