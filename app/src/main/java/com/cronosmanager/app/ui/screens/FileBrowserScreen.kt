package com.cronosmanager.app.ui.screens

import com.cronosmanager.app.ui.components.glassTrackColor
import com.cronosmanager.app.ui.components.glassHairlineColor
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.foundation.clickable
import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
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
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.cronosmanager.app.data.BrowserMode
import com.cronosmanager.app.data.FileItem
import com.cronosmanager.app.ui.components.BackCircle
import com.cronosmanager.app.ui.components.FastScrollbar
import com.cronosmanager.app.ui.components.GlassCard
import com.cronosmanager.app.ui.components.GlassChip
import com.cronosmanager.app.ui.components.PrimaryButton
import com.cronosmanager.app.ui.components.SecondaryButton
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary
import com.cronosmanager.app.util.formatBytes
import com.cronosmanager.app.util.formatTime
import com.cronosmanager.app.util.hasStorageAccess
import com.cronosmanager.app.util.requestAllFilesAccess
import com.cronosmanager.app.viewmodel.CronosViewModel
import com.cronosmanager.app.ui.components.bounceClick

private const val ARCHIVE_FOOTER =
    "Showing folders & archives: ZIP, 7Z, TAR, TAR.GZ, TAR.XZ, TAR.ZST, TAR.BZ2, RAR, PKG, .z01 & .001+ sets."
private const val FOLDER_FOOTER =
    "The archive shrinks in place; output can live anywhere on the same volume."

@Composable
fun FileBrowserScreen(
    viewModel: CronosViewModel,
    mode: BrowserMode,
    onBack: () -> Unit,
    onFolderChosen: (String) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var granted by remember { mutableStateOf(hasStorageAccess(context)) }
    val browser by viewModel.browser.collectAsState()

    BackHandler(enabled = granted && browser.parent != null) {
        viewModel.browserUp()
    }

    val legacyPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        granted = hasStorageAccess(context)
        viewModel.refreshBrowserAfterPermission()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val now = hasStorageAccess(context)
                granted = now
                if (now) viewModel.refreshBrowserAfterPermission()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(mode) {
        viewModel.enterBrowser(mode)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 12.dp),
    ) {
        BrowserHeader(mode = mode, onBack = onBack)
        Spacer(Modifier.height(8.dp))

        if (!granted) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                BrowserPermissionCard(
                    onAllow = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            requestAllFilesAccess(context)
                        } else {
                            val permissions = if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
                                arrayOf(
                                    Manifest.permission.READ_EXTERNAL_STORAGE,
                                    Manifest.permission.WRITE_EXTERNAL_STORAGE,
                                )
                            } else {
                                arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
                            }
                            legacyPermission.launch(permissions)
                        }
                    },
                )
            }
            return@Column
        }

        RootChips(
            roots = browser.roots,
            current = browser.current,
            onPick = { viewModel.navigateBrowser(it) },
        )
        Spacer(Modifier.height(6.dp))
        CompactPathBar(path = browser.current, itemCount = browser.items.size)
        Spacer(Modifier.height(6.dp))

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .liquidGlass(20.dp)
                .padding(horizontal = 9.dp, vertical = 6.dp),
        ) {
            when {
                browser.loading -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(
                        color = CronosCyan,
                        strokeWidth = 2.5.dp,
                        trackColor = glassTrackColor(0.08f),
                    )
                }
                browser.error != null -> ErrorPanel(
                    message = browser.error.orEmpty(),
                    onRetry = { viewModel.navigateBrowser(browser.current) },
                )
                else -> CompactFolderList(
                    mode = mode,
                    current = browser.current,
                    parent = browser.parent,
                    entries = browser.items,
                    onNavigate = { viewModel.navigateBrowser(it) },
                    onOpen = { item ->
                        if (item.directory) {
                            viewModel.navigateBrowser(item.path)
                        } else if (item.archive) {
                            viewModel.checkArchive(item.path)
                        }
                    },
                )
            }
        }

        if (mode == BrowserMode.Folder) {
            Spacer(Modifier.height(10.dp))
            PrimaryButton(
                text = "Extract here",
                icon = Icons.Rounded.Upload,
                enabled = browser.current.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
                onClick = { onFolderChosen(browser.current) },
            )
        }
        Spacer(Modifier.height(10.dp))
    }
}

@Composable
private fun BrowserHeader(mode: BrowserMode, onBack: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BackCircle(onClick = onBack)
        Spacer(Modifier.width(12.dp))
        Column {
            Text(
                text = if (mode == BrowserMode.Folder) "Choose destination" else "Choose archive",
                style = MaterialTheme.typography.headlineSmall,
                color = TextPrimary,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = if (mode == BrowserMode.Folder) {
                    "Files are extracted into this folder"
                } else {
                    "Tap any archive or split .001 part"
                },
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
            )
        }
    }
}

@Composable
private fun CompactPathBar(path: String, itemCount: Int) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .liquidGlass(12.dp)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.FolderOpen, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(6.dp))
        Text(
            text = path.ifBlank { "Storage" },
            style = MaterialTheme.typography.labelMedium,
            color = TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        Box(Modifier.clip(RoundedCornerShape(50)).background(CronosCyan.copy(alpha = 0.16f)).padding(horizontal = 8.dp, vertical = 2.dp)) {
            Text(if (itemCount == 1) "1 item" else "$itemCount items", style = MaterialTheme.typography.labelSmall, color = CronosCyan, fontSize = 10.sp)
        }
    }
}

@Composable
private fun RootChips(
    roots: List<com.cronosmanager.app.data.StorageRoot>,
    current: String,
    onPick: (String) -> Unit,
) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(roots, key = { it.path }) { root ->
            GlassChip(
                text = root.label,
                selected = current == root.path,
                onClick = { onPick(root.path) },
            )
        }
    }
}

@Composable
private fun CompactFolderList(
    mode: BrowserMode,
    current: String,
    parent: String?,
    entries: List<FileItem>,
    onNavigate: (String) -> Unit,
    onOpen: (FileItem) -> Unit,
) {
    val listState = rememberLazyListState()
    val totalRows = entries.size + (if (parent != null) 1 else 0)

    LaunchedEffect(current) {
        listState.scrollToItem(0)
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
            if (parent != null) {
                item(key = "up", contentType = "up") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .bounceClick(pressedScale = 0.98f) { onNavigate(parent) }
                            .padding(horizontal = 4.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Upload, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(10.dp))
                        Text("Up one folder", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                    }
                    Box(Modifier.fillMaxWidth().height(0.6.dp).background(glassHairlineColor(0.07f)))
                }
            }
            itemsIndexed(entries, key = { _, item -> item.path }, contentType = { _, _ -> "entry" }) { index, item ->
                CompactBrowserRow(
                    item = item,
                    divider = index < entries.lastIndex,
                    onClick = { onOpen(item) },
                )
            }
            if (entries.isEmpty()) {
                item(key = "empty", contentType = "empty") {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 22.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Text("No archives or folders here.", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                    }
                }
            }
            item(key = "footer", contentType = "footer") {
                Text(
                    text = if (mode == BrowserMode.Archive) ARCHIVE_FOOTER else FOLDER_FOOTER,
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary.copy(alpha = 0.65f),
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 10.dp),
                )
            }
        }
        FastScrollbar(
            listState = listState,
            totalItems = totalRows,
            modifier = Modifier.align(Alignment.CenterEnd),
        )
    }
}

@Composable
private fun CompactBrowserRow(item: FileItem, divider: Boolean, onClick: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onClick()
                }
                .padding(horizontal = 4.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FileThumb(item = item, size = 36.dp)
            Spacer(Modifier.width(11.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextPrimary,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (item.directory) {
                        "Folder"
                    } else {
                        listOf(
                            formatBytes(item.size),
                            formatTime(item.modified).takeIf { it.isNotBlank() },
                        ).filterNotNull().joinToString(" · ")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = TextSecondary.copy(alpha = 0.5f),
                modifier = Modifier.size(18.dp),
            )
        }
        if (divider) {
            Box(Modifier.fillMaxWidth().padding(start = 50.dp).height(0.6.dp).background(glassHairlineColor(0.07f)))
        }
    }
}

@Composable
private fun ErrorPanel(message: String, onRetry: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(18.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text("Cannot read this folder", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        Spacer(Modifier.height(6.dp))
        Text(message, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        Spacer(Modifier.height(14.dp))
        SecondaryButton("Try again", Modifier.fillMaxWidth(), onClick = onRetry)
    }
}

@Composable
private fun BrowserPermissionCard(onAllow: () -> Unit) {
    GlassCard(glow = CronosCyan) {
        Box(
            modifier = Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(CronosCyan.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.Shield, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(24.dp))
        }
        Spacer(Modifier.height(14.dp))
        Text("Storage access is needed", style = MaterialTheme.typography.headlineSmall, color = TextPrimary)
        Spacer(Modifier.height(6.dp))
        Text(
            text = "Cronos Manager needs access to read files and open archives.",
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary,
        )
        Spacer(Modifier.height(16.dp))
        PrimaryButton("Allow access", Modifier.fillMaxWidth(), icon = Icons.Rounded.Storage, onClick = onAllow)
    }
}
