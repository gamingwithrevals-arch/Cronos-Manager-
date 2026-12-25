package com.cronosmanager.app.ui.screens

import com.cronosmanager.app.ui.theme.GlassWhite
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import com.cronosmanager.app.util.CrashLog
import com.cronosmanager.app.ui.components.CronosBottomSheet
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import android.Manifest
import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DataUsage
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.cronosmanager.app.BuildConfig
import com.cronosmanager.app.data.AppPrefs
import com.cronosmanager.app.data.AppUpdateInfo
import com.cronosmanager.app.data.AppUpdater
import com.cronosmanager.app.data.PrivilegedAccessStatus
import com.cronosmanager.app.data.PrivilegedFileAccess
import com.cronosmanager.app.data.ShizukuHelper
import com.cronosmanager.app.service.CacheCleanerAccessibilityService
import com.cronosmanager.app.ui.components.GlassCard
import com.cronosmanager.app.ui.components.PrimaryButton
import com.cronosmanager.app.ui.components.ScreenHeader
import com.cronosmanager.app.ui.components.SecondaryButton
import com.cronosmanager.app.ui.components.SectionLabel
import com.cronosmanager.app.ui.components.StatusPill
import com.cronosmanager.app.ui.components.bounceClick
import com.cronosmanager.app.ui.components.staggeredEntrance
import com.cronosmanager.app.ui.theme.CronosBlue
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.Danger
import com.cronosmanager.app.ui.theme.IsLightTheme
import com.cronosmanager.app.ui.theme.Success
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary
import com.cronosmanager.app.ui.theme.Warning
import com.cronosmanager.app.util.hasStorageAccess
import com.cronosmanager.app.util.requestAllFilesAccess
import com.cronosmanager.app.viewmodel.CronosViewModel
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku

@Composable
fun SettingsScreen(
    viewModel: CronosViewModel,
    onOpenTheme: () -> Unit,
) {
    val settings = viewModel.settings
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var storageGranted by remember { mutableStateOf(hasStorageAccess(context)) }
    var notificationsGranted by remember { mutableStateOf(hasNotificationPermission(context)) }
    var installPackagesGranted by remember { mutableStateOf(hasInstallPackagesPermission(context)) }
    var usageStatsGranted by remember { mutableStateOf(hasUsageStatsPermission(context)) }
    var accessStatus by remember { mutableStateOf(PrivilegedAccessStatus()) }
    var checkingAccess by remember { mutableStateOf(false) }
    var accessMessage by remember { mutableStateOf<String?>(null) }
    var checkingUpdate by remember { mutableStateOf(false) }
    var updateStatus by remember { mutableStateOf<String?>(null) }
    var updateError by remember { mutableStateOf(false) }
    var foundUpdate by remember { mutableStateOf<AppUpdateInfo?>(null) }
    var showCrashLogSheet by remember { mutableStateOf(false) }
    var crashLogText by remember { mutableStateOf("") }
    var crashLogCopied by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    val accConnected by CacheCleanerAccessibilityService.connected.collectAsState()
    var accInSettings by remember { mutableStateOf(CacheCleanerAccessibilityService.isEnabledInSettings(context)) }
    val scope = rememberCoroutineScope()

    fun refreshAccess(force: Boolean = false) {
        scope.launch {
            checkingAccess = true
            accessStatus = PrivilegedFileAccess.detect(force)
            checkingAccess = false
        }
    }

    LaunchedEffect(Unit) { refreshAccess() }

    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        notificationsGranted = granted || hasNotificationPermission(context)
        if (!notificationsGranted) openNotificationSettings(context)
    }

    DisposableEffect(lifecycleOwner) {
        val permissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, _ ->
            if (requestCode == ShizukuHelper.REQUEST_CODE) refreshAccess()
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                storageGranted = hasStorageAccess(context)
                notificationsGranted = hasNotificationPermission(context)
                installPackagesGranted = hasInstallPackagesPermission(context)
                usageStatsGranted = hasUsageStatsPermission(context)
                accInSettings = CacheCleanerAccessibilityService.isEnabledInSettings(context)
                refreshAccess()
            }
        }
        Shizuku.addRequestPermissionResultListener(permissionListener)
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            Shizuku.removeRequestPermissionResultListener(permissionListener)
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .displayCutoutPadding()
            .statusBarsPadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            modifier = Modifier
                .widthIn(max = 720.dp)
                .fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 108.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
        item {
            ScreenHeader(
                title = "Settings",
                subtitle = "Appearance, permissions & preferences",
            )
        }

        item { SectionLabel("Appearance") }
        item {
            GlassCard(
                modifier = Modifier.staggeredEntrance(0),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .bounceClick(pressedScale = 0.98f, onClick = onOpenTheme)
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SettingIconBadge(Icons.Rounded.Palette, Color(0xFFA78BFA))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Theme & colors", style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.SemiBold)
                        Text(
                            "${AppPrefs.themeMode.label}${when { AppPrefs.lightMode -> " · Light mode"; AppPrefs.amoled -> " · AMOLED black"; else -> "" }}",
                            style = MaterialTheme.typography.bodySmall,
                            color = CronosCyan,
                        )
                    }
                    Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(20.dp))
                }
            }
        }

        item { SectionLabel("Permissions") }
        item {
            GlassCard(
                modifier = Modifier.staggeredEntrance(1),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
            ) {
                PermissionRow(
                    icon = Icons.Rounded.Storage,
                    tint = CronosBlue,
                    title = "All files access",
                    detail = "Browse, manage & extract internal and external storage.",
                    statusText = if (storageGranted) "Granted" else "Allow",
                    statusColor = if (storageGranted) Success else CronosCyan,
                    onClick = { if (!storageGranted) requestAllFilesAccess(context) },
                )
                SettingDivider()
                PermissionRow(
                    icon = Icons.Rounded.Notifications,
                    tint = Warning,
                    title = "Notifications",
                    detail = "Live extraction, transfer & completion alerts.",
                    statusText = if (notificationsGranted) "Granted" else "Allow",
                    statusColor = if (notificationsGranted) Success else CronosCyan,
                    onClick = {
                        if (!notificationsGranted) {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                openNotificationSettings(context)
                            }
                        }
                    },
                )
                SettingDivider()
                PermissionRow(
                    icon = Icons.Rounded.InstallMobile,
                    tint = CronosCyan,
                    title = "Install unknown apps",
                    detail = "Install APK / XAPK bundles and in-app updates.",
                    statusText = if (installPackagesGranted) "Granted" else "Allow",
                    statusColor = if (installPackagesGranted) Success else CronosCyan,
                    onClick = { if (!installPackagesGranted) openInstallPackagesSettings(context) },
                )
                SettingDivider()
                PermissionRow(
                    icon = Icons.Rounded.DataUsage,
                    tint = Color(0xFFA78BFA),
                    title = "Usage access",
                    detail = "Read app cache & storage sizes for Cache Cleaner.",
                    statusText = if (usageStatsGranted) "Granted" else "Optional",
                    statusColor = if (usageStatsGranted) Success else TextSecondary,
                    onClick = { openUsageAccessSettings(context) },
                )
                SettingDivider()
                PermissionRow(
                    icon = Icons.Rounded.AccessibilityNew,
                    tint = Success,
                    title = "Accessibility service",
                    detail = "Optional automation to auto-tap Clear cache on unrooted phones.",
                    statusText = when {
                        accConnected -> "Active"
                        accInSettings -> "Re-toggle"
                        else -> "Off"
                    },
                    statusColor = when {
                        accConnected -> Success
                        accInSettings -> Warning
                        else -> TextSecondary
                    },
                    onClick = { CacheCleanerAccessibilityService.openAccessibilitySettings(context) },
                )
                SettingDivider()
                Text(
                    text = "Also uses Internet, Network State, Foreground Service, Wake Lock & Installed Apps list for Cronos Share, update checks, and background tasks.",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                    modifier = Modifier.padding(vertical = 10.dp),
                )
            }
        }

        item { SectionLabel("Extraction Defaults") }
        item {
            GlassCard(
                modifier = Modifier.staggeredEntrance(2),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SettingIconBadge(Icons.Rounded.Shield, CronosCyan)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Always keep free", style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.SemiBold)
                        Text("Permanent 1 GB safety reserve for extractions & moves.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                    }
                    StatusPill("1 GB", CronosCyan)
                }
                SettingDivider()
                SettingSwitch(
                    title = "Keep archives by default",
                    detail = "Leave the original archive untouched after extracting.",
                    checked = settings.keepArchiveByDefault,
                    onCheckedChange = { viewModel.updateSettings(settings.copy(keepArchiveByDefault = it)) },
                )
                SettingSwitch(
                    title = "Verify before extracting",
                    detail = "Validate checksums before writing extracted files.",
                    checked = settings.verifyFirstByDefault,
                    onCheckedChange = { viewModel.updateSettings(settings.copy(verifyFirstByDefault = it)) },
                    last = true,
                )
            }
        }

        item { SectionLabel("Advanced Access") }
        item {
            GlassCard(
                modifier = Modifier.staggeredEntrance(3),
                contentPadding = PaddingValues(14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SettingIconBadge(Icons.Rounded.Shield, Success)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Root access", style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.SemiBold)
                        Text(
                            if (accessStatus.rootAvailable) "su binary detected on this device."
                            else "No granted su access detected.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                        )
                    }
                    StatusPill(
                        text = if (checkingAccess) "Checking" else if (accessStatus.rootAvailable) "Available" else "Unavailable",
                        color = if (accessStatus.rootAvailable) Success else TextSecondary,
                    )
                }
                SettingSwitch(
                    title = "Use root access",
                    detail = "Use su for protected paths and device-root browsing.",
                    checked = AppPrefs.rootAccessEnabled,
                    enabled = accessStatus.rootAvailable,
                    onCheckedChange = { AppPrefs.setRootAccessEnabled(context, it) },
                    last = true,
                )
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp)
                        .height(0.6.dp)
                        .background(if (IsLightTheme) Color(0xFF0F172A).copy(alpha = 0.09f) else Color.White.copy(alpha = 0.07f)),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Shizuku service", style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.SemiBold)
                        Text(
                            when {
                                !accessStatus.shizukuRunning -> "Start Shizuku to access Android/data & obb."
                                accessStatus.shizukuPermission -> "Connected and permission granted."
                                else -> "Service is running; grant permission to connect."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    StatusPill(
                        text = when {
                            !accessStatus.shizukuRunning -> "Stopped"
                            accessStatus.shizukuPermission -> "Connected"
                            else -> "Needs allow"
                        },
                        color = if (accessStatus.shizukuPermission) Success else TextSecondary,
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (accessStatus.shizukuRunning && !accessStatus.shizukuPermission) {
                        PrimaryButton("Connect Shizuku", Modifier.weight(1f)) {
                            accessMessage = try {
                                ShizukuHelper.requestPermission()
                                null
                            } catch (error: Exception) {
                                error.message ?: "Could not request Shizuku permission."
                            }
                        }
                    }
                    SecondaryButton(
                        text = if (checkingAccess) "Checking…" else "Refresh status",
                        modifier = Modifier.weight(1f),
                        enabled = !checkingAccess,
                        onClick = { refreshAccess(force = true) },
                    )
                }
                accessMessage?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall, color = Danger)
                }
            }
        }

        item { SectionLabel("About") }
        item {
            GlassCard(
                modifier = Modifier.staggeredEntrance(4),
                glow = CronosCyan,
                contentPadding = PaddingValues(16.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Cronos Manager", style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(2.dp))
                        Text("Built by AizenEMU YT", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                    }
                    StatusPill("v${BuildConfig.VERSION_NAME}", CronosCyan)
                }
                Spacer(Modifier.height(12.dp))
                SecondaryButton(
                    text = if (checkingUpdate) "Checking for updates…" else "Check for updates",
                    icon = Icons.Rounded.SystemUpdate,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !checkingUpdate,
                    onClick = {
                        checkingUpdate = true
                        updateError = false
                        updateStatus = "Checking GitHub Releases…"
                        scope.launch {
                            val res = AppUpdater.checkForUpdate()
                            checkingUpdate = false
                            res.fold(
                                onSuccess = { info ->
                                    if (info != null) {
                                        updateStatus = "Update available: v${info.versionName}"
                                        foundUpdate = info
                                    } else {
                                        updateStatus = "You're up to date (v${BuildConfig.VERSION_NAME})"
                                    }
                                },
                                onFailure = { err ->
                                    updateError = true
                                    updateStatus = err.message ?: "Could not check for updates."
                                },
                            )
                        }
                    },
                )
                updateStatus?.let { status ->
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = status,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (updateError) Danger else CronosCyan,
                    )
                }
                Spacer(Modifier.height(10.dp))
                SecondaryButton(
                    text = "Diagnostics & crash log",
                    icon = Icons.Rounded.BugReport,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        crashLogCopied = false
                        showCrashLogSheet = true
                        scope.launch {
                            crashLogText = withContext(Dispatchers.IO) { CrashLog.read(context) }
                        }
                    },
                )
                Spacer(Modifier.height(10.dp))
                PrimaryButton(
                    text = "Support on YouTube",
                    icon = Icons.Rounded.PlayArrow,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { uriHandler.openUri("https://youtube.com/@aizenemu") },
                )
            }
        }
        }
    }

    foundUpdate?.let { info ->
        AppUpdateDialog(
            info = info,
            onDismiss = { foundUpdate = null },
        )
    }

    if (showCrashLogSheet) {
        CronosBottomSheet(onDismissRequest = { showCrashLogSheet = false }, glow = CronosCyan) {
            Text("Diagnostics & crash log", style = MaterialTheme.typography.titleLarge, color = TextPrimary, fontWeight = FontWeight.Bold)
            Text(
                text = if (crashLogCopied) "Copied privacy-scrubbed log to clipboard." else "Automatic privacy-scrubbed crash & error log.",
                style = MaterialTheme.typography.bodySmall,
                color = if (crashLogCopied) Success else TextSecondary,
            )
            Spacer(Modifier.height(10.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .clip(RoundedCornerShape(14.dp))
                    .background(GlassWhite.copy(alpha = 0.05f))
                    .padding(12.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    text = crashLogText.ifBlank { "No crashes or errors recorded. Everything is running clean!" },
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                    color = if (crashLogText.isBlank()) TextSecondary else TextPrimary,
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton(
                    text = "Clear",
                    modifier = Modifier.weight(1f),
                    enabled = crashLogText.isNotBlank(),
                    onClick = {
                        scope.launch {
                            withContext(Dispatchers.IO) { CrashLog.clear(context) }
                            crashLogText = ""
                            crashLogCopied = false
                        }
                    },
                )
                PrimaryButton(
                    text = if (crashLogCopied) "Copied" else "Copy log",
                    modifier = Modifier.weight(1.2f),
                    enabled = crashLogText.isNotBlank(),
                    onClick = {
                        clipboard.setText(AnnotatedString(crashLogText))
                        crashLogCopied = true
                    },
                )
            }
        }
    }
}

@Composable
private fun PermissionRow(
    icon: ImageVector,
    tint: Color,
    title: String,
    detail: String,
    statusText: String,
    statusColor: Color,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .bounceClick(pressedScale = 0.98f, onClick = onClick)
            .padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingIconBadge(icon, tint)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.SemiBold)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        }
        Spacer(Modifier.width(8.dp))
        StatusPill(statusText, statusColor)
    }
}

@Composable
private fun SettingIconBadge(icon: ImageVector, tint: Color) {
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(tint.copy(alpha = 0.16f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun SettingDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 46.dp)
            .height(0.6.dp)
            .background(if (IsLightTheme) Color(0xFF0F172A).copy(alpha = 0.09f) else Color.White.copy(alpha = 0.07f)),
    )
}

@Composable
private fun SettingSwitch(
    title: String,
    detail: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    last: Boolean = false,
    enabled: Boolean = true,
) {
    val haptic = LocalHapticFeedback.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .bounceClick(enabled = enabled, pressedScale = 0.98f) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onCheckedChange(!checked)
            }
            .padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.SemiBold)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
    }
    if (!last) Box(Modifier.fillMaxWidth().height(0.6.dp).background(if (IsLightTheme) Color(0xFF0F172A).copy(alpha = 0.09f) else Color.White.copy(alpha = 0.07f)))
}

private fun hasNotificationPermission(context: Context): Boolean {
    val enabled = NotificationManagerCompat.from(context).areNotificationsEnabled()
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        enabled && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    } else {
        enabled
    }
}

private fun hasInstallPackagesPermission(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()

private fun hasUsageStatsPermission(context: Context): Boolean {
    val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
    val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
    } else {
        @Suppress("DEPRECATION")
        appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
    }
    return mode == AppOpsManager.MODE_ALLOWED
}

private fun openNotificationSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }
}

private fun openInstallPackagesSettings(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }
}

private fun openUsageAccessSettings(context: Context) {
    runCatching {
        context.startActivity(
            Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}
