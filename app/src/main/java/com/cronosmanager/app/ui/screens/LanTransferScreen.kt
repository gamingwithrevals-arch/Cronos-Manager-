package com.cronosmanager.app.ui.screens

import com.cronosmanager.app.ui.components.CronosSquishSwitch
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import androidx.activity.compose.BackHandler
import com.cronosmanager.app.ui.components.glassTrackColor
import com.cronosmanager.app.ui.components.glassHairlineColor
import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Environment
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Photo
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.cronosmanager.app.data.FileClipboard
import com.cronosmanager.app.data.InstalledApps
import com.cronosmanager.app.lan.DiscoveredPeer
import com.cronosmanager.app.lan.FtpRemote
import com.cronosmanager.app.lan.LanDiscovery
import com.cronosmanager.app.lan.LanProgress
import com.cronosmanager.app.lan.LanServerActivity
import com.cronosmanager.app.lan.LanServerService
import com.cronosmanager.app.lan.LanShare
import com.cronosmanager.app.lan.LanTransfer
import com.cronosmanager.app.lan.LanTransferManager
import com.cronosmanager.app.lan.LanTransferMode
import com.cronosmanager.app.lan.ReceivedTextMessage
import com.cronosmanager.app.lan.RemoteEntry
import com.cronosmanager.app.lan.ServerTransferSnapshot
import com.cronosmanager.app.lan.remoteParent
import com.cronosmanager.app.ui.components.CronosBottomSheet
import com.cronosmanager.app.ui.components.GlassCard
import com.cronosmanager.app.ui.components.GlassChip
import com.cronosmanager.app.ui.components.MotionPrefs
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
import com.cronosmanager.app.util.formatDuration
import com.cronosmanager.app.util.hasStorageAccess
import com.cronosmanager.app.util.requestAllFilesAccess
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class ShareTab { Send, Receive }
private enum class PickerModal { Images, Videos, Apps, Files, Text }

private data class ShareConfirmCopy(
    val title: String,
    val body: String,
    val stay: String,
    val proceed: String,
    val glow: Color,
)

private sealed interface ShareConfirmAction {
    data class SwitchToReceive(val activeTransfer: Boolean) : ShareConfirmAction
    data class SwitchToSend(val activeTransfer: Boolean, val peerCount: Int) : ShareConfirmAction
    data class StopReceiving(val activeTransfer: Boolean, val peerCount: Int) : ShareConfirmAction
    data object DisconnectActiveTransfer : ShareConfirmAction
    data class LeaveScreen(val activeTransfer: Boolean) : ShareConfirmAction
}

private const val LAN_PREFS = "cronoszip.lan"
private const val KEY_LAST_HOST = "last_host"
private const val KEY_LAST_PORT = "last_port"
private const val KEY_REQUIRE_PIN = "require_session_pin"
private const val KEY_READ_ONLY = "share_read_only"

private val TileShape = RoundedCornerShape(18.dp)

private val lanCleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

private fun closeRemoteAsync(open: FtpRemote) {
    lanCleanupScope.launch { runCatching { open.close() } }
}

@Composable
fun LanTransferScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val status by LanShare.status.collectAsState()
    val serverActivity by LanShare.activity.collectAsState()
    val bgTransfer by LanTransferManager.state.collectAsState()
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

    var tab by remember { mutableStateOf(if (status.running) ShareTab.Receive else ShareTab.Send) }
    var showScanner by remember { mutableStateOf(false) }
    var showManualConnect by remember { mutableStateOf(false) }
    var showRemoteBrowse by remember { mutableStateOf(false) }
    var showDestPicker by remember { mutableStateOf(false) }
    var activePicker by remember { mutableStateOf<PickerModal?>(null) }
    var pinPromptPeer by remember { mutableStateOf<DiscoveredPeer?>(null) }
    var pinPromptValue by remember { mutableStateOf("") }
    var confirmAction by remember { mutableStateOf<ShareConfirmAction?>(null) }

    var busy by remember { mutableStateOf(false) }
    var stagingApps by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    var noteIsError by remember { mutableStateOf(false) }
    var copiedAddress by remember { mutableStateOf<String?>(null) }

    var host by remember { mutableStateOf(prefs.getString(KEY_LAST_HOST, "").orEmpty()) }
    var portText by remember { mutableStateOf(prefs.getString(KEY_LAST_PORT, LanShare.DEFAULT_PORT.toString()).orEmpty()) }
    var connectPassword by remember { mutableStateOf("") }
    var requireSessionPin by remember { mutableStateOf(prefs.getBoolean(KEY_REQUIRE_PIN, true)) }
    var shareReadOnly by remember { mutableStateOf(prefs.getBoolean(KEY_READ_ONLY, false)) }

    var stagedItems by remember { mutableStateOf<List<StagedShareItem>>(emptyList()) }
    val clipFilePath = FileClipboard.path
    var clipPreview by remember(clipFilePath) { mutableStateOf<StagedShareItem?>(null) }
    LaunchedEffect(clipFilePath) {
        clipPreview = if (clipFilePath != null) {
            withContext(Dispatchers.IO) {
                val f = File(clipFilePath)
                if (f.exists()) {
                    val isDir = f.isDirectory
                    StagedShareItem(
                        key = f.absolutePath,
                        displayName = f.name,
                        kind = if (isDir) ShareItemKind.Folder else ShareItemKind.File,
                        sizeBytes = if (isDir) 0L else f.length().coerceAtLeast(0L),
                        localPath = f.absolutePath,
                    )
                } else {
                    null
                }
            }
        } else {
            null
        }
    }

    var remote by remember { mutableStateOf<FtpRemote?>(null) }
    var peerDeviceName by remember { mutableStateOf<String?>(null) }
    var peerReadOnly by remember { mutableStateOf(false) }
    var remotePath by remember { mutableStateOf("/") }
    var remoteEntries by remember { mutableStateOf<List<RemoteEntry>>(emptyList()) }
    var saveDestination by remember { mutableStateOf(LanTransfer.inbox()) }

    var scanEpoch by remember { mutableIntStateOf(0) }
    var nearbyPeers by remember { mutableStateOf<List<DiscoveredPeer>>(emptyList()) }
    LaunchedEffect(tab, scanEpoch) {
        if (tab == ShareTab.Send) {
            LanDiscovery.discoverPeers().collect { peers ->
                nearbyPeers = peers
            }
        }
    }

    val liveProgress = bgTransfer.progress
    val isTransferBusy = busy || stagingApps || bgTransfer.active
    val hasServerTransfer = serverActivity.activeTransfer != null

    DisposableEffect(isTransferBusy, hasServerTransfer) {
        view.keepScreenOn = isTransferBusy || hasServerTransfer
        onDispose { view.keepScreenOn = false }
    }

    LaunchedEffect(bgTransfer.completedTick) {
        val msg = bgTransfer.lastMessage
        if (!msg.isNullOrBlank()) {
            note = msg
            noteIsError = bgTransfer.lastError
            LanTransferManager.clearMessage()
            if (!bgTransfer.lastError) {
                stagedItems = emptyList()
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            remote?.let { closeRemoteAsync(it) }
        }
    }

    // Keep idle paired control channel warm & detect cleanly if peer stops Receive mode
    LaunchedEffect(remote) {
        val open = remote ?: return@LaunchedEffect
        while (true) {
            delay(25_000L)
            if (remote !== open) break
            if (bgTransfer.active || busy) continue
            val ok = withContext(Dispatchers.IO) { open.ping() }
            if (!ok && remote === open) {
                val droppedLabel = peerDeviceName ?: host
                remote = null
                peerDeviceName = null
                peerReadOnly = false
                remoteEntries = emptyList()
                showRemoteBrowse = false
                closeRemoteAsync(open)
                note = "$droppedLabel disconnected."
                noteIsError = true
                break
            }
        }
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
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                note = e.message ?: "Something went wrong."
                noteIsError = true
            } finally {
                busy = false
            }
        }
    }

    suspend fun loadRemoteFolder(path: String) {
        val open = remote ?: return
        val list = withContext(Dispatchers.IO) { open.list(path) }
        remotePath = path
        remoteEntries = list
    }

    fun connectNow(
        targetHost: String = host,
        targetPort: String = portText,
        targetPassword: String = connectPassword,
        knownReadOnly: Boolean = false,
    ) = runTask {
        val cleanHost = targetHost.trim().removePrefix("ftp://").substringAfterLast("@").substringBefore(":")
        val port = targetPort.trim().toIntOrNull() ?: throw IOException("Port must be a number.")
        val cleanPass = targetPassword.trim()
        host = cleanHost
        portText = port.toString()
        connectPassword = cleanPass
        val connected = withContext(Dispatchers.IO) {
            FtpRemote(cleanHost, port, cleanPass, LanShare.friendlyDeviceName()).also { it.connect() }
        }
        prefs.edit().putString(KEY_LAST_HOST, cleanHost).putString(KEY_LAST_PORT, port.toString()).apply()
        remote?.let { closeRemoteAsync(it) }
        remote = connected
        peerDeviceName = connected.peerDeviceName
        peerReadOnly = knownReadOnly || nearbyPeers.firstOrNull { it.host == cleanHost }?.readOnly == true
        val start = withContext(Dispatchers.IO) { connected.currentDirectory() }
        loadRemoteFolder(start)
        postNote("Connected to ${connected.peerDeviceName ?: cleanHost}")
    }

    fun disconnect() {
        remote?.let { closeRemoteAsync(it) }
        remote = null
        peerDeviceName = null
        peerReadOnly = false
        remoteEntries = emptyList()
        showRemoteBrowse = false
        note = null
    }

    fun requestSwitchTab(target: ShareTab) {
        if (tab == target) return
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        if (target == ShareTab.Receive) {
            when {
                bgTransfer.active || stagingApps -> confirmAction = ShareConfirmAction.SwitchToReceive(activeTransfer = true)
                remote != null -> confirmAction = ShareConfirmAction.SwitchToReceive(activeTransfer = false)
                else -> tab = ShareTab.Receive
            }
        } else {
            when {
                hasServerTransfer -> confirmAction = ShareConfirmAction.SwitchToSend(
                    activeTransfer = true,
                    peerCount = serverActivity.connectedPeers,
                )
                status.running -> confirmAction = ShareConfirmAction.SwitchToSend(
                    activeTransfer = false,
                    peerCount = serverActivity.connectedPeers,
                )
                else -> tab = ShareTab.Send
            }
        }
    }

    fun requestStopReceiving() {
        if (hasServerTransfer || serverActivity.connectedPeers > 0) {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            confirmAction = ShareConfirmAction.StopReceiving(
                activeTransfer = hasServerTransfer,
                peerCount = serverActivity.connectedPeers,
            )
        } else {
            LanServerService.stop(context)
        }
    }

    fun requestDisconnect() {
        if (bgTransfer.active || stagingApps) {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            confirmAction = ShareConfirmAction.DisconnectActiveTransfer
        } else {
            disconnect()
        }
    }

    fun requestBack() {
        when {
            showScanner -> showScanner = false
            confirmAction != null -> confirmAction = null
            bgTransfer.active || stagingApps -> {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                confirmAction = ShareConfirmAction.LeaveScreen(activeTransfer = true)
            }
            remote != null -> {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                confirmAction = ShareConfirmAction.LeaveScreen(activeTransfer = false)
            }
            else -> onBack()
        }
    }

    BackHandler(enabled = showScanner || confirmAction != null || remote != null || bgTransfer.active || stagingApps) {
        requestBack()
    }

    fun addStaged(items: List<StagedShareItem>) {
        if (items.isEmpty()) return
        val existingKeys = stagedItems.map { it.key }.toHashSet()
        val fresh = items.filter { it.key !in existingKeys }
        if (fresh.isNotEmpty()) {
            stagedItems = stagedItems + fresh
        }
    }

    fun sendStagedQueue() {
        if (remote == null) {
            postNote("Connect to a nearby phone first.", error = true)
            return
        }
        val items = stagedItems
        if (items.isEmpty()) return
        val targetPort = portText.trim().toIntOrNull() ?: LanShare.DEFAULT_PORT
        stagingApps = true
        scope.launch {
            val prep = withContext(Dispatchers.IO) {
                runCatching {
                    val filesToSend = ArrayList<File>(items.size)
                    val remoteNames = HashMap<String, String>()
                    val cleanupTmp = ArrayList<File>()
                    for (entry in items) {
                        val app = entry.installedApp
                        if (app != null) {
                            if (app.isSplit) {
                                val bundled = InstalledApps.stageSplitBundleForShare(context, app).getOrThrow()
                                filesToSend.add(bundled)
                                remoteNames[bundled.absolutePath] = InstalledApps.shareFileName(app)
                                cleanupTmp.add(bundled)
                            } else {
                                val apkFile = app.sourcePaths.firstOrNull()?.let { File(it) }
                                if (apkFile != null && apkFile.isFile) {
                                    filesToSend.add(apkFile)
                                    remoteNames[apkFile.absolutePath] = InstalledApps.shareFileName(app)
                                }
                            }
                        } else {
                            val local = entry.localPath?.let { File(it) }
                            if (local != null && local.exists()) {
                                filesToSend.add(local)
                            }
                        }
                    }
                    Triple(filesToSend, remoteNames, cleanupTmp)
                }
            }
            stagingApps = false
            prep.onSuccess { (files, names, cleanup) ->
                if (files.isEmpty()) {
                    postNote("Selected items could not be read.", error = true)
                    return@onSuccess
                }
                val started = LanTransferManager.startSendBatch(
                    context = context,
                    host = host,
                    port = targetPort,
                    password = connectPassword,
                    localFiles = files,
                    remoteDir = "/Download/CronosManager",
                    move = false,
                    remoteNames = names,
                    cleanupAfter = cleanup,
                )
                if (!started) {
                    cleanup.forEach { runCatching { it.delete() } }
                    postNote("A transfer is already running.", error = true)
                }
            }.onFailure { err ->
                postNote(err.message ?: "Could not prepare items for sharing.", error = true)
            }
        }
    }

    fun sendQuickText(text: String) {
        val open = remote
        if (open == null) {
            postNote("Connect to a device first to send text.", error = true)
            return
        }
        val targetPort = portText.trim().toIntOrNull() ?: LanShare.DEFAULT_PORT
        runTask {
            val directSent = withContext(Dispatchers.IO) { open.sendText(text) }
            if (directSent) {
                postNote("Sent text to ${peerDeviceName ?: host}")
            } else {
                val tmpDir = File(context.cacheDir, "lan_share_stage").apply { mkdirs() }
                val tmp = File(tmpDir, "SharedText_${System.currentTimeMillis() % 100000}.txt")
                withContext(Dispatchers.IO) { tmp.writeText(text, Charsets.UTF_8) }
                LanTransferManager.startSendBatch(
                    context = context,
                    host = host,
                    port = targetPort,
                    password = connectPassword,
                    localFiles = listOf(tmp),
                    remoteDir = "/Download/CronosManager",
                    move = false,
                    cleanupAfter = listOf(tmp),
                )
            }
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) showScanner = true
        else postNote("Camera permission is needed to scan QR codes.", error = true)
    }

    fun openQrScanner() {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (granted) showScanner = true else cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
    }

    val stagedKeys = remember(stagedItems) { stagedItems.map { it.key }.toSet() }
    val stagedTotalBytes = remember(stagedItems) { stagedItems.sumOf { it.sizeBytes } }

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
                title = "Cronos Share",
                subtitle = "Local device-to-device sharing",
                onBack = { requestBack() },
            )

            if (!storageOk) {
                GlassCard(modifier = Modifier.fillMaxWidth(), glow = Danger, contentPadding = PaddingValues(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Shield, null, tint = Danger, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(10.dp))
                        Text("Allow all files access so Cronos can send and receive files.", style = MaterialTheme.typography.bodySmall, color = TextPrimary)
                    }
                    Spacer(Modifier.height(12.dp))
                    PrimaryButton("Allow all files access", Modifier.fillMaxWidth()) { requestAllFilesAccess(context) }
                }
            }

            val tabSlide by animateFloatAsState(
                targetValue = if (tab == ShareTab.Receive) 1f else 0f,
                animationSpec = if (MotionPrefs.enabled) spring(dampingRatio = 0.76f, stiffness = 440f) else tween(0),
                label = "shareTabSlide",
            )
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(50))
                    .background(GlassWhite.copy(alpha = 0.06f))
                    .border(0.8.dp, glassHairlineColor(0.10f), RoundedCornerShape(50))
                    .padding(4.dp),
            ) {
                val halfW = maxWidth / 2
                val halfPx = with(LocalDensity.current) { halfW.toPx() }
                Box(
                    modifier = Modifier
                        .width(halfW)
                        .height(40.dp)
                        .graphicsLayer { translationX = tabSlide * halfPx }
                        .clip(RoundedCornerShape(50))
                        .background(Brush.horizontalGradient(listOf(CronosBlue, CronosCyan))),
                )
                Row(Modifier.fillMaxWidth()) {
                    ModePill(
                        label = if (remote != null || bgTransfer.active) "Send · Live" else "Send",
                        selected = tab == ShareTab.Send,
                        modifier = Modifier.weight(1f),
                    ) { requestSwitchTab(ShareTab.Send) }
                    ModePill(
                        label = if (status.running) "Receive · Live" else "Receive",
                        selected = tab == ShareTab.Receive,
                        modifier = Modifier.weight(1f),
                    ) { requestSwitchTab(ShareTab.Receive) }
                }
            }

            var lastProgress by remember { mutableStateOf<LanProgress?>(null) }
            if (liveProgress != null) lastProgress = liveProgress
            AnimatedVisibility(visible = liveProgress != null, enter = cronosDockEnter(), exit = cronosDockExit()) {
                lastProgress?.let { p ->
                    LanProgressCard(progress = p, onCancel = { LanTransferManager.cancel() })
                }
            }

            note?.let { msg ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background((if (noteIsError) Danger else Success).copy(alpha = 0.13f))
                        .border(0.8.dp, (if (noteIsError) Danger else Success).copy(alpha = 0.34f), RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = if (noteIsError) Icons.Rounded.Close else Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = if (noteIsError) Danger else Success,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(msg, style = MaterialTheme.typography.bodySmall, color = TextPrimary, modifier = Modifier.weight(1f))
                    Icon(Icons.Rounded.Close, "Dismiss", tint = TextSecondary, modifier = Modifier.size(16.dp).clickable { note = null })
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (tab == ShareTab.Send) {
                    Text(
                        text = "Selection",
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold,
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            ShareCategoryTile(
                                icon = Icons.Rounded.Photo,
                                label = "Images",
                                accent = Color(0xFF60A5FA),
                                modifier = Modifier.weight(1f),
                            ) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                activePicker = PickerModal.Images
                            }
                            ShareCategoryTile(
                                icon = Icons.Rounded.Movie,
                                label = "Videos",
                                accent = Color(0xFFA78BFA),
                                modifier = Modifier.weight(1f),
                            ) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                activePicker = PickerModal.Videos
                            }
                            ShareCategoryTile(
                                icon = Icons.Rounded.Android,
                                label = "Apps",
                                accent = Color(0xFF4ADE80),
                                modifier = Modifier.weight(1f),
                            ) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                activePicker = PickerModal.Apps
                            }
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            ShareCategoryTile(
                                icon = Icons.Rounded.Folder,
                                label = "Files & Folders",
                                accent = CronosCyan,
                                modifier = Modifier.weight(1f),
                            ) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                activePicker = PickerModal.Files
                            }
                            ShareCategoryTile(
                                icon = Icons.Rounded.Description,
                                label = "Text",
                                accent = Color(0xFFF472B6),
                                modifier = Modifier.weight(1f),
                            ) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                activePicker = PickerModal.Text
                            }
                        }
                    }

                    clipPreview?.takeIf { it.key !in stagedKeys }?.let { copiedItem ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(GlassWhite.copy(alpha = 0.06f))
                                .border(0.8.dp, CronosCyan.copy(alpha = 0.30f), RoundedCornerShape(14.dp))
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Rounded.ContentPaste, null, tint = CronosCyan, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(9.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Copied in Files", style = MaterialTheme.typography.labelSmall, color = CronosCyan, fontWeight = FontWeight.Bold)
                                Text(copiedItem.displayName, style = MaterialTheme.typography.bodySmall, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Spacer(Modifier.width(8.dp))
                            GlassChip(text = "Add", selected = true) {
                                addStaged(listOf(copiedItem))
                            }
                        }
                    }

                    if (stagedItems.isNotEmpty()) {
                        GlassCard(
                            modifier = Modifier.fillMaxWidth(),
                            glow = CronosCyan,
                            contentPadding = PaddingValues(14.dp),
                        ) {
                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = buildString {
                                        append("Ready to send · ${stagedItems.size}")
                                        if (stagedTotalBytes > 0L) append(" (${formatBytes(stagedTotalBytes)})")
                                    },
                                    style = MaterialTheme.typography.titleSmall,
                                    color = CronosCyan,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.weight(1f),
                                )
                                GlassChip(text = "Clear") { stagedItems = emptyList() }
                            }
                            Spacer(Modifier.height(8.dp))
                            stagedItems.take(6).forEach { item ->
                                val st = when (item.kind) {
                                    ShareItemKind.Image -> ShareTypeStyle(Icons.Rounded.Photo, Color(0xFF60A5FA), Color(0xFF60A5FA).copy(alpha = 0.16f))
                                    ShareItemKind.Video -> ShareTypeStyle(Icons.Rounded.Movie, Color(0xFFA78BFA), Color(0xFFA78BFA).copy(alpha = 0.16f))
                                    ShareItemKind.App -> ShareTypeStyle(Icons.Rounded.Android, Color(0xFF4ADE80), Color(0xFF4ADE80).copy(alpha = 0.16f))
                                    ShareItemKind.Folder -> ShareTypeStyle(Icons.Rounded.Folder, Color(0xFFFBBF24), Color(0xFFFBBF24).copy(alpha = 0.16f))
                                    ShareItemKind.File -> shareStyleOf(item.displayName, false)
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(
                                        modifier = Modifier.size(32.dp).clip(RoundedCornerShape(9.dp)).background(st.bg),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(st.icon, null, tint = st.tint, modifier = Modifier.size(17.dp))
                                    }
                                    Spacer(Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(item.displayName, style = MaterialTheme.typography.bodySmall, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            text = if (item.kind == ShareItemKind.Folder) "Folder" else formatBytes(item.sizeBytes),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = TextSecondary,
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .size(26.dp)
                                            .clip(CircleShape)
                                            .clickable { stagedItems = stagedItems.filterNot { it.key == item.key } },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(Icons.Rounded.Close, "Remove", tint = TextSecondary, modifier = Modifier.size(15.dp))
                                    }
                                }
                            }
                            if (stagedItems.size > 6) {
                                Text(
                                    text = "+ ${stagedItems.size - 6} more items selected",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextSecondary,
                                    modifier = Modifier.padding(top = 4.dp),
                                )
                            }
                            if (remote != null) {
                                Spacer(Modifier.height(12.dp))
                                PrimaryButton(
                                    text = when {
                                        peerReadOnly -> "Peer is Download only"
                                        stagingApps -> "Preparing apps…"
                                        else -> "Send to ${peerDeviceName ?: host}"
                                    },
                                    icon = Icons.Rounded.Send,
                                    modifier = Modifier.fillMaxWidth(),
                                    enabled = !isTransferBusy && !peerReadOnly,
                                    onClick = { sendStagedQueue() },
                                )
                            }
                        }
                    }

                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "Nearby devices",
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f),
                        )
                        TinyCircleAction(Icons.Rounded.Refresh, "Rescan nearby") {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            scanEpoch++
                        }
                        Spacer(Modifier.width(6.dp))
                        TinyCircleAction(Icons.Rounded.QrCodeScanner, "Scan QR", tint = CronosCyan) {
                            if (isTransferBusy) postNote("Wait for the active transfer to finish first.", error = true)
                            else openQrScanner()
                        }
                        Spacer(Modifier.width(6.dp))
                        TinyCircleAction(Icons.Rounded.Lan, "Connect by IP") {
                            if (isTransferBusy) postNote("Wait for the active transfer to finish first.", error = true)
                            else showManualConnect = true
                        }
                    }

                    if (remote != null) {
                        GlassCard(
                            modifier = Modifier.fillMaxWidth(),
                            glow = Success,
                            contentPadding = PaddingValues(16.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(CircleShape)
                                        .background(Success.copy(alpha = 0.16f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Rounded.PhoneAndroid, null, tint = Success, modifier = Modifier.size(22.dp))
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = peerDeviceName ?: host,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = TextPrimary,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Box(Modifier.size(7.dp).clip(CircleShape).background(Success))
                                        Spacer(Modifier.width(5.dp))
                                        Text(
                                            text = if (peerReadOnly) "Connected · $host · Download only" else "Connected · $host",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (peerReadOnly) Warning else TextSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                GlassChip(text = "Disconnect") { requestDisconnect() }
                            }
                            Spacer(Modifier.height(12.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                if (stagedItems.isNotEmpty() && !peerReadOnly) {
                                    PrimaryButton(
                                        text = "Send (${stagedItems.size})",
                                        icon = Icons.Rounded.Send,
                                        modifier = Modifier.weight(1.1f),
                                        enabled = !isTransferBusy,
                                        onClick = { sendStagedQueue() },
                                    )
                                    SecondaryButton(
                                        text = "Get files",
                                        icon = Icons.Rounded.Download,
                                        modifier = Modifier.weight(1f),
                                        enabled = !busy,
                                        onClick = {
                                            showRemoteBrowse = true
                                            if (remoteEntries.isEmpty()) {
                                                runTask { loadRemoteFolder(remotePath) }
                                            }
                                        },
                                    )
                                } else {
                                    PrimaryButton(
                                        text = "Get files",
                                        icon = Icons.Rounded.Download,
                                        modifier = Modifier.fillMaxWidth(),
                                        enabled = !busy,
                                        onClick = {
                                            showRemoteBrowse = true
                                            if (remoteEntries.isEmpty()) {
                                                runTask { loadRemoteFolder(remotePath) }
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }

                    val otherNearby = remember(nearbyPeers, host, remote) {
                        if (remote == null) nearbyPeers else nearbyPeers.filterNot { it.host == host }
                    }
                    if (otherNearby.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            otherNearby.forEach { peer ->
                                GlassCard(
                                    modifier = Modifier.fillMaxWidth(),
                                    glow = CronosCyan,
                                    contentPadding = PaddingValues(14.dp),
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .bounceClick(enabled = !isTransferBusy, pressedScale = 0.98f) {
                                                if (peer.pinRequired) {
                                                    pinPromptValue = ""
                                                    pinPromptPeer = peer
                                                } else {
                                                    connectNow(peer.host, peer.port.toString(), "", knownReadOnly = peer.readOnly)
                                                }
                                            },
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(42.dp)
                                                .clip(CircleShape)
                                                .background(CronosCyan.copy(alpha = 0.16f)),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(Icons.Rounded.PhoneAndroid, null, tint = CronosCyan, modifier = Modifier.size(21.dp))
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(peer.deviceName, style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(
                                                text = buildString {
                                                    append(peer.host)
                                                    if (peer.pinRequired) append(" · PIN required")
                                                    if (peer.readOnly) append(" · Download only")
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = TextSecondary,
                                            )
                                        }
                                        StatusPill(text = if (busy) "…" else "Connect", color = CronosCyan)
                                    }
                                }
                            }
                        }
                    } else if (remote == null) {
                        GlassCard(
                            modifier = Modifier.fillMaxWidth(),
                            glow = CronosBlue,
                            contentPadding = PaddingValues(18.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(CircleShape)
                                        .background(CronosBlue.copy(alpha = 0.18f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Rounded.Wifi, null, tint = CronosCyan, modifier = Modifier.size(22.dp))
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Looking for nearby Cronos phones…", style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.SemiBold)
                                    Text("Open Receive on the other phone, or scan its QR code.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                                }
                            }
                            Spacer(Modifier.height(14.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                PrimaryButton(
                                    text = if (busy) "Connecting…" else "Scan QR",
                                    icon = Icons.Rounded.QrCodeScanner,
                                    modifier = Modifier.weight(1.2f),
                                    enabled = !busy,
                                    onClick = { openQrScanner() },
                                )
                                SecondaryButton(
                                    text = "Enter IP",
                                    icon = Icons.Rounded.Lan,
                                    modifier = Modifier.weight(0.8f),
                                    enabled = !busy,
                                    onClick = { showManualConnect = true },
                                )
                            }
                            if (host.isNotBlank()) {
                                Spacer(Modifier.height(10.dp))
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(GlassWhite.copy(alpha = 0.05f))
                                        .border(0.8.dp, glassHairlineColor(0.09f), RoundedCornerShape(12.dp))
                                        .bounceClick(enabled = !busy, pressedScale = 0.98f) { connectNow() }
                                        .padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Rounded.Refresh, null, tint = CronosCyan, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = "Reconnect last device ($host)",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Icon(Icons.Rounded.ChevronRight, null, tint = TextSecondary, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }

                    if (bgTransfer.recentHistory.isNotEmpty()) {
                        GlassCard(modifier = Modifier.fillMaxWidth(), glow = Success, contentPadding = PaddingValues(14.dp)) {
                            Text("RECENT TRANSFERS", style = MaterialTheme.typography.labelSmall, color = TextSecondary, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(6.dp))
                            bgTransfer.recentHistory.take(4).forEach { rec ->
                                Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Rounded.CheckCircle, null, tint = Success, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("${rec.directionLabel} ${rec.title}", style = MaterialTheme.typography.bodySmall, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                    Spacer(Modifier.width(8.dp))
                                    Text(formatBytes(rec.totalBytes), style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                                }
                            }
                        }
                    }
                } else {
                    val activeServerTransfer = serverActivity.activeTransfer
                    AnimatedVisibility(visible = activeServerTransfer != null, enter = cronosDockEnter(), exit = cronosDockExit()) {
                        activeServerTransfer?.let { sx ->
                            ServerLiveTransferCard(transfer = sx)
                        }
                    }

                    if (serverActivity.receivedTexts.isNotEmpty()) {
                        ReceivedTextsCard(
                            messages = serverActivity.receivedTexts,
                            onCopy = { txt ->
                                copyToClipboard(context, txt)
                                postNote("Copied received text")
                            },
                        )
                    }

                    if (status.running && (serverActivity.connectedPeers > 0 || serverActivity.recentHistory.isNotEmpty())) {
                        ServerActivitySummaryCard(activity = serverActivity)
                    }

                    GlassCard(
                        modifier = Modifier.fillMaxWidth(),
                        glow = if (status.running) CronosCyan else CronosBlue,
                        contentPadding = PaddingValues(20.dp),
                    ) {
                        Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            ShareRadarOrb(active = status.running)
                            Spacer(Modifier.height(14.dp))
                            Text(
                                text = if (status.running) "Visible as ${LanShare.friendlyDeviceName()}" else "Receive or Share Files",
                                style = MaterialTheme.typography.titleLarge,
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = if (status.running) {
                                    "Nearby Cronos phones will see this device automatically, or scan the QR below."
                                } else {
                                    "Connect both devices to the same Wi-Fi or Hotspot, then tap Start."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary,
                            )
                            if (status.running) {
                                Spacer(Modifier.height(10.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    StatusPill(
                                        text = if (!status.password.isNullOrEmpty()) "PIN protected" else "Instant connect",
                                        color = if (!status.password.isNullOrEmpty()) Success else CronosCyan,
                                    )
                                    StatusPill(
                                        text = if (status.readOnly) "Download only" else "Send & Receive",
                                        color = if (status.readOnly) Warning else Success,
                                    )
                                }
                            }
                        }

                        if (status.running) {
                            val activePin = status.password
                            if (!activePin.isNullOrEmpty()) {
                                Spacer(Modifier.height(14.dp))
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
                                    Icon(Icons.Rounded.Lock, null, tint = CronosCyan, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text("SESSION PIN", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                                        Text(activePin, style = MaterialTheme.typography.titleLarge, color = TextPrimary, fontWeight = FontWeight.Bold)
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
                                Text("No Wi-Fi or hotspot IP found. Turn on Wi-Fi or Mobile Hotspot.", style = MaterialTheme.typography.bodySmall, color = Danger)
                            } else {
                                LanQrShareSection(addresses = status.addresses, port = status.port, password = activePin)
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
                                                Text("$ip:${status.port}", style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
                                                Text(url, style = MaterialTheme.typography.labelSmall, color = CronosCyan)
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
                            Spacer(Modifier.height(14.dp))
                            SecondaryButton("Stop Receiving", Modifier.fillMaxWidth()) { requestStopReceiving() }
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
                                    title = "Session PIN",
                                    subtitle = "Turn off for instant 1-tap connect on your private hotspot",
                                    checked = requireSessionPin,
                                    onCheckedChange = {
                                        requireSessionPin = it
                                        prefs.edit().putBoolean(KEY_REQUIRE_PIN, it).apply()
                                    },
                                )
                                Box(Modifier.fillMaxWidth().height(0.6.dp).background(GlassWhite.copy(alpha = 0.09f)))
                                LanShareToggleRow(
                                    title = "Download only (Read-only)",
                                    subtitle = "Block other devices from sending files to this phone",
                                    checked = shareReadOnly,
                                    onCheckedChange = {
                                        shareReadOnly = it
                                        prefs.edit().putBoolean(KEY_READ_ONLY, it).apply()
                                    },
                                )
                            }
                            Spacer(Modifier.height(16.dp))
                            PrimaryButton(
                                text = "Start Receiving",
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
                    }

                    status.error?.let { err ->
                        GlassCard(modifier = Modifier.fillMaxWidth(), glow = Danger, contentPadding = PaddingValues(14.dp)) {
                            Text(err, style = MaterialTheme.typography.bodySmall, color = Danger)
                        }
                    }
                }
            }
        }

        when (activePicker) {
            PickerModal.Images -> ShareMediaPickerSheet(
                videos = false,
                alreadyStagedKeys = stagedKeys,
                onAdd = { added -> addStaged(added); activePicker = null },
                onDismiss = { activePicker = null },
            )
            PickerModal.Videos -> ShareMediaPickerSheet(
                videos = true,
                alreadyStagedKeys = stagedKeys,
                onAdd = { added -> addStaged(added); activePicker = null },
                onDismiss = { activePicker = null },
            )
            PickerModal.Apps -> ShareAppsPickerSheet(
                alreadyStagedKeys = stagedKeys,
                onAdd = { added -> addStaged(added); activePicker = null },
                onDismiss = { activePicker = null },
            )
            PickerModal.Files -> ShareFilesPickerSheet(
                alreadyStagedKeys = stagedKeys,
                onAdd = { added -> addStaged(added); activePicker = null },
                onDismiss = { activePicker = null },
            )
            PickerModal.Text -> ShareTextComposerSheet(
                pairedDeviceLabel = if (remote != null) (peerDeviceName ?: host) else null,
                onSendText = { txt -> activePicker = null; sendQuickText(txt) },
                onPasteClipboard = { readClipboardText(context) },
                onDismiss = { activePicker = null },
            )
            null -> Unit
        }

        if (showRemoteBrowse && remote != null) {
            RemoteGetFilesSheet(
                deviceLabel = peerDeviceName ?: host,
                remotePath = remotePath,
                entries = remoteEntries,
                busy = busy,
                transferBusy = isTransferBusy,
                saveFolderName = saveDestination.name,
                onNavigate = { p -> runTask { loadRemoteFolder(p) } },
                onUp = { if (remotePath != "/") runTask { loadRemoteFolder(remoteParent(remotePath)) } },
                onRefresh = { runTask { loadRemoteFolder(remotePath) } },
                onChangeSaveFolder = { showDestPicker = true },
                onReceive = { chosen, move ->
                    val targetPort = portText.trim().toIntOrNull() ?: LanShare.DEFAULT_PORT
                    val started = LanTransferManager.startReceive(
                        context = context,
                        host = host,
                        port = targetPort,
                        password = connectPassword,
                        entries = chosen,
                        move = move,
                        destinationDir = saveDestination,
                    )
                    if (started) {
                        showRemoteBrowse = false
                        note = null
                        noteIsError = false
                    } else {
                        postNote("A transfer is already running.", error = true)
                    }
                },
                onDismiss = { showRemoteBrowse = false },
            )
        }

        if (showManualConnect) {
            CronosBottomSheet(onDismissRequest = { showManualConnect = false }, glow = CronosCyan) {
                Column(modifier = Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    Text("Connect via IP", style = MaterialTheme.typography.titleLarge, color = TextPrimary, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = host,
                            onValueChange = { host = it },
                            modifier = Modifier.weight(1.7f),
                            label = { Text("IP address") },
                            placeholder = { Text("192.168.x.x") },
                            singleLine = true,
                        )
                        OutlinedTextField(
                            value = portText,
                            onValueChange = { portText = it.filter(Char::isDigit).take(5) },
                            modifier = Modifier.weight(0.9f),
                            label = { Text("Port") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = connectPassword,
                        onValueChange = { connectPassword = it.take(32) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Session PIN (if required)") },
                        placeholder = { Text("6-digit PIN from sharing phone") },
                        singleLine = true,
                    )
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SecondaryButton("Cancel", Modifier.weight(0.4f)) { showManualConnect = false }
                    PrimaryButton(
                        text = if (busy) "Connecting…" else "Connect",
                        modifier = Modifier.weight(0.6f),
                        enabled = !busy && host.isNotBlank(),
                        onClick = {
                            showManualConnect = false
                            connectNow()
                        },
                    )
                }
            }
        }

        pinPromptPeer?.let { targetPeer ->
            CronosBottomSheet(onDismissRequest = { pinPromptPeer = null }, glow = CronosCyan) {
                Column(modifier = Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    Text("Enter Session PIN", style = MaterialTheme.typography.titleLarge, color = TextPrimary, fontWeight = FontWeight.Bold)
                    Text("Shown on ${targetPeer.deviceName}", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = pinPromptValue,
                        onValueChange = { pinPromptValue = it.take(32) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("6-digit PIN") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SecondaryButton("Cancel", Modifier.weight(0.4f)) { pinPromptPeer = null }
                    PrimaryButton(
                        text = "Connect",
                        modifier = Modifier.weight(0.6f),
                        enabled = pinPromptValue.isNotBlank() && !busy,
                        onClick = {
                            val pin = pinPromptValue.trim()
                            val ro = targetPeer.readOnly
                            pinPromptPeer = null
                            connectNow(targetPeer.host, targetPeer.port.toString(), pin, knownReadOnly = ro)
                        },
                    )
                }
            }
        }


        confirmAction?.let { pending ->
            val peerLabel = peerDeviceName ?: host.ifBlank { "this device" }
            val activeRx = serverActivity.activeTransfer
            val (sheetTitle, sheetBody, stayLabel, proceedLabel, sheetGlow) = when (pending) {
                is ShareConfirmAction.SwitchToReceive -> if (pending.activeTransfer) {
                    ShareConfirmCopy(
                        title = "Transfer in progress",
                        body = "You're actively transferring files with $peerLabel. Switching to Receive will cancel the transfer and halt the connection. Are you sure?",
                        stay = "Keep going",
                        proceed = "Cancel & switch",
                        glow = Danger,
                    )
                } else {
                    ShareConfirmCopy(
                        title = "Switch to Receive?",
                        body = "You're connected to $peerLabel. Switching to Receive will halt this connection. Are you sure?",
                        stay = "Stay connected",
                        proceed = "Switch",
                        glow = Warning,
                    )
                }
                is ShareConfirmAction.SwitchToSend -> if (pending.activeTransfer) {
                    val who = activeRx?.peerName ?: "A connected device"
                    val what = activeRx?.title ?: "files"
                    ShareConfirmCopy(
                        title = "Transfer in progress",
                        body = "$who is currently transferring $what. Switching to Send will halt Receive mode and cancel it. Are you sure?",
                        stay = "Keep receiving",
                        proceed = "Stop & switch",
                        glow = Danger,
                    )
                } else if (pending.peerCount > 0) {
                    val names = serverActivity.peerNames.joinToString(", ").ifBlank {
                        if (pending.peerCount == 1) "1 device" else "${pending.peerCount} devices"
                    }
                    ShareConfirmCopy(
                        title = "Switch to Send?",
                        body = "You're connected with $names. Switching to Send will halt Receive mode and disconnect them. Are you sure?",
                        stay = "Stay live",
                        proceed = "Stop & switch",
                        glow = Warning,
                    )
                } else {
                    ShareConfirmCopy(
                        title = "Switch to Send?",
                        body = "Receive mode is live right now. Switching to Send will stop receiving. Are you sure?",
                        stay = "Stay live",
                        proceed = "Stop & switch",
                        glow = Warning,
                    )
                }
                is ShareConfirmAction.StopReceiving -> if (pending.activeTransfer) {
                    val who = activeRx?.peerName ?: "A connected device"
                    ShareConfirmCopy(
                        title = "Stop active transfer?",
                        body = "$who is transferring files right now. Stopping Receive mode will halt the transfer immediately. Are you sure?",
                        stay = "Keep receiving",
                        proceed = "Stop anyway",
                        glow = Danger,
                    )
                } else {
                    val names = serverActivity.peerNames.joinToString(", ").ifBlank {
                        if (pending.peerCount == 1) "1 device" else "${pending.peerCount} devices"
                    }
                    ShareConfirmCopy(
                        title = "Stop receiving?",
                        body = "Connected with $names. Stopping now will disconnect them. Are you sure?",
                        stay = "Stay live",
                        proceed = "Stop",
                        glow = Warning,
                    )
                }
                ShareConfirmAction.DisconnectActiveTransfer -> ShareConfirmCopy(
                    title = "Cancel active transfer?",
                    body = "You're transferring files with $peerLabel. Disconnecting now will cancel the transfer. Are you sure?",
                    stay = "Keep going",
                    proceed = "Cancel & disconnect",
                    glow = Danger,
                )
                is ShareConfirmAction.LeaveScreen -> if (pending.activeTransfer) {
                    ShareConfirmCopy(
                        title = "Leave Cronos Share?",
                        body = "Your transfer will continue in the background, but leaving will close the live pairing with $peerLabel. Are you sure?",
                        stay = "Stay here",
                        proceed = "Leave",
                        glow = Warning,
                    )
                } else {
                    ShareConfirmCopy(
                        title = "Leave Cronos Share?",
                        body = "You're connected to $peerLabel. Leaving will halt this connection. Are you sure?",
                        stay = "Stay connected",
                        proceed = "Disconnect & leave",
                        glow = Warning,
                    )
                }
            }

            CronosBottomSheet(onDismissRequest = { confirmAction = null }, glow = sheetGlow) {
                Text(
                    text = sheetTitle,
                    style = MaterialTheme.typography.titleLarge,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = sheetBody,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                )
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SecondaryButton(
                        text = proceedLabel,
                        modifier = Modifier.weight(0.95f),
                        onClick = {
                            confirmAction = null
                            when (pending) {
                                is ShareConfirmAction.SwitchToReceive -> {
                                    if (pending.activeTransfer) LanTransferManager.cancel()
                                    disconnect()
                                    tab = ShareTab.Receive
                                }
                                is ShareConfirmAction.SwitchToSend -> {
                                    LanServerService.stop(context)
                                    tab = ShareTab.Send
                                }
                                is ShareConfirmAction.StopReceiving -> {
                                    LanServerService.stop(context)
                                }
                                ShareConfirmAction.DisconnectActiveTransfer -> {
                                    LanTransferManager.cancel()
                                    disconnect()
                                }
                                is ShareConfirmAction.LeaveScreen -> {
                                    disconnect()
                                    onBack()
                                }
                            }
                        },
                    )
                    PrimaryButton(
                        text = stayLabel,
                        modifier = Modifier.weight(1.05f),
                        onClick = { confirmAction = null },
                    )
                }
            }
        }

        if (showDestPicker) {
            SaveFolderPickerSheet(
                initialDir = saveDestination,
                onPicked = { dir ->
                    saveDestination = dir
                    showDestPicker = false
                    postNote("Saving received files to ${dir.name}")
                },
                onDismiss = { showDestPicker = false },
            )
        }

        AnimatedVisibility(visible = showScanner, enter = cronosOverlayEnter(), exit = cronosOverlayExit()) {
            LanQrScannerOverlay(
                onScanned = { payload ->
                    showScanner = false
                    val parsed = parseLanQrTarget(payload, LanShare.DEFAULT_PORT)
                    if (parsed != null) {
                        if (status.running) LanServerService.stop(context)
                        tab = ShareTab.Send
                        connectNow(parsed.host, parsed.port.toString(), parsed.password.orEmpty())
                    } else {
                        postNote("Unrecognized QR code. Scan the QR shown on Cronos Share.", error = true)
                    }
                },
                onClose = { showScanner = false },
            )
        }
    }
}

@Composable
private fun ShareCategoryTile(
    icon: ImageVector,
    label: String,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier = modifier
            .clip(TileShape)
            .background(GlassWhite.copy(alpha = 0.06f))
            .border(0.8.dp, accent.copy(alpha = 0.28f), TileShape)
            .bounceClick(pressedScale = 0.94f, onClick = onClick)
            .padding(vertical = 15.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(accent.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = label, tint = accent, modifier = Modifier.size(21.dp))
        }
        Spacer(Modifier.height(7.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = TextPrimary,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@Composable
private fun TinyCircleAction(
    icon: ImageVector,
    desc: String,
    tint: Color = TextPrimary,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(GlassWhite.copy(alpha = 0.08f))
            .bounceClick(pressedScale = 0.88f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = desc, tint = tint, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun ReceivedTextsCard(
    messages: List<ReceivedTextMessage>,
    onCopy: (String) -> Unit,
) {
    GlassCard(modifier = Modifier.fillMaxWidth(), glow = Color(0xFFF472B6), contentPadding = PaddingValues(14.dp)) {
        Text("RECEIVED TEXT", style = MaterialTheme.typography.labelSmall, color = Color(0xFFF472B6), fontSize = 10.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        messages.take(3).forEach { msg ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(GlassWhite.copy(alpha = 0.06f))
                    .bounceClick(pressedScale = 0.98f) { onCopy(msg.text) }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(msg.peerName, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                    Text(msg.text, style = MaterialTheme.typography.bodySmall, color = TextPrimary, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.width(8.dp))
                Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy text", tint = CronosCyan, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun ServerLiveTransferCard(transfer: ServerTransferSnapshot) {
    val isMoving = transfer.mode == LanTransferMode.SendingMove || transfer.mode == LanTransferMode.ReceivingMove
    val isReceiving = transfer.mode == LanTransferMode.Receiving || transfer.mode == LanTransferMode.ReceivingMove
    val accent = when {
        isMoving -> Warning
        isReceiving -> Success
        else -> CronosCyan
    }
    val pct = (transfer.fraction * 100f).toInt().coerceIn(0, 100)
    val speedText = if (transfer.speedBytesPerSec > 1024.0) "${formatBytes(transfer.speedBytesPerSec.toLong())}/s" else "…"
    val etaText = if (transfer.etaSeconds > 0L) " · ${formatDuration(transfer.etaSeconds)} left" else ""

    GlassCard(modifier = Modifier.fillMaxWidth(), glow = accent, contentPadding = PaddingValues(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier.size(40.dp).clip(CircleShape).background(accent.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (isReceiving) Icons.Rounded.ArrowDownward else Icons.Rounded.ArrowUpward,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("${transfer.mode.serverLabel} · $speedText", style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${if (isReceiving) "From" else "To"} ${transfer.peerName}", style = MaterialTheme.typography.labelSmall, color = accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            StatusPill(text = "$pct%", color = accent)
        }
        Spacer(Modifier.height(10.dp))
        LinearProgressIndicator(
            progress = { transfer.fraction },
            modifier = Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(50)),
            color = accent,
            trackColor = glassTrackColor(0.08f),
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = if (transfer.title != transfer.currentFile) "${transfer.title} · ${transfer.currentFile}" else transfer.currentFile,
            style = MaterialTheme.typography.labelSmall,
            color = TextPrimary.copy(alpha = 0.90f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = if (transfer.totalBytes > 0L) "${formatBytes(transfer.doneBytes)} / ${formatBytes(transfer.totalBytes)}$etaText" else "${formatBytes(transfer.doneBytes)} transferred",
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
        )
    }
}

@Composable
private fun ServerActivitySummaryCard(activity: LanServerActivity) {
    GlassCard(modifier = Modifier.fillMaxWidth(), glow = Success, contentPadding = PaddingValues(14.dp)) {
        if (activity.connectedPeers > 0) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(Success))
                Spacer(Modifier.width(8.dp))
                Text("${activity.connectedPeers} ${if (activity.connectedPeers == 1) "device" else "devices"} connected", style = MaterialTheme.typography.labelMedium, color = TextPrimary, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(6.dp))
                Text(activity.peerNames.joinToString(", "), style = MaterialTheme.typography.labelSmall, color = CronosCyan, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            }
        }
        if (activity.recentHistory.isNotEmpty()) {
            if (activity.connectedPeers > 0) Spacer(Modifier.height(8.dp))
            Text("RECENT TRANSFERS", style = MaterialTheme.typography.labelSmall, color = TextSecondary, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            activity.recentHistory.take(4).forEach { rec ->
                val verb = when (rec.mode) {
                    LanTransferMode.SendingCopy -> "Sent"
                    LanTransferMode.SendingMove -> "Moved out"
                    LanTransferMode.Receiving, LanTransferMode.ReceivingMove -> "Received"
                }
                Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.CheckCircle, null, tint = Success, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("$verb ${rec.title}", style = MaterialTheme.typography.bodySmall, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    Text("${formatBytes(rec.totalBytes)} · ${formatDuration(rec.durationSec)}", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                }
            }
        }
    }
}

@Composable
private fun LanProgressCard(progress: LanProgress, onCancel: () -> Unit) {
    val percent = (progress.fraction * 100f).toInt().coerceIn(0, 100)
    val speedText = if (progress.speedBytesPerSec > 1024.0) "${formatBytes(progress.speedBytesPerSec.toLong())}/s" else "…"
    val etaText = if (progress.etaSeconds > 0L) " · ${formatDuration(progress.etaSeconds)} left" else ""
    val isSending = progress.title.startsWith("Sending", ignoreCase = true) || progress.title.startsWith("Moving to device", ignoreCase = true)
    val accent = if (isSending) Success else CronosCyan

    GlassCard(modifier = Modifier.fillMaxWidth(), glow = accent, contentPadding = PaddingValues(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier.size(36.dp).clip(CircleShape).background(accent.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (isSending) Icons.Rounded.ArrowUpward else Icons.Rounded.ArrowDownward,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(18.dp),
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("${progress.title} · $speedText", style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.Bold)
                Text(
                    text = progress.statusNote ?: progress.currentFile,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (progress.statusNote != null) Warning else TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            StatusPill(text = "$percent%", color = accent)
        }
        Spacer(Modifier.height(10.dp))
        LinearProgressIndicator(
            progress = { progress.fraction },
            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)),
            color = accent,
            trackColor = glassTrackColor(0.08f),
        )
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${formatBytes(progress.doneBytes)} / ${formatBytes(progress.totalBytes)}$etaText", style = MaterialTheme.typography.labelSmall, color = TextSecondary, modifier = Modifier.weight(1f))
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
private fun SaveFolderPickerSheet(
    initialDir: File,
    onPicked: (File) -> Unit,
    onDismiss: () -> Unit,
) {
    val root = remember { Environment.getExternalStorageDirectory() }
    val haptics = LocalHapticFeedback.current
    var currentDir by remember { mutableStateOf(initialDir) }
    var folders by remember { mutableStateOf<List<File>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }

    LaunchedEffect(currentDir) {
        loading = true
        val resolved = withContext(Dispatchers.IO) {
            val baseDir = if (currentDir.isDirectory) currentDir else root
            val kids = baseDir.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }?.sortedBy { it.name.lowercase() }.orEmpty()
            baseDir to kids
        }
        if (resolved.first != currentDir) currentDir = resolved.first
        folders = resolved.second
        loading = false
    }

    val canUp = currentDir.absolutePath != root.absolutePath && currentDir.parentFile != null
    val relPath = remember(currentDir) {
        val p = currentDir.absolutePath
        if (p == root.absolutePath) "Internal" else p.removePrefix("${root.absolutePath}/").replace("/", " › ")
    }

    CronosBottomSheet(onDismissRequest = onDismiss, glow = CronosCyan) {
        Text("Save received files to", style = MaterialTheme.typography.titleLarge, color = TextPrimary, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(GlassWhite.copy(alpha = 0.06f)).padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (canUp) {
                Box(
                    modifier = Modifier.size(26.dp).clip(CircleShape).background(CronosBlue.copy(alpha = 0.22f)).bounceClick(pressedScale = 0.88f) { currentDir.parentFile?.let { currentDir = it } },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.ArrowUpward, "Up", tint = CronosCyan, modifier = Modifier.size(15.dp))
                }
                Spacer(Modifier.width(8.dp))
            }
            Text(relPath, style = MaterialTheme.typography.labelMedium, color = CronosCyan, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth().heightIn(min = 160.dp, max = 300.dp)) {
            when {
                loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = CronosCyan, strokeWidth = 2.dp) }
                folders.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("No subfolders here.", style = MaterialTheme.typography.bodySmall, color = TextSecondary) }
                else -> LazyColumn(Modifier.fillMaxSize()) {
                    items(folders, key = { it.absolutePath }) { f ->
                        Row(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                currentDir = f
                            }.padding(horizontal = 6.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Rounded.FolderOpen, null, tint = CronosCyan, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(10.dp))
                            Text(f.name, style = MaterialTheme.typography.bodyMedium, color = TextPrimary, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Icon(Icons.Rounded.ChevronRight, null, tint = TextSecondary.copy(alpha = 0.5f), modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton("Cancel", Modifier.weight(1f), onClick = onDismiss)
            PrimaryButton("Use this folder", Modifier.weight(1.3f)) { onPicked(currentDir) }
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
    val textColor by animateColorAsState(
        targetValue = if (selected) onAccentColor() else TextSecondary,
        animationSpec = tween(180),
        label = "lanPillText",
    )
    Box(
        modifier = modifier.height(40.dp).clip(RoundedCornerShape(50)).bounceClick(pressedScale = 0.96f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = textColor, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun ShareRadarOrb(active: Boolean) {
    Box(modifier = Modifier.size(92.dp), contentAlignment = Alignment.Center) {
        if (active && MotionPrefs.enabled) RadarPulseRings()
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(
                    if (active) Brush.linearGradient(listOf(CronosBlue, CronosCyan))
                    else Brush.linearGradient(listOf(GlassWhite.copy(alpha = 0.12f), GlassWhite.copy(alpha = 0.06f))),
                )
                .border(1.dp, if (active) Color.White.copy(alpha = 0.35f) else GlassWhite.copy(alpha = 0.15f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.Wifi, null, tint = if (active) onAccentColor() else CronosCyan, modifier = Modifier.size(30.dp))
        }
    }
}

@Composable
private fun RadarPulseRings() {
    val pulseState = if (MotionPrefs.enabled) {
        rememberInfiniteTransition(label = "lanRadar").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(animation = tween(1800, easing = LinearEasing), repeatMode = RepeatMode.Restart),
            label = "radarPulse",
        )
    } else {
        null
    }
    Box(
        modifier = Modifier
            .size(92.dp)
            .graphicsLayer {
                val pulse = pulseState?.value ?: 0.25f
                val s = 0.65f + (pulse * 0.45f)
                scaleX = s; scaleY = s; alpha = (1f - pulse) * 0.55f
            }
            .clip(CircleShape)
            .border(2.dp, CronosCyan, CircleShape),
    )
    Box(
        modifier = Modifier
            .size(92.dp)
            .graphicsLayer {
                val second = ((pulseState?.value ?: 0.25f) + 0.5f) % 1f
                val s = 0.65f + (second * 0.45f)
                scaleX = s; scaleY = s; alpha = (1f - second) * 0.55f
            }
            .clip(CircleShape)
            .border(2.dp, CronosBlue, CircleShape),
    )
}

private fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText("Cronos Share", text))
}

private fun readClipboardText(context: Context): String? {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
    val clip = cm.primaryClip ?: return null
    if (clip.itemCount <= 0) return null
    return clip.getItemAt(0).coerceToText(context)?.toString()?.takeIf { it.isNotBlank() }
}

@Composable
private fun LanShareToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().bounceClick(pressedScale = 0.98f) { onCheckedChange(!checked) }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = TextPrimary, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
        }
        Spacer(Modifier.width(10.dp))
        CronosSquishSwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
