package com.cronosmanager.app.ui.screens

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Environment
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.FontDownload
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Photo
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Slideshow
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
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
import com.cronosmanager.app.data.AppPrefs
import com.cronosmanager.app.data.FileClipboard
import com.cronosmanager.app.lan.FtpRemote
import com.cronosmanager.app.lan.LanProgress
import com.cronosmanager.app.lan.LanServerActivity
import com.cronosmanager.app.lan.LanServerService
import com.cronosmanager.app.lan.LanShare
import com.cronosmanager.app.lan.LanTransfer
import com.cronosmanager.app.lan.LanTransferManager
import com.cronosmanager.app.lan.LanTransferMode
import com.cronosmanager.app.lan.RemoteEntry
import com.cronosmanager.app.lan.ServerTransferSnapshot
import com.cronosmanager.app.lan.remoteParent
import com.cronosmanager.app.ui.components.CronosBottomSheet
import com.cronosmanager.app.ui.components.FastScrollbar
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
import com.cronosmanager.app.util.isArchive
import com.cronosmanager.app.util.requestAllFilesAccess
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class LanTab { Share, Connect }
private enum class ShareHubMode { Receive, Send }

private const val LAN_PREFS = "cronoszip.lan"
private const val KEY_LAST_HOST = "last_host"
private const val KEY_LAST_PORT = "last_port"
private const val KEY_REQUIRE_PIN = "require_session_pin"
private const val KEY_READ_ONLY = "share_read_only"

private val ShareRowShape = RoundedCornerShape(14.dp)
private val ShareThumbShape = RoundedCornerShape(11.dp)
private val QuickFolderNames = listOf("Download", "Games", "DCIM", "Documents", "Movies", "Music")

private fun closeRemoteAsync(open: FtpRemote) {
    CoroutineScope(Dispatchers.IO).launch { runCatching { open.close() } }
}

@OptIn(ExperimentalMaterial3Api::class)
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

    var tab by remember { mutableStateOf(LanTab.Share) }
    var hubMode by remember { mutableStateOf(ShareHubMode.Receive) }
    var showScanner by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    var noteIsError by remember { mutableStateOf(false) }
    var copiedAddress by remember { mutableStateOf<String?>(null) }

    val liveProgress = bgTransfer.progress
    val isTransferBusy = busy || bgTransfer.active
    val hasServerTransfer = serverActivity.activeTransfer != null

    var host by remember { mutableStateOf(prefs.getString(KEY_LAST_HOST, "").orEmpty()) }
    var portText by remember {
        mutableStateOf(prefs.getString(KEY_LAST_PORT, LanShare.DEFAULT_PORT.toString()).orEmpty())
    }
    var connectPassword by remember { mutableStateOf("") }
    var requireSessionPin by remember { mutableStateOf(prefs.getBoolean(KEY_REQUIRE_PIN, true)) }
    var shareReadOnly by remember { mutableStateOf(prefs.getBoolean(KEY_READ_ONLY, false)) }

    // Remote ("Get Files") state
    var remote by remember { mutableStateOf<FtpRemote?>(null) }
    var peerDeviceName by remember { mutableStateOf<String?>(null) }
    var remotePath by remember { mutableStateOf("/") }
    var entries by remember { mutableStateOf<List<RemoteEntry>>(emptyList()) }
    var selectedRemote by remember { mutableStateOf<Set<String>>(emptySet()) }
    var searchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var pullRefreshing by remember { mutableStateOf(false) }
    var saveDestination by remember { mutableStateOf(LanTransfer.inbox()) }
    var showDestPickerSheet by remember { mutableStateOf(false) }

    // Local ("Send Files") state
    val localRoot = remember { Environment.getExternalStorageDirectory() }
    var localSendDir by remember { mutableStateOf(localRoot) }
    var localItems by remember { mutableStateOf<List<File>>(emptyList()) }
    var localSizeMap by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var localLoading by remember { mutableStateOf(false) }
    var selectedLocal by remember { mutableStateOf<Set<String>>(emptySet()) }
    var sendToCurrentRemoteFolder by remember { mutableStateOf(false) }

    val remoteListState = rememberLazyListState()
    val localListState = rememberLazyListState()

    val visibleRemote = remember(entries, searchQuery) {
        val q = searchQuery.trim()
        entries
            .filter { item ->
                !item.name.startsWith(".") &&
                    (q.isEmpty() || item.name.contains(q, ignoreCase = true))
            }
            .sortedWith(compareBy<RemoteEntry>({ !it.directory }, { it.name.lowercase() }))
    }

    val quickRemoteShortcuts = remember(visibleRemote, remotePath) {
        if (remotePath != "/") emptyList()
        else QuickFolderNames.mapNotNull { want ->
            visibleRemote.firstOrNull { it.directory && it.name.equals(want, ignoreCase = true) }
        }
    }

    val quickLocalShortcuts = remember(localRoot) {
        QuickFolderNames.mapNotNull { name ->
            File(localRoot, name).takeIf { it.isDirectory }
        }
    }

    LaunchedEffect(localSendDir, hubMode, remote) {
        if (remote != null && hubMode == ShareHubMode.Send) {
            localLoading = true
            val showHidden = AppPrefs.showHidden
            val (loaded, sizes) = withContext(Dispatchers.IO) {
                val list = localSendDir.listFiles()
                    ?.filter { f -> showHidden || !f.name.startsWith(".") }
                    ?.sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() }))
                    .orEmpty()
                val sz = HashMap<String, Long>(list.size)
                for (f in list) {
                    if (f.isFile) sz[f.absolutePath] = f.length().coerceAtLeast(0L)
                }
                list to sz
            }
            localItems = loaded
            localSizeMap = localSizeMap + sizes
            localLoading = false
        }
    }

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
            if (remote != null && !busy) {
                runCatching {
                    val open = remote ?: return@runCatching
                    val list = withContext(Dispatchers.IO) { open.list(remotePath) }
                    entries = list
                    selectedRemote = emptySet()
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

    LaunchedEffect(localSendDir) {
        localListState.scrollToItem(0)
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
                pullRefreshing = false
            }
        }
    }

    suspend fun loadFolder(path: String) {
        val open = remote ?: return
        val list = withContext(Dispatchers.IO) { open.list(path) }
        remotePath = path
        entries = list
        selectedRemote = emptySet()
        searchQuery = ""
    }

    val isPaired = tab == LanTab.Connect && remote != null

    BackHandler(
        enabled = isPaired && (
            searchOpen ||
                (hubMode == ShareHubMode.Receive && (selectedRemote.isNotEmpty() || remotePath != "/")) ||
                (hubMode == ShareHubMode.Send && (selectedLocal.isNotEmpty() || localSendDir.absolutePath != localRoot.absolutePath))
            ),
    ) {
        when {
            searchOpen -> {
                searchQuery = ""
                searchOpen = false
            }
            hubMode == ShareHubMode.Receive && selectedRemote.isNotEmpty() -> selectedRemote = emptySet()
            hubMode == ShareHubMode.Receive && !busy && remotePath != "/" -> runTask { loadFolder(remoteParent(remotePath)) }
            hubMode == ShareHubMode.Send && selectedLocal.isNotEmpty() -> selectedLocal = emptySet()
            hubMode == ShareHubMode.Send && localSendDir.absolutePath != localRoot.absolutePath -> {
                localSendDir.parentFile?.let { localSendDir = it }
            }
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
            FtpRemote(cleanHost, port, cleanPass, LanShare.friendlyDeviceName()).also { it.connect() }
        }
        prefs.edit().putString(KEY_LAST_HOST, cleanHost).putString(KEY_LAST_PORT, port.toString()).apply()
        remote?.let { closeRemoteAsync(it) }
        remote = connected
        peerDeviceName = connected.peerDeviceName
        hubMode = if (FileClipboard.path != null) ShareHubMode.Send else ShareHubMode.Receive
        val start = withContext(Dispatchers.IO) { connected.currentDirectory() }
        loadFolder(start)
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

    fun disconnect() {
        remote?.let { closeRemoteAsync(it) }
        remote = null
        peerDeviceName = null
        entries = emptyList()
        selectedRemote = emptySet()
        selectedLocal = emptySet()
        searchOpen = false
        searchQuery = ""
        note = null
    }

    fun startReceiveSelected(move: Boolean) {
        val chosen = entries.filter { it.path in selectedRemote }
        if (remote == null || chosen.isEmpty()) return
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
            selectedRemote = emptySet()
            note = null
            noteIsError = false
        } else {
            postNote("A transfer is already in progress.", error = true)
        }
    }

    fun startSendFiles(filesToSend: List<File>, cut: Boolean, onDone: () -> Unit = {}) {
        if (remote == null || filesToSend.isEmpty()) return
        val destFolder = if (sendToCurrentRemoteFolder && remotePath != "/") remotePath else "/Download/CronosManager"
        val targetPort = portText.trim().toIntOrNull() ?: LanShare.DEFAULT_PORT
        val started = LanTransferManager.startSendBatch(
            context = context,
            host = host,
            port = targetPort,
            password = connectPassword,
            localFiles = filesToSend,
            remoteDir = destFolder,
            move = cut,
            onCompleteSuccess = onDone,
        )
        if (started) {
            selectedLocal = emptySet()
            note = null
            noteIsError = false
        } else {
            postNote("A transfer is already in progress.", error = true)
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
                .padding(horizontal = if (isPaired) 14.dp else 16.dp, vertical = if (isPaired) 10.dp else 12.dp),
            verticalArrangement = Arrangement.spacedBy(if (isPaired) 10.dp else 12.dp),
        ) {
            if (!isPaired) {
                ScreenHeader(
                    title = "Quick Share",
                    subtitle = "High-speed Wi-Fi & hotspot sharing",
                    onBack = onBack,
                )
            }

            if (!storageOk) {
                GlassCard(modifier = Modifier.fillMaxWidth(), glow = Danger, contentPadding = PaddingValues(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Shield, null, tint = Danger, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "All files access is off. Turn it on so devices can share files.",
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

            if (!isPaired) {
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
                            label = "Share this phone",
                            selected = tab == LanTab.Share,
                            modifier = Modifier.weight(1f),
                            onClick = { tab = LanTab.Share },
                        )
                        ModePill(
                            label = "Connect to phone",
                            selected = tab == LanTab.Connect,
                            modifier = Modifier.weight(1f),
                            onClick = { tab = LanTab.Connect },
                        )
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(GlassWhite.copy(alpha = 0.08f))
                            .bounceClick(pressedScale = 0.88f, onClick = onBack),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = TextPrimary, modifier = Modifier.size(19.dp))
                    }
                    Spacer(Modifier.width(10.dp))
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(Success.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.PhoneAndroid, contentDescription = null, tint = Success, modifier = Modifier.size(20.dp))
                    }
                    Spacer(Modifier.width(10.dp))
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
                                text = if (peerDeviceName != null) "Connected · $host" else "Connected on Wi-Fi",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    GlassChip(text = "Disconnect", onClick = { disconnect() })
                }

                val hubSlide by animateFloatAsState(
                    targetValue = if (hubMode == ShareHubMode.Send) 1f else 0f,
                    animationSpec = if (MotionPrefs.enabled) spring(dampingRatio = 0.76f, stiffness = 440f) else tween(0),
                    label = "hubModeSlide",
                )
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(50))
                        .background(GlassWhite.copy(alpha = 0.06f))
                        .border(0.8.dp, Color.White.copy(alpha = 0.09f), RoundedCornerShape(50))
                        .padding(3.dp),
                ) {
                    val halfW = maxWidth / 2
                    val halfPx = with(LocalDensity.current) { halfW.toPx() }
                    Box(
                        modifier = Modifier
                            .width(halfW)
                            .height(36.dp)
                            .graphicsLayer { translationX = hubSlide * halfPx }
                            .clip(RoundedCornerShape(50))
                            .background(Brush.horizontalGradient(listOf(CronosBlue, CronosCyan))),
                    )
                    Row(Modifier.fillMaxWidth()) {
                        ModePill(
                            label = "Get Files",
                            selected = hubMode == ShareHubMode.Receive,
                            modifier = Modifier.weight(1f),
                            heightDp = 36,
                            onClick = { hubMode = ShareHubMode.Receive },
                        )
                        ModePill(
                            label = "Send Files",
                            selected = hubMode == ShareHubMode.Send,
                            modifier = Modifier.weight(1f),
                            heightDp = 36,
                            onClick = { hubMode = ShareHubMode.Send },
                        )
                    }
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
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = TextPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Dismiss",
                        tint = TextSecondary,
                        modifier = Modifier.size(16.dp).clickable { note = null },
                    )
                }
            }

            if (isPaired) {
                if (hubMode == ShareHubMode.Receive) {
                    SharePathBar(
                        label = if (remotePath == "/") peerDeviceName ?: "Connected phone" else remotePath.trimStart('/').replace("/", " › "),
                        canGoUp = remotePath != "/",
                        busy = busy,
                        searchOpen = searchOpen,
                        onUp = { if (!busy && remotePath != "/") runTask { loadFolder(remoteParent(remotePath)) } },
                        onToggleSearch = {
                            if (searchOpen) {
                                searchQuery = ""
                                searchOpen = false
                            } else {
                                searchOpen = true
                            }
                        },
                        onRefresh = { if (!busy) runTask { loadFolder(remotePath) } },
                    )

                    AnimatedVisibility(
                        visible = searchOpen,
                        enter = fadeIn(tween(150)) + expandVertically(),
                        exit = fadeOut(tween(120)) + shrinkVertically(),
                    ) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("Find a file or folder…", color = TextSecondary) },
                            singleLine = true,
                            leadingIcon = { Icon(Icons.Rounded.Search, null, tint = CronosCyan, modifier = Modifier.size(18.dp)) },
                            trailingIcon = {
                                if (searchQuery.isNotEmpty()) {
                                    IconButton(onClick = { searchQuery = "" }) {
                                        Icon(Icons.Rounded.Close, "Clear", tint = TextSecondary, modifier = Modifier.size(18.dp))
                                    }
                                }
                            },
                            shape = RoundedCornerShape(16.dp),
                        )
                    }

                    if (quickRemoteShortcuts.isNotEmpty() && searchQuery.isBlank()) {
                        LazyRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(quickRemoteShortcuts, key = { it.path }) { folder ->
                                GlassChip(
                                    text = folder.name,
                                    selected = false,
                                    onClick = {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        if (!busy) runTask { loadFolder(folder.path) }
                                    },
                                )
                            }
                        }
                    }

                    val pullState = rememberPullToRefreshState()
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        PullToRefreshBox(
                            isRefreshing = pullRefreshing,
                            state = pullState,
                            onRefresh = {
                                if (!busy) {
                                    pullRefreshing = true
                                    runTask { loadFolder(remotePath) }
                                }
                            },
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            when {
                                busy && entries.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(color = CronosCyan, strokeWidth = 2.dp)
                                }
                                visibleRemote.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Text(
                                        text = if (searchQuery.isNotBlank()) "No matching files." else "This folder is empty.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextSecondary,
                                    )
                                }
                                else -> {
                                    LazyColumn(
                                        state = remoteListState,
                                        modifier = Modifier.fillMaxSize(),
                                        contentPadding = PaddingValues(vertical = 2.dp),
                                    ) {
                                        itemsIndexed(
                                            items = visibleRemote,
                                            key = { _, item -> item.path },
                                            contentType = { _, item -> if (item.directory) "dir" else "file" },
                                        ) { idx, entry ->
                                            val isPicked = entry.path in selectedRemote
                                            SharePickRow(
                                                name = entry.name,
                                                isDirectory = entry.directory,
                                                sizeBytes = entry.size,
                                                selected = isPicked,
                                                divider = idx < visibleRemote.lastIndex,
                                                onRowClick = {
                                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    if (entry.directory && selectedRemote.isEmpty()) {
                                                        if (!busy) runTask { loadFolder(entry.path) }
                                                    } else {
                                                        selectedRemote = if (isPicked) selectedRemote - entry.path else selectedRemote + entry.path
                                                    }
                                                },
                                                onCheckClick = {
                                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    selectedRemote = if (isPicked) selectedRemote - entry.path else selectedRemote + entry.path
                                                },
                                            )
                                        }
                                    }
                                    FastScrollbar(
                                        listState = remoteListState,
                                        totalItems = visibleRemote.size,
                                        modifier = Modifier.align(Alignment.CenterEnd),
                                    )
                                }
                            }
                        }
                    }

                    if (selectedRemote.isNotEmpty()) {
                        val chosen = remember(entries, selectedRemote) { entries.filter { it.path in selectedRemote } }
                        val chosenBytes = remember(chosen) { chosen.sumOf { if (it.directory) 0L else it.size.coerceAtLeast(0L) } }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .liquidGlass(20.dp)
                                .border(0.9.dp, CronosCyan.copy(alpha = 0.32f), RoundedCornerShape(20.dp))
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = buildString {
                                        append("${chosen.size} ready")
                                        if (chosenBytes > 0L) append(" · ${formatBytes(chosenBytes)}")
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = CronosCyan,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.weight(1f),
                                )
                                GlassChip(
                                    text = "Save to: ${saveDestination.name}",
                                    onClick = { showDestPickerSheet = true },
                                )
                                Spacer(Modifier.width(6.dp))
                                GlassChip(text = "Clear", onClick = { selectedRemote = emptySet() })
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                PrimaryButton(
                                    text = "Receive",
                                    modifier = Modifier.weight(1.25f),
                                    enabled = !isTransferBusy,
                                    icon = Icons.Rounded.Download,
                                    onClick = { startReceiveSelected(move = false) },
                                )
                                SecondaryButton(
                                    text = "Move",
                                    modifier = Modifier.weight(0.75f),
                                    enabled = !isTransferBusy,
                                    icon = Icons.Rounded.DriveFileMove,
                                    onClick = { startReceiveSelected(move = true) },
                                )
                            }
                        }
                    } else if (bgTransfer.recentHistory.isNotEmpty()) {
                        val latest = bgTransfer.recentHistory.first()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(GlassWhite.copy(alpha = 0.05f))
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Rounded.CheckCircle, null, tint = Success, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "${latest.directionLabel} ${latest.title} · ${formatBytes(latest.totalBytes)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text("Tap files to get", style = MaterialTheme.typography.labelSmall, color = CronosCyan)
                        }
                    } else {
                        Text(
                            text = "Tap any folder to browse, or tap items to receive at full Wi-Fi speed.",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                        )
                    }
                } else {
                    val clipPath = FileClipboard.path
                    if (clipPath != null) {
                        val clipFile = remember(clipPath) { File(clipPath) }
                        GlassCard(
                            modifier = Modifier.fillMaxWidth(),
                            glow = CronosCyan,
                            contentPadding = PaddingValues(12.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(ShareThumbShape)
                                        .background(CronosCyan.copy(alpha = 0.16f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Rounded.Upload, null, tint = CronosCyan, modifier = Modifier.size(20.dp))
                                }
                                Spacer(Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Ready from clipboard", style = MaterialTheme.typography.labelSmall, color = CronosCyan, fontWeight = FontWeight.Bold)
                                    Text(clipFile.name, style = MaterialTheme.typography.bodyMedium, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Spacer(Modifier.width(8.dp))
                                GlassChip(
                                    text = "Send now",
                                    selected = true,
                                    onClick = {
                                        if (!isTransferBusy) {
                                            val cut = FileClipboard.cut
                                            startSendFiles(listOf(clipFile), cut) { if (cut) FileClipboard.clear() }
                                        }
                                    },
                                )
                            }
                        }
                    }

                    val localCanUp = localSendDir.absolutePath != localRoot.absolutePath && localSendDir.parentFile != null
                    val localDisplay = remember(localSendDir) {
                        val p = localSendDir.absolutePath
                        when {
                            p == localRoot.absolutePath -> "This phone"
                            p.startsWith("${localRoot.absolutePath}/") -> p.removePrefix("${localRoot.absolutePath}/").replace("/", " › ")
                            else -> p
                        }
                    }
                    SharePathBar(
                        label = localDisplay,
                        canGoUp = localCanUp,
                        busy = localLoading,
                        searchOpen = false,
                        showSearchButton = false,
                        onUp = { localSendDir.parentFile?.let { localSendDir = it } },
                        onToggleSearch = {},
                        onRefresh = { localSendDir = File(localSendDir.absolutePath) },
                    )

                    if (localSendDir.absolutePath == localRoot.absolutePath && quickLocalShortcuts.isNotEmpty()) {
                        LazyRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(quickLocalShortcuts, key = { it.absolutePath }) { folder ->
                                GlassChip(
                                    text = folder.name,
                                    selected = false,
                                    onClick = {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        localSendDir = folder
                                    },
                                )
                            }
                        }
                    }

                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        when {
                            localLoading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(color = CronosCyan, strokeWidth = 2.dp)
                            }
                            localItems.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text("This folder is empty.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                            }
                            else -> {
                                LazyColumn(
                                    state = localListState,
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(vertical = 2.dp),
                                ) {
                                    itemsIndexed(localItems, key = { _, f -> f.absolutePath }) { idx, f ->
                                        val isPicked = f.absolutePath in selectedLocal
                                        SharePickRow(
                                            name = f.name,
                                            isDirectory = f.isDirectory,
                                            sizeBytes = localSizeMap[f.absolutePath] ?: 0L,
                                            selected = isPicked,
                                            divider = idx < localItems.lastIndex,
                                            onRowClick = {
                                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                if (f.isDirectory && selectedLocal.isEmpty()) {
                                                    localSendDir = f
                                                } else {
                                                    selectedLocal = if (isPicked) selectedLocal - f.absolutePath else selectedLocal + f.absolutePath
                                                }
                                            },
                                            onCheckClick = {
                                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                selectedLocal = if (isPicked) selectedLocal - f.absolutePath else selectedLocal + f.absolutePath
                                            },
                                        )
                                    }
                                }
                                FastScrollbar(
                                    listState = localListState,
                                    totalItems = localItems.size,
                                    modifier = Modifier.align(Alignment.CenterEnd),
                                )
                            }
                        }
                    }

                    if (selectedLocal.isNotEmpty()) {
                        val chosenFiles = remember(selectedLocal) { selectedLocal.map { File(it) } }
                        val chosenBytes = remember(selectedLocal, localSizeMap) { selectedLocal.sumOf { localSizeMap[it] ?: 0L } }
                        val targetLabel = if (sendToCurrentRemoteFolder && remotePath != "/") remotePath else "/Download/CronosManager"
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .liquidGlass(20.dp)
                                .border(0.9.dp, CronosCyan.copy(alpha = 0.32f), RoundedCornerShape(20.dp))
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = buildString {
                                        append("${chosenFiles.size} selected")
                                        if (chosenBytes > 0L) append(" · ${formatBytes(chosenBytes)}")
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = CronosCyan,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.weight(1f),
                                )
                                if (remotePath != "/") {
                                    GlassChip(
                                        text = if (sendToCurrentRemoteFolder) "To: ${remotePath.substringAfterLast('/')}" else "To: Inbox",
                                        selected = sendToCurrentRemoteFolder,
                                        onClick = { sendToCurrentRemoteFolder = !sendToCurrentRemoteFolder },
                                    )
                                    Spacer(Modifier.width(6.dp))
                                }
                                GlassChip(text = "Clear", onClick = { selectedLocal = emptySet() })
                            }
                            PrimaryButton(
                                text = "Send to ${peerDeviceName ?: host}",
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !isTransferBusy,
                                icon = Icons.Rounded.Upload,
                                onClick = { startSendFiles(chosenFiles, cut = false) },
                            )
                            Text(
                                text = "Destination: $targetLabel",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    } else {
                        Text(
                            text = "Tap any file or folder check icon to send straight to ${peerDeviceName ?: host}.",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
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
                        val activeServerTransfer = serverActivity.activeTransfer
                        AnimatedVisibility(
                            visible = activeServerTransfer != null,
                            enter = cronosDockEnter(),
                            exit = cronosDockExit(),
                        ) {
                            activeServerTransfer?.let { sx ->
                                ServerLiveTransferCard(transfer = sx)
                            }
                        }

                        if (status.running && (serverActivity.connectedPeers > 0 || serverActivity.recentHistory.isNotEmpty())) {
                            ServerActivitySummaryCard(activity = serverActivity)
                        }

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
                                    text = if (status.running) "Ready to share" else "Start Quick Share",
                                    style = MaterialTheme.typography.titleLarge,
                                    color = TextPrimary,
                                    fontWeight = FontWeight.Bold,
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = if (status.running) {
                                        "Scan this QR from another Cronos phone, or connect via IP."
                                    } else {
                                        "Connect both phones to the same 5 GHz Wi-Fi or Hotspot for 100+ MB/s transfers."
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
                                            text = if (status.readOnly) "Download only" else "Send & Receive",
                                            color = if (status.readOnly) CronosCyan else Success,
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
                                        Icon(Icons.Rounded.Lock, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(18.dp))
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
                                        title = "Session PIN",
                                        subtitle = "Auto-filled by QR; keeps random devices out",
                                        checked = requireSessionPin,
                                        onCheckedChange = {
                                            requireSessionPin = it
                                            prefs.edit().putBoolean(KEY_REQUIRE_PIN, it).apply()
                                        },
                                    )
                                    Box(Modifier.fillMaxWidth().height(0.6.dp).background(GlassWhite.copy(alpha = 0.09f)))
                                    LanShareToggleRow(
                                        title = "Download only (Read-only)",
                                        subtitle = "Block the other device from uploading or moving files",
                                        checked = shareReadOnly,
                                        onCheckedChange = {
                                            shareReadOnly = it
                                            prefs.edit().putBoolean(KEY_READ_ONLY, it).apply()
                                        },
                                    )
                                }
                                Spacer(Modifier.height(16.dp))
                                PrimaryButton(
                                    text = "Start Sharing",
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
                    } else {
                        GlassCard(
                            modifier = Modifier.fillMaxWidth(),
                            glow = CronosCyan,
                            contentPadding = PaddingValues(20.dp),
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(64.dp)
                                        .clip(CircleShape)
                                        .background(Brush.linearGradient(listOf(CronosBlue.copy(alpha = 0.25f), CronosCyan.copy(alpha = 0.22f))))
                                        .border(1.dp, CronosCyan.copy(alpha = 0.45f), CircleShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Rounded.QrCodeScanner, null, tint = CronosCyan, modifier = Modifier.size(30.dp))
                                }
                                Spacer(Modifier.height(12.dp))
                                Text("Instant QR Connect", style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = "Point at the QR code shown on the other phone to pair in 1 second.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary,
                                )
                                Spacer(Modifier.height(14.dp))
                                PrimaryButton(
                                    text = if (busy) "Connecting…" else "Scan QR Code",
                                    icon = Icons.Rounded.QrCodeScanner,
                                    modifier = Modifier.fillMaxWidth(),
                                    enabled = !busy,
                                    onClick = { openQrScanner() },
                                )
                            }
                        }

                        GlassCard(
                            modifier = Modifier.fillMaxWidth(),
                            glow = CronosBlue,
                            contentPadding = PaddingValues(18.dp),
                        ) {
                            Text("Or enter IP manually", style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedTextField(
                                    value = host,
                                    onValueChange = { host = it },
                                    modifier = Modifier.weight(1.7f),
                                    label = { Text("IP address") },
                                    placeholder = { Text("192.168.x.x") },
                                    singleLine = true,
                                    enabled = !busy,
                                )
                                OutlinedTextField(
                                    value = portText,
                                    onValueChange = { portText = it.filter(Char::isDigit).take(5) },
                                    modifier = Modifier.weight(0.9f),
                                    label = { Text("Port") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    enabled = !busy,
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
                                enabled = !busy,
                            )
                            Spacer(Modifier.height(14.dp))
                            SecondaryButton(
                                text = if (busy) "Connecting…" else "Connect via IP",
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !busy && host.isNotBlank(),
                                onClick = { connectNow() },
                            )
                        }
                    }
                }
            }
        }

        if (showDestPickerSheet) {
            SaveFolderPickerSheet(
                initialDir = saveDestination,
                onPicked = { dir ->
                    saveDestination = dir
                    showDestPickerSheet = false
                    postNote("Saving received files to ${dir.name}")
                },
                onDismiss = { showDestPickerSheet = false },
            )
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

    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        glow = accent,
        contentPadding = PaddingValues(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.18f)),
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
                Text(
                    text = "${transfer.mode.serverLabel} · $speedText",
                    style = MaterialTheme.typography.titleSmall,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${if (isReceiving) "From" else "To"} ${transfer.peerName}",
                    style = MaterialTheme.typography.labelSmall,
                    color = accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            StatusPill(text = "$pct%", color = accent)
        }
        Spacer(Modifier.height(10.dp))
        LinearProgressIndicator(
            progress = { transfer.fraction },
            modifier = Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(50)),
            color = accent,
            trackColor = Color.White.copy(alpha = 0.08f),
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
            text = if (transfer.totalBytes > 0L) {
                "${formatBytes(transfer.doneBytes)} / ${formatBytes(transfer.totalBytes)}$etaText"
            } else {
                "${formatBytes(transfer.doneBytes)} transferred"
            },
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
        )
    }
}

@Composable
private fun ServerActivitySummaryCard(activity: LanServerActivity) {
    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        glow = Success,
        contentPadding = PaddingValues(14.dp),
    ) {
        if (activity.connectedPeers > 0) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(Success))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "${activity.connectedPeers} ${if (activity.connectedPeers == 1) "device" else "devices"} connected",
                    style = MaterialTheme.typography.labelMedium,
                    color = TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = activity.peerNames.joinToString(", "),
                    style = MaterialTheme.typography.labelSmall,
                    color = CronosCyan,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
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
                    LanTransferMode.Receiving -> "Received"
                    LanTransferMode.ReceivingMove -> "Received"
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.CheckCircle, null, tint = Success, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "$verb ${rec.title}",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "${formatBytes(rec.totalBytes)} · ${formatDuration(rec.durationSec)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary,
                    )
                }
            }
        }
    }
}

@Composable
private fun SharePathBar(
    label: String,
    canGoUp: Boolean,
    busy: Boolean,
    searchOpen: Boolean,
    showSearchButton: Boolean = true,
    onUp: () -> Unit,
    onToggleSearch: () -> Unit,
    onRefresh: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .liquidGlass(15.dp)
            .animateContentSize(spring(dampingRatio = 0.84f, stiffness = 460f))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (canGoUp) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(CronosBlue.copy(alpha = 0.22f))
                    .bounceClick(enabled = !busy, pressedScale = 0.88f, onClick = onUp),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.ArrowUpward, contentDescription = "Back a folder", tint = CronosCyan, modifier = Modifier.size(16.dp))
            }
            Spacer(Modifier.width(8.dp))
        } else {
            Icon(Icons.Rounded.FolderOpen, null, tint = CronosCyan, modifier = Modifier.size(17.dp).padding(start = 2.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = TextPrimary,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (showSearchButton) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(if (searchOpen) CronosCyan.copy(alpha = 0.16f) else Color.Transparent)
                    .bounceClick(pressedScale = 0.86f, onClick = onToggleSearch),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Search, contentDescription = "Filter", tint = if (searchOpen) CronosCyan else TextSecondary, modifier = Modifier.size(16.dp))
            }
            Spacer(Modifier.width(2.dp))
        }
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .bounceClick(enabled = !busy, pressedScale = 0.86f, onClick = onRefresh),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.Refresh, contentDescription = "Refresh", tint = TextSecondary, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun SharePickRow(
    name: String,
    isDirectory: Boolean,
    sizeBytes: Long,
    selected: Boolean,
    divider: Boolean,
    onRowClick: () -> Unit,
    onCheckClick: () -> Unit,
) {
    val style = remoteStyleOf(name, isDirectory)
    val bgMod = if (selected) Modifier.clip(ShareRowShape).background(CronosBlue.copy(alpha = 0.16f)) else Modifier
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(bgMod)
                .clickable(onClick = onRowClick)
                .padding(horizontal = 6.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(ShareThumbShape)
                    .background(style.bg)
                    .clickable(onClick = onCheckClick),
                contentAlignment = Alignment.Center,
            ) {
                Icon(style.icon, contentDescription = null, tint = style.tint, modifier = Modifier.size(20.dp))
                if (selected) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(CronosBlue.copy(alpha = 0.88f))
                            .border(1.3.dp, CronosCyan, ShareThumbShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Check, contentDescription = "Selected", tint = Color.White, modifier = Modifier.size(20.dp))
                    }
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = name,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextPrimary,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (isDirectory) "Folder" else formatBytes(sizeBytes),
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                    maxLines = 1,
                )
            }
            if (isDirectory && !selected) {
                Icon(Icons.Rounded.ChevronRight, null, tint = TextSecondary.copy(alpha = 0.50f), modifier = Modifier.size(18.dp))
            }
        }
        if (divider) {
            Box(Modifier.fillMaxWidth().padding(start = 56.dp).height(0.6.dp).background(GlassWhite.copy(alpha = 0.06f)))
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

    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        glow = accent,
        contentPadding = PaddingValues(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.18f)),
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
            StatusPill(text = "$percent%", color = accent)
        }
        Spacer(Modifier.height(10.dp))
        LinearProgressIndicator(
            progress = { progress.fraction },
            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)),
            color = accent,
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
private fun SaveFolderPickerSheet(
    initialDir: File,
    onPicked: (File) -> Unit,
    onDismiss: () -> Unit,
) {
    val root = remember { Environment.getExternalStorageDirectory() }
    val haptics = LocalHapticFeedback.current
    var currentDir by remember { mutableStateOf(if (initialDir.isDirectory) initialDir else root) }
    var folders by remember { mutableStateOf<List<File>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }

    LaunchedEffect(currentDir) {
        loading = true
        folders = withContext(Dispatchers.IO) {
            currentDir.listFiles()
                ?.filter { it.isDirectory && !it.name.startsWith(".") }
                ?.sortedBy { it.name.lowercase() }
                .orEmpty()
        }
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
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(GlassWhite.copy(alpha = 0.06f))
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (canUp) {
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(CronosBlue.copy(alpha = 0.22f))
                        .bounceClick(pressedScale = 0.88f) { currentDir.parentFile?.let { currentDir = it } },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.ArrowUpward, contentDescription = "Up", tint = CronosCyan, modifier = Modifier.size(15.dp))
                }
                Spacer(Modifier.width(8.dp))
            }
            Text(relPath, style = MaterialTheme.typography.labelMedium, color = CronosCyan, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth().heightIn(min = 160.dp, max = 300.dp)) {
            when {
                loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = CronosCyan, strokeWidth = 2.dp)
                }
                folders.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("No subfolders here.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                }
                else -> LazyColumn(Modifier.fillMaxSize()) {
                    items(folders, key = { it.absolutePath }) { f ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(ShareRowShape)
                                .clickable {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    currentDir = f
                                }
                                .padding(horizontal = 6.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Rounded.Folder, null, tint = CronosCyan, modifier = Modifier.size(20.dp))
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
    heightDp: Int = 40,
    onClick: () -> Unit,
) {
    val textColor by animateColorAsState(
        targetValue = if (selected) onAccentColor() else TextSecondary,
        animationSpec = tween(180),
        label = "lanPillText",
    )
    Box(
        modifier = modifier
            .height(heightDp.dp)
            .clip(RoundedCornerShape(50))
            .bounceClick(pressedScale = 0.96f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = textColor,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@Composable
private fun ShareRadarOrb(active: Boolean) {
    Box(
        modifier = Modifier.size(92.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (active && MotionPrefs.enabled) {
            RadarPulseRings()
        }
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
            Icon(
                imageVector = Icons.Rounded.Wifi,
                contentDescription = null,
                tint = if (active) onAccentColor() else CronosCyan,
                modifier = Modifier.size(30.dp),
            )
        }
    }
}

@Composable
private fun RadarPulseRings() {
    val transition = rememberInfiniteTransition(label = "lanRadar")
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
            .size(92.dp)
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
            .size(92.dp)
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

private data class RemoteTypeStyle(val icon: ImageVector, val tint: Color, val bg: Color)

private val remoteAudioExts = setOf("mp3", "m4a", "flac", "ogg", "wav", "aac", "opus")
private val remoteImageExts = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic")
private val remoteVideoExts = setOf("mp4", "mkv", "webm", "avi", "mov", "3gp", "m4v")
private val remoteWordExts = setOf("doc", "docx", "docm", "odt", "fodt", "rtf")
private val remoteSheetExts = setOf("xls", "xlsx", "xlsm", "ods", "csv", "tsv")
private val remoteSlideExts = setOf("ppt", "pptx", "pptm", "odp")
private val remoteFontExts = setOf("ttf", "otf", "ttc", "woff", "woff2")
private val remoteCodeExts = setOf("ini", "cfg", "conf", "config", "json", "xml", "yaml", "yml", "toml", "kt", "java", "rs", "py", "js", "ts", "c", "cpp", "sh", "lua", "sql", "svg", "svgz")
private val remoteApkExts = setOf("apk", "xapk", "apks", "apkm")

private fun remoteStyleOf(name: String, isDir: Boolean): RemoteTypeStyle {
    if (isDir) return RemoteTypeStyle(Icons.Rounded.Folder, CronosCyan, CronosCyan.copy(alpha = 0.14f))
    val ext = name.substringAfterLast('.', "").lowercase()
    return when {
        ext == "pdf" -> RemoteTypeStyle(Icons.Rounded.PictureAsPdf, Color(0xFFFF6B6B), Color(0xFFFF6B6B).copy(alpha = 0.16f))
        ext == "epub" -> RemoteTypeStyle(Icons.Rounded.MenuBook, Color(0xFF34D399), Color(0xFF34D399).copy(alpha = 0.16f))
        ext in remoteApkExts -> RemoteTypeStyle(Icons.Rounded.Android, Color(0xFF4ADE80), Color(0xFF4ADE80).copy(alpha = 0.16f))
        ext in remoteImageExts -> RemoteTypeStyle(Icons.Rounded.Photo, Color(0xFF60A5FA), Color(0xFF60A5FA).copy(alpha = 0.16f))
        ext in remoteVideoExts -> RemoteTypeStyle(Icons.Rounded.Movie, Color(0xFFA78BFA), Color(0xFFA78BFA).copy(alpha = 0.16f))
        isArchive(name) -> RemoteTypeStyle(Icons.Rounded.Archive, Color(0xFFFBBF24), Color(0xFFFBBF24).copy(alpha = 0.16f))
        ext in remoteWordExts -> RemoteTypeStyle(Icons.Rounded.Description, Color(0xFF60A5FA), Color(0xFF60A5FA).copy(alpha = 0.16f))
        ext in remoteSheetExts -> RemoteTypeStyle(Icons.Rounded.TableChart, Color(0xFF4ADE80), Color(0xFF4ADE80).copy(alpha = 0.16f))
        ext in remoteSlideExts -> RemoteTypeStyle(Icons.Rounded.Slideshow, Color(0xFFFB923C), Color(0xFFFB923C).copy(alpha = 0.16f))
        ext in remoteFontExts -> RemoteTypeStyle(Icons.Rounded.FontDownload, CronosCyan, CronosCyan.copy(alpha = 0.16f))
        ext in remoteAudioExts -> RemoteTypeStyle(Icons.Rounded.Audiotrack, Color(0xFFF472B6), Color(0xFFF472B6).copy(alpha = 0.16f))
        ext in remoteCodeExts -> RemoteTypeStyle(Icons.Rounded.Code, Color(0xFF93C5FD), Color(0xFF93C5FD).copy(alpha = 0.15f))
        else -> RemoteTypeStyle(Icons.Rounded.Description, Color(0xFF9CC7FF), CronosBlue.copy(alpha = 0.16f))
    }
}

private fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText("Cronos LAN Share", text))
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
            Text(title, style = MaterialTheme.typography.bodyMedium, color = TextPrimary, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
        }
        Spacer(Modifier.width(10.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
