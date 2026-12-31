package com.cronosmanager.app.util

import com.cronosmanager.app.ui.viewer.DocumentViewerActivity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.cronosmanager.app.data.ConflictPolicy
import com.cronosmanager.app.data.PrivilegedFileAccess
import com.cronosmanager.app.data.TransferKind
import com.cronosmanager.app.ui.viewer.MediaKinds
import com.cronosmanager.app.ui.viewer.MediaPlayerActivity
import com.cronosmanager.app.ui.viewer.PdfViewerActivity
import com.cronosmanager.app.ui.viewer.ViewerActivity
import com.cronosmanager.app.ui.viewer.ViewerTypes
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object FileOpener {
    private const val MAX_PLAYLIST_ITEMS = 200
    private const val MAX_MEMORY_STAGE_BYTES = 32L * 1024L * 1024L
    private val installScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    suspend fun stageForAccess(context: Context, path: String, sizeHint: Long = 0L): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching {
                val direct = File(path)
                if (direct.isFile && direct.canRead()) return@runCatching direct
                if (!PrivilegedFileAccess.supports(path)) {
                    throw IllegalStateException("This file cannot be read.")
                }
                val name = direct.name.ifBlank { "file" }
                val extCache = context.externalCacheDir?.let { File(it, "privileged-open").apply { mkdirs() } }
                if (extCache != null) {
                    val target = File(extCache, name)
                    if (target.exists()) target.delete()
                    val copied = PrivilegedFileAccess.transfer(
                        TransferKind.Copy,
                        path,
                        extCache.absolutePath,
                        ConflictPolicy.Replace,
                    )
                    if (copied.isSuccess && target.isFile && target.canRead()) {
                        return@runCatching target
                    }
                }
                if (sizeHint > MAX_MEMORY_STAGE_BYTES) {
                    throw IllegalStateException("File is too large to open directly from protected storage. Copy it to internal storage first.")
                }
                val bytes = PrivilegedFileAccess.read(path).getOrThrow()
                val cacheDir = File(context.cacheDir, "privileged-open").apply { mkdirs() }
                val staged = File(cacheDir, name)
                staged.writeBytes(bytes)
                staged
            }
        }

    fun open(context: Context, path: String): Result<Unit> = runCatching {
        val file = File(path)
        if (!file.isFile) throw IllegalArgumentException("This item is not a file.")
        if (!file.canRead()) throw IllegalStateException("This file cannot be read directly.")

        if (XapkInstaller.isSplitBundle(file.name)) {
            installScope.launch {
                XapkInstaller.install(context.applicationContext, file.absolutePath)
            }
            return@runCatching
        }

        val ext = extension(file.name)
        if (ext == "pdf") {
            openAsPdf(context, file.absolutePath).getOrThrow()
            return@runCatching
        }

        if (ext in OFFICE_EBOOK_EXTS) {
            openAsDocument(context, file.absolutePath).getOrThrow()
            return@runCatching
        }

        if (ext == "svg" || ext == "svgz") {
            openAsViewer(context, file.absolutePath, ViewerActivity.MODE_SVG).getOrThrow()
            return@runCatching
        }

        if (ext in FONT_EXTS) {
            openAsViewer(context, file.absolutePath, ViewerActivity.MODE_FONT).getOrThrow()
            return@runCatching
        }

        if (MediaKinds.isMedia(file.name)) {
            openMedia(context, file)
            return@runCatching
        }

        if (ViewerTypes.isText(file.name) || ViewerTypes.isImage(file.name)) {
            context.startActivity(
                Intent(context, ViewerActivity::class.java).apply {
                    putExtra(ViewerActivity.EXTRA_PATH, file.absolutePath)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                },
            )
            return@runCatching
        }

        val uri: Uri = try {
            FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
        } catch (error: IllegalArgumentException) {
            throw IllegalArgumentException("This file is on storage Cronos Manager cannot share yet.")
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeFor(file.name))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(intent)
        } catch (error: ActivityNotFoundException) {
            throw IllegalStateException("${file.name} can't be viewed directly. Long-press and use Open as… to inspect it.")
        }
    }

    private val OFFICE_EBOOK_EXTS = setOf(
        "docx", "docm", "dotx", "dotm",
        "xlsx", "xlsm", "xltx", "xltm",
        "pptx", "pptm", "ppsx", "ppsm", "potx",
        "odt", "ott", "fodt", "ods", "ots", "fods", "odp", "otp", "fodp",
        "rtf", "epub",
    )
    private val FONT_EXTS = setOf("ttf", "otf", "ttc", "woff", "woff2")

    fun openAsPdf(
        context: Context,
        path: String,
        destDirLocation: String? = null,
        displayName: String? = null,
    ): Result<Unit> = runCatching {
        context.startActivity(
            Intent(context, PdfViewerActivity::class.java).apply {
                putExtra(PdfViewerActivity.EXTRA_PATH, path)
                if (!destDirLocation.isNullOrBlank()) {
                    putExtra(PdfViewerActivity.EXTRA_DEST_DIR, destDirLocation)
                }
                if (!displayName.isNullOrBlank()) {
                    putExtra(PdfViewerActivity.EXTRA_DISPLAY_NAME, displayName)
                }
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        )
    }

    fun openAsDocument(context: Context, path: String): Result<Unit> = runCatching {
        context.startActivity(
            Intent(context, DocumentViewerActivity::class.java).apply {
                putExtra(DocumentViewerActivity.EXTRA_PATH, path)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        )
    }

    fun openAsViewer(context: Context, path: String, forceMode: String? = null): Result<Unit> = runCatching {
        context.startActivity(
            Intent(context, ViewerActivity::class.java).apply {
                putExtra(ViewerActivity.EXTRA_PATH, path)
                if (forceMode != null) putExtra(ViewerActivity.EXTRA_FORCE_MODE, forceMode)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        )
    }

    fun openAsMedia(context: Context, path: String): Result<Unit> = runCatching {
        openMedia(context, File(path))
    }

    fun openExternal(context: Context, path: String): Result<Unit> = runCatching {
        val file = File(path)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeFor(file.name))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(Intent.createChooser(intent, "Open ${file.name}"))
    }

    fun share(context: Context, paths: List<String>): Result<Unit> = runCatching {
        val uris = ArrayList<Uri>()
        val mimes = mutableListOf<String>()

        for (path in paths) {
            if (path.startsWith("content://")) {
                val uri = Uri.parse(path)
                val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull() ?: "*/*"
                uris.add(uri)
                mimes.add(mime)
            } else {
                val file = File(path)
                if (!file.isFile) continue
                val uri = try {
                    FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
                } catch (error: IllegalArgumentException) {
                    throw IllegalArgumentException("Cannot share ${file.name} from this storage.")
                }
                uris.add(uri)
                mimes.add(mimeFor(file.name))
            }
        }

        if (uris.isEmpty()) {
            throw IllegalArgumentException("Select at least one file to share. Folders cannot be shared directly.")
        }

        val shareMime = commonMime(mimes)
        val clip = ClipData.newRawUri("Cronos Manager", uris.first()).apply {
            for (i in 1 until uris.size) addItem(ClipData.Item(uris[i]))
        }

        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = shareMime
                putExtra(Intent.EXTRA_STREAM, uris.first())
                clipData = clip
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = shareMime
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                clipData = clip
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }

        val title = if (uris.size == 1) "Share file" else "Share ${uris.size} files"
        val chooser = Intent.createChooser(intent, title).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(chooser)
    }

    private fun commonMime(mimes: List<String>): String {
        val unique = mimes.distinct()
        if (unique.size == 1) return unique.first()
        val prefixes = unique.map { it.substringBefore('/') }.distinct()
        return if (prefixes.size == 1 && prefixes.first() != "*") "${prefixes.first()}/*" else "*/*"
    }

    private fun openMedia(context: Context, file: File) {
        val all = file.parentFile
            ?.listFiles { f -> f.isFile && MediaKinds.isSameKind(f.name, file.name) }
            ?.sortedBy { it.name.lowercase(Locale.ROOT) }
            ?.map { it.absolutePath }
            ?: listOf(file.absolutePath)

        val queue = if (all.size <= MAX_PLAYLIST_ITEMS) {
            all
        } else {
            val idx = all.indexOf(file.absolutePath).coerceAtLeast(0)
            val half = MAX_PLAYLIST_ITEMS / 2
            val start = (idx - half).coerceIn(0, (all.size - MAX_PLAYLIST_ITEMS).coerceAtLeast(0))
            val end = (start + MAX_PLAYLIST_ITEMS).coerceAtMost(all.size)
            all.subList(start, end)
        }

        context.startActivity(
            Intent(context, MediaPlayerActivity::class.java).apply {
                putExtra(MediaPlayerActivity.EXTRA_PATH, file.absolutePath)
                putStringArrayListExtra(MediaPlayerActivity.EXTRA_PLAYLIST, ArrayList(queue))
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        )
    }

    fun mimeFor(name: String): String = mimeByExtension[extension(name)] ?: "*/*"

    fun extension(name: String): String = name.substringAfterLast('.', "").lowercase(Locale.ROOT)

    private val mimeByExtension = mapOf(
        "apk" to "application/vnd.android.package-archive",
        "xapk" to "application/octet-stream",
        "apks" to "application/octet-stream",
        "apkm" to "application/octet-stream",
        "zip" to "application/zip",
        "7z" to "application/x-7z-compressed",
        "rar" to "application/vnd.rar",
        "tar" to "application/x-tar",
        "gz" to "application/gzip",
        "pdf" to "application/pdf",
        "txt" to "text/plain",
        "log" to "text/plain",
        "md" to "text/plain",
        "kt" to "text/plain",
        "java" to "text/plain",
        "gradle" to "text/plain",
        "properties" to "text/plain",
        "sh" to "text/plain",
        "yml" to "text/plain",
        "yaml" to "text/plain",
        "json" to "application/json",
        "xml" to "text/xml",
        "csv" to "text/csv",
        "html" to "text/html",
        "htm" to "text/html",
        "jpg" to "image/jpeg",
        "jpeg" to "image/jpeg",
        "png" to "image/png",
        "gif" to "image/gif",
        "webp" to "image/webp",
        "bmp" to "image/bmp",
        "mp4" to "video/mp4",
        "mkv" to "video/x-matroska",
        "webm" to "video/webm",
        "mp3" to "audio/mpeg",
        "m4a" to "audio/mp4",
        "ogg" to "audio/ogg",
        "wav" to "audio/wav",
        "flac" to "audio/flac",
    )
}
