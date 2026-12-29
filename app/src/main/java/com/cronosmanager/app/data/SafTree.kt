package com.cronosmanager.app.data

import kotlinx.coroutines.CancellationException
import java.io.IOException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import com.cronosmanager.app.util.FileOpener
import com.cronosmanager.app.util.isArchive
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files

object SafTree {
    private const val BUFFER_SIZE = 1024 * 1024
    private const val WRITE_BUFFER_SIZE = 2 * 1024 * 1024
    private const val READ_FLAGS = Intent.FLAG_GRANT_READ_URI_PERMISSION
    private const val WRITE_FLAGS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

    fun persist(context: Context, treeUri: Uri): Boolean {
        val resolver = context.contentResolver
        return runCatching { resolver.takePersistableUriPermission(treeUri, WRITE_FLAGS) }
            .recoverCatching { resolver.takePersistableUriPermission(treeUri, READ_FLAGS) }
            .isSuccess
    }

    fun canWrite(context: Context, treeUri: Uri): Boolean =
        context.contentResolver.persistedUriPermissions.any { it.uri == treeUri && it.isWritePermission }

    fun rootDocumentUri(treeUri: Uri): Uri =
        runCatching {
            DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
        }.getOrDefault(treeUri)

    fun treeUriOf(docUri: Uri): Uri? {
        val segments = docUri.pathSegments
        val treeIdx = segments.indexOf("tree")
        val authority = docUri.authority ?: return null
        if (treeIdx < 0 || treeIdx + 1 >= segments.size) return null
        return DocumentsContract.buildTreeDocumentUri(authority, segments[treeIdx + 1])
    }

    fun isDirectory(context: Context, docUri: Uri): Boolean {
        val cursor = runCatching {
            context.contentResolver.query(
                docUri,
                arrayOf(DocumentsContract.Document.COLUMN_MIME_TYPE),
                null,
                null,
                null,
            )
        }.getOrNull() ?: return false
        return cursor.use { c ->
            if (!c.moveToFirst()) return@use false
            val mimeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val idx = if (mimeIdx >= 0) mimeIdx else 0
            runCatching { c.getString(idx) }.getOrNull() == DocumentsContract.Document.MIME_TYPE_DIR
        }
    }

    fun exists(context: Context, docUri: Uri): Boolean {
        val cursor = runCatching {
            context.contentResolver.query(
                docUri,
                arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID),
                null,
                null,
                null,
            )
        }.getOrNull() ?: return false
        return cursor.use { it.moveToFirst() }
    }

    /** True when the SAF provider explicitly advertises `FLAG_SUPPORTS_MOVE` for [docUri]. */
    fun supportsMove(context: Context, docUri: Uri): Boolean {
        val cursor = runCatching {
            context.contentResolver.query(
                docUri,
                arrayOf(DocumentsContract.Document.COLUMN_FLAGS),
                null,
                null,
                null,
            )
        }.getOrNull() ?: return false
        return cursor.use { c ->
            if (!c.moveToFirst() || c.isNull(0)) return@use false
            val flags = runCatching { c.getInt(0) }.getOrDefault(0)
            (flags and DocumentsContract.Document.FLAG_SUPPORTS_MOVE) != 0
        }
    }

    /** True when the SAF provider explicitly advertises `FLAG_SUPPORTS_RENAME` for [docUri]. */
    fun supportsRename(context: Context, docUri: Uri): Boolean {
        val cursor = runCatching {
            context.contentResolver.query(
                docUri,
                arrayOf(DocumentsContract.Document.COLUMN_FLAGS),
                null,
                null,
                null,
            )
        }.getOrNull() ?: return false
        return cursor.use { c ->
            if (!c.moveToFirst() || c.isNull(0)) return@use false
            val flags = runCatching { c.getInt(0) }.getOrDefault(0)
            (flags and DocumentsContract.Document.FLAG_SUPPORTS_RENAME) != 0
        }
    }

    /**
     * True when [srcDocUri] can be atomically relocated into [destParentDocUri] via
     * `DocumentsContract.moveDocument` (same provider authority, same SAF tree, valid parent,
     * distinct parent, destination is a directory, not moving into self/descendant, and provider
     * advertises `FLAG_SUPPORTS_MOVE`).
     */
    fun canNativeMove(context: Context, srcDocUri: Uri, destParentDocUri: Uri): Boolean {
        val auth = srcDocUri.authority?.takeIf { it.isNotBlank() } ?: return false
        if (auth != destParentDocUri.authority) return false
        val srcTree = treeUriOf(srcDocUri) ?: return false
        val destTree = treeUriOf(destParentDocUri) ?: return false
        if (srcTree != destTree) return false
        if (parentDocumentUri(srcDocUri) == null) return false
        if (isSameParent(srcDocUri, destParentDocUri)) return false
        if (isSameOrDescendant(srcDocUri, destParentDocUri)) return false
        if (!isDirectory(context, destParentDocUri)) return false
        return supportsMove(context, srcDocUri)
    }

    internal enum class NativeMoveResolution {
        Succeeded,
        RecoveredMovedAtDestination,
        FallbackToStream,
        SourceVanishedError,
        PartialDestinationConflictError,
        MetadataMismatchError,
    }

    /**
     * Pure post-call state classifier after `DocumentsContract.moveDocument`:
     * requires destination parent membership, source removal from old parent, and metadata
     * (directory type + file byte size) agreement — never trusts `exists(movedUri)` alone.
     */
    internal fun resolveNativeMoveState(
        returnedValidDest: Boolean,
        srcStillInSourceParent: Boolean,
        destChildNowExists: Boolean,
        destMetadataMatches: Boolean = true,
    ): NativeMoveResolution = when {
        returnedValidDest && !srcStillInSourceParent && destMetadataMatches -> NativeMoveResolution.Succeeded
        !srcStillInSourceParent && destChildNowExists && destMetadataMatches -> NativeMoveResolution.RecoveredMovedAtDestination
        destChildNowExists && !destMetadataMatches -> NativeMoveResolution.MetadataMismatchError
        !srcStillInSourceParent && !destChildNowExists -> NativeMoveResolution.SourceVanishedError
        srcStillInSourceParent && destChildNowExists -> NativeMoveResolution.PartialDestinationConflictError
        else -> NativeMoveResolution.FallbackToStream
    }

    internal enum class OverwriteCrashState {
        Clean,
        StagedTempOnlyOriginalIntact,
        InterruptedBeforePromoteBothCopiesPreserved,
        PromotedWithOrphanBackup,
        OrphanBackupTargetMissing,
        AmbiguousPreserveAll,
    }

    internal data class OverwriteRecoveryReport(
        val targetName: String,
        val state: OverwriteCrashState,
        val targetPresent: Boolean,
        val stagedNames: List<String>,
        val backupNames: List<String>,
    )

    /**
     * Non-destructive crash-state classifier for `.cronos-stage-<stamp>-<name>` and
     * `.cronos-bak-<stamp>-<name>` artifacts left behind by process death (`SIGKILL`).
     * Never deletes or overwrites any file automatically; preserves all copies when ambiguous.
     */
    internal fun inspectOverwriteArtifacts(entryNames: Collection<String>): List<OverwriteRecoveryReport> {
        val nameSet = entryNames.toSet()
        val stagedByTarget = LinkedHashMap<String, MutableList<String>>()
        val backupByTarget = LinkedHashMap<String, MutableList<String>>()

        fun extractTarget(name: String, prefix: String): String? {
            if (!name.startsWith(prefix)) return null
            val rest = name.removePrefix(prefix)
            val dash = rest.indexOf('-')
            if (dash <= 0 || dash >= rest.lastIndex) return null
            val stamp = rest.substring(0, dash)
            if (!stamp.all { it.isDigit() }) return null
            return rest.substring(dash + 1).takeIf { it.isNotEmpty() }
        }

        for (entry in entryNames) {
            extractTarget(entry, ".cronos-stage-")?.let { target ->
                stagedByTarget.getOrPut(target) { ArrayList() }.add(entry)
            }
            extractTarget(entry, ".cronos-bak-")?.let { target ->
                backupByTarget.getOrPut(target) { ArrayList() }.add(entry)
            }
        }

        val affectedTargets = (stagedByTarget.keys + backupByTarget.keys).distinct()
        return affectedTargets.map { target ->
            val targetPresent = target in nameSet
            val staged = stagedByTarget[target].orEmpty().sorted()
            val backups = backupByTarget[target].orEmpty().sorted()
            val state = when {
                staged.size > 1 || backups.size > 1 -> OverwriteCrashState.AmbiguousPreserveAll
                targetPresent && staged.isNotEmpty() && backups.isNotEmpty() -> OverwriteCrashState.AmbiguousPreserveAll
                targetPresent && staged.size == 1 && backups.isEmpty() -> OverwriteCrashState.StagedTempOnlyOriginalIntact
                !targetPresent && staged.size == 1 && backups.size == 1 -> OverwriteCrashState.InterruptedBeforePromoteBothCopiesPreserved
                targetPresent && staged.isEmpty() && backups.size == 1 -> OverwriteCrashState.PromotedWithOrphanBackup
                !targetPresent && staged.isEmpty() && backups.size == 1 -> OverwriteCrashState.OrphanBackupTargetMissing
                else -> OverwriteCrashState.AmbiguousPreserveAll
            }
            OverwriteRecoveryReport(
                targetName = target,
                state = state,
                targetPresent = targetPresent,
                stagedNames = staged,
                backupNames = backups,
            )
        }
    }

    /**
     * Stage-first safe overwrite engine for SAF (and unit-testable with mock providers).
     * Never truncates or deletes [existingId] before the replacement is 100% written & verified.
     * Refuses the overwrite cleanly if the provider cannot safely rename documents.
     */
    internal fun <T : Any> executeSafeOverwrite(
        targetName: String,
        existingId: T,
        providerSupportsRename: Boolean,
        stagedName: String,
        backupName: String,
        createStaged: (String) -> T,
        writeAndVerifyStaged: (T) -> Unit,
        renameDoc: (T, String) -> T?,
        docExists: (T) -> Boolean,
        deleteDoc: (T) -> Unit,
    ): T {
        if (!providerSupportsRename) {
            throw IllegalStateException(
                "This storage provider does not support safe replacement of '$targetName' without risking the existing file. Choose Keep both, or remove it first.",
            )
        }
        val staged = createStaged(stagedName)
        try {
            writeAndVerifyStaged(staged)
            if (!docExists(staged)) {
                throw IOException("Staged replacement for '$targetName' could not be verified.")
            }
        } catch (e: Throwable) {
            runCatching { deleteDoc(staged) }
            throw e
        }

        // Replacement is 100% verified on storage; now move existing aside into a recoverable backup.
        val backup = runCatching { renameDoc(existingId, backupName) }.getOrNull()
        if (backup == null) {
            runCatching { deleteDoc(staged) }
            throw IllegalStateException(
                "This storage provider rejected safe replacement of '$targetName'. The original file was preserved.",
            )
        }

        val promoted = runCatching { renameDoc(staged, targetName) }.getOrNull()
        if (promoted == null || !docExists(promoted)) {
            val restored = runCatching { renameDoc(backup, targetName) }.getOrNull()
            if (restored != null && docExists(restored)) {
                runCatching { deleteDoc(staged) }
                throw IllegalStateException(
                    "Could not finalize replacement for '$targetName'. The original file was restored.",
                )
            }
            // Restore also failed: preserve BOTH backup and staged copies so zero data is ever lost.
            throw IllegalStateException(
                "Could not finalize '$targetName'; original is preserved at '$backupName' and replacement at '$stagedName'.",
            )
        }

        // Promoted replacement is verified live; best-effort cleanup of backup.
        runCatching { deleteDoc(backup) }
        return promoted
    }

    fun parentDocumentUri(docUri: Uri): Uri? {
        val treeUri = treeUriOf(docUri) ?: return null
        val docId = runCatching { DocumentsContract.getDocumentId(docUri) }.getOrNull() ?: return null
        val treeId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
        val normDoc = docId.trimEnd('/')
        val normTree = treeId?.trimEnd('/')
        if (docId == treeId || (normTree != null && normTree.isNotEmpty() && normDoc == normTree)) return null
        val trimmed = docId.trimEnd('/')
        val slash = trimmed.lastIndexOf('/')
        val candidateId = when {
            slash > 0 -> trimmed.substring(0, slash)
            slash == 0 -> "/"
            trimmed.contains(':') -> trimmed.substringBeforeLast(':') + ":"
            else -> treeId
        } ?: return null
        if (candidateId == docId) return null
        return DocumentsContract.buildDocumentUriUsingTree(treeUri, candidateId)
    }

    fun isSameOrDescendant(srcDocUri: Uri, destDirUri: Uri): Boolean {
        if (srcDocUri.authority != destDirUri.authority) return false
        val srcTree = treeUriOf(srcDocUri)?.let { runCatching { DocumentsContract.getTreeDocumentId(it) }.getOrNull() }
        val destTree = treeUriOf(destDirUri)?.let { runCatching { DocumentsContract.getTreeDocumentId(it) }.getOrNull() }
        if (srcTree != null && destTree != null && srcTree != destTree) return false
        val srcId = runCatching { DocumentsContract.getDocumentId(srcDocUri) }.getOrNull()?.trimEnd('/') ?: return false
        val destId = runCatching { DocumentsContract.getDocumentId(destDirUri) }.getOrNull()?.trimEnd('/') ?: return false
        return destId == srcId ||
            destId.startsWith("$srcId/") ||
            (srcId.endsWith(":") && destId.startsWith(srcId))
    }

    /**
     * Pure helper that decomposes a SAF `(treeId, docId)` pair into ordered `(label, docId)`
     * breadcrumb entries, handling `primary:`, subtree mounts (`primary:Android/data/pkg`),
     * slash-rooted providers (`/` or `/data/...`), colon-prefixed providers, and non-prefixed IDs.
     */
    fun buildSafBreadcrumbIds(
        treeId: String,
        docId: String,
        rootLabel: String,
    ): List<Pair<String, String>> {
        val label = rootLabel.ifBlank { "Storage" }
        val crumbs = ArrayList<Pair<String, String>>()
        crumbs.add(label to treeId)
        val trimmedTree = treeId.trimEnd('/')
        val trimmedDoc = docId.trimEnd('/')
        if (docId.isBlank() || docId == treeId || (trimmedDoc == trimmedTree && trimmedDoc.isNotEmpty())) {
            return crumbs
        }

        val boundaryMatch = treeId.isNotEmpty() &&
            docId.startsWith(treeId) &&
            (treeId.endsWith(":") || treeId.endsWith("/") ||
                docId.length == treeId.length ||
                docId[treeId.length] == '/' ||
                docId[treeId.length] == ':')
        if (boundaryMatch) {
            val remainder = docId.substring(treeId.length)
            val firstSep = when {
                remainder.startsWith(":") -> ":"
                remainder.startsWith("/") -> "/"
                treeId.endsWith(":") || treeId.endsWith("/") -> ""
                else -> "/"
            }
            val segments = remainder.trimStart('/', ':').split('/').filter { it.isNotEmpty() }
            var acc = ""
            segments.forEachIndexed { idx, seg ->
                acc = if (idx == 0) "$treeId$firstSep$seg" else "$acc/$seg"
                crumbs.add(seg to acc)
            }
            return crumbs
        }

        if (trimmedTree.isNotEmpty() && trimmedDoc.startsWith("$trimmedTree/")) {
            val segments = trimmedDoc.removePrefix("$trimmedTree/").split('/').filter { it.isNotEmpty() }
            var acc = trimmedTree
            for (seg in segments) {
                acc = "$acc/$seg"
                crumbs.add(seg to acc)
            }
            return crumbs
        }

        val leadingSlash = docId.startsWith("/")
        val colonPrefix = if (!leadingSlash && docId.contains(':')) docId.substringBefore(':') + ":" else ""
        val body = when {
            leadingSlash -> docId.trimStart('/')
            colonPrefix.isNotEmpty() -> docId.removePrefix(colonPrefix).trimStart('/')
            else -> docId
        }
        val segments = body.split('/').filter { it.isNotEmpty() }
        if (segments.isEmpty()) {
            crumbs.add(docId to docId)
            return crumbs
        }
        var acc = ""
        segments.forEachIndexed { idx, seg ->
            acc = when {
                idx == 0 && leadingSlash -> "/$seg"
                idx == 0 && colonPrefix.isNotEmpty() -> "$colonPrefix$seg"
                idx == 0 -> seg
                else -> "$acc/$seg"
            }
            crumbs.add(seg to acc)
        }
        return crumbs
    }

    /** Builds ordered `(label, documentUri)` breadcrumbs for any SAF tree document URI. */
    fun buildBreadcrumbs(docUri: Uri, rootLabel: String): List<Pair<String, Uri>> {
        val treeUri = treeUriOf(docUri) ?: return emptyList()
        val treeId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return emptyList()
        val docId = runCatching { DocumentsContract.getDocumentId(docUri) }.getOrNull().orEmpty()
        return buildSafBreadcrumbIds(treeId, docId, rootLabel).mapNotNull { (segLabel, segDocId) ->
            val segUri = runCatching {
                DocumentsContract.buildDocumentUriUsingTree(treeUri, segDocId)
            }.getOrNull() ?: return@mapNotNull null
            segLabel to segUri
        }
    }

    fun isSameParent(srcDocUri: Uri, destDirUri: Uri): Boolean {
        if (srcDocUri.authority != destDirUri.authority) return false
        val parentUri = parentDocumentUri(srcDocUri) ?: return false
        val parentId = runCatching { DocumentsContract.getDocumentId(parentUri) }.getOrNull()?.trimEnd('/') ?: return false
        val destId = runCatching { DocumentsContract.getDocumentId(destDirUri) }.getOrNull()?.trimEnd('/') ?: return false
        return parentId == destId
    }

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
            val idIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID).let { if (it >= 0) it else 0 }
            val nameIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME).let { if (it >= 0) it else 1 }
            val mimeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE).let { if (it >= 0) it else 2 }
            val sizeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
            val modIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
            val out = ArrayList<FileItem>(c.count.coerceAtLeast(0))
            val seenPaths = HashSet<String>()
            while (c.moveToNext()) {
                val id = runCatching { c.getString(idIdx) }.getOrNull()?.takeIf { it.isNotBlank() } ?: continue
                val name = runCatching { c.getString(nameIdx) }.getOrNull()?.takeIf { it.isNotBlank() } ?: continue
                val mime = runCatching { c.getString(mimeIdx) }.getOrNull().orEmpty()
                val directory = mime == DocumentsContract.Document.MIME_TYPE_DIR
                val docPath = runCatching {
                    DocumentsContract.buildDocumentUriUsingTree(treeUri, id).toString()
                }.getOrNull() ?: continue
                if (!seenPaths.add(docPath)) continue
                // Many DocumentsProviders (e.g. Winlator/Bannerlator) report raw ext4/f2fs directory
                // inode metadata size (3.4 KB / 8.0 KB) in COLUMN_SIZE. Always normalize folders to 0L.
                val size = if (directory) {
                    0L
                } else if (sizeIdx >= 0 && !c.isNull(sizeIdx)) {
                    runCatching { c.getLong(sizeIdx) }.getOrDefault(0L).coerceAtLeast(0L)
                } else {
                    0L
                }
                val modified = if (modIdx >= 0 && !c.isNull(modIdx)) {
                    runCatching { c.getLong(modIdx) }.getOrDefault(0L).coerceAtLeast(0L)
                } else {
                    0L
                }
                out.add(
                    FileItem(
                        name = name,
                        path = docPath,
                        directory = directory,
                        size = size,
                        modified = modified,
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

    fun conflicts(context: Context, names: List<String>, parentDocUri: Uri): List<String> {
        val existing = existingChildrenMap(context, parentDocUri)
        return names.filter { findChild(existing, it) != null }
    }

    data class DocumentInfo(
        val name: String,
        val isDirectory: Boolean,
        val size: Long,
        val modified: Long,
        val mime: String,
        val writable: Boolean,
        val directItems: Int,
        val resolvedLocalPath: String?,
    )

    /** Instant single-query metadata for a SAF file or folder (never stalls on recursive walking). */
    fun inspectDocument(context: Context, docUri: Uri): DocumentInfo? {
        val localPath = PinnedStorage.resolveDocumentPath(docUri) ?: PinnedStorage.resolveTreePath(docUri)
        val queryUri = if (runCatching { DocumentsContract.getDocumentId(docUri) }.getOrNull() != null) {
            docUri
        } else {
            rootDocumentUri(docUri)
        }
        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_FLAGS,
        )
        val cursor = runCatching {
            context.contentResolver.query(queryUri, columns, null, null, null)
        }.getOrNull() ?: return null

        val meta = cursor.use { c ->
            if (!c.moveToFirst()) return null
            val nameIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val sizeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
            val modIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
            val flagsIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_FLAGS)

            val name = if (nameIdx >= 0 && !c.isNull(nameIdx)) runCatching { c.getString(nameIdx) }.getOrNull().orEmpty() else ""
            val mime = if (mimeIdx >= 0 && !c.isNull(mimeIdx)) runCatching { c.getString(mimeIdx) }.getOrNull().orEmpty() else ""
            val isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR
            val size = if (sizeIdx >= 0 && !c.isNull(sizeIdx)) runCatching { c.getLong(sizeIdx) }.getOrDefault(0L).coerceAtLeast(0L) else 0L
            val mod = if (modIdx >= 0 && !c.isNull(modIdx)) runCatching { c.getLong(modIdx) }.getOrDefault(0L).coerceAtLeast(0L) else 0L
            val flags = if (flagsIdx >= 0 && !c.isNull(flagsIdx)) runCatching { c.getInt(flagsIdx) }.getOrDefault(0) else 0
            val treeUri = treeUriOf(docUri)
            val writeFlagMask = DocumentsContract.Document.FLAG_SUPPORTS_WRITE or
                DocumentsContract.Document.FLAG_DIR_SUPPORTS_CREATE or
                DocumentsContract.Document.FLAG_SUPPORTS_DELETE
            val writable = (flags and writeFlagMask) != 0 || (treeUri != null && canWrite(context, treeUri))
            DocumentInfo(
                name = name,
                isDirectory = isDir,
                size = if (isDir) 0L else size,
                modified = mod,
                mime = if (isDir) "Folder" else mime.ifBlank { FileOpener.mimeFor(name) },
                writable = writable,
                directItems = 0,
                resolvedLocalPath = localPath,
            )
        }

        if (!meta.isDirectory) return meta
        val directCount = if (localPath != null) {
            File(localPath).list()?.size ?: 0
        } else {
            val treeUri = treeUriOf(docUri)
            val docId = runCatching { DocumentsContract.getDocumentId(docUri) }.getOrNull()
                ?: runCatching { DocumentsContract.getTreeDocumentId(docUri) }.getOrNull()
            if (treeUri != null && docId != null) {
                list(context, treeUri, docId).getOrNull()?.size ?: 0
            } else {
                0
            }
        }
        return meta.copy(directItems = directCount)
    }

    /**
     * Cancellable, live-streaming recursive SAF folder measurement.
     * Shortcuts to native filesystem reads when the SAF URI maps to readable local/SD/USB storage,
     * and otherwise skips redundant per-subfolder metadata IPC queries (2x faster on app SAF mounts).
     */
    fun measureFolder(
        context: Context,
        docUri: Uri,
        isCancelled: () -> Boolean = { false },
        onProgress: (FolderMeasure) -> Unit = {},
    ): FolderMeasure {
        val localPath = PinnedStorage.resolveDocumentPath(docUri) ?: PinnedStorage.resolveTreePath(docUri)
        if (localPath != null) {
            val dir = File(localPath)
            if (dir.isDirectory && dir.canRead()) {
                return FileTools.measureFolderStreaming(dir, isCancelled = isCancelled, onProgress = onProgress)
            }
        }
        val treeUri = treeUriOf(docUri) ?: return FolderMeasure(0L, 0, 0)
        val rootDocId = runCatching { DocumentsContract.getDocumentId(docUri) }.getOrNull()
            ?: runCatching { DocumentsContract.getTreeDocumentId(docUri) }.getOrNull()
            ?: return FolderMeasure(0L, 0, 0)

        var totalBytes = 0L
        var fileCount = 0
        var folderCount = 0
        var lastReportAt = 0L
        val visited = HashSet<String>()

        fun walk(docId: String, depth: Int) {
            if (isCancelled() || depth > 32 || !visited.add(docId)) return
            val children = list(context, treeUri, docId).getOrNull() ?: return
            for (child in children) {
                if (isCancelled()) return
                if (child.directory) {
                    folderCount++
                    val childId = child.documentId
                        ?: runCatching { DocumentsContract.getDocumentId(Uri.parse(child.path)) }.getOrNull()
                    if (childId != null) {
                        walk(childId, depth + 1)
                    }
                } else {
                    totalBytes += child.size.coerceAtLeast(0L)
                    fileCount++
                }
                val now = System.currentTimeMillis()
                if (now - lastReportAt >= 110L) {
                    lastReportAt = now
                    onProgress(FolderMeasure(totalBytes, fileCount, folderCount))
                }
            }
        }

        walk(rootDocId, 0)
        val result = FolderMeasure(totalBytes, fileCount, folderCount)
        if (!isCancelled()) onProgress(result)
        return result
    }

    fun sizeOf(context: Context, docUri: Uri, depth: Int = 0): Long {
        if (FileTransfer.isCancelled() || depth > 32) return 0L
        val localPath = PinnedStorage.resolveDocumentPath(docUri) ?: PinnedStorage.resolveTreePath(docUri)
        if (localPath != null) {
            val f = File(localPath)
            if (f.canRead()) {
                return if (f.isDirectory) {
                    FileTools.measureFolderStreaming(f, isCancelled = { FileTransfer.isCancelled() }).bytes
                } else {
                    f.length().coerceAtLeast(0L)
                }
            }
        }
        val queryUri = if (runCatching { DocumentsContract.getDocumentId(docUri) }.getOrNull() != null) {
            docUri
        } else {
            rootDocumentUri(docUri)
        }
        val cursor = runCatching {
            context.contentResolver.query(
                queryUri,
                arrayOf(
                    DocumentsContract.Document.COLUMN_MIME_TYPE,
                    DocumentsContract.Document.COLUMN_SIZE,
                ),
                null,
                null,
                null,
            )
        }.getOrNull() ?: return 0L
        val (isDir, size) = cursor.use { c ->
            if (!c.moveToFirst()) return 0L
            val mimeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE).let { if (it >= 0) it else 0 }
            val sizeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
            val dir = runCatching { c.getString(mimeIdx) }.getOrNull() == DocumentsContract.Document.MIME_TYPE_DIR
            val bytes = if (sizeIdx >= 0 && !c.isNull(sizeIdx)) {
                runCatching { c.getLong(sizeIdx) }.getOrDefault(0L).coerceAtLeast(0L)
            } else {
                0L
            }
            dir to bytes
        }
        if (!isDir) return size
        return measureFolder(context, docUri, isCancelled = { FileTransfer.isCancelled() }).bytes
    }

    fun openInput(context: Context, docUri: Uri): Result<InputStream> = runCatching {
        context.contentResolver.openInputStream(docUri)
            ?: throw IllegalStateException("Could not open the file for reading.")
    }

    fun openOutput(context: Context, docUri: Uri): Result<OutputStream> = runCatching {
        val resolver = context.contentResolver
        runCatching { resolver.openOutputStream(docUri, "wt") }.getOrNull()?.let { return@runCatching it }
        runCatching { resolver.openOutputStream(docUri, "rwt") }.getOrNull()?.let { return@runCatching it }
        runCatching { resolver.openFileDescriptor(docUri, "rw") }.getOrNull()?.let { pfd ->
            val stream = FileOutputStream(pfd.fileDescriptor)
            runCatching { stream.channel.truncate(0L) }
            return@runCatching object : OutputStream() {
                override fun write(b: Int) = stream.write(b)
                override fun write(b: ByteArray, off: Int, len: Int) = stream.write(b, off, len)
                override fun flush() = stream.flush()
                override fun close() {
                    runCatching { stream.close() }
                    runCatching { pfd.close() }
                }
            }
        }
        resolver.openOutputStream(docUri, "w")
            ?: throw IllegalStateException("Could not open the file for writing.")
    }

    fun createFolder(context: Context, parentDocUri: Uri, name: String): Result<Uri> = runCatching {
        requireName(name)
        if (findChild(existingChildrenMap(context, parentDocUri), name) != null) {
            throw IllegalStateException("A file with that name already exists.")
        }
        createFolderRaw(context, parentDocUri, name)
    }

    private fun createFolderRaw(context: Context, parentDocUri: Uri, name: String): Uri {
        requireName(name)
        return DocumentsContract.createDocument(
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
            ?: DocumentsContract.createDocument(context.contentResolver, parentDocUri, "application/octet-stream", name)
            ?: throw IllegalStateException("The storage refused to create the file.")
    }

    fun rename(context: Context, docUri: Uri, newName: String): Result<Uri> = runCatching {
        requireName(newName)
        DocumentsContract.renameDocument(context.contentResolver, docUri, newName)
            ?: throw IllegalStateException("The storage refused to rename the item.")
    }

    fun delete(
        context: Context,
        docUri: Uri,
        parentDocUri: Uri? = null,
        checkCancel: Boolean = true,
    ): Result<Unit> = runCatching {
        deleteRecursive(context, docUri, parentDocUri, depth = 0, checkCancel = checkCancel)
    }

    private fun deleteRecursive(
        context: Context,
        docUri: Uri,
        parentDocUri: Uri?,
        depth: Int,
        checkCancel: Boolean = true,
    ) {
        if (checkCancel && FileTransfer.isCancelled()) throw InterruptedException("Cancelled")
        if (depth > 32) throw IllegalStateException("Folder nesting is too deep to delete safely.")
        if (isDirectory(context, docUri)) {
            val treeUri = treeUriOf(docUri)
            val docId = runCatching { DocumentsContract.getDocumentId(docUri) }.getOrNull()
            if (treeUri != null && docId != null) {
                val children = list(context, treeUri, docId).getOrNull().orEmpty()
                for (child in children) {
                    val childUri = Uri.parse(child.path)
                    deleteRecursive(context, childUri, docUri, depth + 1, checkCancel)
                }
            }
        }
        if (deleteSingleDocument(context, docUri, parentDocUri)) return
        val localPath = PinnedStorage.resolveDocumentPath(docUri)
        if (localPath != null) {
            val localFile = File(localPath)
            if (localFile.exists() && localFile.deleteRecursively()) return
            if (PrivilegedFileAccess.supports(localPath) && PrivilegedFileAccess.delete(localPath).isSuccess) return
        }
        if (!exists(context, docUri)) return
        throw IllegalStateException("The storage refused to delete the item.")
    }

    private fun deleteSingleDocument(context: Context, docUri: Uri, parentDocUri: Uri?): Boolean {
        val resolver = context.contentResolver
        if (runCatching { DocumentsContract.deleteDocument(resolver, docUri) }.getOrDefault(false)) {
            return true
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            val candidates = listOfNotNull(
                parentDocUri,
                parentDocumentUri(docUri),
                treeUriOf(docUri)?.let { rootDocumentUri(it) },
            ).distinct()
            for (parent in candidates) {
                if (runCatching { DocumentsContract.removeDocument(resolver, docUri, parent) }.getOrDefault(false)) {
                    return true
                }
            }
        }
        if (runCatching { resolver.delete(docUri, null, null) > 0 }.getOrDefault(false)) {
            return true
        }
        return !exists(context, docUri)
    }

    fun copyToTree(
        context: Context,
        source: File,
        parentDocUri: Uri,
        policy: ConflictPolicy = ConflictPolicy.KeepBoth,
        move: Boolean = false,
        onBytes: (Long) -> Unit = {},
        onFile: (String) -> Unit = {},
    ): Result<Uri> = runCatching {
        val buffer = ByteArray(BUFFER_SIZE)
        val createdDocs = ArrayList<Pair<Uri, Uri>>()
        val parentCache = existingChildrenMap(context, parentDocUri).toMutableMap()
        try {
            copyToTreeInternal(
                context = context,
                source = source,
                parentDocUri = parentDocUri,
                policy = policy,
                move = move,
                cachedChildren = parentCache,
                buffer = buffer,
                createdDocs = createdDocs,
                onBytes = onBytes,
                onFile = onFile,
            )
        } catch (e: Throwable) {
            // Only roll back created destination documents for COPY. During a shrink-in-place MOVE,
            // already-transferred files have had their source deleted and MUST be preserved;
            // any single in-flight incomplete file was already deleted in its inner catch block.
            if (!move) {
                for ((doc, parent) in createdDocs.asReversed()) {
                    runCatching { delete(context, doc, parent, checkCancel = false) }
                }
            }
            throw e
        }
    }

    /** Direct SAF-to-SAF streaming transfer (avoids double-copying through app cache). */
    fun copyTreeToTree(
        context: Context,
        srcTreeUri: Uri,
        srcDocId: String,
        name: String,
        isDirectory: Boolean,
        destParentDocUri: Uri,
        policy: ConflictPolicy = ConflictPolicy.KeepBoth,
        move: Boolean = false,
        onBytes: (Long) -> Unit = {},
        onFile: (String) -> Unit = {},
    ): Result<Uri> = runCatching {
        val buffer = ByteArray(BUFFER_SIZE)
        val createdDocs = ArrayList<Pair<Uri, Uri>>()
        val parentCache = existingChildrenMap(context, destParentDocUri).toMutableMap()
        try {
            copyTreeToTreeInternal(
                context = context,
                srcTreeUri = srcTreeUri,
                srcDocId = srcDocId,
                srcParentDocUri = parentDocumentUri(DocumentsContract.buildDocumentUriUsingTree(srcTreeUri, srcDocId)),
                name = name,
                isDirectory = isDirectory,
                destParentDocUri = destParentDocUri,
                policy = policy,
                move = move,
                cachedChildren = parentCache,
                buffer = buffer,
                createdDocs = createdDocs,
                onBytes = onBytes,
                onFile = onFile,
            )
        } catch (e: Throwable) {
            // Preserve all already-moved files on MOVE cancel/error; only COPY rolls back createdDocs.
            if (!move) {
                for ((doc, parent) in createdDocs.asReversed()) {
                    runCatching { delete(context, doc, parent, checkCancel = false) }
                }
            }
            throw e
        }
    }

    private fun copyTreeToTreeInternal(
        context: Context,
        srcTreeUri: Uri,
        srcDocId: String,
        srcParentDocUri: Uri?,
        name: String,
        isDirectory: Boolean,
        destParentDocUri: Uri,
        policy: ConflictPolicy,
        move: Boolean,
        cachedChildren: MutableMap<String, FileItem>?,
        buffer: ByteArray,
        createdDocs: MutableList<Pair<Uri, Uri>>,
        onBytes: (Long) -> Unit,
        onFile: (String) -> Unit,
    ): Uri {
        if (FileTransfer.isCancelled()) throw InterruptedException("Cancelled")
        val srcDocUri = DocumentsContract.buildDocumentUriUsingTree(srcTreeUri, srcDocId)
        val existing = cachedChildren?.let { findChild(it, name) }
        var targetName = name

        // Same-provider, same-tree SAF move with no destination conflict: try native relocation
        // and verify actual destination parent membership, source removal, type, and byte size.
        if (move && existing == null && srcParentDocUri != null && canNativeMove(context, srcDocUri, destParentDocUri)) {
            val expectedSize = if (!isDirectory) queryDocumentSize(context, srcDocUri) else null
            val movedUri: Uri? = try {
                DocumentsContract.moveDocument(context.contentResolver, srcDocUri, srcParentDocUri, destParentDocUri)
            } catch (e: InterruptedException) {
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (e: SecurityException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (FileTransfer.isCancelled()) throw InterruptedException("Cancelled")

            val destNow = findChild(existingChildrenMap(context, destParentDocUri), name)
            val srcChildInOldParent = findChild(existingChildrenMap(context, srcParentDocUri), name)
            val srcStillInOldParent = srcChildInOldParent != null
            val candidateUri: Uri? = when {
                movedUri != null && destNow != null && (movedUri.toString() == destNow.path || isSameParent(movedUri, destParentDocUri)) -> movedUri
                movedUri != null && isSameParent(movedUri, destParentDocUri) && exists(context, movedUri) -> movedUri
                destNow != null -> Uri.parse(destNow.path)
                else -> null
            }
            val destChildExists = destNow != null || candidateUri != null
            val destMetadataMatches = if (candidateUri == null) {
                false
            } else {
                val typeOk = if (destNow != null) destNow.directory == isDirectory else isDirectory(context, candidateUri) == isDirectory
                val sizeOk = if (isDirectory || expectedSize == null) {
                    true
                } else {
                    val actualSize = queryDocumentSize(context, candidateUri) ?: destNow?.size
                    actualSize == expectedSize
                }
                typeOk && sizeOk
            }
            val returnedValidDest = movedUri != null &&
                candidateUri != null &&
                (destNow != null || isSameParent(movedUri, destParentDocUri))

            when (
                resolveNativeMoveState(
                    returnedValidDest = returnedValidDest,
                    srcStillInSourceParent = srcStillInOldParent,
                    destChildNowExists = destChildExists,
                    destMetadataMatches = destMetadataMatches,
                )
            ) {
                NativeMoveResolution.Succeeded, NativeMoveResolution.RecoveredMovedAtDestination -> {
                    val verifiedUri = candidateUri
                        ?: throw IOException("Native SAF move completed ambiguously for '$name'.")
                    onFile(name)
                    cachedChildren?.put(targetName, FileItem(targetName, verifiedUri.toString(), isDirectory, expectedSize ?: 0L, 0L, false))
                    return verifiedUri
                }
                NativeMoveResolution.MetadataMismatchError -> {
                    throw IOException("Native SAF move verification failed for '$name' (destination type or size mismatch).")
                }
                NativeMoveResolution.SourceVanishedError -> {
                    throw IOException("Native SAF move failed and source '$name' is no longer accessible.")
                }
                NativeMoveResolution.PartialDestinationConflictError -> {
                    throw IOException("Native SAF move failed while both source and destination '$name' exist; refusing to overwrite or duplicate.")
                }
                NativeMoveResolution.FallbackToStream -> {
                    // Verified source is still in its original parent and destination has no conflicting child.
                }
            }
        }

        if (existing != null) {
            val existingUri = Uri.parse(existing.path)
            when (policy) {
                ConflictPolicy.Skip -> {
                    if (isDirectory && existing.directory) {
                        val subCache = existingChildrenMap(context, existingUri).toMutableMap()
                        val children = list(context, srcTreeUri, srcDocId).getOrThrow()
                        for (child in children) {
                            val childId = child.documentId ?: continue
                            copyTreeToTreeInternal(context, srcTreeUri, childId, srcDocUri, child.name, child.directory, existingUri, policy, move, subCache, buffer, createdDocs, onBytes, onFile)
                        }
                        if (move && list(context, srcTreeUri, srcDocId).getOrNull()?.isEmpty() == true) {
                            delete(context, srcDocUri, srcParentDocUri).getOrThrow()
                        }
                    }
                    return existingUri
                }
                ConflictPolicy.Replace, ConflictPolicy.Merge -> {
                    if (isDirectory && existing.directory) {
                        val subCache = existingChildrenMap(context, existingUri).toMutableMap()
                        val children = list(context, srcTreeUri, srcDocId).getOrThrow()
                        for (child in children) {
                            val childId = child.documentId ?: continue
                            copyTreeToTreeInternal(context, srcTreeUri, childId, srcDocUri, child.name, child.directory, existingUri, policy, move, subCache, buffer, createdDocs, onBytes, onFile)
                        }
                        if (move && list(context, srcTreeUri, srcDocId).getOrNull()?.isEmpty() == true) {
                            delete(context, srcDocUri, srcParentDocUri).getOrThrow()
                        }
                        return existingUri
                    } else if (!isDirectory && !existing.directory) {
                        onFile(name)
                        val resultUri = overwriteDocFromDoc(context, srcDocUri, destParentDocUri, existingUri, targetName, buffer, onBytes)
                        cachedChildren[targetName] = FileItem(targetName, resultUri.toString(), false, 0L, 0L, false)
                        if (move) delete(context, srcDocUri, srcParentDocUri).getOrThrow()
                        return resultUri
                    } else {
                        val msg = if (existing.directory) {
                            "Cannot replace folder '${existing.name}' with a file — choose Keep both to rename."
                        } else {
                            "Cannot replace file '${existing.name}' with a folder — choose Keep both to rename."
                        }
                        throw IllegalStateException(msg)
                    }
                }
                ConflictPolicy.KeepBoth -> {
                    targetName = uniqueSafName(cachedChildren.keys, name, isDirectory)
                }
            }
        }

        return if (isDirectory) {
            var createdNewFolder = false
            val folder = runCatching {
                createFolderRaw(context, destParentDocUri, targetName).also { createdNewFolder = true }
            }.getOrElse { err ->
                val fallback = findChild(existingChildrenMap(context, destParentDocUri), targetName)
                if (fallback != null && fallback.directory) Uri.parse(fallback.path) else throw err
            }
            if (createdNewFolder && !move) createdDocs.add(folder to destParentDocUri)
            cachedChildren?.put(targetName, FileItem(targetName, folder.toString(), true, 0L, 0L, false))
            val subCache = if (createdNewFolder) HashMap<String, FileItem>() else existingChildrenMap(context, folder).toMutableMap()
            val children = list(context, srcTreeUri, srcDocId).getOrThrow()
            for (child in children) {
                val childId = child.documentId ?: continue
                copyTreeToTreeInternal(context, srcTreeUri, childId, srcDocUri, child.name, child.directory, folder, policy, move, subCache, buffer, createdDocs, onBytes, onFile)
            }
            if (move && list(context, srcTreeUri, srcDocId).getOrNull()?.isEmpty() == true) {
                delete(context, srcDocUri, srcParentDocUri).getOrThrow()
            }
            folder
        } else {
            onFile(name)
            val target = createFile(context, destParentDocUri, targetName).getOrThrow()
            if (!move) createdDocs.add(target to destParentDocUri)
            try {
                writeDocToDoc(context, srcDocUri, target, buffer, onBytes)
            } catch (e: Throwable) {
                runCatching { delete(context, target, destParentDocUri, checkCancel = false) }
                throw e
            }
            cachedChildren?.put(targetName, FileItem(targetName, target.toString(), false, 0L, 0L, false))
            if (move) delete(context, srcDocUri, srcParentDocUri).getOrThrow()
            target
        }
    }

    private fun queryDocumentSize(context: Context, docUri: Uri): Long? {
        val cursor = runCatching {
            context.contentResolver.query(
                docUri,
                arrayOf(DocumentsContract.Document.COLUMN_SIZE),
                null,
                null,
                null,
            )
        }.getOrNull() ?: return null
        return cursor.use { c ->
            if (!c.moveToFirst() || c.isNull(0)) null
            else runCatching { c.getLong(0) }.getOrNull()?.takeIf { it >= 0L }
        }
    }

    private fun overwriteDocFromDoc(
        context: Context,
        srcDocUri: Uri,
        destParentDocUri: Uri,
        existingUri: Uri,
        targetName: String,
        buffer: ByteArray,
        onBytes: (Long) -> Unit,
    ): Uri {
        val stamp = System.nanoTime()
        return executeSafeOverwrite(
            targetName = targetName,
            existingId = existingUri,
            providerSupportsRename = supportsRename(context, existingUri),
            stagedName = ".cronos-stage-$stamp-$targetName",
            backupName = ".cronos-bak-$stamp-$targetName",
            createStaged = { name -> createFile(context, destParentDocUri, name).getOrThrow() },
            writeAndVerifyStaged = { staged -> writeDocToDoc(context, srcDocUri, staged, buffer, onBytes) },
            renameDoc = { uri, newName -> DocumentsContract.renameDocument(context.contentResolver, uri, newName) },
            docExists = { uri -> exists(context, uri) },
            deleteDoc = { uri -> delete(context, uri, destParentDocUri, checkCancel = false) },
        )
    }

    private fun writeDocToDoc(
        context: Context,
        srcDocUri: Uri,
        targetUri: Uri,
        buffer: ByteArray,
        onBytes: (Long) -> Unit,
    ) {
        val expectedSize = queryDocumentSize(context, srcDocUri)
        val written = openInput(context, srcDocUri).getOrThrow().use { input ->
            openOutput(context, targetUri).getOrThrow().use { rawOut ->
                BufferedOutputStream(rawOut, WRITE_BUFFER_SIZE).use { output ->
                    pump(input, output, buffer, onBytes)
                }
            }
        }
        if (expectedSize != null && written != expectedSize) {
            throw IOException("Incomplete SAF transfer (wrote $written of $expectedSize bytes).")
        }
    }

    private fun deleteLocalOrThrow(file: File) {
        if (!file.delete() && file.exists()) {
            throw IllegalStateException("Copied ${file.name}, but the original could not be removed.")
        }
    }

    private fun copyToTreeInternal(
        context: Context,
        source: File,
        parentDocUri: Uri,
        policy: ConflictPolicy,
        move: Boolean,
        cachedChildren: MutableMap<String, FileItem>?,
        buffer: ByteArray,
        createdDocs: MutableList<Pair<Uri, Uri>>,
        onBytes: (Long) -> Unit,
        onFile: (String) -> Unit,
    ): Uri {
        if (FileTransfer.isCancelled()) throw InterruptedException("Cancelled")
        if (Files.isSymbolicLink(source.toPath())) {
            throw IllegalArgumentException("Symbolic links are not supported for file transfers.")
        }

        val existing = cachedChildren?.let { findChild(it, source.name) }
        var targetName = source.name

        if (existing != null) {
            val existingUri = Uri.parse(existing.path)
            when (policy) {
                ConflictPolicy.Skip -> {
                    if (source.isDirectory && existing.directory) {
                        val subCache = existingChildrenMap(context, existingUri).toMutableMap()
                        val children = source.listFiles()
                            ?: throw IllegalStateException("Could not read folder ${source.name}.")
                        children.forEach { child ->
                            copyToTreeInternal(context, child, existingUri, policy, move, cachedChildren = subCache, buffer = buffer, createdDocs = createdDocs, onBytes = onBytes, onFile = onFile)
                        }
                        if (move && source.listFiles()?.isEmpty() == true) deleteLocalOrThrow(source)
                    } else if (!source.isDirectory) {
                        onBytes(source.length())
                    }
                    return existingUri
                }
                ConflictPolicy.Replace, ConflictPolicy.Merge -> {
                    if (source.isDirectory && existing.directory) {
                        val subCache = existingChildrenMap(context, existingUri).toMutableMap()
                        val children = source.listFiles()
                            ?: throw IllegalStateException("Could not read folder ${source.name}.")
                        children.forEach { child ->
                            copyToTreeInternal(context, child, existingUri, policy, move, cachedChildren = subCache, buffer = buffer, createdDocs = createdDocs, onBytes = onBytes, onFile = onFile)
                        }
                        if (move && source.listFiles()?.isEmpty() == true) deleteLocalOrThrow(source)
                        return existingUri
                    } else if (!source.isDirectory && !existing.directory) {
                        onFile(source.name)
                        val resultUri = overwriteExistingDoc(context, source, parentDocUri, existingUri, targetName, buffer, onBytes)
                        cachedChildren[targetName] = FileItem(targetName, resultUri.toString(), false, source.length(), 0L, false)
                        if (move) deleteLocalOrThrow(source)
                        return resultUri
                    } else {
                        val msg = if (existing.directory) {
                            "Cannot replace folder '${existing.name}' with a file — choose Keep both to rename."
                        } else {
                            "Cannot replace file '${existing.name}' with a folder — choose Keep both to rename."
                        }
                        throw IllegalStateException(msg)
                    }
                }
                ConflictPolicy.KeepBoth -> {
                    targetName = uniqueSafName(cachedChildren.keys, source.name, source.isDirectory)
                }
            }
        }

        return if (source.isDirectory) {
            var createdNewFolder = false
            val folder = runCatching {
                createFolderRaw(context, parentDocUri, targetName).also { createdNewFolder = true }
            }.getOrElse { err ->
                val fallback = findChild(existingChildrenMap(context, parentDocUri), targetName)
                if (fallback != null && fallback.directory) Uri.parse(fallback.path) else throw err
            }
            if (createdNewFolder && !move) createdDocs.add(folder to parentDocUri)
            cachedChildren?.put(targetName, FileItem(targetName, folder.toString(), true, 0L, 0L, false))
            // Newly created folder starts empty — zero SAF IPC queries needed for its children!
            val subCache = if (createdNewFolder) HashMap<String, FileItem>() else existingChildrenMap(context, folder).toMutableMap()
            val children = source.listFiles()
                ?: throw IllegalStateException("Could not read folder ${source.name}.")
            children.forEach { child ->
                copyToTreeInternal(context, child, folder, policy, move, cachedChildren = subCache, buffer = buffer, createdDocs = createdDocs, onBytes = onBytes, onFile = onFile)
            }
            if (move && source.listFiles()?.isEmpty() == true) deleteLocalOrThrow(source)
            folder
        } else {
            onFile(source.name)
            val target = createFile(context, parentDocUri, targetName).getOrThrow()
            if (!move) createdDocs.add(target to parentDocUri)
            try {
                writeLocalToDoc(context, source, target, buffer, onBytes)
            } catch (e: Throwable) {
                runCatching { delete(context, target, parentDocUri, checkCancel = false) }
                throw e
            }
            cachedChildren?.put(targetName, FileItem(targetName, target.toString(), false, source.length(), 0L, false))
            if (move) deleteLocalOrThrow(source)
            target
        }
    }

    private fun overwriteExistingDoc(
        context: Context,
        source: File,
        parentDocUri: Uri,
        existingUri: Uri,
        targetName: String,
        buffer: ByteArray,
        onBytes: (Long) -> Unit,
    ): Uri {
        if (!source.isFile || !source.canRead()) {
            throw IOException("Cannot read source file ${source.name}.")
        }
        val stamp = System.nanoTime()
        return executeSafeOverwrite(
            targetName = targetName,
            existingId = existingUri,
            providerSupportsRename = supportsRename(context, existingUri),
            stagedName = ".cronos-stage-$stamp-$targetName",
            backupName = ".cronos-bak-$stamp-$targetName",
            createStaged = { name -> createFile(context, parentDocUri, name).getOrThrow() },
            writeAndVerifyStaged = { staged -> writeLocalToDoc(context, source, staged, buffer, onBytes) },
            renameDoc = { uri, newName -> DocumentsContract.renameDocument(context.contentResolver, uri, newName) },
            docExists = { uri -> exists(context, uri) },
            deleteDoc = { uri -> delete(context, uri, parentDocUri, checkCancel = false) },
        )
    }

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
        onFile: (String) -> Unit = {},
    ): Result<File> = runCatching {
        val buffer = ByteArray(BUFFER_SIZE)
        val createdLocal = ArrayList<File>()
        try {
            copyFromTreeInternal(
                context = context,
                treeUri = treeUri,
                docId = docId,
                name = name,
                isDirectory = isDirectory,
                destDir = destDir,
                policy = policy,
                move = move,
                parentDocUri = null,
                buffer = buffer,
                createdLocal = createdLocal,
                onBytes = onBytes,
                onFile = onFile,
            )
        } catch (e: Throwable) {
            // Preserve all already-moved destination files on MOVE cancel/error; only COPY rolls back.
            if (!move) {
                for (f in createdLocal.asReversed()) {
                    runCatching { f.deleteRecursively() }
                }
            }
            throw e
        }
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
        parentDocUri: Uri?,
        buffer: ByteArray,
        createdLocal: MutableList<File>,
        onBytes: (Long) -> Unit,
        onFile: (String) -> Unit,
    ): File {
        if (FileTransfer.isCancelled()) throw InterruptedException("Cancelled")
        requireName(name)
        val existing = File(destDir, name)
        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)

        // Explicit file-vs-directory guard: never silently wipe a folder with a file (or vice versa)
        if (existing.exists() && (isDirectory != existing.isDirectory) && (policy == ConflictPolicy.Replace || policy == ConflictPolicy.Merge)) {
            val msg = if (existing.isDirectory) {
                "Cannot replace folder '${existing.name}' with a file — choose Keep both to rename."
            } else {
                "Cannot replace file '${existing.name}' with a folder — choose Keep both to rename."
            }
            throw IllegalStateException(msg)
        }

        val target: File = if (!existing.exists() && !Files.isSymbolicLink(existing.toPath())) {
            existing
        } else {
            when (policy) {
                ConflictPolicy.Skip -> {
                    if (isDirectory && existing.isDirectory) existing else return existing
                }
                ConflictPolicy.Replace, ConflictPolicy.Merge -> existing
                ConflictPolicy.KeepBoth -> FileOperations.uniqueTargetIn(destDir, name, isDirectory)
            }
        }

        val existedBefore = target.exists()
        if (isDirectory) {
            if (!target.isDirectory && !target.mkdirs()) {
                throw IllegalStateException("Could not create ${target.name} on the phone.")
            }
            if (!existedBefore && !move) createdLocal.add(target)
            val children = list(context, treeUri, docId).getOrThrow()
            for (child in children) {
                val childId = child.documentId ?: continue
                copyFromTreeInternal(context, treeUri, childId, child.name, child.directory, target, policy, move, docUri, buffer, createdLocal, onBytes, onFile)
            }
            if (move && list(context, treeUri, docId).getOrNull()?.isEmpty() == true) {
                delete(context, docUri, parentDocUri).getOrThrow()
            }
        } else {
            onFile(name)
            val expectedSize = queryDocumentSize(context, docUri)
            val part = File(target.parentFile, "${target.name}.${System.nanoTime()}.cronos-part")
            try {
                val written = openInput(context, docUri).getOrThrow().use { input ->
                    FileOutputStream(part).use { rawOut ->
                        val count = BufferedOutputStream(rawOut, WRITE_BUFFER_SIZE).use { output ->
                            pump(input, output, buffer, onBytes)
                        }
                        runCatching { rawOut.fd.sync() }
                        count
                    }
                }
                val partLen = part.length()
                if (partLen != written || (expectedSize != null && written != expectedSize)) {
                    throw IOException("Incomplete download for $name (wrote $partLen bytes).")
                }
                if (target.exists()) {
                    val backup = File(target.parentFile, ".cronos-bak-${System.nanoTime()}-${target.name}")
                    if (!target.renameTo(backup)) {
                        throw IllegalStateException("Could not safely replace ${target.name}; original file was preserved.")
                    }
                    if (!part.renameTo(target)) {
                        if (!backup.renameTo(target)) {
                            throw IllegalStateException(
                                "Could not finalize ${target.name}; original is preserved at ${backup.name}.",
                            )
                        }
                        throw IllegalStateException("Could not finalize ${target.name}. The original was restored.")
                    }
                    runCatching { backup.deleteRecursively() }
                } else {
                    if (!part.renameTo(target)) {
                        throw IllegalStateException("Could not finalize ${target.name}.")
                    }
                    if (!move) createdLocal.add(target)
                }
            } catch (e: Throwable) {
                runCatching { part.delete() }
                throw e
            }
            if (move) delete(context, docUri, parentDocUri).getOrThrow()
        }
        return target
    }

    private fun writeLocalToDoc(context: Context, source: File, targetUri: Uri, buffer: ByteArray, onBytes: (Long) -> Unit) {
        val expectedSize = source.length().coerceAtLeast(0L)
        val written = FileInputStream(source).use { input ->
            openOutput(context, targetUri).getOrThrow().use { rawOut ->
                BufferedOutputStream(rawOut, WRITE_BUFFER_SIZE).use { output ->
                    pump(input, output, buffer, onBytes)
                }
            }
        }
        if (written != expectedSize) {
            throw IOException("Incomplete write for ${source.name} (wrote $written of $expectedSize bytes).")
        }
    }

    private fun existingChildrenMap(context: Context, parentDocUri: Uri): Map<String, FileItem> {
        val treeUri = treeUriOf(parentDocUri) ?: return emptyMap()
        val parentDocId = runCatching { DocumentsContract.getDocumentId(parentDocUri) }.getOrNull()
            ?: runCatching { DocumentsContract.getTreeDocumentId(parentDocUri) }.getOrNull()
            ?: return emptyMap()
        return list(context, treeUri, parentDocId).getOrNull()?.associateBy { it.name }.orEmpty()
    }

    private fun findChild(existingMap: Map<String, FileItem>, name: String): FileItem? =
        existingMap[name] ?: existingMap.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

    private fun uniqueSafName(existingNames: Set<String>, name: String, isDirectory: Boolean = false): String {
        val lowerExisting = existingNames.mapTo(HashSet(existingNames.size)) { it.lowercase() }
        if (name.lowercase() !in lowerExisting) return name
        val (base, ext) = FileOperations.splitNameForUnique(name, isDirectory)
        var index = 1
        while (true) {
            val candidate = "$base ($index)$ext"
            if (candidate.lowercase() !in lowerExisting) return candidate
            index++
        }
    }

    private fun pump(input: InputStream, output: OutputStream, buffer: ByteArray, onBytes: (Long) -> Unit): Long {
        var total = 0L
        while (true) {
            if (FileTransfer.isCancelled()) throw InterruptedException("Cancelled")
            val n = input.read(buffer)
            if (n < 0) break
            output.write(buffer, 0, n)
            total += n.toLong()
            onBytes(n.toLong())
        }
        output.flush()
        return total
    }

    private fun requireName(name: String) {
        require(name.isNotBlank() && '/' !in name && '\\' !in name && name != "." && name != "..") {
            "That name is not allowed."
        }
    }
}
