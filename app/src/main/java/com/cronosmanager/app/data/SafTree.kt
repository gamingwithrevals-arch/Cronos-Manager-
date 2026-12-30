package com.cronosmanager.app.data

import java.io.FileNotFoundException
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

    internal enum class DocPresence { Exists, NotFound, AccessDenied, UnknownError }

    internal fun checkPresence(context: Context, docUri: Uri): Pair<DocPresence, Throwable?> = try {
        val cursor = context.contentResolver.query(
            docUri,
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID),
            null,
            null,
            null,
        )
        if (cursor == null) {
            // ContentResolver.query() returns null if the provider crashed or refused access without throwing;
            // never misinterpret an inaccessible or unresponsive provider as NotFound.
            DocPresence.UnknownError to IllegalStateException("Storage provider returned no response when checking document presence.")
        } else {
            val present = cursor.use { it.moveToFirst() }
            (if (present) DocPresence.Exists else DocPresence.NotFound) to null
        }
    } catch (sec: SecurityException) {
        DocPresence.AccessDenied to sec
    } catch (_: FileNotFoundException) {
        DocPresence.NotFound to null
    } catch (err: Exception) {
        val msg = err.message?.lowercase().orEmpty()
        if ("not found" in msg || "does not exist" in msg || "enoent" in msg || "missing file" in msg) {
            DocPresence.NotFound to null
        } else {
            DocPresence.UnknownError to err
        }
    }

    fun exists(context: Context, docUri: Uri): Boolean = checkPresence(context, docUri).first == DocPresence.Exists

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

    /**
     * Pure parent document-ID resolver that safely handles filenames containing colons
     * (e.g. `DirectGames:Wolfenstein II: The New Colossus` or `primary:Wolfenstein II: The New Colossus`).
     */
    internal fun parentDocumentIdOf(treeId: String?, docId: String): String? {
        val normDoc = docId.trimEnd('/')
        val normTree = treeId?.trimEnd('/')
        if (docId.isBlank() || docId == treeId || (normTree != null && normTree.isNotEmpty() && normDoc == normTree)) {
            return null
        }
        if (treeId != null && treeId.isNotEmpty() && normDoc.startsWith(treeId)) {
            val remainder = normDoc.substring(treeId.length)
            if (remainder.isEmpty() || remainder[0] == '/' || remainder[0] == ':' || treeId.endsWith(':') || treeId.endsWith('/')) {
                val tail = remainder.trimStart('/', ':')
                if ('/' !in tail) return treeId
            }
        }
        val slash = normDoc.lastIndexOf('/')
        val candidateId = when {
            slash > 0 -> normDoc.substring(0, slash)
            slash == 0 -> "/"
            normDoc.contains(':') -> {
                val prefix = normDoc.substringBefore(':') + ":"
                if (prefix == normDoc) treeId else prefix
            }
            else -> treeId
        } ?: return null
        return candidateId.takeIf { it.isNotEmpty() && it != docId }
    }

    fun parentDocumentUri(docUri: Uri): Uri? {
        val treeUri = treeUriOf(docUri) ?: return null
        val docId = runCatching { DocumentsContract.getDocumentId(docUri) }.getOrNull() ?: return null
        val treeId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
        val candidateId = parentDocumentIdOf(treeId, docId) ?: return null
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

    internal data class VerifiedInput(
        val stream: InputStream,
        val fdSize: Long?,
    )

    internal data class PumpResult(
        val bytesRead: Long,
        val bytesWritten: Long,
        val eofReached: Boolean,
    )

    /**
     * Resolves exact expected byte length from an `AssetFileDescriptor` per AOSP semantics:
     * - When [declaredLength] >= 0, `AutoCloseInputStream` caps reads at exactly `declaredLength`.
     * - Otherwise, if `statSize >= 0` and `startOffset in 0..statSize`, remaining slice is `statSize - startOffset`.
     * - Otherwise (pipe, socket, or non-statable virtual stream where `statSize == UNKNOWN_LENGTH`), returns `null`.
     */
    internal fun resolveAfdExpectedLength(declaredLength: Long, startOffset: Long, statSize: Long): Long? = when {
        declaredLength >= 0L -> declaredLength
        statSize < 0L -> null
        startOffset < 0L || startOffset > statSize -> null
        else -> statSize - startOffset
    }

    /**
     * Verifies stream completion, read/write equality, local temp-file length, and expected source size:
     * - Always requires EOF reached and `bytesRead == bytesWritten`.
     * - Always requires `localPartSize == bytesWritten` when writing a local temp file.
     * - When `fdSize != null` (seekable file with kernel `fstat` or declared slice length), enforces
     *   `bytesWritten == fdSize` unconditionally — including genuine 0-byte files.
     * - When `fdSize == null` (non-statable pipe/virtual stream), enforces positive `columnSize` if present.
     */
    internal fun verifyTransferCounts(
        bytesRead: Long,
        bytesWritten: Long,
        eofReached: Boolean,
        fdSize: Long?,
        columnSize: Long?,
        localPartSize: Long? = null,
    ): String? {
        if (!eofReached) return "Transfer ended before stream EOF ($bytesWritten bytes written)."
        if (bytesRead != bytesWritten) return "Read $bytesRead bytes but wrote $bytesWritten bytes."
        if (localPartSize != null && localPartSize != bytesWritten) {
            return "Temporary file size ($localPartSize bytes) does not match written bytes ($bytesWritten)."
        }
        if (fdSize != null) {
            if (bytesWritten != fdSize) {
                return "Wrote $bytesWritten of $fdSize bytes."
            }
            return null
        }
        if (columnSize != null && columnSize > 0L && bytesWritten != columnSize) {
            return "Wrote $bytesWritten of $columnSize bytes."
        }
        return null
    }

    private fun openVerifiedInput(context: Context, docUri: Uri): Result<VerifiedInput> = runCatching {
        val afd = try {
            context.contentResolver.openAssetFileDescriptor(docUri, "r")
        } catch (sec: SecurityException) {
            throw sec
        } catch (e: InterruptedException) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (afd != null) {
            try {
                val expected = resolveAfdExpectedLength(
                    declaredLength = afd.declaredLength,
                    startOffset = afd.startOffset,
                    statSize = afd.parcelFileDescriptor.statSize,
                )
                val stream = afd.createInputStream()
                return@runCatching VerifiedInput(stream = stream, fdSize = expected)
            } catch (err: Throwable) {
                runCatching { afd.close() }
                if (err is SecurityException || err is InterruptedException || err is CancellationException) throw err
            }
        }
        VerifiedInput(stream = openInput(context, docUri).getOrThrow(), fdSize = null)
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

    internal data class DeleteAttemptOutcome(
        val deleted: Boolean,
        val error: Throwable? = null,
    )

    /**
     * Pure, testable SAF recursive delete state machine:
     * - Refuses deleting the mounted tree root cleanly.
     * - Tries direct provider deletion first (fast native recursive delete on ExternalStorageProvider,
     *   FileSystemProvider, Winlator/Machlator/GameNative/Termux).
     * - Falls back to bottom-up child deletion (cycle-safe, propagating listing errors) for providers
     *   that require folders to be empty before deleting them.
     * - Never masks SecurityException as a false success and surfaces exact provider refusal reasons.
     */
    internal fun <T : Any> executeSafDelete(
        target: T,
        targetName: String,
        isTreeRoot: Boolean,
        isDirectory: (T) -> Boolean,
        listChildren: (T) -> Result<List<Pair<T, String>>>,
        deleteSingle: (T, T?) -> DeleteAttemptOutcome,
        formatFailure: (T, String, Throwable?, Boolean) -> String,
        parent: T? = null,
        depth: Int = 0,
        visited: MutableSet<T> = LinkedHashSet(),
        deletedCounter: IntArray = IntArray(1),
        isCancelled: () -> Boolean = { false },
    ) {
        if (isCancelled()) throw InterruptedException("Cancelled")
        if (isTreeRoot) {
            throw IllegalStateException("Cannot delete the root folder of a mounted storage. Unmount it instead.")
        }
        if (depth > 64) {
            throw IllegalStateException("Folder '$targetName' is nested too deeply to delete safely.")
        }
        if (!visited.add(target)) return

        fun fail(msg: String, cause: Throwable?): Nothing {
            val done = deletedCounter[0]
            val fullMsg = if (done > 0 && depth == 0) {
                "Partially deleted $done item(s) before stopping: $msg"
            } else {
                msg
            }
            throw IllegalStateException(fullMsg, cause)
        }

        val dir = isDirectory(target)
        // 1. Try direct provider deletion first (handles native recursive folder deletion & single files).
        val direct = deleteSingle(target, parent)
        if (direct.deleted) {
            deletedCounter[0]++
            return
        }
        if (direct.error is SecurityException) {
            fail(formatFailure(target, targetName, direct.error, false), direct.error)
        }

        if (dir) {
            // 2. Provider requires bottom-up child deletion before removing the directory itself.
            val listed = listChildren(target)
            val children = listed.getOrElse { listErr ->
                val cause = direct.error ?: listErr
                fail(formatFailure(target, targetName, cause, false), cause)
            }
            for ((child, childName) in children) {
                if (isCancelled()) throw InterruptedException("Cancelled")
                try {
                    executeSafDelete(
                        target = child,
                        targetName = childName,
                        isTreeRoot = false,
                        isDirectory = isDirectory,
                        listChildren = listChildren,
                        deleteSingle = deleteSingle,
                        formatFailure = formatFailure,
                        parent = target,
                        depth = depth + 1,
                        visited = visited,
                        deletedCounter = deletedCounter,
                        isCancelled = isCancelled,
                    )
                } catch (e: InterruptedException) {
                    throw e
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IllegalStateException) {
                    if (depth == 0 && deletedCounter[0] > 0 && e.message?.startsWith("Partially deleted") != true) {
                        throw IllegalStateException(
                            "Partially deleted ${deletedCounter[0]} item(s) before stopping: ${e.message}",
                            e.cause ?: e,
                        )
                    }
                    throw e
                }
            }
            val afterEmpty = deleteSingle(target, parent)
            if (afterEmpty.deleted) {
                deletedCounter[0]++
                return
            }
            val remaining = listChildren(target).getOrNull().orEmpty().isNotEmpty()
            val bestErr = afterEmpty.error ?: direct.error
            fail(formatFailure(target, targetName, bestErr, remaining), bestErr)
        }

        fail(formatFailure(target, targetName, direct.error, false), direct.error)
    }

    private fun queryNameAndFlags(context: Context, docUri: Uri): Pair<String?, Int?> {
        val cursor = runCatching {
            context.contentResolver.query(
                docUri,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_FLAGS,
                ),
                null,
                null,
                null,
            )
        }.getOrNull() ?: return null to null
        return cursor.use { c ->
            if (!c.moveToFirst()) return@use null to null
            val name = if (!c.isNull(0)) runCatching { c.getString(0) }.getOrNull() else null
            val flags = if (!c.isNull(1)) runCatching { c.getInt(1) }.getOrNull() else null
            name to flags
        }
    }

    internal enum class SafDeleteMode { DeleteDocument, RemoveFromParent }

    /**
     * Pure, unit-testable single-document SAF removal engine:
     * - [SafDeleteMode.DeleteDocument]: uses ONLY `deleteDocument()`; never calls `removeDocument()`.
     * - [SafDeleteMode.RemoveFromParent]: uses `removeDocument()` ONLY when `FLAG_SUPPORTS_REMOVE` is
     *   explicitly confirmed (`flags != null`) and parent is non-null; falls back to `deleteDocument()`.
     * - Never calls `ContentResolver.delete()` (final UOE in AOSP `DocumentsProvider`).
     * - Never lets a fallback `UnsupportedOperationException` overwrite a primary provider error.
     * - Verifies post-call state strictly and never treats AccessDenied/UnknownError as deleted.
     */
    internal fun executeSingleDocumentRemoval(
        mode: SafDeleteMode,
        flags: Int?,
        hasKnownParent: Boolean,
        callDeleteDocument: () -> Result<Boolean>,
        callRemoveDocument: () -> Result<Boolean>,
        queryPresence: () -> Pair<DocPresence, Throwable?>,
        isMissingFromParent: () -> Boolean?,
    ): DeleteAttemptOutcome {
        var primaryError: Throwable? = null
        fun recordPrimary(t: Throwable) {
            if (t is InterruptedException || t is CancellationException) throw t
            if (t is SecurityException) {
                primaryError = t
            } else if (primaryError == null) {
                primaryError = t
            }
        }

        fun confirmRemovedAfterTrue(removedFromParentOnly: Boolean): DeleteAttemptOutcome {
            if (removedFromParentOnly) {
                val absent = isMissingFromParent()
                if (absent == true) return DeleteAttemptOutcome(deleted = true)
                if (absent == false) {
                    return DeleteAttemptOutcome(
                        deleted = false,
                        error = IllegalStateException("Storage provider reported removal succeeded, but the item is still in its original folder."),
                    )
                }
            }
            val (presence, presenceErr) = queryPresence()
            return when (presence) {
                DocPresence.NotFound -> DeleteAttemptOutcome(deleted = true)
                DocPresence.Exists -> DeleteAttemptOutcome(
                    deleted = false,
                    error = IllegalStateException("Storage provider reported deletion succeeded, but the item still exists."),
                )
                DocPresence.AccessDenied, DocPresence.UnknownError -> {
                    // Some providers (e.g. AOSP FileSystemProvider) revoke per-document access immediately on delete;
                    // confirm positively via parent tree listing before ever accepting as deleted.
                    if (isMissingFromParent() == true) {
                        DeleteAttemptOutcome(deleted = true)
                    } else {
                        DeleteAttemptOutcome(deleted = false, error = presenceErr)
                    }
                }
            }
        }

        val confirmedSupportsRemove = flags != null && (flags and DocumentsContract.Document.FLAG_SUPPORTS_REMOVE) != 0
        if (mode == SafDeleteMode.RemoveFromParent && confirmedSupportsRemove && hasKnownParent) {
            val remRes = callRemoveDocument()
            remRes.onFailure { recordPrimary(it) }
            if (remRes.getOrDefault(false)) {
                val verified = confirmRemovedAfterTrue(removedFromParentOnly = true)
                if (verified.deleted) return verified
                verified.error?.let { recordPrimary(it) }
            }
            if (primaryError is SecurityException) {
                return DeleteAttemptOutcome(deleted = false, error = primaryError)
            }
        }

        val delRes = callDeleteDocument()
        delRes.onFailure { err ->
            // Never overwrite a prior non-UOE error with a secondary UnsupportedOperationException.
            if (err !is UnsupportedOperationException || primaryError == null) {
                recordPrimary(err)
            }
        }
        if (delRes.getOrDefault(false)) {
            val verified = confirmRemovedAfterTrue(removedFromParentOnly = false)
            if (verified.deleted) return verified
            verified.error?.let { recordPrimary(it) }
        }

        // Only treat a false/error return as already-deleted when presence is positively NotFound
        // and no SecurityException occurred. Never treat AccessDenied or UnknownError as deleted.
        if (primaryError !is SecurityException) {
            val (presence, presenceErr) = queryPresence()
            if (presence == DocPresence.NotFound) {
                return DeleteAttemptOutcome(deleted = true)
            }
            if (primaryError == null && presenceErr != null) {
                primaryError = presenceErr
            }
        }
        return DeleteAttemptOutcome(deleted = false, error = primaryError)
    }

    /** Permanent document deletion (user Delete action, COPY rollback, temp/backup cleanup). */
    fun delete(
        context: Context,
        docUri: Uri,
        parentDocUri: Uri? = null,
        checkCancel: Boolean = true,
    ): Result<Unit> = runRemoval(context, docUri, parentDocUri, SafDeleteMode.DeleteDocument, checkCancel)

    /** Source removal after a verified MOVE transfer (uses removeDocument only when FLAG_SUPPORTS_REMOVE is confirmed). */
    fun removeMovedSource(
        context: Context,
        docUri: Uri,
        parentDocUri: Uri? = null,
        checkCancel: Boolean = true,
    ): Result<Unit> = runRemoval(context, docUri, parentDocUri, SafDeleteMode.RemoveFromParent, checkCancel)

    private fun runRemoval(
        context: Context,
        docUri: Uri,
        parentDocUri: Uri?,
        mode: SafDeleteMode,
        checkCancel: Boolean,
    ): Result<Unit> = runCatching {
        val treeUri = treeUriOf(docUri)
        val docId = runCatching { DocumentsContract.getDocumentId(docUri) }.getOrNull()
        val treeId = treeUri?.let { runCatching { DocumentsContract.getTreeDocumentId(it) }.getOrNull() }
        val isRoot = docId != null && treeId != null &&
            (docId == treeId || (treeId.trimEnd('/').isNotEmpty() && docId.trimEnd('/') == treeId.trimEnd('/')))
        val (queriedName, _) = queryNameAndFlags(context, docUri)
        val rootName = queriedName ?: docId?.substringAfterLast('/')?.substringAfterLast(':') ?: "item"

        executeSafDelete(
            target = docUri,
            targetName = rootName,
            isTreeRoot = isRoot,
            isDirectory = { uri -> isDirectory(context, uri) },
            listChildren = { dirUri ->
                val tUri = treeUriOf(dirUri)
                    ?: return@executeSafDelete Result.failure(IllegalStateException("Invalid SAF tree URI."))
                val dId = runCatching { DocumentsContract.getDocumentId(dirUri) }.getOrNull()
                    ?: return@executeSafDelete Result.failure(IllegalStateException("Invalid SAF document ID."))
                list(context, tUri, dId).map { items ->
                    items.map { Uri.parse(it.path) to it.name }
                }
            },
            deleteSingle = { uri, parent -> deleteSingleDocument(context, uri, parent, mode) },
            formatFailure = { uri, name, err, stillHasChildren ->
                describeDeleteFailure(context, uri, name, err, stillHasChildren, mode)
            },
            parent = parentDocUri,
            isCancelled = { checkCancel && FileTransfer.isCancelled() },
        )
    }

    private fun isMissingFromParentListing(context: Context, docUri: Uri, parentDocUri: Uri?): Boolean? {
        val parent = parentDocUri ?: parentDocumentUri(docUri) ?: return null
        val treeUri = treeUriOf(parent) ?: return null
        val parentDocId = runCatching { DocumentsContract.getDocumentId(parent) }.getOrNull()
            ?: runCatching { DocumentsContract.getTreeDocumentId(parent) }.getOrNull()
            ?: return null
        val targetDocId = runCatching { DocumentsContract.getDocumentId(docUri) }.getOrNull() ?: return null
        val children = list(context, treeUri, parentDocId).getOrNull() ?: return null
        return children.none { it.documentId == targetDocId || it.path == docUri.toString() }
    }

    private fun deleteSingleDocument(
        context: Context,
        docUri: Uri,
        parentDocUri: Uri?,
        mode: SafDeleteMode,
    ): DeleteAttemptOutcome {
        val resolver = context.contentResolver
        val (_, flags) = queryNameAndFlags(context, docUri)
        val resolvedParent = parentDocUri ?: parentDocumentUri(docUri)
        return executeSingleDocumentRemoval(
            mode = mode,
            flags = flags,
            hasKnownParent = resolvedParent != null,
            callDeleteDocument = { runCatching { DocumentsContract.deleteDocument(resolver, docUri) } },
            callRemoveDocument = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && resolvedParent != null) {
                    runCatching { DocumentsContract.removeDocument(resolver, docUri, resolvedParent) }
                } else {
                    Result.success(false)
                }
            },
            queryPresence = { checkPresence(context, docUri) },
            isMissingFromParent = { isMissingFromParentListing(context, docUri, resolvedParent) },
        )
    }

    private fun describeDeleteFailure(
        context: Context,
        docUri: Uri,
        name: String,
        err: Throwable?,
        stillHasChildren: Boolean,
        mode: SafDeleteMode,
    ): String {
        val treeUri = treeUriOf(docUri)
        val hasWriteGrant = treeUri == null || canWrite(context, treeUri)
        val (_, flags) = queryNameAndFlags(context, docUri)
        val deleteFlagExplicitlyOff = flags != null && (flags and DocumentsContract.Document.FLAG_SUPPORTS_DELETE) == 0
        val removeFlagExplicitlyOff = flags != null && (flags and DocumentsContract.Document.FLAG_SUPPORTS_REMOVE) == 0
        val rawMsg = err?.message?.trim().orEmpty()
        val verb = if (mode == SafDeleteMode.RemoveFromParent) "removing" else "deleting"

        return when {
            err is SecurityException || !hasWriteGrant -> {
                val detail = if (rawMsg.isNotBlank()) " ($rawMsg)" else ""
                "Permission denied $verb '$name'$detail. Remove and re-add this storage with write access."
            }
            stillHasChildren -> {
                val detail = if (rawMsg.isNotBlank()) ": $rawMsg" else ""
                "Could not delete '$name' because some items inside it could not be removed$detail."
            }
            err is UnsupportedOperationException || (deleteFlagExplicitlyOff && (mode == SafDeleteMode.DeleteDocument || removeFlagExplicitlyOff)) -> {
                val detail = if (rawMsg.isNotBlank()) " ($rawMsg)" else ""
                "This storage provider does not allow $verb '$name' (delete flag disabled or unsupported)$detail."
            }
            rawMsg.isNotBlank() -> {
                "Could not delete '$name': $rawMsg"
            }
            flags != null && !deleteFlagExplicitlyOff -> {
                "The storage provider rejected deleteDocument() for '$name' even though delete is advertised (folder may be protected, in use, or non-empty)."
            }
            else -> {
                "The storage provider refused to delete '$name' (no error detail returned)."
            }
        }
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
                            removeMovedSource(context, srcDocUri, srcParentDocUri).getOrThrow()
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
                            removeMovedSource(context, srcDocUri, srcParentDocUri).getOrThrow()
                        }
                        return existingUri
                    } else if (!isDirectory && !existing.directory) {
                        onFile(name)
                        val resultUri = overwriteDocFromDoc(context, srcDocUri, destParentDocUri, existingUri, targetName, buffer, onBytes)
                        cachedChildren[targetName] = FileItem(targetName, resultUri.toString(), false, 0L, 0L, false)
                        if (move) removeMovedSource(context, srcDocUri, srcParentDocUri).getOrThrow()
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
                removeMovedSource(context, srcDocUri, srcParentDocUri).getOrThrow()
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
            if (move) removeMovedSource(context, srcDocUri, srcParentDocUri).getOrThrow()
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
        return executeSafeOverwrite(
            targetName = targetName,
            existingId = existingUri,
            providerSupportsRename = supportsRename(context, existingUri),
            stagedName = FileOperations.boundedStageName(targetName),
            backupName = FileOperations.boundedBackupName(targetName),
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
        val columnSize = queryDocumentSize(context, srcDocUri)
        val verifiedIn = openVerifiedInput(context, srcDocUri).getOrThrow()
        val result = verifiedIn.stream.use { input ->
            openOutput(context, targetUri).getOrThrow().use { rawOut ->
                BufferedOutputStream(rawOut, WRITE_BUFFER_SIZE).use { output ->
                    pump(input, output, buffer, onBytes)
                }
            }
        }
        verifyTransferCounts(
            bytesRead = result.bytesRead,
            bytesWritten = result.bytesWritten,
            eofReached = result.eofReached,
            fdSize = verifiedIn.fdSize,
            columnSize = columnSize,
        )?.let { problem ->
            throw IOException("Incomplete SAF transfer: $problem")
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
        return executeSafeOverwrite(
            targetName = targetName,
            existingId = existingUri,
            providerSupportsRename = supportsRename(context, existingUri),
            stagedName = FileOperations.boundedStageName(targetName),
            backupName = FileOperations.boundedBackupName(targetName),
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
                parentDocUri = parentDocumentUri(DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)),
                buffer = buffer,
                createdLocal = createdLocal,
                reservedSiblingNames = HashSet(),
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
        reservedSiblingNames: MutableSet<String>,
        onBytes: (Long) -> Unit,
        onFile: (String) -> Unit,
    ): File {
        if (FileTransfer.isCancelled()) throw InterruptedException("Cancelled")
        requireName(name)
        // Sanitize FAT/FUSE-illegal characters (e.g. `:` in `Wolfenstein II: The New Colossus`)
        // when targeting Android shared/external storage so MediaProvider FUSE does not reject open() with EPERM.
        val baseSafeName = FileOperations.resolveLocalDestinationName(destDir, name, isDirectory)
        val wasSanitized = !baseSafeName.equals(name, ignoreCase = true)
        val lowerSafe = baseSafeName.lowercase()
        // If this name was modified by FAT/FUSE sanitization and another unsanitized sibling already
        // claims `lowerSafe` (pre-reserved below) OR an earlier sibling already claimed it, disambiguate.
        val sanitizedCollision = !reservedSiblingNames.add(lowerSafe)
        val existing = File(destDir, baseSafeName)
        val existingPresent = existing.exists() || Files.isSymbolicLink(existing.toPath())
        // A sanitized file (e.g. `a:b.txt` -> `a_b.txt`) must NEVER silently overwrite a pre-existing
        // unrelated destination file `a_b.txt` under Replace/Merge; always disambiguate safely.
        val protectUnrelatedFile = !isDirectory && wasSanitized && existingPresent &&
            (policy == ConflictPolicy.Replace || policy == ConflictPolicy.Merge)
        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)

        // Explicit file-vs-directory guard: never silently wipe a folder with a file (or vice versa)
        if (!sanitizedCollision && !protectUnrelatedFile && existing.exists() && (isDirectory != existing.isDirectory) && (policy == ConflictPolicy.Replace || policy == ConflictPolicy.Merge)) {
            val msg = if (existing.isDirectory) {
                "Cannot replace folder '${existing.name}' with a file — choose Keep both to rename."
            } else {
                "Cannot replace file '${existing.name}' with a folder — choose Keep both to rename."
            }
            throw IllegalStateException(msg)
        }

        val target: File = if (sanitizedCollision || protectUnrelatedFile) {
            FileOperations.uniqueTargetIn(destDir, baseSafeName, isDirectory, reservedSiblingNames)
        } else if (!existingPresent) {
            existing
        } else {
            when (policy) {
                ConflictPolicy.Skip -> {
                    if (isDirectory && existing.isDirectory) existing else return existing
                }
                ConflictPolicy.Replace, ConflictPolicy.Merge -> existing
                ConflictPolicy.KeepBoth -> FileOperations.uniqueTargetIn(destDir, baseSafeName, isDirectory, reservedSiblingNames)
            }
        }

        val existedBefore = target.exists()
        if (isDirectory) {
            if (!target.isDirectory && !target.mkdirs()) {
                throw IllegalStateException("Could not create ${target.name} on the phone.")
            }
            if (!existedBefore && !move) createdLocal.add(target)
            val childReserved = HashSet<String>()
            try {
                val children = list(context, treeUri, docId).getOrThrow()
                // Process unsanitized names first so genuine `a_b.txt` always keeps its exact name
                // before `a:b.txt` (which sorts earlier in ASCII) can claim `a_b.txt`.
                val orderedChildren = children.sortedBy { child ->
                    val safe = FileOperations.resolveLocalDestinationName(target, child.name, child.directory)
                    if (safe.equals(child.name, ignoreCase = true)) 0 else 1
                }
                for (child in orderedChildren) {
                    val childId = child.documentId ?: continue
                    copyFromTreeInternal(
                        context = context,
                        treeUri = treeUri,
                        docId = childId,
                        name = child.name,
                        isDirectory = child.directory,
                        destDir = target,
                        policy = policy,
                        move = move,
                        parentDocUri = docUri,
                        buffer = buffer,
                        createdLocal = createdLocal,
                        reservedSiblingNames = childReserved,
                        onBytes = onBytes,
                        onFile = onFile,
                    )
                }
            } catch (e: Throwable) {
                // Clean up only a brand-new empty directory on error so no moved files are ever touched.
                if (move && !existedBefore && target.listFiles()?.isEmpty() == true) {
                    runCatching { target.delete() }
                }
                throw e
            }
            if (move && list(context, treeUri, docId).getOrNull()?.isEmpty() == true) {
                removeMovedSource(context, docUri, parentDocUri).getOrThrow()
            }
        } else {
            onFile(name)
            val columnSize = queryDocumentSize(context, docUri)
            val parentDir = target.parentFile ?: destDir
            val part = File(parentDir, FileOperations.tempPartName())
            try {
                val verifiedIn = openVerifiedInput(context, docUri).getOrThrow()
                val result = verifiedIn.stream.use { input ->
                    FileOutputStream(part).use { rawOut ->
                        val pumped = BufferedOutputStream(rawOut, WRITE_BUFFER_SIZE).use { output ->
                            pump(input, output, buffer, onBytes)
                        }
                        runCatching { rawOut.fd.sync() }
                        pumped
                    }
                }
                val partLen = part.length()
                verifyTransferCounts(
                    bytesRead = result.bytesRead,
                    bytesWritten = result.bytesWritten,
                    eofReached = result.eofReached,
                    fdSize = verifiedIn.fdSize,
                    columnSize = columnSize,
                    localPartSize = partLen,
                )?.let { problem ->
                    throw IOException("Incomplete download for $name: $problem")
                }
                if (target.exists()) {
                    val backup = File(parentDir, FileOperations.boundedBackupName(target.name))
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
                val msg = e.message.orEmpty()
                if ("EPERM" in msg && FileOperations.requiresFatSafeNames(parentDir) && FileOperations.hasFatIllegalChar(parentDir.absolutePath)) {
                    throw IOException(
                        "Android shared storage blocked creating '$name' because destination folder '${parentDir.name}' contains an unsupported character (: * ? \" < > |). Rename that folder first.",
                        e,
                    )
                }
                throw e
            }
            if (move) removeMovedSource(context, docUri, parentDocUri).getOrThrow()
        }
        return target
    }

    private fun writeLocalToDoc(context: Context, source: File, targetUri: Uri, buffer: ByteArray, onBytes: (Long) -> Unit) {
        val expectedSize = source.length().coerceAtLeast(0L)
        val result = FileInputStream(source).use { input ->
            openOutput(context, targetUri).getOrThrow().use { rawOut ->
                BufferedOutputStream(rawOut, WRITE_BUFFER_SIZE).use { output ->
                    pump(input, output, buffer, onBytes)
                }
            }
        }
        verifyTransferCounts(
            bytesRead = result.bytesRead,
            bytesWritten = result.bytesWritten,
            eofReached = result.eofReached,
            fdSize = expectedSize,
            columnSize = expectedSize,
        )?.let { problem ->
            throw IOException("Incomplete write for ${source.name}: $problem")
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

    private fun pump(input: InputStream, output: OutputStream, buffer: ByteArray, onBytes: (Long) -> Unit): PumpResult {
        var totalRead = 0L
        var totalWritten = 0L
        var eof = false
        while (true) {
            if (FileTransfer.isCancelled()) throw InterruptedException("Cancelled")
            val n = input.read(buffer)
            if (n < 0) {
                eof = true
                break
            }
            if (n == 0) continue
            totalRead += n.toLong()
            output.write(buffer, 0, n)
            totalWritten += n.toLong()
            onBytes(n.toLong())
        }
        output.flush()
        return PumpResult(bytesRead = totalRead, bytesWritten = totalWritten, eofReached = eof)
    }

    private fun requireName(name: String) {
        require(name.isNotBlank() && '/' !in name && '\\' !in name && name != "." && name != "..") {
            "That name is not allowed."
        }
    }
}
