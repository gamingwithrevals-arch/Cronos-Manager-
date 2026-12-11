package com.cronoszip.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.cronoszip.app.data.FileOperations
import com.cronoszip.app.data.ShizukuHelper
import com.cronoszip.app.data.StorageBreakdown
import com.cronoszip.app.data.analyzeStorage
import com.cronoszip.app.data.buildRenamePreview
import com.cronoszip.app.ui.components.GlassChip
import com.cronoszip.app.ui.components.GlassModalCard
import com.cronoszip.app.ui.components.PrimaryButton
import com.cronoszip.app.ui.components.SecondaryButton
import com.cronoszip.app.ui.theme.CronosCyan
import com.cronoszip.app.ui.theme.Danger
import com.cronoszip.app.ui.theme.GlassWhite
import com.cronoszip.app.ui.theme.Success
import com.cronoszip.app.ui.theme.TextPrimary
import com.cronoszip.app.ui.theme.TextSecondary
import com.cronoszip.app.ui.theme.Warning
import com.cronoszip.app.util.formatBytes
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun BatchRenameDialog(
    paths: List<String>,
    onDone: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val files = remember(paths) { paths.map { File(it) }.filter { it.exists() } }
    var prefix by remember { mutableStateOf("") }
    var suffix by remember { mutableStateOf("") }
    var findText by remember { mutableStateOf("") }
    var replaceText by remember { mutableStateOf("") }
    var useNumbering by remember { mutableStateOf(true) }
    var keepExtension by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }

    val preview = remember(files, prefix, suffix, useNumbering, findText, replaceText, keepExtension) {
        buildRenamePreview(
            files = files,
            prefix = prefix,
            suffix = suffix,
            startIndex = if (useNumbering) 1 else -1,
            findText = findText,
            replaceText = replaceText,
            keepExtension = keepExtension,
        )
    }
    val collisions = preview.count { it.collision }

    Dialog(onDismissRequest = { if (!busy) onDismiss() }) {
        GlassModalCard(glow = CronosCyan) {
            Text("Batch rename", style = MaterialTheme.typography.titleLarge, color = TextPrimary)
            Text("${files.size} selected items", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            Spacer(Modifier.height(10.dp))

            Column(modifier = Modifier.heightIn(max = 390.dp).verticalScroll(rememberScrollState())) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = prefix,
                        onValueChange = { prefix = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("Prefix", color = TextSecondary) },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = suffix,
                        onValueChange = { suffix = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("Suffix", color = TextSecondary) },
                        singleLine = true,
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = findText,
                        onValueChange = { findText = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("Find", color = TextSecondary) },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = replaceText,
                        onValueChange = { replaceText = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("Replace", color = TextSecondary) },
                        singleLine = true,
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Add numbering (_01, _02)", style = MaterialTheme.typography.bodySmall, color = TextPrimary)
                    Switch(checked = useNumbering, onCheckedChange = { useNumbering = it })
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Keep file extension", style = MaterialTheme.typography.bodySmall, color = TextPrimary)
                    Switch(checked = keepExtension, onCheckedChange = { keepExtension = it })
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = if (collisions > 0) "Preview ($collisions name conflicts)" else "Preview",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (collisions > 0) Warning else CronosCyan,
                )
                Spacer(Modifier.height(6.dp))
                preview.take(8).forEach { item ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(GlassWhite.copy(alpha = 0.05f))
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = item.source.name,
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = item.targetName,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (item.collision) Warning else TextPrimary,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (preview.size > 8) {
                    Text(
                        text = "+${preview.size - 8} more items",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton("Cancel", Modifier.weight(1f)) { if (!busy) onDismiss() }
                PrimaryButton(
                    text = if (busy) "Renaming…" else "Apply",
                    modifier = Modifier.weight(1f),
                    enabled = !busy && preview.isNotEmpty() && collisions == 0,
                ) {
                    busy = true
                    scope.launch {
                        val renamed = withContext(Dispatchers.IO) {
                            var ok = 0
                            preview.forEach { item ->
                                if (item.targetName != item.source.name) {
                                    if (FileOperations.rename(item.source, item.targetName).isSuccess) ok++
                                }
                            }
                            ok
                        }
                        busy = false
                        onDone("Renamed $renamed of ${preview.size} items.")
                    }
                }
            }
        }
    }
}

@Composable
fun StorageAnalyzerDialog(
    rootPath: String,
    onOpenFolder: (String) -> Unit,
    onDeleteFiles: (List<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    var tab by remember { mutableStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var report by remember { mutableStateOf<StorageBreakdown?>(null) }
    var scanStatus by remember { mutableStateOf("Checking storage root...") }

    LaunchedEffect(rootPath) {
        loading = true
        report = analyzeStorage(File(rootPath)) { status ->
            withContext(Dispatchers.Main) { scanStatus = status }
        }
        loading = false
    }

    Dialog(onDismissRequest = onDismiss) {
        GlassModalCard(glow = CronosCyan) {
            Text("Storage analyzer", style = MaterialTheme.typography.titleLarge, color = TextPrimary)
            Text(
                text = report?.let { "Scanned ${formatBytes(it.totalScannedBytes)}" } ?: scanStatus,
                style = MaterialTheme.typography.bodySmall,
                color = CronosCyan,
            )
            Spacer(Modifier.height(10.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                GlassChip("Folders", selected = tab == 0) { tab = 0 }
                GlassChip("Large", selected = tab == 1) { tab = 1 }
                GlassChip("Duplicates", selected = tab == 2) { tab = 2 }
            }
            Spacer(Modifier.height(10.dp))

            Box(modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp, max = 360.dp)) {
                val data = report
                when {
                    loading || data == null -> Box(
                        modifier = Modifier.fillMaxWidth().height(160.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(color = CronosCyan, strokeWidth = 2.dp)
                    }
                    tab == 0 -> Column(Modifier.verticalScroll(rememberScrollState())) {
                        if (data.folderSizes.isEmpty()) {
                            Text("No subfolders found here.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        } else {
                            data.folderSizes.forEach { (name, size) ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 3.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(GlassWhite.copy(alpha = 0.05f))
                                        .clickable {
                                            onDismiss()
                                            onOpenFolder(File(rootPath, name).absolutePath)
                                        }
                                        .padding(horizontal = 10.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Rounded.Folder, null, tint = CronosCyan, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(10.dp))
                                    Text(
                                        text = name,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(formatBytes(size), style = MaterialTheme.typography.labelSmall, color = CronosCyan)
                                }
                            }
                        }
                    }
                    tab == 1 -> Column(Modifier.verticalScroll(rememberScrollState())) {
                        if (data.largeFiles.isEmpty()) {
                            Text("No files over 100 MB found.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        } else {
                            data.largeFiles.forEach { file ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 3.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(GlassWhite.copy(alpha = 0.05f))
                                        .padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Rounded.InsertDriveFile, null, tint = Warning, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            text = file.name,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = TextPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = formatBytes(file.length()),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = TextSecondary,
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            onDismiss()
                                            onDeleteFiles(listOf(file.absolutePath))
                                        },
                                        modifier = Modifier.size(30.dp),
                                    ) {
                                        Icon(Icons.Rounded.DeleteOutline, "Delete", tint = Danger, modifier = Modifier.size(17.dp))
                                    }
                                }
                            }
                        }
                    }
                    else -> Column(Modifier.verticalScroll(rememberScrollState())) {
                        if (data.duplicateGroups.isEmpty()) {
                            Text("No exact duplicates found.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        } else {
                            data.duplicateGroups.forEach { group ->
                                val sample = group.first()
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 4.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(GlassWhite.copy(alpha = 0.05f))
                                        .padding(10.dp),
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = "${group.size} copies · ${formatBytes(sample.length())}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Warning,
                                            modifier = Modifier.weight(1f),
                                        )
                                        GlassChip("Keep 1") {
                                            onDismiss()
                                            onDeleteFiles(group.drop(1).map { it.absolutePath })
                                        }
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    group.forEach { dup ->
                                        Text(
                                            text = dup.name,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = TextPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            SecondaryButton("Close", Modifier.fillMaxWidth(), onClick = onDismiss)
        }
    }
}

@Composable
fun ShizukuErrorPanel(
    path: String,
    error: String,
    onRefresh: () -> Unit,
) {
    val isProtected = remember(path) { ShizukuHelper.isProtectedAndroidSubdir(path) }
    val running = remember(path) { runCatching { ShizukuHelper.isRunning() }.getOrDefault(false) }
    val granted = remember(path) { runCatching { ShizukuHelper.hasPermission() }.getOrDefault(false) }

    Column(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (isProtected) {
            Icon(
                imageVector = Icons.Rounded.Shield,
                contentDescription = null,
                tint = if (granted) Success else CronosCyan,
                modifier = Modifier.size(28.dp),
            )
            Spacer(Modifier.height(8.dp))
        }
        Text(
            text = error,
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
            textAlign = TextAlign.Center,
        )
        if (isProtected) {
            Spacer(Modifier.height(12.dp))
            when {
                !running -> {
                    Text(
                        text = "Start Shizuku to unlock Android/data and Android/obb.",
                        style = MaterialTheme.typography.labelSmall,
                        color = CronosCyan,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(8.dp))
                    SecondaryButton("Refresh", onClick = onRefresh)
                }
                !granted -> {
                    PrimaryButton("Grant Shizuku") {
                        runCatching { ShizukuHelper.requestPermission() }
                    }
                    Spacer(Modifier.height(8.dp))
                    SecondaryButton("Refresh", onClick = onRefresh)
                }
                else -> {
                    Text(
                        text = "Shizuku permission granted.",
                        style = MaterialTheme.typography.labelSmall,
                        color = Success,
                    )
                    Spacer(Modifier.height(8.dp))
                    SecondaryButton("Refresh", onClick = onRefresh)
                }
            }
        }
    }
}
