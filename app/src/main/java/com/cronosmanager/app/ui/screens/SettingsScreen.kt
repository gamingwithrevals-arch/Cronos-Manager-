package com.cronosmanager.app.ui.screens

import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import com.cronosmanager.app.ui.theme.IsLightTheme
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Memory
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
import androidx.compose.ui.platform.LocalContext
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
import com.cronosmanager.app.ui.components.GlassCard
import com.cronosmanager.app.ui.components.PrimaryButton
import com.cronosmanager.app.ui.components.ScreenHeader
import com.cronosmanager.app.ui.components.SecondaryButton
import com.cronosmanager.app.ui.components.SectionLabel
import com.cronosmanager.app.ui.components.StatusPill
import com.cronosmanager.app.ui.theme.CronosBlue
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.Danger
import com.cronosmanager.app.ui.theme.Success
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary
import com.cronosmanager.app.ui.theme.Warning
import com.cronosmanager.app.util.hasStorageAccess
import com.cronosmanager.app.util.requestAllFilesAccess
import com.cronosmanager.app.viewmodel.CronosViewModel
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku
import com.cronosmanager.app.ui.components.bounceClick
import com.cronosmanager.app.ui.components.staggeredEntrance
import com.cronosmanager.app.service.CacheCleanerAccessibilityService
import androidx.compose.runtime.collectAsState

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
    var accessStatus by remember { mutableStateOf(PrivilegedAccessStatus()) }
    var checkingAccess by remember { mutableStateOf(false) }
    var accessMessage by remember { mutableStateOf<String?>(null) }
    var checkingUpdate by remember { mutableStateOf(false) }
    var updateStatus by remember { mutableStateOf<String?>(null) }
    var updateError by remember { mutableStateOf(false) }
    var foundUpdate by remember { mutableStateOf<AppUpdateInfo?>(null) }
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

    LazyColumn(
        modifier = Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            ScreenHeader(
                title = "Settings",
                subtitle = "Permissions, appearance & extraction safety",
            )
        }

        item { SectionLabel("Engine & Permissions") }
        item {
            GlassCard(modifier = Modifier.staggeredEntrance(0), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SettingIconBadge(Icons.Rounded.Memory, CronosCyan)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Extraction engine", style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.SemiBold)
                        Text(
                            if (viewModel.engineAvailable) "HatchZip 0.2.0 + PS4 PKG + macOS DMG + ISO ready" else "Native library unavailable",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                        )
                    }
                    StatusPill(
                        text = if (viewModel.engineAvailable) "Ready" else "Unavailable",
                        color = if (viewModel.engineAvailable) Success else Danger,
                    )
                }

                SettingDivider()

                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SettingIconBadge(Icons.Rounded.Storage, CronosBlue)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("All files access", style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.SemiBold)
                        Text(
                            if (storageGranted) "Full internal & external storage access." else "Required to browse & extract files.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    if (storageGranted) StatusPill("Granted", Success)
                    else SecondaryButton("Allow", onClick = { requestAllFilesAccess(context) })
                }

                SettingDivider()

                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SettingIconBadge(Icons.Rounded.Notifications, Warning)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Notifications", style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.SemiBold)
                        Text(
                            if (notificationsGranted) "Live extraction & transfer alerts." else "Allow progress & completion alerts.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    if (notificationsGranted) {
                        StatusPill("Granted", Success)
                    } else {
                        SecondaryButton("Allow") {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                openNotificationSettings(context)
                            }
                        }
                    }
                }
            }
        }

        item { SectionLabel("Appearance") }
        item {
            GlassCard(modifier = Modifier.staggeredEntrance(1), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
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

        item { SectionLabel("Root & Shizuku") }
        item {
            GlassCard(modifier = Modifier.staggeredEntrance(2), contentPadding = PaddingValues(14.dp)) {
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
                )
                Box(Modifier.fillMaxWidth().padding(vertical = 10.dp).height(0.6.dp).background(if (IsLightTheme) Color(0xFF0F172A).copy(alpha = 0.09f) else Color.White.copy(alpha = 0.07f)))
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
                Spacer(Modifier.height(12.dp))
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
                Box(Modifier.fillMaxWidth().padding(vertical = 10.dp).height(0.6.dp).background(if (IsLightTheme) Color(0xFF0F172A).copy(alpha = 0.09f) else Color.White.copy(alpha = 0.07f)))
                val accConnected by CacheCleanerAccessibilityService.connected.collectAsState()
                val accInSettings = remember(accessStatus, checkingAccess, accConnected) {
                    CacheCleanerAccessibilityService.isEnabledInSettings(context)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Cache cleaner automation", style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.SemiBold)
                        Text(
                            when {
                                accConnected -> "Accessibility connected — auto-clears leftover private app caches."
                                accInSettings -> "Service disconnected by Android. Toggle it off & back on in Accessibility."
                                else -> "Enable Accessibility to auto-tap Clear cache on unrooted devices."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (!accConnected && accInSettings) Warning else TextSecondary,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    StatusPill(
                        text = when {
                            accConnected -> "Active"
                            accInSettings -> "Re-toggle"
                            else -> "Off"
                        },
                        color = when {
                            accConnected -> Success
                            accInSettings -> Warning
                            else -> TextSecondary
                        },
                    )
                }
                Spacer(Modifier.height(10.dp))
                SecondaryButton(
                    text = when {
                        accConnected -> "Manage Accessibility"
                        accInSettings -> "Re-enable Accessibility"
                        else -> "Enable Accessibility"
                    },
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { CacheCleanerAccessibilityService.openAccessibilitySettings(context) },
                )
            }
        }

        item { SectionLabel("Extraction Safety & Defaults") }
        item {
            GlassCard(modifier = Modifier.staggeredEntrance(3), contentPadding = PaddingValues(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SettingIconBadge(Icons.Rounded.Shield, CronosCyan)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Always keep free", style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.SemiBold)
                        Text("Permanent 1 GB safety reserve for extractions & moves.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                    }
                    StatusPill("1 GB", CronosCyan)
                }
                Spacer(Modifier.height(10.dp))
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

        item { SectionLabel("About") }
        item {
            GlassCard(modifier = Modifier.staggeredEntrance(4), glow = CronosCyan, contentPadding = PaddingValues(16.dp)) {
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
                PrimaryButton(
                    text = "Support on YouTube",
                    icon = Icons.Rounded.PlayArrow,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { uriHandler.openUri("https://youtube.com/@aizenemu") },
                )
            }
        }
    }

    foundUpdate?.let { info ->
        AppUpdateDialog(
            info = info,
            onDismiss = { foundUpdate = null },
        )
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
            .padding(vertical = 12.dp),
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

private fun openNotificationSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }
}
