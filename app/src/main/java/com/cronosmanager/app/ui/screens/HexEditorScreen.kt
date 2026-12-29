package com.cronosmanager.app.ui.screens

import kotlinx.coroutines.isActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import com.cronosmanager.app.ui.components.glassHairlineColor
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Undo
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cronosmanager.app.data.AppPrefs
import com.cronosmanager.app.data.FileItem
import com.cronosmanager.app.data.HexDoc
import com.cronosmanager.app.data.SafStorage
import com.cronosmanager.app.ui.components.CronosBottomSheet
import com.cronosmanager.app.ui.components.GlassChip
import com.cronosmanager.app.ui.components.LocalChromeVisibilityHost
import com.cronosmanager.app.ui.components.PrimaryButton
import com.cronosmanager.app.ui.components.SecondaryButton
import com.cronosmanager.app.ui.components.bounceClick
import com.cronosmanager.app.ui.components.cronosDockEnter
import com.cronosmanager.app.ui.components.cronosDockExit
import com.cronosmanager.app.ui.theme.CronosBlue
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.Danger
import com.cronosmanager.app.ui.theme.GlassWhite
import com.cronosmanager.app.ui.theme.Ink
import com.cronosmanager.app.ui.theme.IsLightTheme
import com.cronosmanager.app.ui.theme.Success
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary
import com.cronosmanager.app.ui.theme.Warning
import com.cronosmanager.app.util.formatBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val HEX_COLS = 8

/**
 * Streaming 64 KB paged Hex Editor for files of any size (multi-GB .exe/.dll/save files).
 * Supports tap-to-edit bytes, in-place save, undo, go-to-offset (hex/dec), and hex/ASCII find.
 */
@Composable
fun HexEditorScreen(
    item: FileItem,
    onSaved: () -> Unit,
    onMessage: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val chromeHost = LocalChromeVisibilityHost.current

    DisposableEffect(chromeHost, item.path) {
        val token = Any()
        chromeHost?.acquire(token)
        onDispose { chromeHost?.release(token) }
    }

    var doc by remember(item.path) { mutableStateOf<HexDoc?>(null) }
    var loading by remember(item.path) { mutableStateOf(true) }
    var error by remember(item.path) { mutableStateOf<String?>(null) }
    var saving by remember(item.path) { mutableStateOf(false) }
    var selectedOffset by remember(item.path) { mutableLongStateOf(-1L) }
    var editByteOffset by remember { mutableStateOf<Long?>(null) }
    var editHexInput by remember { mutableStateOf("") }
    var showGotoSheet by remember { mutableStateOf(false) }
    var gotoInput by remember { mutableStateOf("") }
    var showFindBar by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }
    var findAsHex by remember { mutableStateOf(true) }
    var findStatus by remember { mutableStateOf<String?>(null) }
    var showUnsavedSheet by remember { mutableStateOf(false) }
    var searchJob by remember(item.path) { mutableStateOf<Job?>(null) }
    val listState = rememberLazyListState()

    DisposableEffect(item.path) {
        onDispose {
            searchJob?.cancel()
            searchJob = null
            runCatching { doc?.close() }
            doc = null
        }
    }

    LaunchedEffect(item.path) {
        loading = true
        error = null
        var openedForCleanup: HexDoc? = null
        val opened = try {
            withContext(Dispatchers.IO) {
                try {
                    val isSaf = SafStorage.isSaf(item.path)
                    val created = HexDoc.open(
                        context = context,
                        path = if (isSaf) null else item.path,
                        uri = if (isSaf) Uri.parse(item.path) else null,
                        allowWrite = true,
                    )
                    openedForCleanup = created
                    if (!isActive) {
                        openedForCleanup = null
                        runCatching { created.close() }
                        throw CancellationException("HexEditor disposed while opening")
                    }
                    Result.success(created)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Result.failure(e)
                }
            }
        } catch (e: CancellationException) {
            val leaked = openedForCleanup
            openedForCleanup = null
            if (leaked != null) runCatching { leaked.close() }
            throw e
        }
        opened.onSuccess { newDoc ->
            openedForCleanup = null
            if (!isActive) {
                runCatching { newDoc.close() }
            } else {
                val prev = doc
                doc = newDoc
                if (prev != null && prev !== newDoc) runCatching { prev.close() }
            }
        }.onFailure {
            openedForCleanup = null
            error = it.message ?: "Could not open file in Hex Editor."
        }
        loading = false
    }

    val activeDoc = doc
    val isDirty = (activeDoc?.edits?.isNotEmpty() == true)

    fun requestClose() {
        if (isDirty) showUnsavedSheet = true else onDismiss()
    }

    BackHandler(enabled = true) { requestClose() }

    fun saveNow(closeAfter: Boolean) {
        val d = activeDoc ?: return
        if (!d.writable || d.edits.isEmpty() || saving) return
        saving = true
        val snapshot = d.edits.toMap()
        scope.launch {
            val res = withContext(Dispatchers.IO) { runCatching { d.save(snapshot) } }
            saving = false
            res.onSuccess { written ->
                d.afterSave()
                onSaved()
                onMessage("Saved $written byte(s) in ${item.name}.")
                if (closeAfter) onDismiss()
            }.onFailure { err ->
                onMessage(err.message ?: "Could not save hex edits.")
            }
        }
    }

    fun runSearch(forward: Boolean) {
        val d = activeDoc ?: return
        val q = findQuery.trim()
        if (q.isEmpty()) return
        val pattern = if (findAsHex) {
            parseHexBytes(q)
        } else {
            q.toByteArray(Charsets.UTF_8)
        }
        if (pattern == null || pattern.isEmpty()) {
            findStatus = "Invalid hex bytes (e.g. 4D 5A 90 00)"
            return
        }
        val start = when {
            selectedOffset < 0L -> if (forward) 0L else (d.length - 1L).coerceAtLeast(0L)
            forward -> (selectedOffset + 1L).coerceAtMost((d.length - 1L).coerceAtLeast(0L))
            else -> (selectedOffset - 1L).coerceAtLeast(0L)
        }
        searchJob?.cancel()
        findStatus = "Searching…"
        searchJob = scope.launch {
            val found = withContext(Dispatchers.IO) {
                d.find(pattern, start, forward, ignoreCase = !findAsHex) { isActive }
            }
            if (found >= 0L) {
                selectedOffset = found
                val rowIdx = (found / HEX_COLS).toInt()
                listState.scrollToItem(rowIdx)
                findStatus = "Found at 0x${found.toString(16).uppercase()}"
            } else {
                findStatus = "No match found."
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(if (AppPrefs.amoled && !IsLightTheme) Color.Black else Ink)
            .pointerInput(Unit) { detectTapGestures(onTap = {}) }
            .safeDrawingPadding()
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HexIconBtn(Icons.AutoMirrored.Rounded.ArrowBack, "Back") { requestClose() }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = buildString {
                        append("HEX · ")
                        append(formatBytes(activeDoc?.length ?: item.size))
                        if (activeDoc != null && !activeDoc.writable) append(" · Read-only")
                        else if (isDirty) append(" · ${activeDoc?.edits?.size ?: 0} edited")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isDirty) Warning else TextSecondary,
                    maxLines = 1,
                )
            }
            if (activeDoc != null && activeDoc.undoDepth > 0) {
                HexIconBtn(Icons.Rounded.Undo, "Undo") {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    activeDoc.undoLast()?.let { off -> selectedOffset = off }
                }
                Spacer(Modifier.width(4.dp))
            }
            HexIconBtn(Icons.Rounded.Search, "Find", tint = if (showFindBar) CronosCyan else TextPrimary) {
                showFindBar = !showFindBar
            }
            Spacer(Modifier.width(4.dp))
            HexIconBtn(Icons.Rounded.MyLocation, "Go to offset") {
                gotoInput = ""
                showGotoSheet = true
            }
            if (activeDoc?.writable == true) {
                Spacer(Modifier.width(4.dp))
                HexIconBtn(
                    icon = Icons.Rounded.Save,
                    desc = "Save",
                    tint = if (isDirty) Success else TextSecondary,
                    enabled = isDirty && !saving,
                ) { saveNow(closeAfter = false) }
            }
        }

        AnimatedVisibility(visible = showFindBar, enter = cronosDockEnter(), exit = cronosDockExit()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .liquidGlass(16.dp)
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = findQuery,
                        onValueChange = { findQuery = it },
                        placeholder = { Text(if (findAsHex) "Hex (e.g. 4D 5A)" else "ASCII text…", fontSize = 12.sp, color = TextSecondary) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    GlassChip(text = if (findAsHex) "HEX" else "TXT", selected = findAsHex) { findAsHex = !findAsHex }
                    HexIconBtn(Icons.Rounded.KeyboardArrowUp, "Previous") { runSearch(false) }
                    HexIconBtn(Icons.Rounded.KeyboardArrowDown, "Next") { runSearch(true) }
                }
                findStatus?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = CronosCyan)
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(if (IsLightTheme) Color.White.copy(alpha = 0.88f) else Color(0xFF0C0C0C))
                .border(
                    0.7.dp,
                    glassHairlineColor(0.07f),
                    RoundedCornerShape(16.dp),
                )
                .padding(horizontal = 8.dp, vertical = 6.dp),
        ) {
            when {
                loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = CronosCyan, strokeWidth = 2.dp)
                }
                error != null -> Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
                    Text(error.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = Danger)
                }
                activeDoc == null || activeDoc.length == 0L -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Empty file (0 bytes).", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                }
                else -> {
                    val totalRows = ((activeDoc.length + HEX_COLS - 1L) / HEX_COLS).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                    val editsSnapshot = activeDoc.edits.size
                    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                        items(totalRows, key = { it }) { rowIdx ->
                            val rowOffset = rowIdx.toLong() * HEX_COLS
                            val rowBytes = remember(rowOffset, editsSnapshot) {
                                IntArray(HEX_COLS) { col ->
                                    val off = rowOffset + col
                                    if (off < activeDoc.length) activeDoc.byteAt(off) else -1
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "%08X".format(rowOffset),
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    color = TextSecondary.copy(alpha = 0.65f),
                                    modifier = Modifier.width(66.dp),
                                )
                                Row(
                                    modifier = Modifier.weight(1f),
                                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                                ) {
                                    for (c in 0 until HEX_COLS) {
                                        val b = rowBytes[c]
                                        val off = rowOffset + c
                                        val edited = activeDoc.edits.containsKey(off)
                                        val picked = off == selectedOffset
                                        if (b >= 0) {
                                            Text(
                                                text = "%02X".format(b),
                                                fontFamily = FontFamily.Monospace,
                                                fontSize = 12.sp,
                                                fontWeight = if (edited || picked) FontWeight.Bold else FontWeight.Normal,
                                                color = when {
                                                    edited -> Warning
                                                    picked -> CronosCyan
                                                    else -> TextPrimary
                                                },
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(4.dp))
                                                    .background(if (picked) CronosBlue.copy(alpha = 0.28f) else Color.Transparent)
                                                    .clickable {
                                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                        selectedOffset = off
                                                        if (activeDoc.writable) {
                                                            editByteOffset = off
                                                            editHexInput = "%02X".format(b)
                                                        }
                                                    }
                                                    .padding(horizontal = 2.dp, vertical = 1.dp),
                                            )
                                        } else {
                                            Text("  ", fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                                        }
                                    }
                                }
                                val ascii = buildString(HEX_COLS) {
                                    for (b in rowBytes) {
                                        if (b < 0) append(' ')
                                        else if (b in 32..126) append(b.toChar())
                                        else append('.')
                                    }
                                }
                                Text(
                                    text = ascii,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.5.sp,
                                    color = CronosCyan.copy(alpha = 0.85f),
                                    modifier = Modifier.padding(start = 6.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    val editingOff = editByteOffset
    if (editingOff != null && activeDoc != null) {
        val parsedVal = editHexInput.trim().toIntOrNull(16)?.takeIf { it in 0..255 }
        CronosBottomSheet(onDismissRequest = { editByteOffset = null }, glow = CronosCyan) {
            Text("Edit byte", style = MaterialTheme.typography.titleLarge, color = TextPrimary, fontWeight = FontWeight.Bold)
            Text(
                text = "Offset 0x${editingOff.toString(16).uppercase()} ($editingOff)",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = editHexInput,
                onValueChange = { s -> editHexInput = s.filter { it in "0123456789abcdefABCDEF" }.take(2).uppercase() },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Hex value (00–FF)") },
                singleLine = true,
            )
            if (parsedVal != null) {
                Spacer(Modifier.height(6.dp))
                val ch = if (parsedVal in 32..126) "'${parsedVal.toChar()}'" else "non-printable"
                Text("Decimal: $parsedVal · ASCII: $ch", style = MaterialTheme.typography.labelSmall, color = CronosCyan)
            }
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton("Cancel", Modifier.weight(1f)) { editByteOffset = null }
                PrimaryButton("Apply", Modifier.weight(1f), enabled = parsedVal != null) {
                    if (parsedVal != null) {
                        activeDoc.set(editingOff, parsedVal)
                        selectedOffset = editingOff
                    }
                    editByteOffset = null
                }
            }
        }
    }

    if (showGotoSheet && activeDoc != null) {
        CronosBottomSheet(onDismissRequest = { showGotoSheet = false }, glow = CronosCyan) {
            Text("Go to offset", style = MaterialTheme.typography.titleLarge, color = TextPrimary, fontWeight = FontWeight.Bold)
            Text("Enter hex (e.g. 0x1A0 or 1A0) up to 0x${(activeDoc.length - 1L).coerceAtLeast(0L).toString(16).uppercase()}.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = gotoInput,
                onValueChange = { gotoInput = it.take(16) },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Hex offset", color = TextSecondary) },
                singleLine = true,
            )
            Spacer(Modifier.height(14.dp))
            val parsedOff = gotoInput.trim().removePrefix("0x").removePrefix("0X").toLongOrNull(16)
            val valid = parsedOff != null && parsedOff in 0L until activeDoc.length
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton("Cancel", Modifier.weight(1f)) { showGotoSheet = false }
                PrimaryButton("Jump", Modifier.weight(1f), enabled = valid) {
                    if (parsedOff != null) {
                        selectedOffset = parsedOff
                        val row = (parsedOff / HEX_COLS).toInt()
                        scope.launch { listState.scrollToItem(row) }
                    }
                    showGotoSheet = false
                }
            }
        }
    }

    if (showUnsavedSheet) {
        CronosBottomSheet(onDismissRequest = { showUnsavedSheet = false }, glow = Warning) {
            Text("Unsaved hex edits", style = MaterialTheme.typography.titleLarge, color = TextPrimary, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text("Save ${activeDoc?.edits?.size ?: 0} modified byte(s) to ${item.name} before closing?", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton("Discard", Modifier.weight(1f)) {
                    showUnsavedSheet = false
                    onDismiss()
                }
                PrimaryButton("Save & Close", Modifier.weight(1.2f)) {
                    showUnsavedSheet = false
                    saveNow(closeAfter = true)
                }
            }
        }
    }
}

private fun parseHexBytes(raw: String): ByteArray? {
    val clean = raw.replace("0x", "", ignoreCase = true).replace(Regex("[\\s,:-]+"), "")
    if (clean.isEmpty() || clean.length % 2 != 0) return null
    val out = ByteArray(clean.length / 2)
    for (i in out.indices) {
        val v = clean.substring(i * 2, i * 2 + 2).toIntOrNull(16) ?: return null
        out[i] = v.toByte()
    }
    return out
}

@Composable
private fun HexIconBtn(
    icon: ImageVector,
    desc: String,
    tint: Color = TextPrimary,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (enabled) GlassWhite.copy(alpha = 0.07f) else Color.Transparent)
            .bounceClick(enabled = enabled, pressedScale = 0.90f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = desc,
            tint = if (enabled) tint else TextSecondary.copy(alpha = 0.35f),
            modifier = Modifier.size(18.dp),
        )
    }
}
