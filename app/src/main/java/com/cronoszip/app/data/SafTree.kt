package com.cronoszip.app.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import com.cronoszip.app.util.FileOpener
import com.cronoszip.app.util.isArchive
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files

/**
 * File operations on SAF-mounted storage (App Storage, SD cards, USB drives) with full
 * Merge / Replace / Skip / KeepBoth conflict support and space-saving file-by-file moves.
 */
object SafTree {
    private const val BUFFER_SIZE = 1024 * 1024
    private const val READ_FLAGS = Intent.FLAG_GRANT_READ_URI_PERMISSION
    private const val WRITE_FLAGS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

    fun persist(context: Context, treeUri: Uri): Boolean {
        val resolver = context.contentResolver
        return runCatching { resolver.takePersistableUriPermission(treeUri, WRITE_FLAGS) }
            .recoverCatching { resolver.takePersistableUriPermission(treeUri, READ_FLAGS) }
            .isSuccess
    }

    fun isGranted(context: Context, treeUri: Uri): Boolean =
        context.contentResolver.persistedUriPermissions.any { it.uri == treeUri && it.isReadPermission }

    fun canWrite(context: Context, treeUri: Uri): Boolean =
        context.contentResolver.persistedUriPermissions.any { it.uri == treeUri && it.isWritePermission }

    fun rootDocumentUri(treeUri: Uri): Uri =
        DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))

    fun list(context: Context, treeUri: Uri, parentDocId: String): Result<List<FileItem>> = runCatching {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        val cursor = context.contentResolver.query(childrenUri, columns, null, null, null)
            ?: throw IllegalStateException("The storage did not answer the listing request.")
        val items = cursor.use { c ->
            val out = ArrayList<FileItem>(c.count.coerceAtLeast(0))
            while (c.moveToNext()) {
                val id = c.getString(0) ?: continue
                val name = c.getString(1) ?: continue
                val directory = c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR
                out.add(
                    FileItem(
                        name = name,
                        path = DocumentsContract.buildDocumentUriUsingTree(treeUri, id).toString(),
                        directory = directory,
                        size = if (c.isNull(3)) 0L else c.getLong(3),
                        modified = if (c.isNull(4)) 0L else c.getLong(4),
                        archive = !directory && isArchive(name),
                        documentId = id,
                    ),
                )
            }
            out
        }
        items.filter { it.directory }.sortedBy { it.name.lowercase() } +
            items.filter { !it.directory }.sortedBy { it.name.lowercase() }
    }

    /** Returns the names of items in [names] that already exist inside [parentDocUri]. */
    fun conflicts(context: Context, names: List<String>, parentDocUri: Uri): List<String> {
        val existing = existingChildrenMap(context, parentDocUri)
        return names.filter { existing.containsKey(it) }
    }

    fun openInput(context: Context, docUri: Uri): Result<InputStream> = runCatching {
        context.contentResolver.openInputStream(docUri)
            ?: throw IllegalStateException("Could not open the file for reading.")
    }

    fun openOutput(context: Context, docUri: Uri): Result<OutputStream> = runCatching {
        context.contentResolver.openOutputStream(docUri, "wt")
            ?: throw IllegalStateException("Could not open the file for writing.")
    }

    fun createFolder(context: Context, parentDocUri: Uri, name: String): Result<Uri> = runCatching {
        requireName(name)
        DocumentsContract.createDocument(
            context.contentResolver,
            parentDocUri,
            DocumentsContract.Document.MIME_TYPE_DIR,
            name,
        ) ?: throw IllegalStateException("The storage refused to create the folder.")
    }

    fun createFile(context: Context, parentDocUri: Uri, name: String): Result<Uri> = runCatching {
        requireName(name)
        val mime = FileOpener.mimeFor(name).let { if (it == "*/*") "application/octet-stream" else it }
        DocumentsContract.createDocument(context.contentResolver, parentDocUri, mime, name)
            ?: throw IllegalStateException("The storage refused to create the file.")
    }

    fun rename(context: Context, docUri: Uri, newName: String): Result<Uri> = runCatching {
        requireName(newName)
        DocumentsContract.renameDocument(context.contentResolver, docUri, newName)
            ?: throw IllegalStateException("The storage refused to rename the item.")
    }

    fun delete(context: Context, docUri: Uri): Result<Unit> = runCatching {
        if (!DocumentsContract.deleteDocument(context.contentResolver, docUri)) {
            throw IllegalStateException("The storage refused to delete the item.")
        }
    }

    /**
     * Copies (or moves file-by-file when [move] is true) a local file or folder into [parentDocUri],
     * freeing internal storage space after each file instead of waiting for the whole folder.
     */
    fun copyToTree(
        context: Context,
        source: File,
        parentDocUri: Uri,
        policy: ConflictPolicy = ConflictPolicy.KeepBoth,
        move: Boolean = false,
        onBytes: (Long) -> Unit = {},
    ): Result<Uri> = runCatching {
        val buffer = ByteArray(BUFFER_SIZE)
        copyToTreeInternal(context, source, parentDocUri, policy, move, checkConflicts = true, buffer = buffer, onBytes = onBytes)
    }

    private fun copyToTreeInternal(
        context: Context,
        source: File,
        parentDocUri: Uri,
        policy: ConflictPolicy,
        move: Boolean,
        checkConflicts: Boolean,
        buffer: ByteArray,
        onBytes: (Long) -> Unit,
    ): Uri {
        if (Files.isSymbolicLink(source.toPath())) return parentDocUri

        val existing = if (checkConflicts) existingChildrenMap(context, parentDocUri)[source.name] else null
        if (existing != null) {
            val existingUri = Uri.parse(existing.path)
            when (policy) {
                ConflictPolicy.Skip -> return existingUri
                ConflictPolicy.Replace -> delete(context, existingUri).getOrThrow()
                ConflictPolicy.Merge -> {
                    if (source.isDirectory && existing.directory) {
                        source.listFiles().orEmpty().forEach { child ->
                            copyToTreeInternal(context, child, existingUri, policy, move, checkConflicts = true, buffer = buffer, onBytes = onBytes)
                        }
                        if (move && source.listFiles().isNullOrEmpty()) source.delete()
                        return existingUri
                    } else if (!source.isDirectory && !existing.directory) {
                        writeLocalToDoc(context, source, existingUri, buffer, onBytes)
                        if (move) source.delete()
                        return existingUri
                    } else {
                        delete(context, existingUri).getOrThrow()
                    }
                }
                ConflictPolicy.KeepBoth -> Unit // SAF provider auto-renames on createDocument
            }
        }

        return if (source.isDirectory) {
            val folder = createFolder(context, parentDocUri, source.name).getOrThrow()
            source.listFiles().orEmpty().forEach { child ->
                copyToTreeInternal(context, child, folder, policy, move, checkConflicts = false, buffer = buffer, onBytes = onBytes)
            }
            if (move && source.listFiles().isNullOrEmpty()) source.delete()
            folder
        } else {
            val target = createFile(context, parentDocUri, source.name).getOrThrow()
            writeLocalToDoc(context, source, target, buffer, onBytes)
            if (move) source.delete()
            target
        }
    }

    /**
     * Copies (or moves file-by-file when [move] is true) one item from a mounted SAF tree into
     * [destDir] on internal storage using atomic .cronos-part writes.
     */
    fun copyFromTree(
        context: Context,
        treeUri: Uri,
        docId: String,
        name: String,
        isDirectory: Boolean,
        destDir: File,
        policy: ConflictPolicy = ConflictPolicy.KeepBoth,
        move: Boolean = false,
        onBytes: (Long) -> Unit = {},
    ): Result<File> = runCatching {
        val buffer = ByteArray(BUFFER_SIZE)
        copyFromTreeInternal(context, treeUri, docId, name, isDirectory, destDir, policy, move, buffer, onBytes)
    }

    private fun copyFromTreeInternal(
        context: Context,
        treeUri: Uri,
        docId: String,
        name: String,
        isDirectory: Boolean,
        destDir: File,
        policy: ConflictPolicy,
        move: Boolean,
        buffer: ByteArray,
        onBytes: (Long) -> Unit,
    ): File {
        requireName(name)
        val existing = File(destDir, name)
        val target: File = if (!existing.exists()) {
            existing
        } else {
            when (policy) {
                ConflictPolicy.Skip -> return existing
                ConflictPolicy.Replace -> {
                    existing.deleteRecursively()
                    existing
                }
                ConflictPolicy.Merge -> {
                    if (isDirectory != existing.isDirectory) existing.deleteRecursively()
                    existing
                }
                ConflictPolicy.KeepBoth -> uniqueLocalTarget(destDir, name)
            }
        }

        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
        if (isDirectory) {
            if (!target.isDirectory && !target.mkdirs()) {
                throw IllegalStateException("Could not create ${target.name} on the phone.")
            }
            val children = list(context, treeUri, docId).getOrThrow()
            for (child in children) {
                val childId = child.documentId ?: continue
                copyFromTreeInternal(context, treeUri, childId, child.name, child.directory, target, policy, move, buffer, onBytes)
            }
            if (move && list(context, treeUri, docId).getOrNull().isNullOrEmpty()) {
                runCatching { delete(context, docUri) }
            }
        } else {
            val part = File(target.parentFile, "${target.name}.cronos-part")
            try {
                openInput(context, docUri).getOrThrow().use { rawIn ->
                    BufferedInputStream(rawIn, BUFFER_SIZE).use { input ->
                        BufferedOutputStream(FileOutputStream(part), BUFFER_SIZE).use { output ->
                            pump(input, output, buffer, onBytes)
                        }
                    }
                }
                if (target.exists()) target.delete()
                if (!part.renameTo(target)) {
                    throw IllegalStateException("Could not finalize ${target.name}.")
                }
            } catch (e: Throwable) {
                part.delete()
                throw e
            }
            if (move) delete(context, docUri).getOrThrow()
        }
        return target
    }

    private fun writeLocalToDoc(context: Context, source: File, targetUri: Uri, buffer: ByteArray, onBytes: (Long) -> Unit) {
        BufferedInputStream(FileInputStream(source), BUFFER_SIZE).use { input ->
            openOutput(context, targetUri).getOrThrow().use { rawOut ->
                BufferedOutputStream(rawOut, BUFFER_SIZE).use { output ->
                    pump(input, output, buffer, onBytes)
                }
            }
        }
    }

    private fun existingChildrenMap(context: Context, parentDocUri: Uri): Map<String, FileItem> {
        val segments = parentDocUri.pathSegments
        val treeIdx = segments.indexOf("tree")
        val authority = parentDocUri.authority ?: return emptyMap()
        if (treeIdx < 0 || treeIdx + 1 >= segments.size) return emptyMap()
        val treeUri = DocumentsContract.buildTreeDocumentUri(authority, segments[treeIdx + 1])
        val parentDocId = runCatching { DocumentsContract.getDocumentId(parentDocUri) }.getOrNull() ?: return emptyMap()
        return list(context, treeUri, parentDocId).getOrNull()?.associateBy { it.name }.orEmpty()
    }

    private fun uniqueLocalTarget(dir: File, name: String): File {
        var target = File(dir, name)
        if (!target.exists()) return target
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var index = 1
        while (target.exists()) {
            target = File(dir, "$base ($index)$ext")
            index++
        }
        return target
    }

    private fun pump(input: InputStream, output: OutputStream, buffer: ByteArray, onBytes: (Long) -> Unit) {
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            output.write(buffer, 0, n)
            onBytes(n.toLong())
        }
        output.flush()
    }

    private fun requireName(name: String) {
        require(name.isNotBlank() && '/' !in name && '\\' !in name && name != "." && name != "..") {
            "That name is not allowed."
        }
    }
}
