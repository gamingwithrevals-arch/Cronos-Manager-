package com.cronosmanager.app.download

import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.net.Uri
import android.os.Bundle
import android.os.StatFs
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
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
import com.cronosmanager.app.ui.components.glassHairlineColor
import com.cronosmanager.app.ui.components.glassTrackColor
import com.cronosmanager.app.ui.theme.CronosBlue
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.CronosManagerTheme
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
 * Floating translucent hardware-blurred download confirmation popup for external browser
 * ACTION_VIEW / ACTION_SEND handoffs — matches QuickExtractActivity's smoked-glass blur
 * (AOSP Cross-Window Blur + Samsung One UI SemBlurInfo) without opening full Cronos Manager.
 *
 * Treats all incoming intent metadata as untrusted; never logs cookies or auth headers.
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

    private fun parseIncomingIntent(intent: Intent?): DownloadRequestSpec? {
        if (intent == null) return null
        val url: String? = when (intent.action) {
            Intent.ACTION_VIEW -> intent.dataString?.takeIf(DownloadFilenameResolver::isValidHttpUrl)
            Intent.ACTION_SEND -> {
                val shared = intent.getStringExtra(Intent.EXTRA_TEXT)
                DownloadFilenameResolver.extractValidUrlFromText(shared)
            }
            else -> null
        }
        if (url == null) return null

        val rawName = intent.getStringExtra("extra_filename")
            ?: intent.getStringExtra("filename")
            ?: intent.getStringExtra("android.intent.extra.TITLE")
        val safeName = rawName?.let(DownloadFilenameResolver::sanitize)?.takeIf { it.isNotBlank() }

        val headers = linkedMapOf<String, String>()
        intent.getStringExtra("User-Agent")?.takeIf { it.isNotBlank() }?.let { headers["User-Agent"] = it }
        intent.getStringExtra("Referer")?.takeIf { it.isNotBlank() }?.let { headers["Referer"] = it }
        intent.getStringExtra("Cookie")?.takeIf { it.isNotBlank() }?.let { headers["Cookie"] = it }

        return DownloadRequestSpec(
            url = url,
            suggestedFileName = safeName ?: DownloadFilenameResolver.resolve(url = url, mimeType = intent.type),
            mimeType = intent.type?.takeIf { it != "text/plain" },
            headers = headers,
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
    var fileName by remember(spec) { mutableStateOf(spec.suggestedFileName.orEmpty()) }
    var userEditedName by remember(spec) { mutableStateOf(false) }
    var destinationDir by remember(spec) { mutableStateOf(spec.destinationDir ?: DownloadManager.defaultDownloadDir()) }
    var connections by remember(spec) { mutableIntStateOf(spec.maxConnections.coerceIn(1, 16)) }
    var wifiOnly by remember(spec) { mutableStateOf(spec.wifiOnly) }
    var probing by remember(spec) { mutableStateOf(true) }
    var probeResult by remember(spec) { mutableStateOf<ProbeResult?>(null) }
    var freeBytes by remember(destinationDir) { mutableStateOf<Long?>(null) }
    var conflictItem by remember { mutableStateOf<DownloadItem?>(null) }
    var pendingStartImmediately by remember { mutableStateOf(true) }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching { context.contentResolver.takePersistableUriPermission(uri, flags) }
            destinationDir = uri.toString()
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

    fun submitDownload(startImmediately: Boolean, overrideName: String? = null, overwriteId: String? = null) {
        val chosenName = (overrideName ?: fileName).trim().ifBlank { "download.bin" }
        val finalSpec = DownloadRequestSpec(
            url = spec.url,
            suggestedFileName = chosenName,
            destinationDir = destinationDir,
            mimeType = probeResult?.mimeType ?: spec.mimeType,
            maxConnections = connections,
            wifiOnly = wifiOnly,
            headers = spec.headers,
            startImmediately = startImmediately,
        )
        if (overwriteId != null) {
            DownloadManager.enqueueOverwrite(overwriteId, finalSpec)
            onFinished()
            return
        }
        val dup = DownloadManager.findExistingConflict(spec.url, chosenName, destinationDir)
        if (dup != null && overrideName == null) {
            pendingStartImmediately = startImmediately
            conflictItem = dup
            return
        }
        DownloadManager.enqueue(finalSpec)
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Download File",
                    style = MaterialTheme.typography.titleLarge,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                )
                val resumeLabel = when {
                    probing -> "Checking…"
                    probeResult?.supportsRange == true -> "Resume: Yes"
                    else -> "Resume: No"
                }
                val resumeColor = when {
                    probing -> CronosCyan
                    probeResult?.supportsRange == true -> Success
                    else -> Warning
                }
                StatusPill(text = resumeLabel, color = resumeColor)
            }

            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(CronosBlue.copy(alpha = 0.18f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (probing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                color = CronosCyan,
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Icon(Icons.Rounded.Download, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(22.dp))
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
                        val sizeText = probeResult?.totalBytes?.takeIf { it > 0L }?.let(::formatBytes) ?: "Unknown size"
                        val freeText = freeBytes?.let { " · Free ${formatBytes(it)}" }.orEmpty()
                        Text(
                            text = "$sizeText$freeText",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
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
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Segments: ${connections}x", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(1, 4, 8, 16).forEach { count ->
                        val active = connections == count
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (active) CronosBlue.copy(alpha = 0.25f) else glassTrackColor(0.08f))
                                .border(0.8.dp, if (active) CronosCyan else glassHairlineColor(0.10f), RoundedCornerShape(10.dp))
                                .bounceClick { connections = count }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Text("${count}x", style = MaterialTheme.typography.labelMedium, color = if (active) TextPrimary else TextSecondary)
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Wi-Fi only", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                Switch(checked = wifiOnly, onCheckedChange = { wifiOnly = it })
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SecondaryButton(
                    text = "Add",
                    modifier = Modifier.weight(0.85f),
                    onClick = { submitDownload(startImmediately = false) },
                )
                SecondaryButton(
                    text = "Cancel",
                    modifier = Modifier.weight(0.85f),
                    onClick = onDismiss,
                )
                PrimaryButton(
                    text = "Start",
                    modifier = Modifier.weight(1.1f),
                    onClick = { submitDownload(startImmediately = true) },
                )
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
                        submitDownload(startImmediately = pendingStartImmediately, overrideName = numbered)
                    }
                    DuplicateResolution.RENAME_AND_DOWNLOAD -> {
                        val numbered = DownloadManager.nextNumberedFileName(fileName.ifBlank { existing.fileName }, destinationDir)
                        fileName = numbered
                        userEditedName = true
                    }
                    DuplicateResolution.OVERWRITE_EXISTING -> {
                        submitDownload(startImmediately = pendingStartImmediately, overwriteId = existing.id)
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
