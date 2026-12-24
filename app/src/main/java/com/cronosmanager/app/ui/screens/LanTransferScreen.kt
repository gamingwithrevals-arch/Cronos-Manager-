package com.cronosmanager.app.ui.screens

import com.cronosmanager.app.lan.LanTransferManager
import android.Manifest
import android.content.ClipData
import android.content.pm.PackageManager
import android.content.ClipboardManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.cronosmanager.app.data.FileClipboard
import com.cronosmanager.app.lan.FtpRemote
import com.cronosmanager.app.lan.LanProgress
import com.cronosmanager.app.lan.LanServerService
import com.cronosmanager.app.lan.LanShare
import com.cronosmanager.app.lan.RemoteEntry
import com.cronosmanager.app.lan.remoteParent
import com.cronosmanager.app.ui.components.FastScrollbar
import com.cronosmanager.app.ui.components.GlassCard
import com.cronosmanager.app.ui.components.MotionPrefs
import com.cronosmanager.app.ui.components.GlassChip
import com.cronosmanager.app.ui.components.PrimaryButton
import com.cronosmanager.app.ui.components.ScreenHeader
import com.cronosmanager.app.ui.components.SecondaryButton
import com.cronosmanager.app.ui.components.StatusPill
import com.cronosmanager.app.ui.components.bounceClick
import com.cronosmanager.app.ui.components.cronosDockEnter
import com.cronosmanager.app.ui.components.cronosDockExit
import com.cronosmanager.app.ui.components.cronosOverlayEnter
import com.cronosmanager.app.ui.components.cronosOverlayExit
import com.cronosmanager.app.ui.components.onAccentColor
import com.cronosmanager.app.ui.theme.CronosBlue
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.Danger
import com.cronosmanager.app.ui.theme.GlassWhite
import com.cronosmanager.app.ui.theme.Success
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary
import com.cronosmanager.app.ui.theme.Warning
import com.cronosmanager.app.util.formatBytes
import com.cronosmanager.app.util.hasStorageAccess
import com.cronosmanager.app.util.requestAllFilesAccess
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class LanTab { Share, Connect }

private const val LAN_PREFS = "cronoszip.lan"
private const val KEY_LAST_HOST = "last_host"
private const val KEY_LAST_PORT = "last_port"
private const val KEY_REQUIRE_PIN = "require_session_pin"
private const val KEY_READ_ONLY = "share_read_only"

private fun closeRemoteAsync(open: FtpRemote) {
    CoroutineScope(Dispatchers.IO).launch { runCatching { open.close() } }
}

@Composable
fun LanTransferScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val status by LanShare.status.collectAsState()
    val prefs = remember(context) { context.getSharedPreferences(LAN_PREFS, Context.MODE_PRIVATE) }

    val lifecycleOwner = LocalLifecycleOwner.current
    var storageOk by remember { mutableStateOf(hasStorageAccess(context)) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) storageOk = hasStorageAccess(context)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var tab by remember { mutableStateOf(LanTab.Share) }
    var showScanner by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    var noteIsError by remember { mutableStateOf(false) }
    var copiedAddress by remember { mutableStateOf<String?>(null) }
    val bgTransfer by LanTransferManager.state.collectAsState()
    val liveProgress = bgTransfer.progress
    val isTransferBusy = busy || bgTransfer.active

    var host by remember { mutableStateOf(prefs.getString(KEY_LAST_HOST, "").orEmpty()) }
    var portText by remember {
        mutableStateOf(prefs.getString(KEY_LAST_PORT, LanShare.DEFAULT_PORT.toString()).orEmpty())
    }
    var connectPassword by remember { mutableStateOf("") }
    var requireSessionPin by remember { mutableStateOf(prefs.getBoolean(KEY_REQUIRE_PIN, true)) }
    var shareReadOnly by remember { mutableStateOf(prefs.getBoolean(KEY_READ_ONLY, false)) }

    var remote by remember { mutableStateOf<FtpRemote?>(null) }
    var remotePath by remember { mutableStateOf("/") }
    var entries by remember { mutableStateOf<List<RemoteEntry>>(emptyList()) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    val remoteListState = rememberLazyListState()

    DisposableEffect(isTransferBusy) {
        view.keepScreenOn = isTransferBusy
        onDispose { view.keepScreenOn = false }
    }

    LaunchedEffect(bgTransfer.completedTick) {
        val msg = bgTransfer.lastMessage
        if (!msg.isNullOrBlank()) {
            note = msg
            noteIsError = bgTransfer.lastError
            LanTransferManager.clearMessage()
            if (remote != null && !busy) {
                runCatching {
                    val open = remote ?: return@runCatching
                    val list = withContext(Dispatchers.IO) { open.list(remotePath) }
                    entries = list
                    selected = emptySet()
                }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            remote?.let { closeRemoteAsync(it) }
        }
    }

    LaunchedEffect(remotePath) {
        remoteListState.scrollToItem(0)
    }

    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    fun postNote(message: String, error: Boolean = false) {
        mainHandler.post {
            note = message
            noteIsError = error
        }
    }

    fun runTask(work: suspend () -> Unit) {
        busy = true
        note = null
        noteIsError = false
        scope.launch {
            try {
                work()
            } catch (e: Exception) {
                note = e.message ?: "Something went wrong."
                noteIsError = true
            } finally {
                busy = false
            }
        }
    }

    suspend fun loadFolder(path: String) {
        val open = remote ?: return
        val list = withContext(Dispatchers.IO) { open.list(path) }
        remotePath = path
        entries = list
        selected = emptySet()
    }

    BackHandler(enabled = tab == LanTab.Connect && remote != null && (selected.isNotEmpty() || remotePath != "/")) {
        when {
            selected.isNotEmpty() -> selected = emptySet()
            !busy && remotePath != "/" -> runTask { loadFolder(remoteParent(remotePath)) }
        }
    }

    fun connectNow(
        targetHost: String = host,
        targetPort: String = portText,
        targetPassword: String = connectPassword,
    ) = runTask {
        val cleanHost = targetHost.trim().removePrefix("ftp://").substringAfterLast("@").substringBefore(":")
        val port = targetPort.trim().toIntOrNull() ?: throw IOException("Port must be a number.")
        val cleanPass = targetPassword.trim()
        host = cleanHost
        portText = port.toString()
        connectPassword = cleanPass
        val connected = withContext(Dispatchers.IO) {
            FtpRemote(cleanHost, port, cleanPass).also { it.connect() }
        }
        prefs.edit().putString(KEY_LAST_HOST, cleanHost).putString(KEY_LAST_PORT, port.toString()).apply()
        remote?.let { closeRemoteAsync(it) }
        remote = connected
        val start = withContext(Dispatchers.IO) { connected.currentDirectory() }
        loadFolder(start)
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            showScanner = true
        } else {
            postNote("Camera permission is needed to scan QR codes.", error = true)
        }
    }

    fun openQrScanner() {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA,
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            showScanner = true
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    fun disconnect() {
        remote?.let { closeRemoteAsync(it) }
        remote = null
        entries = emptyList()
        selected = emptySet()
        note = null
    }

    fun toggle(entry: RemoteEntry) {
        selected = if (entry.path in selected) selected - entry.path else selected + entry.path
    }

    fun openEntry(entry: RemoteEntry) {
        if (entry.directory) runTask { loadFolder(entry.path) } else toggle(entry)
    }

    fun copyToPhone(move: Boolean) {
        if (remote == null) return
        val chosen = entries.filter { it.path in selected }
        if (chosen.isEmpty()) {
            postNote("Select one or more items first.", error = true)
            return
        }
        val targetPort = portText.trim().toIntOrNull() ?: LanShare.DEFAULT_PORT
        val started = LanTransferManager.startReceive(
            context = context,
            host = host,
            port = targetPort,
            password = connectPassword,
            entries = chosen,
            move = move,
        )
        if (started) {
            selected = emptySet()
            note = null
            noteIsError = false
        } else {
            postNote("A LAN transfer is already running.", error = true)
        }
    }

    fun pasteHere() {
        if (remote == null) return
        val source = FileClipboard.path
        if (source == null) {
            postNote("Copy or cut a file in Files first, then tap Send copied item here.", error = true)
            return
        }
        val cut = FileClipboard.cut
        val localFile = File(source)
        val folder = remotePath
        val targetPort = portText.trim().toIntOrNull() ?: LanShare.DEFAULT_PORT
        val started = LanTransferManager.startSend(
            context = context,
            host = host,
            port = targetPort,
            password = connectPassword,
            localFile = localFile,
            remoteDir = folder,
            move = cut,
            onCompleteSuccess = { if (cut) FileClipboard.clear() },
        )
        if (started) {
            note = null
            noteIsError = false
        } else {
            postNote("A LAN transfer is already running.", error = true)
        }
    }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
    Column(
        modifier = Modifier
            .widthIn(max = 720.dp)
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenHeader(
            title = "Quick Share (LAN)",
            subtitle = "High-speed Wi-Fi & hotspot file transfer",
            onBack = onBack,
        )

        if (!storageOk) {
            GlassCard(modifier = Modifier.fillMaxWidth(), glow = Danger, contentPadding = PaddingValues(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Shield, null, tint = Danger, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = "All files access is off. Turn it on so other devices can see your files.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextPrimary,
                    )
                }
                Spacer(Modifier.height(12.dp))
                PrimaryButton(
                    text = "Allow all files access",
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { requestAllFilesAccess(context) },
                )
            }
        }

        val tabSlide by animateFloatAsState(
            targetValue = if (tab == LanTab.Connect) 1f else 0f,
            animationSpec = if (MotionPrefs.enabled) spring(dampingRatio = 0.76f, stiffness = 440f) else tween(0),
            label = "lanTabSlide",
        )
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(50))
                .background(GlassWhite.copy(alpha = 0.06f))
                .border(0.8.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(50))
                .padding(4.dp),
        ) {
            val halfWidth = maxWidth / 2
            val halfPx = with(LocalDensity.current) { halfWidth.toPx() }
            Box(
                modifier = Modifier
                    .width(halfWidth)
                    .height(40.dp)
                    .graphicsLayer { translationX = tabSlide * halfPx }
                    .clip(RoundedCornerShape(50))
                    .background(Brush.horizontalGradient(listOf(CronosBlue, CronosCyan))),
            )
            Row(Modifier.fillMaxWidth()) {
                ModePill(
                    label = "Share this device",
                    selected = tab == LanTab.Share,
                    modifier = Modifier.weight(1f),
                    onClick = { tab = LanTab.Share },
                )
                ModePill(
                    label = "Connect to device",
                    selected = tab == LanTab.Connect,
                    modifier = Modifier.weight(1f),
                    onClick = { tab = LanTab.Connect },
                )
            }
        }

        var lastProgress by remember { mutableStateOf<LanProgress?>(null) }
        if (liveProgress != null) lastProgress = liveProgress
        AnimatedVisibility(
            visible = liveProgress != null,
            enter = cronosDockEnter(),
            exit = cronosDockExit(),
        ) {
            lastProgress?.let { p ->
                LanProgressCard(progress = p, onCancel = { LanTransferManager.cancel() })
            }
        }

        note?.let { msg ->
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                glow = if (noteIsError) Danger else Success,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            ) {
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (noteIsError) Danger else CronosCyan,
                )
            }
        }

        if (tab == LanTab.Connect && remote != null) {
            GlassCard(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                glow = CronosCyan,
                contentPadding = PaddingValues(14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(Success),
                    )
                    Spacer(Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = host,
                            style = MaterialTheme.typography.titleSmall,
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = remotePath,
                            style = MaterialTheme.typography.labelSmall,
                            color = CronosCyan,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    GlassChip("Disconnect", onClick = { disconnect() })
                }

                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassChip(
                        text = "Up",
                        selected = remotePath != "/",
                        onClick = { if (!busy && remotePath != "/") runTask { loadFolder(remoteParent(remotePath)) } },
                    )
                    GlassChip(
                        text = "Refresh",
                        onClick = { if (!busy) runTask { loadFolder(remotePath) } },
                    )
                    if (entries.isNotEmpty()) {
                        GlassChip(
                            text = if (selected.size == entries.size) "Clear" else "Select all",
                            selected = selected.isNotEmpty(),
                            onClick = {
                                selected = if (selected.size == entries.size) emptySet()
                                else entries.map { it.path }.toSet()
                            },
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    if (entries.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                text = "This folder is empty.",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary,
                            )
                        }
                    } else {
                        LazyColumn(
                            state = remoteListState,
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            items(entries, key = { it.path }) { entry ->
                                RemoteEntryRow(
                                    entry = entry,
                                    selected = entry.path in selected,
                                    onToggle = { toggle(entry) },
                                    onOpen = { openEntry(entry) },
                                )
                            }
                        }
                        FastScrollbar(
                            listState = remoteListState,
                            totalItems = entries.size,
                            modifier = Modifier.align(Alignment.CenterEnd),
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    PrimaryButton(
                        text = if (selected.isEmpty()) "Receive" else "Receive (${selected.size})",
                        modifier = Modifier.weight(1f),
                        enabled = !isTransferBusy && selected.isNotEmpty(),
                        icon = Icons.Rounded.Download,
                        onClick = { copyToPhone(move = false) },
                    )
                    SecondaryButton(
                        text = "Move here",
                        modifier = Modifier.weight(1f),
                        enabled = !isTransferBusy && selected.isNotEmpty(),
                        onClick = { copyToPhone(move = true) },
                    )
                }
                if (FileClipboard.path != null) {
                    Spacer(Modifier.height(10.dp))
                    PrimaryButton(
                        text = "Send copied item here",
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !busy,
                        icon = Icons.Rounded.Upload,
                        onClick = { pasteHere() },
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (tab == LanTab.Share) {
                    GlassCard(
                        modifier = Modifier.fillMaxWidth(),
                        glow = if (status.running) CronosCyan else CronosBlue,
                        contentPadding = PaddingValues(20.dp),
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            ShareRadarOrb(active = status.running)
                            Spacer(Modifier.height(14.dp))
                            Text(
                                text = if (status.running) "Visible on local network" else "Ready to share",
                                style = MaterialTheme.typography.titleLarge,
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = if (status.running) {
                                    if (!status.password.isNullOrEmpty()) {
                                        "Scan the QR code from another Cronos phone, or connect with the IP and session PIN."
                                    } else {
                                        "Scan the QR code or connect via IP. Anonymous open mode is active."
                                    }
                                } else {
                                    "Join the same 5GHz Wi-Fi or hotspot, then tap Start to share at full speed."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary,
                            )
                            if (status.running) {
                                Spacer(Modifier.height(10.dp))
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    StatusPill(
                                        text = if (!status.password.isNullOrEmpty()) "PIN protected" else "Open access",
                                        color = if (!status.password.isNullOrEmpty()) Success else Danger,
                                    )
                                    StatusPill(
                                        text = if (status.readOnly) "Read-only" else "Read & write",
                                        color = if (status.readOnly) CronosCyan else Warning,
                                    )
                                }
                            }
                        }

                        if (status.running) {
                            Spacer(Modifier.height(14.dp))
                            val activePin = status.password
                            val warnColor = if (activePin.isNullOrEmpty() && !status.readOnly) Danger else Warning
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(warnColor.copy(alpha = 0.12f))
                                    .border(0.8.dp, warnColor.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Warning,
                                    contentDescription = null,
                                    tint = warnColor,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = buildString {
                                        append("FTP over Wi-Fi is unencrypted. ")
                                        append(if (status.readOnly) "Downloads only (writes blocked)." else "Paired devices can upload or delete files.")
                                        append(" Stop sharing on public Wi-Fi.")
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextPrimary,
                                )
                            }

                            if (!activePin.isNullOrEmpty()) {
                                Spacer(Modifier.height(10.dp))
                                val pinCopied = copiedAddress == activePin
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(CronosBlue.copy(alpha = 0.14f))
                                        .border(1.dp, CronosCyan.copy(alpha = 0.40f), RoundedCornerShape(14.dp))
                                        .bounceClick(pressedScale = 0.97f) {
                                            copyToClipboard(context, activePin)
                                            copiedAddress = activePin
                                            postNote("Copied session PIN")
                                        }
                                        .padding(horizontal = 14.dp, vertical = 11.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Rounded.Lock, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            text = "SESSION PIN (USER: cronos)",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = TextSecondary,
                                        )
                                        Text(
                                            text = activePin,
                                            style = MaterialTheme.typography.titleLarge,
                                            color = TextPrimary,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                    Icon(
                                        imageVector = if (pinCopied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                                        contentDescription = "Copy PIN",
                                        tint = if (pinCopied) Success else TextPrimary,
                                        modifier = Modifier.size(19.dp),
                                    )
                                }
                            }

                            Spacer(Modifier.height(14.dp))
                            if (status.addresses.isEmpty()) {
                                Text(
                                    text = "No Wi-Fi or hotspot IP found. Turn on Wi-Fi or Mobile Hotspot.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Danger,
                                )
                            } else {
                                LanQrShareSection(
                                    addresses = status.addresses,
                                    port = status.port,
                                    password = activePin,
                                )
                                Spacer(Modifier.height(12.dp))
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    status.addresses.forEach { ip ->
                                        val url = "ftp://$ip:${status.port}"
                                        val isCopied = copiedAddress == url
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(14.dp))
                                                .background(GlassWhite.copy(alpha = 0.08f))
                                                .border(1.dp, CronosCyan.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                                                .bounceClick(pressedScale = 0.97f) {
                                                    copyToClipboard(context, url)
                                                    copiedAddress = url
                                                    postNote("Copied $url")
                                                }
                                                .padding(horizontal = 14.dp, vertical = 12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Column(Modifier.weight(1f)) {
                                                Text(
                                                    text = "$ip:${status.port}",
                                                    style = MaterialTheme.typography.titleMedium,
                                                    color = TextPrimary,
                                                    fontWeight = FontWeight.Bold,
                                                )
                                                Text(
                                                    text = url,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = CronosCyan,
                                                )
                                            }
                                            Icon(
                                                imageVector = if (isCopied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                                                contentDescription = "Copy address",
                                                tint = if (isCopied) Success else TextPrimary,
                                                modifier = Modifier.size(19.dp),
                                            )
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(16.dp))
                            SecondaryButton(
                                text = "Stop sharing",
                                modifier = Modifier.fillMaxWidth(),
                                onClick = { LanServerService.stop(context) },
                            )
                        } else {
                            Spacer(Modifier.height(14.dp))
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(GlassWhite.copy(alpha = 0.05f))
                                    .border(0.8.dp, GlassWhite.copy(alpha = 0.10f), RoundedCornerShape(16.dp))
                                    .padding(horizontal = 14.dp, vertical = 6.dp),
                            ) {
                                LanShareToggleRow(
                                    title = "Require session PIN",
                                    subtitle = "Generates a fresh 6-digit PIN per session (auto-filled by QR)",
                                    checked = requireSessionPin,
                                    onCheckedChange = {
                                        requireSessionPin = it
                                        prefs.edit().putBoolean(KEY_REQUIRE_PIN, it).apply()
                                    },
                                )
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .height(0.6.dp)
                                        .background(GlassWhite.copy(alpha = 0.09f)),
                                )
                                LanShareToggleRow(
                                    title = "Read-only mode",
                                    subtitle = "Allow downloads only — block uploads, renames, and deletes",
                                    checked = shareReadOnly,
                                    onCheckedChange = {
                                        shareReadOnly = it
                                        prefs.edit().putBoolean(KEY_READ_ONLY, it).apply()
                                    },
                                )
                            }
                            Spacer(Modifier.height(16.dp))
                            PrimaryButton(
                                text = "Start Quick Share",
                                modifier = Modifier.fillMaxWidth(),
                                enabled = storageOk,
                                onClick = {
                                    LanServerService.start(
                                        context = context,
                                        requirePassword = requireSessionPin,
                                        readOnly = shareReadOnly,
                                    )
                                },
                            )
                        }

                        status.error?.let { err ->
                            Spacer(Modifier.height(10.dp))
                            Text(text = err, style = MaterialTheme.typography.bodySmall, color = Danger)
                        }
                    }
                } else {
                    GlassCard(modifier = Modifier.fillMaxWidth(), glow = CronosCyan, contentPadding = PaddingValues(18.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(42.dp)
                                    .clip(RoundedCornerShape(13.dp))
                                    .background(CronosCyan.copy(alpha = 0.16f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Rounded.QrCodeScanner, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(22.dp))
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = "Instant QR Connect",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = TextPrimary,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    text = "Scan the QR shown on the sender phone to pair immediately.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary,
                                )
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        PrimaryButton(
                            text = if (busy) "Connecting…" else "Scan QR to Connect",
                            icon = Icons.Rounded.QrCodeScanner,
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !busy,
                            onClick = { openQrScanner() },
                        )
                    }

                    GlassCard(modifier = Modifier.fillMaxWidth(), glow = CronosBlue, contentPadding = PaddingValues(18.dp)) {
                        Text(
                            text = "Or connect by IP address",
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Enter the IP shown by the device running any standard FTP server.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                        )
                        Spacer(Modifier.height(14.dp))
                        OutlinedTextField(
                            value = host,
                            onValueChange = { host = it },
                            label = { Text("IP address") },
                            placeholder = { Text("192.168.43.1") },
                            singleLine = true,
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        )
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = portText,
                            onValueChange = { portText = it },
                            label = { Text("Port") },
                            singleLine = true,
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        )
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = connectPassword,
                            onValueChange = { connectPassword = it },
                            label = { Text("Session PIN / Password (optional)") },
                            placeholder = { Text("Leave blank if open") },
                            singleLine = true,
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        )
                        Spacer(Modifier.height(16.dp))
                        SecondaryButton(
                            text = if (busy) "Pairing…" else "Connect via IP",
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !busy && host.isNotBlank(),
                            onClick = { connectNow() },
                        )
                    }
                }
            }
        }
    }

    AnimatedVisibility(
        visible = showScanner,
        enter = cronosOverlayEnter(),
        exit = cronosOverlayExit(),
    ) {
        LanQrScannerOverlay(
            onScanned = { payload ->
                showScanner = false
                val parsed = parseLanQrTarget(payload, LanShare.DEFAULT_PORT)
                if (parsed != null) {
                    tab = LanTab.Connect
                    connectNow(parsed.host, parsed.port.toString(), parsed.password.orEmpty())
                } else {
                    postNote("Unrecognized QR code. Scan the QR shown on Cronos Quick Share.", error = true)
                }
            },
            onClose = { showScanner = false },
        )
    }
    }
}

@Composable
private fun ModePill(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val labelColor by animateColorAsState(
        targetValue = if (selected) onAccentColor() else TextSecondary,
        animationSpec = tween(160),
        label = "lanPillLabel",
    )
    Box(
        modifier = modifier
            .height(40.dp)
            .clip(RoundedCornerShape(50))
            .bounceClick(pressedScale = 0.95f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = labelColor,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ShareRadarOrb(active: Boolean) {
    Box(modifier = Modifier.size(112.dp), contentAlignment = Alignment.Center) {
        if (active) {
            RadarPulseRings()
        }
        Box(
            modifier = Modifier
                .size(68.dp)
                .clip(CircleShape)
                .background(
                    if (active) Brush.linearGradient(listOf(CronosBlue, CronosCyan))
                    else Brush.linearGradient(listOf(GlassWhite.copy(alpha = 0.12f), GlassWhite.copy(alpha = 0.06f))),
                )
                .border(0.8.dp, if (active) CronosCyan else Color.White.copy(alpha = 0.12f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Wifi,
                contentDescription = null,
                tint = if (active) Color.White else TextSecondary,
                modifier = Modifier.size(30.dp),
            )
        }
    }
}

@Composable
private fun RadarPulseRings() {
    val transition = rememberInfiniteTransition(label = "radar")
    val pulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "radarPulse",
    )
    Box(
        modifier = Modifier
            .size(104.dp)
            .graphicsLayer {
                val s = 0.65f + (pulse * 0.45f)
                scaleX = s
                scaleY = s
                alpha = (1f - pulse) * 0.55f
            }
            .clip(CircleShape)
            .border(2.dp, CronosCyan, CircleShape),
    )
    val second = (pulse + 0.5f) % 1f
    Box(
        modifier = Modifier
            .size(104.dp)
            .graphicsLayer {
                val s = 0.65f + (second * 0.45f)
                scaleX = s
                scaleY = s
                alpha = (1f - second) * 0.55f
            }
            .clip(CircleShape)
            .border(2.dp, CronosBlue, CircleShape),
    )
}

@Composable
private fun LanProgressCard(progress: LanProgress, onCancel: () -> Unit) {
    val percent = (progress.fraction * 100f).toInt()
    val speedText = if (progress.speedBytesPerSec > 1024.0) "${formatBytes(progress.speedBytesPerSec.toLong())}/s" else "…"
    val etaText = if (progress.etaSeconds > 0L) " · ${formatEta(progress.etaSeconds)} left" else ""

    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        glow = CronosCyan,
        contentPadding = PaddingValues(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = "${progress.title} · $speedText",
                    style = MaterialTheme.typography.titleSmall,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = progress.statusNote ?: progress.currentFile,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (progress.statusNote != null) Warning else TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = "$percent%",
                style = MaterialTheme.typography.titleSmall,
                color = CronosCyan,
                fontWeight = FontWeight.Bold,
            )
        }
        Spacer(Modifier.height(8.dp))
        LinearProgressIndicator(
            progress = { progress.fraction },
            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)),
            color = CronosCyan,
            trackColor = Color.White.copy(alpha = 0.08f),
        )
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "${formatBytes(progress.doneBytes)} / ${formatBytes(progress.totalBytes)}$etaText",
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "Cancel",
                style = MaterialTheme.typography.labelMedium,
                color = Danger,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.bounceClick(pressedScale = 0.92f, onClick = onCancel).padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun RemoteEntryRow(
    entry: RemoteEntry,
    selected: Boolean,
    onToggle: () -> Unit,
    onOpen: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(13.dp))
            .background(if (selected) CronosBlue.copy(alpha = 0.16f) else Color.Transparent)
            .bounceClick(pressedScale = 0.98f, onClick = onOpen)
            .padding(horizontal = 6.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onToggle, modifier = Modifier.size(30.dp)) {
            Icon(
                imageVector = if (selected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                contentDescription = "Select",
                tint = if (selected) CronosCyan else TextSecondary,
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(Modifier.width(6.dp))
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(10.dp))
                .background((if (entry.directory) CronosBlue else CronosCyan).copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (entry.directory) Icons.Rounded.Folder else Icons.Rounded.Description,
                contentDescription = null,
                tint = if (entry.directory) CronosBlue else CronosCyan,
                modifier = Modifier.size(19.dp),
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.name,
                style = MaterialTheme.typography.bodyMedium,
                color = TextPrimary,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (entry.directory) "Folder" else formatBytes(entry.size),
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
            )
        }
        if (entry.directory) {
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = TextSecondary.copy(alpha = 0.6f),
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

private fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText("Cronos LAN Share", text))
}

private fun formatEta(seconds: Long): String {
    val m = seconds / 60
    val s = seconds % 60
    return if (m > 0) "${m}m ${s}s" else "${s}s"
}

@Composable
private fun LanShareToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .bounceClick(pressedScale = 0.98f) { onCheckedChange(!checked) }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = TextPrimary,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
            )
        }
        Spacer(Modifier.width(10.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
    }
}
