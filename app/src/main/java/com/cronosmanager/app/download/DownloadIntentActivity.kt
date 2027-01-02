package com.cronosmanager.app.download

import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.StatFs
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cronosmanager.app.data.AppPrefs
import com.cronosmanager.app.data.SafStorage
import com.cronosmanager.app.ui.components.CronosBottomSheet
import com.cronosmanager.app.ui.components.CronosBottomSheetSurface
import com.cronosmanager.app.ui.components.GlassCard
import com.cronosmanager.app.ui.components.LocalSheetOverlayHost
import com.cronosmanager.app.ui.components.NativeWindowBlur
import com.cronosmanager.app.ui.components.PrimaryButton
import com.cronosmanager.app.ui.components.SecondaryButton
import com.cronosmanager.app.ui.components.SheetOverlayHost
import com.cronosmanager.app.ui.components.StatusPill
import com.cronosmanager.app.ui.components.WindowBlurTier
import com.cronosmanager.app.ui.components.bounceClick
import com.cronosmanager.app.ui.theme.CronosBlue
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.CronosManagerTheme
import com.cronosmanager.app.ui.theme.Danger
import com.cronosmanager.app.ui.theme.Success
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary
import com.cronosmanager.app.ui.theme.Warning
import com.cronosmanager.app.util.FileOpener
import com.cronosmanager.app.util.formatBytes
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal enum class DuplicateResolution {
    DO_NOTHING,
    NUMBERED_DUPLICATE,
    RENAME_AND_DOWNLOAD,
    OVERWRITE_EXISTING,
    OPEN_EXISTING,
}

private data class IncomingDownloadRequest(
    val spec: DownloadRequestSpec,
    val seq: Long,
)

/**
 * Floating translucent hardware-blurred download confirmation popup for Soul Browser and other
 * Android browsers (ACTION_VIEW / ACTION_SEND) — matches QuickExtractActivity's smoked-glass blur.
 *
 * Shows only: Filename, File size + Free space, Destination (remembers last folder), Download, Cancel.
 */
class DownloadIntentActivity : ComponentActivity() {
    private val blurTierState = mutableStateOf(WindowBlurTier.None)
    private val activeRequestState = mutableStateOf<IncomingDownloadRequest?>(null)
    private var requestSeq: Long = 0L
    private var unbindBlur: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppPrefs.load(this)
        DownloadManager.init(this)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        window.setFormat(PixelFormat.TRANSLUCENT)
        unbindBlur = NativeWindowBlur.bindCrossWindowBlur(
            context = this,
            window = window,
            windowManager = windowManager,
            onTierChanged = { tier -> blurTierState.value = tier },
        )

        val parsed = parseIncomingIntent(intent)
        if (parsed == null) {
            closeActivity()
            return
        }
        activeRequestState.value = IncomingDownloadRequest(parsed, ++requestSeq)

        setContent {
            CronosManagerTheme {
                val sheetHost = remember { SheetOverlayHost() }
                val activeBlurTier = blurTierState.value
                val incoming = activeRequestState.value

                CompositionLocalProvider(LocalSheetOverlayHost provides sheetHost) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        if (incoming != null) {
                            key(incoming.seq) {
                                DownloadPopupSheet(
                                    spec = incoming.spec,
                                    onDismiss = { closeActivity() },
                                    onFinished = { closeActivity() },
                                )
                            }
                        }

                        sheetHost.entries.forEach { entry ->
                            key(entry.key) {
                                CronosBottomSheetSurface(
                                    entry = entry,
                                    hazeState = null,
                                    windowBlurTier = activeBlurTier,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val parsed = parseIncomingIntent(intent)
        if (parsed != null) {
            activeRequestState.value = IncomingDownloadRequest(parsed, ++requestSeq)
        }
    }

    private fun closeActivity() {
        if (isTaskRoot) {
            finishAndRemoveTask()
        } else {
            finish()
        }
    }

    override fun onDestroy() {
        unbindBlur?.invoke()
        unbindBlur = null
        super.onDestroy()
    }

    companion object {
        internal fun extractDownloadUrl(intent: Intent?): String? {
            if (intent == null) return null
            intent.dataString?.trim()?.takeIf(DownloadFilenameResolver::isValidHttpUrl)?.let { return it }
            intent.getStringExtra(Intent.EXTRA_TEXT)?.let { shared ->
                DownloadFilenameResolver.extractValidUrlFromText(shared)?.let { return it }
            }
            for (key in listOf("extra_url", "url", "download_url", "link", "android.intent.extra.URL")) {
                intent.getStringExtra(key)?.trim()?.takeIf(DownloadFilenameResolver::isValidHttpUrl)?.let { return it }
            }
            val clip = intent.clipData
            if (clip != null && clip.itemCount > 0) {
                val item = clip.getItemAt(0)
                item.uri?.toString()?.trim()?.takeIf(DownloadFilenameResolver::isValidHttpUrl)?.let { return it }
                item.text?.toString()?.let { txt ->
                    DownloadFilenameResolver.extractValidUrlFromText(txt)?.let { return it }
                }
            }
            return null
        }

        internal fun extractHeadersFromIntent(intent: Intent): Map<String, String> {
            val headers = linkedMapOf<String, String>()
            // 1. Standard browser headers Bundle (Chrome / Soul / Samsung Internet / Custom Tabs)
            val bundleHeaders: Bundle? = intent.getBundleExtra("com.android.browser.headers")
                ?: intent.getBundleExtra("extra_headers")
                ?: intent.getBundleExtra("headers")
            bundleHeaders?.keySet()?.forEach { key ->
                val value = bundleHeaders.getString(key)?.trim()
                if (!value.isNullOrEmpty()) {
                    headers[key] = value
                }
            }
            // 2. Flat string extras used by external-downloader integrations
            intent.getStringExtra("User-Agent")?.trim()?.takeIf { it.isNotEmpty() }
                ?.let { headers.putIfAbsent("User-Agent", it) }
            intent.getStringExtra("user_agent")?.trim()?.takeIf { it.isNotEmpty() }
                ?.let { headers.putIfAbsent("User-Agent", it) }
            intent.getStringExtra("Referer")?.trim()?.takeIf { it.isNotEmpty() }
                ?.let { headers.putIfAbsent("Referer", it) }
            intent.getStringExtra("extra_referer")?.trim()?.takeIf { it.isNotEmpty() }
                ?.let { headers.putIfAbsent("Referer", it) }
            intent.getStringExtra("Cookie")?.trim()?.takeIf { it.isNotEmpty() }
                ?.let { headers.putIfAbsent("Cookie", it) }
            intent.getStringExtra("cookies")?.trim()?.takeIf { it.isNotEmpty() }
                ?.let { headers.putIfAbsent("Cookie", it) }

            // 3. Android EXTRA_REFERRER / EXTRA_REFERRER_NAME
            val refUri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_REFERRER, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_REFERRER)
            }
            val refStr = refUri?.toString() ?: intent.getStringExtra(Intent.EXTRA_REFERRER_NAME)
            if (!refStr.isNullOrBlank() && DownloadFilenameResolver.isValidHttpUrl(refStr)) {
                headers.putIfAbsent("Referer", refStr)
            }
            return headers
        }
    }

    private fun parseIncomingIntent(intent: Intent?): DownloadRequestSpec? {
        if (intent == null) return null
        val url = extractDownloadUrl(intent) ?: return null

        val rawName = intent.getStringExtra("extra_filename")
            ?: intent.getStringExtra("filename")
            ?: intent.getStringExtra("android.intent.extra.TITLE")
        val safeName = rawName?.let(DownloadFilenameResolver::sanitize)?.takeIf { it.isNotBlank() }

        return DownloadRequestSpec(
            url = url,
            suggestedFileName = safeName ?: DownloadFilenameResolver.resolve(url = url, mimeType = intent.type),
            mimeType = intent.type?.takeIf { it != "text/plain" && it != "*/*" },
            headers = extractHeadersFromIntent(intent),
        )
    }
}

@Composable
private fun DownloadPopupSheet(
    spec: DownloadRequestSpec,
    onDismiss: () -> Unit,
    onFinished: () -> Unit,
) {
    val context = LocalContext.current
    val settings = DownloadSettings.state.value
    var fileName by remember(spec) { mutableStateOf(spec.suggestedFileName.orEmpty()) }
    var userEditedName by remember(spec) { mutableStateOf(false) }
    var destinationDir by remember(spec) {
        mutableStateOf(
            spec.destinationDir?.takeIf { it.isNotBlank() }
                ?: settings.defaultFolder.takeIf { it.isNotBlank() }
                ?: DownloadManager.defaultDownloadDir(),
        )
    }
    var probing by remember(spec) { mutableStateOf(true) }
    var probeResult by remember(spec) { mutableStateOf<ProbeResult?>(null) }
    var freeBytes by remember(destinationDir) { mutableStateOf<Long?>(null) }
    var conflictItem by remember { mutableStateOf<DownloadItem?>(null) }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching { context.contentResolver.takePersistableUriPermission(uri, flags) }
            destinationDir = uri.toString()
            DownloadSettings.rememberFolder(destinationDir)
        }
    }

    LaunchedEffect(spec.url) {
        probing = true
        val res = DownloadManager.probePreview(spec.url, spec.headers)
        probeResult = res
        if (res != null && !userEditedName) {
            val betterName = DownloadFilenameResolver.resolve(
                url = res.finalUrl,
                contentDisposition = res.contentDisposition,
                mimeType = res.mimeType ?: spec.mimeType,
            )
            if (betterName.isNotBlank() && betterName != "download.bin") {
                fileName = betterName
            }
        }
        probing = false
    }

    LaunchedEffect(destinationDir) {
        freeBytes = withContext(Dispatchers.IO) {
            val dir = if (SafStorage.isSaf(destinationDir)) context.filesDir else File(destinationDir)
            runCatching { StatFs(dir.absolutePath).availableBytes }.getOrNull()
        }
    }

    fun submitDownload(overrideName: String? = null, overwriteId: String? = null) {
        val chosenName = (overrideName ?: fileName).trim().ifBlank { "download.bin" }
        DownloadSettings.rememberFolder(destinationDir)
        val finalSpec = DownloadRequestSpec(
            url = spec.url,
            suggestedFileName = chosenName,
            destinationDir = destinationDir,
            mimeType = probeResult?.mimeType ?: spec.mimeType,
            wifiOnly = settings.wifiOnly,
            headers = spec.headers,
            startImmediately = true,
        )
        if (overwriteId != null) {
            DownloadManager.enqueueOverwrite(overwriteId, finalSpec)
            Toast.makeText(context, "Downloading $chosenName…", Toast.LENGTH_SHORT).show()
            onFinished()
            return
        }
        val dup = DownloadManager.findExistingConflict(spec.url, chosenName, destinationDir)
        if (dup != null && overrideName == null) {
            conflictItem = dup
            return
        }
        DownloadManager.enqueue(finalSpec)
        Toast.makeText(context, "Downloading $chosenName…", Toast.LENGTH_SHORT).show()
        onFinished()
    }

    CronosBottomSheet(
        onDismissRequest = onDismiss,
        glow = CronosCyan,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val totalBytes = probeResult?.totalBytes?.takeIf { it > 0L }
            val safetyHeadroom = 32L * 1024L * 1024L
            val tightThreshold = 512L * 1024L * 1024L
            val wontFit = totalBytes != null && freeBytes != null && freeBytes!! < (totalBytes + safetyHeadroom)
            val tightFit = totalBytes != null && freeBytes != null && !wontFit &&
                freeBytes!! < (totalBytes + safetyHeadroom + tightThreshold)
            val fitsCleanly = totalBytes != null && freeBytes != null && !wontFit && !tightFit

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Download File",
                    style = MaterialTheme.typography.titleLarge,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                )
                when {
                    wontFit -> StatusPill("Won't fit", Danger)
                    tightFit -> StatusPill("Tight fit", Warning)
                    fitsCleanly -> StatusPill("Fits", Success)
                }
            }

            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                glow = if (wontFit) Danger else CronosBlue,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background((if (wontFit) Danger else CronosBlue).copy(alpha = 0.18f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (probing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                color = CronosCyan,
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Icon(
                                Icons.Rounded.Download,
                                contentDescription = null,
                                tint = if (wontFit) Danger else CronosCyan,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = fileName.ifBlank { "Resolving name…" },
                            style = MaterialTheme.typography.titleSmall,
                            color = TextPrimary,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val typeLabel = resolveFileTypeLabel(fileName, probeResult?.mimeType ?: spec.mimeType)
                        val sizeText = totalBytes?.let(::formatBytes)
                            ?: if (probing) "Checking size…" else "Unknown size"
                        val freeText = freeBytes?.let { " · Free ${formatBytes(it)}" }.orEmpty()
                        Text(
                            text = "$typeLabel · $sizeText$freeText",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (totalBytes != null && freeBytes != null) {
                            val storageDetail = if (wontFit) {
                                val shortBy = (totalBytes + safetyHeadroom - freeBytes!!).coerceAtLeast(1L)
                                "Not enough space — need ${formatBytes(shortBy)} more"
                            } else {
                                val leftAfter = (freeBytes!! - totalBytes).coerceAtLeast(0L)
                                "${formatBytes(leftAfter)} free after download"
                            }
                            Text(
                                text = storageDetail,
                                style = MaterialTheme.typography.labelSmall,
                                color = when {
                                    wontFit -> Danger
                                    tightFit -> Warning
                                    else -> Success
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            OutlinedTextField(
                value = fileName,
                onValueChange = {
                    fileName = it
                    userEditedName = true
                },
                label = { Text("File name") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Folder, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text("Save into", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                            Text(
                                text = SafStorage.locationLabel(context, destinationDir),
                                style = MaterialTheme.typography.bodySmall,
                                color = TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    SecondaryButton(
                        text = "Change",
                        onClick = { folderPicker.launch(null) },
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SecondaryButton(
                    text = "Cancel",
                    modifier = Modifier.weight(0.9f),
                    onClick = onDismiss,
                )
                if (wontFit) {
                    SecondaryButton(
                        text = "Not enough space",
                        modifier = Modifier.weight(1.1f),
                        onClick = {
                            Toast.makeText(
                                context,
                                "Free up space or choose another folder",
                                Toast.LENGTH_SHORT,
                            ).show()
                        },
                    )
                } else {
                    PrimaryButton(
                        text = "Download",
                        modifier = Modifier.weight(1.1f),
                        onClick = { submitDownload() },
                    )
                }
            }
        }
    }

    val existing = conflictItem
    if (existing != null) {
        DuplicateDownloadSheet(
            existing = existing,
            onDismiss = { conflictItem = null },
            onConfirm = { choice ->
                conflictItem = null
                when (choice) {
                    DuplicateResolution.DO_NOTHING -> onDismiss()
                    DuplicateResolution.NUMBERED_DUPLICATE -> {
                        val numbered = DownloadManager.nextNumberedFileName(fileName.ifBlank { existing.fileName }, destinationDir)
                        submitDownload(overrideName = numbered)
                    }
                    DuplicateResolution.RENAME_AND_DOWNLOAD -> {
                        fileName = DownloadManager.nextNumberedFileName(fileName.ifBlank { existing.fileName }, destinationDir)
                        userEditedName = true
                    }
                    DuplicateResolution.OVERWRITE_EXISTING -> {
                        submitDownload(overwriteId = existing.id)
                    }
                    DuplicateResolution.OPEN_EXISTING -> {
                        openDownloadItem(context, existing)
                        onDismiss()
                    }
                }
            },
        )
    }
}

@Composable
internal fun DuplicateDownloadSheet(
    existing: DownloadItem,
    onDismiss: () -> Unit,
    onConfirm: (DuplicateResolution) -> Unit,
) {
    var selected by remember { mutableStateOf(DuplicateResolution.NUMBERED_DUPLICATE) }
    val canOpen = existing.status == DownloadStatus.COMPLETED && !existing.outputPath.isNullOrBlank()
    val options = buildList {
        add(DuplicateResolution.DO_NOTHING to "Do nothing")
        add(DuplicateResolution.NUMBERED_DUPLICATE to "Add duplicate with numbered file name")
        add(DuplicateResolution.RENAME_AND_DOWNLOAD to "Rename file and download")
        add(DuplicateResolution.OVERWRITE_EXISTING to "Overwrite existing file and remove old link")
        if (canOpen) {
            add(DuplicateResolution.OPEN_EXISTING to "Open existing file")
        }
    }

    CronosBottomSheet(
        onDismissRequest = onDismiss,
        glow = Warning,
    ) {
        Text(
            text = "Download already exists",
            style = MaterialTheme.typography.titleLarge,
            color = TextPrimary,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = existing.fileName,
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(10.dp))
        options.forEach { (choice, label) ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .bounceClick { selected = choice }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = selected == choice, onClick = { selected = choice })
                Spacer(Modifier.width(6.dp))
                Text(label, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SecondaryButton(text = "Cancel", modifier = Modifier.weight(1f), onClick = onDismiss)
            PrimaryButton(text = "OK", modifier = Modifier.weight(1f), onClick = { onConfirm(selected) })
        }
    }
}

internal fun openDownloadItem(context: android.content.Context, item: DownloadItem) {
    val out = item.outputPath ?: return
    if (item.isSafDestination) {
        val intent = SafStorage.viewIntent(context, Uri.parse(out), item.mimeType) ?: return
        runCatching { context.startActivity(intent) }
    } else {
        FileOpener.open(context, out)
    }
}

internal fun resolveFileTypeLabel(fileName: String, mimeType: String?): String {
    val cleanName = fileName.trim()
    val lower = cleanName.lowercase()
    when {
        lower.endsWith(".tar.gz") -> return "TAR.GZ"
        lower.endsWith(".tar.xz") -> return "TAR.XZ"
        lower.endsWith(".tar.bz2") -> return "TAR.BZ2"
        lower.endsWith(".tar.zst") -> return "TAR.ZST"
    }
    val dot = cleanName.lastIndexOf('.')
    if (dot in 1 until cleanName.length - 1) {
        val ext = cleanName.substring(dot + 1).trim()
        if (ext.length in 1..6 && ext.all { it.isLetterOrDigit() }) {
            return ext.uppercase()
        }
    }
    val cleanMime = mimeType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
    return when {
        cleanMime == "application/vnd.android.package-archive" -> "APK"
        cleanMime.contains("rar") -> "RAR"
        cleanMime.contains("7z") -> "7Z"
        cleanMime.contains("zip") -> "ZIP"
        cleanMime.contains("pdf") -> "PDF"
        cleanMime.startsWith("video/") -> cleanMime.substringAfter('/').uppercase().take(6)
        cleanMime.startsWith("audio/") -> cleanMime.substringAfter('/').uppercase().take(6)
        cleanMime.startsWith("image/") -> cleanMime.substringAfter('/').uppercase().take(6)
        else -> "FILE"
    }
}
