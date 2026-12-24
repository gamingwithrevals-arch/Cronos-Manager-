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
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.FontDownload
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Photo
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Slideshow
import androidx.compose.material.icons.rounded.Sort
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.Warning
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
import com.cronosmanager.app.lan.LanServerService
import com.cronosmanager.app.lan.LanShare
import com.cronosmanager.app.lan.LanTransfer
import com.cronosmanager.app.lan.LanTransferManager
import com.cronosmanager.app.lan.RemoteEntry
import com.cronosmanager.app.lan.remoteJoin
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

private enum class RemoteSort(val label: String) {
    NameAsc("Name (A → Z)"),
    NameDesc("Name (Z → A)"),
    SizeDesc("Largest first"),
    SizeAsc("Smallest first"),
}

private const val LAN_PREFS = "cronoszip.lan"
private const val KEY_LAST_HOST = "last_host"
private const val KEY_LAST_PORT = "last_port"
private const val KEY_REQUIRE_PIN = "require_session_pin"
private const val KEY_READ_ONLY = "share_read_only"

private val LanRowShape = RoundedCornerShape(12.dp)
private val LanThumbShape = RoundedCornerShape(10.dp)
private val LanBadgeShape = RoundedCornerShape(6.dp)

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
    var selectingMode by remember { mutableStateOf(false) }
    var showHiddenRemote by remember { mutableStateOf(AppPrefs.showHidden) }
    var searchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var remoteSort by remember { mutableStateOf(RemoteSort.NameAsc) }
    var pullRefreshing by remember { mutableStateOf(false) }
    var saveDestination by remember { mutableStateOf(LanTransfer.inbox()) }

    var showSortSheet by remember { mutableStateOf(false) }
    var showRemoteMoreSheet by remember { mutableStateOf(false) }
    var showNewFolderSheet by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }
    var showSendPickerSheet by remember { mutableStateOf(false) }
    var showDestPickerSheet by remember { mutableStateOf(false) }
    var actionEntry by remember { mutableStateOf<RemoteEntry?>(null) }
    var confirmDeleteEntries by remember { mutableStateOf<List<RemoteEntry>>(emptyList()) }

    val remoteListState = rememberLazyListState()

    val visibleEntries = remember(entries, showHiddenRemote, searchQuery, remoteSort) {
        val q = searchQuery.trim()
        val filtered = entries.filter { item ->
            (showHiddenRemote || !item.name.startsWith(".")) &&
                (q.isEmpty() || item.name.contains(q, ignoreCase = true))
        }
        val cmp = when (remoteSort) {
            RemoteSort.NameAsc -> compareBy<RemoteEntry>({ !it.directory }, { it.name.lowercase() })
            RemoteSort.NameDesc -> compareBy<RemoteEntry>({ !it.directory }).thenByDescending { it.name.lowercase() }
            RemoteSort.SizeDesc -> compareBy<RemoteEntry>({ !it.directory }).thenByDescending { it.size }.thenBy { it.name.lowercase() }
            RemoteSort.SizeAsc -> compareBy<RemoteEntry>({ !it.directory }).thenBy { it.size }.thenBy { it.name.lowercase() }
        }
        filtered.sortedWith(cmp)
    }

    val isSelecting = selectingMode || selected.isNotEmpty()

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
                    selectingMode = false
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
                pullRefreshing = false
            }
        }
    }

    suspend fun loadFolder(path: String) {
        val open = remote ?: return
        val list = withContext(Dispatchers.IO) { open.list(path) }
        remotePath = path
        entries = list
        selected = emptySet()
        selectingMode = false
        searchQuery = ""
    }

    BackHandler(enabled = tab == LanTab.Connect && remote != null && (searchOpen || isSelecting || remotePath != "/")) {
        when {
            searchOpen -> {
                searchQuery = ""
                searchOpen = false
            }
            isSelecting -> {
                selected = emptySet()
                selectingMode = false
            }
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
        selectingMode = false
        searchOpen = false
        searchQuery = ""
        note = null
    }

    fun toggleSelectEntry(entry: RemoteEntry) {
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        val next = if (entry.path in selected) selected - entry.path else selected + entry.path
        selected = next
        if (next.isEmpty()) selectingMode = false
    }

    fun handleRowTap(entry: RemoteEntry) {
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        when {
            isSelecting -> toggleSelectEntry(entry)
            entry.directory -> if (!busy) runTask { loadFolder(entry.path) }
            else -> {
                selected = selected + entry.path
            }
        }
    }

    fun startReceiveEntries(chosen: List<RemoteEntry>, move: Boolean) {
        if (remote == null || chosen.isEmpty()) {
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
            destinationDir = saveDestination,
        )
        if (started) {
            selected = emptySet()
            selectingMode = false
            note = null
            noteIsError = false
        } else {
            postNote("A LAN transfer is already running.", error = true)
        }
    }

    fun startSendLocal(localFile: File, cut: Boolean) {
        if (remote == null) return
        if (!localFile.exists()) {
            postNote("Selected item no longer exists.", error = true)
            return
        }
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

    fun pasteClipboardHere() {
        val source = FileClipboard.path
        if (source == null) {
            postNote("Copy a file in Files first, or tap Send file to pick one here.", error = true)
            return
        }
        startSendLocal(File(source), FileClipboard.cut)
    }

    fun deleteRemoteEntries(targets: List<RemoteEntry>) = runTask {
        val open = remote ?: return@runTask
        var deleted = 0
        withContext(Dispatchers.IO) {
            for (item in targets) {
                if (item.directory) open.removeDirectory(item.path) else open.delete(item.path)
                deleted++
            }
        }
        selected = emptySet()
        selectingMode = false
        postNote("Deleted $deleted item(s) on $host.")
        loadFolder(remotePath)
    }

    val isConnectedBrowse = tab == LanTab.Connect && remote != null

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 720.dp)
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = if (isConnectedBrowse) 12.dp else 16.dp, vertical = if (isConnectedBrowse) 8.dp else 12.dp),
            verticalArrangement = Arrangement.spacedBy(if (isConnectedBrowse) 8.dp else 12.dp),
        ) {
            if (!isConnectedBrowse) {
                ScreenHeader(
                    title = "Quick Share (LAN)",
                    subtitle = "High-speed Wi-Fi & hotspot file transfer",
                    onBack = onBack,
                )
            }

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

            if (!isConnectedBrowse) {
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
            }

            if (isConnectedBrowse) {
                // Files-matched Top Bar for connected remote browsing
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(GlassWhite.copy(alpha = 0.07f))
                            .bounceClick(pressedScale = 0.88f, onClick = onBack),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ArrowUpward,
                            contentDescription = "Back",
                            tint = TextPrimary,
                            modifier = Modifier.size(18.dp).graphicsLayer { rotationZ = -90f },
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(Success),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = host,
                                style = MaterialTheme.typography.titleMedium,
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            text = if (busy) "Loading…" else "${visibleEntries.size} ${if (visibleEntries.size == 1) "item" else "items"}",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary,
                            maxLines = 1,
                        )
                    }
                    LanHeaderIcon(
                        icon = Icons.Rounded.Checklist,
                        desc = if (isSelecting) "Exit selection" else "Select items",
                        active = isSelecting,
                    ) {
                        if (isSelecting) {
                            selected = emptySet()
                            selectingMode = false
                        } else {
                            selectingMode = true
                        }
                    }
                    LanHeaderIcon(
                        icon = Icons.Rounded.Search,
                        desc = "Search folder",
                        active = searchOpen,
                    ) {
                        if (searchOpen) {
                            searchQuery = ""
                            searchOpen = false
                        } else {
                            searchOpen = true
                        }
                    }
                    LanHeaderIcon(
                        icon = Icons.Rounded.Sort,
                        desc = "Sort",
                        active = remoteSort != RemoteSort.NameAsc,
                    ) { showSortSheet = true }
                    LanHeaderIcon(
                        icon = Icons.Rounded.MoreVert,
                        desc = "More options",
                        active = false,
                    ) { showRemoteMoreSheet = true }
                    LanHeaderIcon(
                        icon = Icons.Rounded.LinkOff,
                        desc = "Disconnect",
                        active = false,
                        tint = Danger,
                    ) { disconnect() }
                }

                // Files-matched Breadcrumb Path Bar
                RemoteBreadcrumbBar(
                    remotePath = remotePath,
                    busy = busy,
                    onUp = { if (!busy && remotePath != "/") runTask { loadFolder(remoteParent(remotePath)) } },
                    onNavigate = { target -> if (!busy && target != remotePath) runTask { loadFolder(target) } },
                    onRefresh = { if (!busy) runTask { loadFolder(remotePath) } },
                )

                // Collapsible Search Bar
                AnimatedVisibility(
                    visible = searchOpen,
                    enter = fadeIn(tween(150)) + expandVertically(),
                    exit = fadeOut(tween(120)) + shrinkVertically(),
                ) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("Filter items in this folder…", color = TextSecondary) },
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
                        .background((if (noteIsError) Danger else CronosCyan).copy(alpha = 0.12f))
                        .border(0.8.dp, (if (noteIsError) Danger else CronosCyan).copy(alpha = 0.34f), RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (noteIsError) Danger else TextPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Dismiss",
                        tint = TextSecondary,
                        modifier = Modifier
                            .size(16.dp)
                            .clickable { note = null },
                    )
                }
            }

            if (isConnectedBrowse) {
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
                            visibleEntries.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text(
                                    text = if (searchQuery.isNotBlank()) "No matching items."
                                    else if (entries.isNotEmpty() && !showHiddenRemote) "Only hidden items here. Enable Show hidden in ⋮."
                                    else "This folder is empty.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary,
                                )
                            }
                            else -> {
                                LazyColumn(
                                    state = remoteListState,
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(top = 2.dp, bottom = 12.dp),
                                ) {
                                    if (remotePath != "/" && searchQuery.isBlank()) {
                                        item(key = "..remote_up..", contentType = "up") {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(LanRowShape)
                                                    .clickable(enabled = !busy) {
                                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                        runTask { loadFolder(remoteParent(remotePath)) }
                                                    }
                                                    .padding(horizontal = 6.dp, vertical = 9.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(36.dp)
                                                        .clip(LanThumbShape)
                                                        .background(CronosBlue.copy(alpha = 0.16f)),
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    Icon(Icons.Rounded.ArrowUpward, null, tint = CronosCyan, modifier = Modifier.size(18.dp))
                                                }
                                                Spacer(Modifier.width(12.dp))
                                                Text(
                                                    text = "Up one folder",
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = TextSecondary,
                                                    fontWeight = FontWeight.Medium,
                                                )
                                            }
                                        }
                                    }
                                    itemsIndexed(
                                        items = visibleEntries,
                                        key = { _, item -> item.path },
                                        contentType = { _, item -> if (item.directory) "dir" else "file" },
                                    ) { index, entry ->
                                        RemoteEntryRow(
                                            entry = entry,
                                            selecting = isSelecting,
                                            checked = entry.path in selected,
                                            divider = index < visibleEntries.lastIndex,
                                            onTap = { handleRowTap(entry) },
                                            onIconTap = { toggleSelectEntry(entry) },
                                            onMore = {
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                actionEntry = entry
                                            },
                                        )
                                    }
                                }
                                FastScrollbar(
                                    listState = remoteListState,
                                    totalItems = visibleEntries.size + (if (remotePath != "/") 1 else 0),
                                    modifier = Modifier.align(Alignment.CenterEnd),
                                )
                            }
                        }
                    }
                }

                // Smart Context-Aware Bottom Dock (Selection Dock OR Quick Send + New Folder Bar)
                if (selected.isNotEmpty()) {
                    val chosenEntries = remember(visibleEntries, entries, selected) {
                        entries.filter { it.path in selected }
                    }
                    val chosenBytes = remember(chosenEntries) {
                        chosenEntries.sumOf { if (it.directory) 0L else it.size.coerceAtLeast(0L) }
                    }
                    val allVisibleSelected = visibleEntries.isNotEmpty() && visibleEntries.all { it.path in selected }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .liquidGlass(20.dp)
                            .border(0.9.dp, CronosCyan.copy(alpha = 0.30f), RoundedCornerShape(20.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = buildString {
                                    append("${selected.size} selected")
                                    if (chosenBytes > 0L) append(" · ${formatBytes(chosenBytes)}")
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = CronosCyan,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            GlassChip(
                                text = "→ ${saveDestination.name}",
                                selected = false,
                                onClick = { showDestPickerSheet = true },
                            )
                            Spacer(Modifier.width(6.dp))
                            GlassChip(
                                text = if (allVisibleSelected) "Clear" else "All",
                                selected = allVisibleSelected,
                                onClick = {
                                    if (allVisibleSelected) {
                                        selected = emptySet()
                                        selectingMode = false
                                    } else {
                                        selected = visibleEntries.map { it.path }.toSet()
                                    }
                                },
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PrimaryButton(
                                text = "Receive",
                                modifier = Modifier.weight(1f),
                                enabled = !isTransferBusy,
                                icon = Icons.Rounded.Download,
                                onClick = { startReceiveEntries(chosenEntries, move = false) },
                            )
                            SecondaryButton(
                                text = "Move",
                                modifier = Modifier.weight(0.85f),
                                enabled = !isTransferBusy,
                                icon = Icons.Rounded.DriveFileMove,
                                onClick = { startReceiveEntries(chosenEntries, move = true) },
                            )
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(Danger.copy(alpha = 0.14f))
                                    .border(0.8.dp, Danger.copy(alpha = 0.36f), RoundedCornerShape(16.dp))
                                    .bounceClick(enabled = !isTransferBusy, pressedScale = 0.90f) {
                                        confirmDeleteEntries = chosenEntries
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete on device", tint = Danger, modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                } else {
                    val clipPath = FileClipboard.path
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (clipPath != null) {
                            val clipName = remember(clipPath) { File(clipPath).name }
                            PrimaryButton(
                                text = "Send $clipName",
                                modifier = Modifier.weight(1f),
                                enabled = !isTransferBusy,
                                icon = Icons.Rounded.Upload,
                                onClick = { pasteClipboardHere() },
                            )
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(GlassWhite.copy(alpha = 0.08f))
                                    .border(0.8.dp, GlassWhite.copy(alpha = 0.12f), RoundedCornerShape(16.dp))
                                    .bounceClick(enabled = !isTransferBusy, pressedScale = 0.90f) { showSendPickerSheet = true },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Rounded.FolderOpen, contentDescription = "Pick another file to send", tint = CronosCyan, modifier = Modifier.size(20.dp))
                            }
                        } else {
                            PrimaryButton(
                                text = "Send file or folder",
                                modifier = Modifier.weight(1f),
                                enabled = !isTransferBusy,
                                icon = Icons.Rounded.Upload,
                                onClick = { showSendPickerSheet = true },
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(GlassWhite.copy(alpha = 0.08f))
                                .border(0.8.dp, GlassWhite.copy(alpha = 0.12f), RoundedCornerShape(16.dp))
                                .bounceClick(enabled = !isTransferBusy, pressedScale = 0.90f) {
                                    newFolderName = ""
                                    showNewFolderSheet = true
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.CreateNewFolder, contentDescription = "New folder on device", tint = TextPrimary, modifier = Modifier.size(20.dp))
                        }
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

    if (showSortSheet) {
        CronosBottomSheet(onDismissRequest = { showSortSheet = false }, glow = CronosCyan) {
            Text("Sort remote files", style = MaterialTheme.typography.titleLarge, color = TextPrimary, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            RemoteSort.entries.forEach { mode ->
                val picked = mode == remoteSort
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (picked) CronosBlue.copy(alpha = 0.22f) else GlassWhite.copy(alpha = 0.05f))
                        .bounceClick(pressedScale = 0.96f) {
                            remoteSort = mode
                            showSortSheet = false
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = mode.label,
                        style = MaterialTheme.typography.titleSmall,
                        color = if (picked) TextPrimary else TextSecondary,
                        fontWeight = if (picked) FontWeight.SemiBold else FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    if (picked) {
                        Icon(Icons.Rounded.Check, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }

    if (showRemoteMoreSheet) {
        CronosBottomSheet(onDismissRequest = { showRemoteMoreSheet = false }, glow = CronosCyan) {
            Text("Remote options", style = MaterialTheme.typography.titleLarge, color = TextPrimary, fontWeight = FontWeight.Bold)
            Text("Connected to $host", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 3.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(GlassWhite.copy(alpha = 0.05f))
                    .bounceClick(pressedScale = 0.97f) { showHiddenRemote = !showHiddenRemote }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Visibility, null, tint = CronosCyan, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Show hidden files", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                    Text("Display dot-files like .trash or .config", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                }
                Switch(checked = showHiddenRemote, onCheckedChange = { showHiddenRemote = it })
            }
            LanSheetRow(
                icon = Icons.Rounded.CreateNewFolder,
                title = "New folder on device",
                subtitle = "Create a folder inside $remotePath",
            ) {
                showRemoteMoreSheet = false
                newFolderName = ""
                showNewFolderSheet = true
            }
            LanSheetRow(
                icon = Icons.Rounded.FolderOpen,
                title = "Save received files to…",
                subtitle = saveDestination.name,
            ) {
                showRemoteMoreSheet = false
                showDestPickerSheet = true
            }
            LanSheetRow(
                icon = Icons.Rounded.Upload,
                title = "Send file or folder from phone",
                subtitle = "Upload straight into $remotePath",
            ) {
                showRemoteMoreSheet = false
                showSendPickerSheet = true
            }
            LanSheetRow(
                icon = Icons.Rounded.LinkOff,
                title = "Disconnect",
                subtitle = "Close browse session with $host",
                tint = Danger,
            ) {
                showRemoteMoreSheet = false
                disconnect()
            }
            Spacer(Modifier.height(10.dp))
            SecondaryButton("Close", Modifier.fillMaxWidth()) { showRemoteMoreSheet = false }
        }
    }

    if (showNewFolderSheet) {
        CronosBottomSheet(onDismissRequest = { showNewFolderSheet = false }, glow = CronosCyan) {
            Text("New remote folder", style = MaterialTheme.typography.titleLarge, color = TextPrimary, fontWeight = FontWeight.Bold)
            Text("Inside $remotePath on $host", style = MaterialTheme.typography.bodySmall, color = TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = newFolderName,
                onValueChange = { newFolderName = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Folder name", color = TextSecondary) },
                singleLine = true,
            )
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton("Cancel", Modifier.weight(1f)) { showNewFolderSheet = false }
                PrimaryButton("Create", Modifier.weight(1f), enabled = newFolderName.isNotBlank() && !busy) {
                    val name = newFolderName.trim()
                    val targetDir = remoteJoin(remotePath, name)
                    showNewFolderSheet = false
                    runTask {
                        val open = remote ?: return@runTask
                        withContext(Dispatchers.IO) { open.mkdir(targetDir) }
                        postNote("Created $name on $host.")
                        loadFolder(remotePath)
                    }
                }
            }
        }
    }

    actionEntry?.let { item ->
        CronosBottomSheet(onDismissRequest = { actionEntry = null }, glow = CronosCyan) {
            Text(item.name, style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(if (item.directory) "Remote folder" else formatBytes(item.size), style = MaterialTheme.typography.labelSmall, color = TextSecondary)
            Spacer(Modifier.height(10.dp))
            LanSheetRow(Icons.Rounded.Download, "Receive to phone", "Save into ${saveDestination.name}", CronosCyan) {
                actionEntry = null
                startReceiveEntries(listOf(item), move = false)
            }
            LanSheetRow(Icons.Rounded.DriveFileMove, "Move to phone", "Receive then delete from $host", CronosBlue) {
                actionEntry = null
                startReceiveEntries(listOf(item), move = true)
            }
            LanSheetRow(Icons.Rounded.Checklist, "Select") {
                actionEntry = null
                selectingMode = true
                selected = selected + item.path
            }
            LanSheetRow(Icons.Rounded.DeleteOutline, "Delete on $host", tint = Danger) {
                actionEntry = null
                confirmDeleteEntries = listOf(item)
            }
            Spacer(Modifier.height(8.dp))
            SecondaryButton("Close", Modifier.fillMaxWidth()) { actionEntry = null }
        }
    }

    if (confirmDeleteEntries.isNotEmpty()) {
        val count = confirmDeleteEntries.size
        val label = if (count == 1) confirmDeleteEntries.first().name else "$count items"
        CronosBottomSheet(onDismissRequest = { confirmDeleteEntries = emptyList() }, glow = Danger) {
            Text("Delete on $host?", style = MaterialTheme.typography.titleLarge, color = TextPrimary, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Permanently delete $label on the connected device? Non-empty folders require deleting contents first.",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
            )
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton("Cancel", Modifier.weight(1f)) { confirmDeleteEntries = emptyList() }
                PrimaryButton("Delete", Modifier.weight(1f)) {
                    val targets = confirmDeleteEntries
                    confirmDeleteEntries = emptyList()
                    deleteRemoteEntries(targets)
                }
            }
        }
    }

    if (showSendPickerSheet) {
        LocalPickerSheet(
            title = "Send to $host",
            subtitle = "Tap any file or tap Send on a folder to upload into $remotePath",
            pickFolderOnly = false,
            initialDir = Environment.getExternalStorageDirectory(),
            onPicked = { chosenFile ->
                showSendPickerSheet = false
                startSendLocal(chosenFile, cut = false)
            },
            onDismiss = { showSendPickerSheet = false },
        )
    }

    if (showDestPickerSheet) {
        LocalPickerSheet(
            title = "Save received files to",
            subtitle = "Choose where downloaded LAN files are saved on this phone",
            pickFolderOnly = true,
            initialDir = saveDestination,
            onPicked = { chosenDir ->
                saveDestination = chosenDir
                showDestPickerSheet = false
                postNote("Saving received files to ${chosenDir.name}.")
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
    val etaText = if (progress.etaSeconds > 0L) " · ${formatDuration(progress.etaSeconds)} left" else ""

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
private fun LanHeaderIcon(
    icon: ImageVector,
    desc: String,
    active: Boolean,
    tint: Color = TextPrimary,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(if (active) CronosCyan.copy(alpha = 0.16f) else Color.Transparent)
            .bounceClick(pressedScale = 0.88f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = desc,
            tint = if (active) CronosCyan else tint,
            modifier = Modifier.size(19.dp),
        )
    }
}

private data class RemoteCrumb(val label: String, val path: String)

private fun buildRemoteCrumbs(path: String): List<RemoteCrumb> {
    val clean = path.trim().ifEmpty { "/" }
    val out = mutableListOf(RemoteCrumb("Device", "/"))
    if (clean == "/") return out
    var acc = ""
    for (seg in clean.trim('/').split('/')) {
        if (seg.isBlank()) continue
        acc = "$acc/$seg"
        out.add(RemoteCrumb(seg, acc))
    }
    return out
}

@Composable
private fun RemoteBreadcrumbBar(
    remotePath: String,
    busy: Boolean,
    onUp: () -> Unit,
    onNavigate: (String) -> Unit,
    onRefresh: () -> Unit,
) {
    val crumbs = remember(remotePath) { buildRemoteCrumbs(remotePath) }
    val canGoUp = remotePath != "/"
    val rowState = rememberLazyListState()
    LaunchedEffect(crumbs.size, remotePath) {
        if (crumbs.isNotEmpty()) {
            if (MotionPrefs.enabled) rowState.animateScrollToItem(crumbs.lastIndex) else rowState.scrollToItem(crumbs.lastIndex)
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .liquidGlass(15.dp)
            .animateContentSize(spring(dampingRatio = 0.84f, stiffness = 460f))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AnimatedVisibility(
            visible = canGoUp,
            enter = fadeIn(tween(150)) + expandHorizontally(tween(180)),
            exit = fadeOut(tween(120)) + shrinkHorizontally(tween(150)),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(CronosBlue.copy(alpha = 0.22f))
                        .bounceClick(enabled = !busy, pressedScale = 0.88f, onClick = onUp),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.ArrowUpward, contentDescription = "Up one folder", tint = CronosCyan, modifier = Modifier.size(16.dp))
                }
                Spacer(Modifier.width(7.dp))
            }
        }
        if (!canGoUp) {
            Icon(Icons.Rounded.FolderOpen, null, tint = CronosCyan, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(7.dp))
        }
        LazyRow(
            state = rowState,
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            itemsIndexed(crumbs, key = { idx, c -> "${c.path}#$idx" }) { idx, crumb ->
                val isLast = idx == crumbs.lastIndex
                Text(
                    text = crumb.label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isLast) TextPrimary else TextSecondary,
                    fontWeight = if (isLast) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .bounceClick(enabled = !isLast && !busy, pressedScale = 0.94f) { onNavigate(crumb.path) }
                        .padding(horizontal = 5.dp, vertical = 3.dp),
                )
                if (!isLast) {
                    Icon(
                        imageVector = Icons.Rounded.ChevronRight,
                        contentDescription = null,
                        tint = TextSecondary.copy(alpha = 0.50f),
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
        }
        Spacer(Modifier.width(4.dp))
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RemoteEntryRow(
    entry: RemoteEntry,
    selecting: Boolean,
    checked: Boolean,
    divider: Boolean,
    onTap: () -> Unit,
    onIconTap: () -> Unit,
    onMore: () -> Unit,
) {
    val style = remoteStyleOf(entry.name, entry.directory)
    val isArch = remember(entry.name, entry.directory) { !entry.directory && isArchive(entry.name) }
    val badge = remember(entry.name, isArch) {
        if (isArch) entry.name.substringAfterLast('.', "").uppercase().take(4) else ""
    }
    val rowBgMod = if (checked) {
        Modifier.clip(LanRowShape).background(CronosBlue.copy(alpha = 0.16f))
    } else {
        Modifier
    }

    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(rowBgMod)
                .combinedClickable(
                    onClick = onTap,
                    onLongClick = onMore,
                )
                .padding(horizontal = 6.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(LanThumbShape)
                    .background(style.bg)
                    .combinedClickable(
                        onClick = onIconTap,
                        onLongClick = onMore,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = style.icon,
                    contentDescription = null,
                    tint = style.tint,
                    modifier = Modifier.size(19.dp),
                )
                if (selecting) {
                    if (checked) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(CronosBlue.copy(alpha = 0.86f))
                                .border(1.3.dp, CronosCyan, LanThumbShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.Check, contentDescription = "Selected", tint = Color.White, modifier = Modifier.size(20.dp))
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .border(1.1.dp, TextSecondary.copy(alpha = 0.42f), LanThumbShape),
                        )
                    }
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.name,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextPrimary,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (entry.directory) "Folder" else formatBytes(entry.size),
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                    maxLines = 1,
                )
            }
            if (!selecting) {
                if (badge.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .padding(end = 4.dp)
                            .clip(LanBadgeShape)
                            .background(CronosCyan.copy(alpha = 0.14f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(badge, style = MaterialTheme.typography.labelSmall, color = CronosCyan, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    }
                }
                if (entry.directory) {
                    Icon(Icons.Rounded.ChevronRight, null, tint = TextSecondary.copy(alpha = 0.45f), modifier = Modifier.size(17.dp))
                }
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onMore),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.MoreVert, contentDescription = "Item actions", tint = TextSecondary, modifier = Modifier.size(18.dp))
                }
            }
        }
        if (divider) {
            Box(Modifier.fillMaxWidth().padding(start = 54.dp).height(0.6.dp).background(GlassWhite.copy(alpha = 0.06f)))
        }
    }
}

@Composable
private fun LanSheetRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    tint: Color = CronosCyan,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(GlassWhite.copy(alpha = 0.05f))
            .bounceClick(pressedScale = 0.97f, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = if (tint == Danger) Danger else TextPrimary)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun LocalPickerSheet(
    title: String,
    subtitle: String,
    pickFolderOnly: Boolean,
    initialDir: File,
    onPicked: (File) -> Unit,
    onDismiss: () -> Unit,
) {
    val root = remember { Environment.getExternalStorageDirectory() }
    val haptics = LocalHapticFeedback.current
    var currentDir by remember { mutableStateOf(if (initialDir.isDirectory) initialDir else root) }
    var items by remember { mutableStateOf<List<File>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }

    LaunchedEffect(currentDir) {
        loading = true
        val showHidden = AppPrefs.showHidden
        items = withContext(Dispatchers.IO) {
            currentDir.listFiles()
                ?.filter { f ->
                    (showHidden || !f.name.startsWith(".")) &&
                        (!pickFolderOnly || f.isDirectory)
                }
                ?.sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() }))
                .orEmpty()
        }
        loading = false
    }

    val canUp = currentDir.absolutePath != root.absolutePath && currentDir.parentFile != null
    val displayRel = remember(currentDir) {
        val p = currentDir.absolutePath
        when {
            p == root.absolutePath -> "Internal"
            p.startsWith("${root.absolutePath}/") -> "Internal / ${p.removePrefix("${root.absolutePath}/")}"
            else -> p
        }
    }

    CronosBottomSheet(onDismissRequest = onDismiss, glow = CronosCyan) {
        Text(title, style = MaterialTheme.typography.titleLarge, color = TextPrimary, fontWeight = FontWeight.Bold)
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        Spacer(Modifier.height(10.dp))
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
            Text(
                text = displayRel,
                style = MaterialTheme.typography.labelMedium,
                color = CronosCyan,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(8.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 180.dp, max = 340.dp),
        ) {
            when {
                loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = CronosCyan, strokeWidth = 2.dp)
                }
                items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = if (pickFolderOnly) "No subfolders here." else "This folder is empty.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                    )
                }
                else -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(items, key = { it.absolutePath }) { f ->
                        val st = remoteStyleOf(f.name, f.isDirectory)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(LanRowShape)
                                .clickable {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    if (f.isDirectory) currentDir = f else onPicked(f)
                                }
                                .padding(horizontal = 6.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(LanThumbShape)
                                    .background(st.bg),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(st.icon, contentDescription = null, tint = st.tint, modifier = Modifier.size(18.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = f.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = if (f.isDirectory) "Folder" else formatBytes(f.length()),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextSecondary,
                                )
                            }
                            if (f.isDirectory && !pickFolderOnly) {
                                GlassChip(
                                    text = "Send",
                                    selected = false,
                                    onClick = { onPicked(f) },
                                )
                            } else if (f.isDirectory) {
                                Icon(Icons.Rounded.ChevronRight, null, tint = TextSecondary.copy(alpha = 0.5f), modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton("Cancel", Modifier.weight(1f), onClick = onDismiss)
            if (pickFolderOnly) {
                PrimaryButton("Use this folder", Modifier.weight(1.3f)) { onPicked(currentDir) }
            }
        }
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
