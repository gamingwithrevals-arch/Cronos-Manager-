package com.cronosmanager.app.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.cronosmanager.app.util.isArchive
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes

/** How a folder's entries are ordered. */
enum class SortMode(val label: String) {
    Name("Name"),
    Size("Size"),
    Date("Date"),
    Type("Type"),
}

/** What the lists show and how they are ordered. */
data class ListOptions(
    val showHidden: Boolean = false,
    val sort: SortMode = SortMode.Name,
    val descending: Boolean = false,
)

/**
 * One place that lists a folder, for local paths and storage-app providers alike. [list] is safe
 * to call from the UI: the work runs on Dispatchers.IO. Returns null when the folder cannot be read.
 */
object FileListing {
    /** The last provider error, kept so the screen can show what went wrong. */
    @Volatile
    var lastError: String? = null
        private set

    internal fun recordError(error: String?) {
        lastError = error
    }

    suspend fun list(context: Context, location: String, options: ListOptions = ListOptions()): List<FileItem>? =
        withContext(Dispatchers.IO) {
            if (!SafStorage.isSaf(location)) {
                return@withContext listLocal(location, options)
            }
            val uri = Uri.parse(location)
            val realPath = PinnedStorage.resolveTreePath(uri) ?: PinnedStorage.resolveDocumentPath(uri)
            if (realPath != null) {
                listLocal(realPath, options)
            } else {
                listProvider(context, uri)?.let { items ->
                    FileSort.sort(
                        items.filter { options.showHidden || !it.name.startsWith(".") },
                        options.sort,
                        options.descending,
                    )
                }
            }
        }

    /** Synchronous local listing. UI code should use [list] so the work stays off the main thread. */
    fun listLocal(path: String, options: ListOptions = ListOptions()): List<FileItem>? {
        lastError = null
        try {
            PrivilegedFileAccess.list(path, options)?.let { return it }
        } catch (error: Exception) {
            lastError = error.message ?: "Elevated directory listing failed."
            return null
        }
        val children = try {
            File(path).listFiles()
        } catch (error: SecurityException) {
            lastError = error.message
            null
        } ?: return null
        val items = ArrayList<FileItem>(children.size)
        for (child in children) {
            val name = child.name
            if (!options.showHidden && (name.startsWith(".") || name.endsWith(".cronos-part"))) continue
            val attrs = runCatching {
                Files.readAttributes(child.toPath(), BasicFileAttributes::class.java)
            }.getOrNull()
            val isDir = attrs?.isDirectory ?: child.isDirectory
            val size = if (isDir) 0L else (attrs?.size() ?: child.length())
            val modified = attrs?.lastModifiedTime()?.toMillis() ?: child.lastModified()
            items.add(
                FileItem(
                    name = name,
                    path = child.absolutePath,
                    directory = isDir,
                    size = size,
                    modified = modified,
                    archive = !isDir && isArchive(name),
                ),
            )
        }
        return FileSort.sort(items, options.sort, options.descending)
    }

    private fun listProvider(context: Context, treeUri: Uri): List<FileItem>? {
        lastError = null
        SafStorage.list(context, treeUri)?.let { return it }
        return try {
            val docId = DocumentsContract.getTreeDocumentId(treeUri)
            val childrenUri = DocumentsContract.buildChildDocumentsUri(treeUri.authority, docId)
            val items = queryChildren(context, childrenUri, treeUri)
            if (items == null) {
                lastError = "The provider returned no listing for this folder."
            }
            items
        } catch (error: Exception) {
            lastError = error.message ?: error::class.java.simpleName
            null
        }
    }

    private fun queryChildren(context: Context, childrenUri: Uri, treeUri: Uri): List<FileItem>? {
        val cursor = context.contentResolver.query(
            childrenUri,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            ),
            null,
            null,
            null,
        ) ?: return null
        return cursor.use { c ->
            val items = ArrayList<FileItem>(c.count.coerceAtLeast(0))
            while (c.moveToNext()) {
                val id = c.getString(0) ?: continue
                val name = c.getString(1) ?: continue
                val directory = c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR
                items.add(
                    FileItem(
                        name = name,
                        path = DocumentsContract.buildDocumentUriUsingTree(treeUri, id).toString(),
                        directory = directory,
                        size = if (directory || c.isNull(3)) 0L else c.getLong(3).coerceAtLeast(0L),
                        modified = if (c.isNull(4)) 0L else c.getLong(4),
                        archive = !directory && isArchive(name),
                        documentId = id,
                    ),
                )
            }
            items
        }
    }
}
