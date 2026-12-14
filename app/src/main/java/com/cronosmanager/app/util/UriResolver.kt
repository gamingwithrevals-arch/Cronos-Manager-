package com.cronosmanager.app.util

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import java.io.File
import java.io.FileOutputStream

/** Resolves external ACTION_VIEW / ACTION_SEND URIs to real local paths when possible, or caches stream copies. */
object UriResolver {
    private const val COPY_BUFFER_SIZE = 256 * 1024
    private const val CACHE_TTL_MS = 24L * 60 * 60 * 1000

    fun resolveToLocalFile(context: Context, uri: Uri): File? {
        if (uri.scheme == "file") {
            return uri.path?.let { File(it) }?.takeIf { it.isFile }
        }
        resolveExternalStoragePath(uri)?.takeIf { it.isFile }?.let { return it }

        val displayName = queryDisplayName(context, uri)
            ?.replace(Regex("[\\\\/:*?\"<>|]"), "_")
            ?.takeIf { it.isNotBlank() }
            ?: "incoming_archive.zip"

        val dir = File(context.cacheDir, "incoming").apply { mkdirs() }
        pruneOldCache(dir)

        val target = File(dir, "${System.currentTimeMillis()}_$displayName")
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(target).use { output -> input.copyTo(output, COPY_BUFFER_SIZE) }
            } ?: return null
            target.takeIf { it.isFile && it.length() > 0L }
        }.onFailure {
            target.delete()
        }.getOrNull()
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

    private fun queryDisplayName(context: Context, uri: Uri): String? {
        val cursor = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        }.getOrNull() ?: return uri.lastPathSegment
        return cursor.use { c ->
            if (c.moveToFirst()) c.getString(0) else uri.lastPathSegment
        }
    }
}
