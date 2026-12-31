package com.cronosmanager.app.ui.screens

import com.cronosmanager.app.ui.components.CronosSquishSwitch
import com.cronosmanager.app.ui.components.glassHairlineColor
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.CompareArrows
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cronosmanager.app.data.ApkEditRequest
import com.cronosmanager.app.data.ApkInspection
import com.cronosmanager.app.data.ApkInspector
import com.cronosmanager.app.data.ApkPatchResult
import com.cronosmanager.app.ui.components.CronosBottomSheet
import com.cronosmanager.app.ui.components.GlassChip
import com.cronosmanager.app.ui.components.MotionPrefs
import com.cronosmanager.app.ui.components.PrimaryButton
import com.cronosmanager.app.ui.components.SecondaryButton
import com.cronosmanager.app.ui.components.StatusPill
import com.cronosmanager.app.ui.components.bounceClick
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
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val APK_TABS = listOf("Overview", "Edit & Sign", "Permissions", "Signature")

@Composable
fun ApkInspectorSheet(
    apkPath: String,
    initialTab: Int = 0,
    stagedCompareApkName: String? = null,
    onCompareApk: (() -> Unit)? = null,
    onInstallApk: (String) -> Unit,
    onChanged: () -> Unit,
    onMessage: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    var tab by remember(apkPath) { mutableIntStateOf(initialTab.coerceIn(0, APK_TABS.lastIndex)) }
    var loading by remember(apkPath) { mutableStateOf(true) }
    var loadError by remember(apkPath) { mutableStateOf<String?>(null) }
    var info by remember(apkPath) { mutableStateOf<ApkInspection?>(null) }

    var editPkg by remember(apkPath) { mutableStateOf("") }
    var editAppName by remember(apkPath) { mutableStateOf("") }
    var editVerName by remember(apkPath) { mutableStateOf("") }
    var editVerCode by remember(apkPath) { mutableStateOf("") }
    var editOutputName by remember(apkPath) { mutableStateOf("") }
    var expandRelative by remember(apkPath) { mutableStateOf(true) }
    var renameAuthorities by remember(apkPath) { mutableStateOf(true) }
    var autoSign by remember(apkPath) { mutableStateOf(true) }

    var working by remember(apkPath) { mutableStateOf(false) }
    var workStatus by remember(apkPath) { mutableStateOf("") }
    var workError by remember(apkPath) { mutableStateOf<String?>(null) }
    var patchResult by remember(apkPath) { mutableStateOf<ApkPatchResult?>(null) }
    var permQuery by remember(apkPath) { mutableStateOf("") }

    LaunchedEffect(apkPath) {
        loading = true
        loadError = null
        val res = withContext(Dispatchers.IO) { ApkInspector.inspect(context, File(apkPath)) }
        res
            .onSuccess { data ->
                info = data
                editPkg = data.packageName
                editAppName = data.appName
                editVerName = data.versionName
                editVerCode = if (data.versionCode > 0L) data.versionCode.toString() else ""
                editOutputName = "${File(apkPath).nameWithoutExtension}_mod.apk"
            }
            .onFailure { loadError = it.message ?: "Could not inspect APK." }
        loading = false
    }

    CronosBottomSheet(
        onDismissRequest = { if (!working) onDismiss() },
        glow = CronosCyan,
    ) {
        val data = info
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (data?.icon != null) {
                Image(
                    bitmap = data.icon.asImageBitmap(),
                    contentDescription = data.appName,
                    modifier = Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)),
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Success.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Android, contentDescription = null, tint = Success, modifier = Modifier.size(24.dp))
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = data?.appName ?: File(apkPath).name,
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = data?.packageName?.ifBlank { File(apkPath).name } ?: "Inspecting APK…",
                    style = MaterialTheme.typography.labelSmall,
                    color = CronosCyan,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (data != null) {
                Spacer(Modifier.width(8.dp))
                StatusPill(
                    text = if (data.signatureVerified) "Signed" else "Unsigned",
                    color = if (data.signatureVerified) Success else Warning,
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        ApkTabBar(
            tabs = APK_TABS,
            selected = tab,
            enabled = !working,
            onSelect = { tab = it },
        )

        Spacer(Modifier.height(12.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .heightIn(min = 180.dp, max = 420.dp),
        ) {
            when {
                loading -> Column(
                    modifier = Modifier.fillMaxWidth().height(180.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    CircularProgressIndicator(color = CronosCyan, strokeWidth = 2.5.dp)
                    Spacer(Modifier.height(10.dp))
                    Text("Inspecting manifest, ABIs & signature…", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                }

                loadError != null || data == null -> Box(
                    modifier = Modifier.fillMaxWidth().height(160.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(loadError ?: "Could not read APK.", style = MaterialTheme.typography.bodyMedium, color = Danger)
                }

                tab == 0 -> Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ApkStatTile("Size", formatBytes(data.fileSize), Modifier.weight(1f))
                        ApkStatTile("Version", data.versionName.ifBlank { "—" }, Modifier.weight(1f), highlight = true)
                        ApkStatTile("Code", if (data.versionCode > 0L) data.versionCode.toString() else "—", Modifier.weight(0.8f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ApkStatTile("Min SDK", if (data.minSdk > 0) "API ${data.minSdk}" else "—", Modifier.weight(1f))
                        ApkStatTile("Target SDK", if (data.targetSdk > 0) "API ${data.targetSdk}" else "—", Modifier.weight(1f))
                        ApkStatTile("DEX", "${data.dexCount}", Modifier.weight(0.75f))
                    }

                    ApkInfoGroup {
                        ApkMetaLine("Native ABIs", if (data.abis.isEmpty()) "Universal / Java only" else data.abis.joinToString(", "))
                        ApkMetaLine("Components", "${data.activitiesCount} act · ${data.servicesCount} svc · ${data.receiversCount} rcv · ${data.providersCount} prv")
                        ApkMetaLine("Permissions", "${data.permissions.size} requested")
                        ApkMetaLine("resources.arsc", if (data.arscUncompressed) "Stored (Android 11+ ready)" else "Compressed")
                        ApkMetaLine(
                            "Signature",
                            if (data.signatureVerified) "Verified (${data.schemes.joinToString(" + ").ifBlank { "v1" }})"
                            else (data.signatureError ?: "Not signed"),
                            valueColor = if (data.signatureVerified) Success else Warning,
                        )
                    }

                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (onCompareApk != null) {
                            SecondaryButton(
                                text = if (stagedCompareApkName != null && stagedCompareApkName != data.fileName) "Compare APK" else "Diff APK",
                                icon = Icons.Rounded.CompareArrows,
                                modifier = Modifier.weight(1f),
                                enabled = !working,
                                onClick = {
                                    onDismiss()
                                    onCompareApk()
                                },
                            )
                        }
                        SecondaryButton(
                            text = if (working) "Signing…" else "Auto-Sign",
                            icon = Icons.Rounded.VerifiedUser,
                            modifier = Modifier.weight(1f),
                            enabled = !working,
                            onClick = {
                                working = true
                                workError = null
                                workStatus = "Aligning & signing APK…"
                                scope.launch {
                                    val res = withContext(Dispatchers.IO) {
                                        ApkInspector.signOnly(context, File(apkPath)) { st ->
                                            workStatus = st
                                        }
                                    }
                                    working = false
                                    res
                                        .onSuccess { out ->
                                            onChanged()
                                            onMessage("Signed APK saved: ${out.name}")
                                            patchResult = ApkPatchResult(out, data.packageName, true, 0, 0)
                                            tab = 1
                                        }
                                        .onFailure { err ->
                                            workError = err.message ?: "Signing failed."
                                            tab = 1
                                        }
                                }
                            },
                        )
                    }
                    PrimaryButton(
                        text = "Install APK",
                        icon = Icons.Rounded.InstallMobile,
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !working,
                        onClick = {
                            onDismiss()
                            onInstallApk(apkPath)
                        },
                    )
                }

                tab == 1 -> Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val pkgValid = ApkInspector.isValidPackageName(editPkg)
                    Text("QUICK PRESETS", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item {
                            GlassChip("Clone (.clone)", selected = editPkg == "${data.packageName}.clone") {
                                if (data.packageName.isNotBlank()) {
                                    editPkg = "${data.packageName}.clone"
                                    editOutputName = "${File(apkPath).nameWithoutExtension}_clone.apk"
                                }
                            }
                        }
                        item {
                            GlassChip("AnTuTu Spoof", selected = editPkg == "com.antutu.ABenchMark") {
                                editPkg = "com.antutu.ABenchMark"
                                editOutputName = "${File(apkPath).nameWithoutExtension}_antutu.apk"
                            }
                        }
                        item {
                            GlassChip("Ludashi Spoof", selected = editPkg == "com.ludashi.benchmark") {
                                editPkg = "com.ludashi.benchmark"
                                editOutputName = "${File(apkPath).nameWithoutExtension}_ludashi.apk"
                            }
                        }
                    }

                    OutlinedTextField(
                        value = editPkg,
                        onValueChange = { editPkg = it; patchResult = null; workError = null },
                        label = { Text("Package name") },
                        singleLine = true,
                        enabled = !working,
                        isError = editPkg.isNotBlank() && !pkgValid,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (editPkg.isNotBlank() && !pkgValid) {
                        Text(
                            text = "Use dot-separated segments like com.example.app",
                            style = MaterialTheme.typography.labelSmall,
                            color = Danger,
                        )
                    }

                    OutlinedTextField(
                        value = editAppName,
                        onValueChange = { editAppName = it; patchResult = null },
                        label = { Text("App name (optional override)") },
                        singleLine = true,
                        enabled = !working,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = editVerName,
                            onValueChange = { editVerName = it; patchResult = null },
                            label = { Text("Version name") },
                            singleLine = true,
                            enabled = !working,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = editVerCode,
                            onValueChange = { v -> editVerCode = v.filter { it.isDigit() }; patchResult = null },
                            label = { Text("Version code") },
                            singleLine = true,
                            enabled = !working,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(0.85f),
                        )
                    }

                    OutlinedTextField(
                        value = editOutputName,
                        onValueChange = { editOutputName = it },
                        label = { Text("Output APK filename (original is never touched)") },
                        singleLine = true,
                        enabled = !working,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    ApkInfoGroup {
                        ApkToggleLine(
                            title = "Auto-expand relative classes",
                            subtitle = "Converts .MainActivity to full class path so app won't crash",
                            checked = expandRelative,
                            enabled = !working,
                            onCheckedChange = { expandRelative = it },
                        )
                        ApkToggleLine(
                            title = "Rename providers & permissions",
                            subtitle = "Avoids side-by-side install conflicts with original app",
                            checked = renameAuthorities,
                            enabled = !working,
                            onCheckedChange = { renameAuthorities = it },
                        )
                        ApkToggleLine(
                            title = "Auto-sign with device key (v1 + v2 + v3)",
                            subtitle = "Uses a unique key generated on this device — replaces the original developer signature",
                            checked = autoSign,
                            enabled = !working,
                            onCheckedChange = { autoSign = it },
                            last = true,
                        )
                    }

                    if (autoSign) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Warning.copy(alpha = 0.10f))
                                .border(0.8.dp, Warning.copy(alpha = 0.30f), RoundedCornerShape(12.dp))
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Rounded.Warning, contentDescription = null, tint = Warning, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Re-signing replaces the original app signature. Keep the package renamed to install alongside the original app.",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary,
                            )
                        }
                    }

                    if (working) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(CronosBlue.copy(alpha = 0.14f))
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(color = CronosCyan, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(10.dp))
                            Text(workStatus.ifBlank { "Processing APK…" }, style = MaterialTheme.typography.bodySmall, color = TextPrimary)
                        }
                    }

                    workError?.let { err ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(Danger.copy(alpha = 0.12f))
                                .border(0.8.dp, Danger.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Rounded.Warning, contentDescription = null, tint = Danger, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(err, style = MaterialTheme.typography.bodySmall, color = Danger)
                        }
                    }

                    patchResult?.let { res ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(Success.copy(alpha = 0.12f))
                                .border(0.8.dp, Success.copy(alpha = 0.38f), RoundedCornerShape(16.dp))
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = Success, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = if (res.signed) "Patched & Auto-Signed!" else "Patched (Unsigned)",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = Success,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            Text(
                                text = "${res.outputFile.name} · ${res.packageName}",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextPrimary,
                            )
                            if (res.expandedComponents > 0 || res.renamedAuthorities > 0) {
                                Text(
                                    text = "Expanded ${res.expandedComponents} relative component(s) · Renamed ${res.renamedAuthorities} authority/permission(s)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextSecondary,
                                )
                            }
                            if (res.signed) {
                                PrimaryButton(
                                    text = "Install ${res.outputFile.name}",
                                    icon = Icons.Rounded.InstallMobile,
                                    modifier = Modifier.fillMaxWidth(),
                                    onClick = {
                                        onDismiss()
                                        onInstallApk(res.outputFile.absolutePath)
                                    },
                                )
                            }
                        }
                    }

                    PrimaryButton(
                        text = if (working) "Working…" else if (autoSign) "Patch & Auto-Sign APK" else "Patch APK (Unsigned)",
                        icon = Icons.Rounded.VerifiedUser,
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !working && pkgValid,
                        onClick = {
                            working = true
                            workError = null
                            patchResult = null
                            workStatus = "Reading manifest…"
                            scope.launch {
                                val appNameOverride = editAppName.trim().takeIf { it.isNotEmpty() && it != data.appName }
                                val verNameOverride = editVerName.trim().takeIf { it.isNotEmpty() && it != data.versionName }
                                val verCodeOverride = editVerCode.trim().toIntOrNull()?.takeIf { it.toLong() != data.versionCode }
                                val req = ApkEditRequest(
                                    newPackageName = editPkg.trim(),
                                    newAppName = appNameOverride,
                                    newVersionName = verNameOverride,
                                    newVersionCode = verCodeOverride,
                                    outputFileName = editOutputName.trim(),
                                    expandRelativeNames = expandRelative,
                                    renameAuthorities = renameAuthorities,
                                    autoSign = autoSign,
                                )
                                val res = withContext(Dispatchers.IO) {
                                    ApkInspector.patchAndSign(context, File(apkPath), req) { st ->
                                        workStatus = st
                                    }
                                }
                                working = false
                                res
                                    .onSuccess { result ->
                                        patchResult = result
                                        onChanged()
                                        onMessage("Saved ${result.outputFile.name}")
                                    }
                                    .onFailure { err ->
                                        workError = err.message ?: "Patch failed."
                                    }
                            }
                        },
                    )
                }

                tab == 2 -> Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = permQuery,
                        onValueChange = { permQuery = it },
                        placeholder = { Text("Filter ${data.permissions.size} permissions…", color = TextSecondary) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    val filtered = remember(data.permissions, permQuery) {
                        if (permQuery.isBlank()) data.permissions
                        else data.permissions.filter { it.contains(permQuery.trim(), ignoreCase = true) }
                    }
                    if (filtered.isEmpty()) {
                        Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                            Text("No permissions listed.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        }
                    } else {
                        Column(
                            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            filtered.forEach { perm ->
                                val short = perm.substringAfterLast('.')
                                val sensitive = isSensitivePerm(perm)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(if (sensitive) Warning.copy(alpha = 0.08f) else GlassWhite.copy(alpha = 0.04f))
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Security,
                                        contentDescription = null,
                                        tint = if (sensitive) Warning else CronosCyan,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(short, style = MaterialTheme.typography.labelMedium, color = TextPrimary, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(perm, style = MaterialTheme.typography.labelSmall, color = TextSecondary, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }

                else -> Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ApkInfoGroup {
                        ApkMetaLine(
                            "Verification",
                            if (data.signatureVerified) "Valid (${data.schemes.joinToString(" + ").ifBlank { "v1" }})" else "Failed / Unsigned",
                            valueColor = if (data.signatureVerified) Success else Danger,
                        )
                        data.signatureError?.let { ApkMetaLine("Details", it, valueColor = Warning) }
                    }
                    if (data.certificates.isEmpty()) {
                        Text(
                            text = "No signing certificates found. Use Edit & Sign or Auto-Sign to sign this APK.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                        )
                    } else {
                        data.certificates.forEachIndexed { idx, cert ->
                            ApkInfoGroup {
                                Text("Certificate #${idx + 1}", style = MaterialTheme.typography.labelMedium, color = CronosCyan, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.height(4.dp))
                                ApkMetaLine("Subject", cert.subject)
                                ApkMetaLine("Valid", "${cert.validFrom} → ${cert.validUntil}")
                                Spacer(Modifier.height(6.dp))
                                CertHashCopyRow("SHA-256", cert.sha256) {
                                    clipboard.setText(AnnotatedString(cert.sha256))
                                    onMessage("Copied SHA-256 certificate fingerprint.")
                                }
                                CertHashCopyRow("SHA-1", cert.sha1) {
                                    clipboard.setText(AnnotatedString(cert.sha1))
                                    onMessage("Copied SHA-1 certificate fingerprint.")
                                }
                                CertHashCopyRow("MD5", cert.md5) {
                                    clipboard.setText(AnnotatedString(cert.md5))
                                    onMessage("Copied MD5 certificate fingerprint.")
                                }
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        SecondaryButton("Close", Modifier.fillMaxWidth(), enabled = !working, onClick = onDismiss)
    }
}

private fun isSensitivePerm(perm: String): Boolean {
    val u = perm.uppercase()
    return u.contains("STORAGE") || u.contains("CAMERA") || u.contains("MICROPHONE") ||
        u.contains("RECORD_AUDIO") || u.contains("LOCATION") || u.contains("CONTACTS") ||
        u.contains("SMS") || u.contains("PHONE") || u.contains("INSTALL_PACKAGES") ||
        u.contains("QUERY_ALL_PACKAGES") || u.contains("SYSTEM_ALERT_WINDOW")
}

@Composable
private fun ApkTabBar(
    tabs: List<String>,
    selected: Int,
    enabled: Boolean,
    onSelect: (Int) -> Unit,
) {
    val fgSelected = onAccentColor()
    val animatedIdx by animateFloatAsState(
        targetValue = selected.toFloat(),
        animationSpec = if (MotionPrefs.enabled) spring(dampingRatio = 0.76f, stiffness = 440f) else tween(0),
        label = "apkTabSlide",
    )
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(GlassWhite.copy(alpha = 0.06f))
            .border(0.8.dp, glassHairlineColor(0.09f), RoundedCornerShape(14.dp))
            .padding(3.dp),
    ) {
        val slotWidth = maxWidth / tabs.size
        val slotPx = with(LocalDensity.current) { slotWidth.toPx() }
        val tabBrush = remember(CronosBlue, CronosCyan) { Brush.horizontalGradient(listOf(CronosBlue, CronosCyan)) }
        Box(
            modifier = Modifier
                .width(slotWidth)
                .height(36.dp)
                .graphicsLayer { translationX = animatedIdx * slotPx }
                .clip(RoundedCornerShape(11.dp))
                .background(tabBrush),
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            tabs.forEachIndexed { idx, label ->
                val active = idx == selected
                val color by animateColorAsState(
                    targetValue = if (active) fgSelected else TextSecondary,
                    animationSpec = tween(150),
                    label = "apkTabText",
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(36.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .bounceClick(enabled = enabled, pressedScale = 0.95f) { onSelect(idx) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        color = color,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun ApkStatTile(label: String, value: String, modifier: Modifier, highlight: Boolean = false) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(GlassWhite.copy(alpha = 0.05f))
            .border(0.8.dp, glassHairlineColor(0.08f), RoundedCornerShape(14.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = TextSecondary, fontSize = 9.sp, maxLines = 1)
        Spacer(Modifier.height(2.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall,
            color = if (highlight) CronosCyan else TextPrimary,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ApkInfoGroup(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(GlassWhite.copy(alpha = 0.045f))
            .border(0.8.dp, glassHairlineColor(0.08f), RoundedCornerShape(16.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        content()
    }
}

@Composable
private fun ApkMetaLine(label: String, value: String, valueColor: Color = TextPrimary) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = TextSecondary, modifier = Modifier.width(104.dp))
        Spacer(Modifier.width(8.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = valueColor,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ApkToggleLine(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    last: Boolean = false,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .bounceClick(enabled = enabled, pressedScale = 0.98f) { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.labelLarge, color = TextPrimary, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = TextSecondary, fontSize = 10.sp)
        }
        Spacer(Modifier.width(8.dp))
        CronosSquishSwitch(checked = checked, enabled = enabled, onCheckedChange = onCheckedChange)
    }
    if (!last) {
        Box(Modifier.fillMaxWidth().height(0.6.dp).background(GlassWhite.copy(alpha = 0.08f)))
    }
}

@Composable
private fun CertHashCopyRow(label: String, value: String, onCopy: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(GlassWhite.copy(alpha = 0.05f))
            .bounceClick(pressedScale = 0.97f, onClick = onCopy)
            .padding(horizontal = 9.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = CronosCyan, fontWeight = FontWeight.Bold, modifier = Modifier.width(54.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, fontSize = 10.sp),
            color = TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(6.dp))
        Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy", tint = TextSecondary, modifier = Modifier.size(14.dp))
    }
}

@Composable
fun ApkCompareSheet(
    leftPath: String,
    rightPath: String,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var loading by remember(leftPath, rightPath) { mutableStateOf(true) }
    var error by remember(leftPath, rightPath) { mutableStateOf<String?>(null) }
    var pair by remember(leftPath, rightPath) { mutableStateOf<Pair<ApkInspection, ApkInspection>?>(null) }

    LaunchedEffect(leftPath, rightPath) {
        loading = true
        error = null
        val res = withContext(Dispatchers.IO) {
            runCatching {
                val left = ApkInspector.inspect(context, File(leftPath)).getOrThrow()
                val right = ApkInspector.inspect(context, File(rightPath)).getOrThrow()
                left to right
            }
        }
        res.onSuccess { pair = it }.onFailure { error = it.message ?: "Could not compare APKs." }
        loading = false
    }

    CronosBottomSheet(onDismissRequest = onDismiss, glow = CronosCyan) {
        Text(
            text = "APK Compare",
            style = MaterialTheme.typography.titleLarge,
            color = TextPrimary,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = "${File(leftPath).name}  ↔  ${File(rightPath).name}",
            style = MaterialTheme.typography.labelSmall,
            color = CronosCyan,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(12.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .heightIn(min = 160.dp, max = 420.dp),
        ) {
            when {
                loading -> Column(
                    modifier = Modifier.fillMaxWidth().height(160.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    CircularProgressIndicator(color = CronosCyan, strokeWidth = 2.5.dp)
                    Spacer(Modifier.height(10.dp))
                    Text("Comparing both APKs…", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                }
                error != null || pair == null -> Box(
                    modifier = Modifier.fillMaxWidth().height(140.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(error ?: "Comparison unavailable.", style = MaterialTheme.typography.bodyMedium, color = Danger)
                }
                else -> {
                    val (a, b) = pair ?: return@Box
                    val addedPerms = (b.permissions.toSet() - a.permissions.toSet()).sorted()
                    val removedPerms = (a.permissions.toSet() - b.permissions.toSet()).sorted()
                    val sigA = a.certificates.firstOrNull()?.sha256
                    val sigB = b.certificates.firstOrNull()?.sha256
                    val sigMatch = sigA != null && sigA == sigB

                    Column(
                        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ApkInfoGroup {
                            ApkDiffRow("Package", a.packageName, b.packageName)
                            ApkDiffRow("Version", "${a.versionName} (${a.versionCode})", "${b.versionName} (${b.versionCode})")
                            ApkDiffRow("SDK", "Min ${a.minSdk} / Target ${a.targetSdk}", "Min ${b.minSdk} / Target ${b.targetSdk}")
                            ApkDiffRow("Size", formatBytes(a.fileSize), formatBytes(b.fileSize))
                            ApkDiffRow("ABIs", a.abis.joinToString(", ").ifBlank { "Universal" }, b.abis.joinToString(", ").ifBlank { "Universal" })
                            ApkDiffRow("DEX", "${a.dexCount}", "${b.dexCount}")
                            ApkMetaLine(
                                "Signature",
                                when {
                                    sigA == null && sigB == null -> "Both unsigned"
                                    sigMatch -> "Identical signing key"
                                    else -> "Different signing keys"
                                },
                                valueColor = if (sigMatch) Success else Warning,
                            )
                        }

                        if (addedPerms.isEmpty() && removedPerms.isEmpty()) {
                            ApkInfoGroup {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = Success, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Permissions are identical (${a.permissions.size})", style = MaterialTheme.typography.bodySmall, color = Success)
                                }
                            }
                        } else {
                            ApkInfoGroup {
                                Text(
                                    text = "Permission changes (+${addedPerms.size} / -${removedPerms.size})",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = CronosCyan,
                                    fontWeight = FontWeight.Bold,
                                )
                                addedPerms.forEach { p ->
                                    Text("+ ${p.substringAfterLast('.')}", style = MaterialTheme.typography.labelSmall, color = Success, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                removedPerms.forEach { p ->
                                    Text("- ${p.substringAfterLast('.')}", style = MaterialTheme.typography.labelSmall, color = Danger, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        SecondaryButton("Close", Modifier.fillMaxWidth(), onClick = onDismiss)
    }
}

@Composable
private fun ApkDiffRow(label: String, left: String, right: String) {
    val same = left == right
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
        if (same) {
            Text(left.ifBlank { "—" }, style = MaterialTheme.typography.bodySmall, color = TextPrimary, fontWeight = FontWeight.Medium)
        } else {
            Text("A: ${left.ifBlank { "—" }}", style = MaterialTheme.typography.labelSmall, color = Warning, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("B: ${right.ifBlank { "—" }}", style = MaterialTheme.typography.labelSmall, color = CronosCyan, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
