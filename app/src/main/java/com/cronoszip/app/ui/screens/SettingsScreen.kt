package com.cronoszip.app.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.cronoszip.app.BuildConfig
import com.cronoszip.app.data.AppPrefs
import com.cronoszip.app.data.PrivilegedAccessStatus
import com.cronoszip.app.data.PrivilegedFileAccess
import com.cronoszip.app.data.ShizukuHelper
import com.cronoszip.app.ui.components.GlassCard
import com.cronoszip.app.ui.components.PrimaryButton
import com.cronoszip.app.ui.components.ScreenHeader
import com.cronoszip.app.ui.components.SecondaryButton
import com.cronoszip.app.ui.components.SectionLabel
import com.cronoszip.app.ui.components.StatusPill
import com.cronoszip.app.ui.theme.CronosBlue
import com.cronoszip.app.ui.theme.CronosCyan
import com.cronoszip.app.ui.theme.Danger
import com.cronoszip.app.ui.theme.Success
import com.cronoszip.app.ui.theme.TextPrimary
import com.cronoszip.app.ui.theme.TextSecondary
import com.cronoszip.app.util.formatBytes
import com.cronoszip.app.util.hasStorageAccess
import com.cronoszip.app.util.requestAllFilesAccess
import com.cronoszip.app.viewmodel.CronosViewModel
import kotlin.math.roundToInt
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
    var accessStatus by remember { mutableStateOf(PrivilegedAccessStatus()) }
    var checkingAccess by remember { mutableStateOf(false) }
    var accessMessage by remember { mutableStateOf<String?>(null) }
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
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 116.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            ScreenHeader(
                title = "Settings",
                subtitle = "Permissions, theme & extraction safety",
            )
        }

        item { SectionLabel("Engine & permissions") }
        item {
            GlassCard(glow = CronosBlue, contentPadding = PaddingValues(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Memory, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Extraction engine", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                        Text(
                            if (viewModel.engineAvailable) "Rust core loaded and ready" else "Native library unavailable",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                        )
                    }
                    StatusPill(
                        text = if (viewModel.engineAvailable) "Ready" else "Unavailable",
                        color = if (viewModel.engineAvailable) Success else Danger,
                    )
                }

                Spacer(Modifier.height(14.dp))
                Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.08f)))
                Spacer(Modifier.height(14.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Storage, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("All files access", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                        Text(
                            if (storageGranted) "Enabled for full storage access." else "Required to browse & extract files.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    if (storageGranted) StatusPill("Granted", Success)
                    else SecondaryButton("Allow", onClick = { requestAllFilesAccess(context) })
                }

                Spacer(Modifier.height(14.dp))
                Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.08f)))
                Spacer(Modifier.height(14.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Notifications, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Notifications", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                        Text(
                            if (notificationsGranted) "Shows live extraction & transfer alerts." else "Allow progress & completion alerts.",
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

        item { SectionLabel("Root & Shizuku") }
        item {
            GlassCard(glow = CronosCyan, contentPadding = PaddingValues(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Shield, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Root access", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                        Text(
                            if (accessStatus.rootAvailable) "Root access is available on this device."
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
                Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.08f)))
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Shizuku service", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                        Text(
                            when {
                                !accessStatus.shizukuRunning -> "Start Shizuku to connect this app."
                                accessStatus.shizukuPermission -> "Connected and permission granted."
                                else -> "Service is running; app permission is needed."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                        )
                    }
                    StatusPill(
                        text = when {
                            !accessStatus.shizukuRunning -> "Stopped"
                            accessStatus.shizukuPermission -> "Connected"
                            else -> "Permission needed"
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
                        text = if (checkingAccess) "Checking…" else "Refresh detection",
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

        item { SectionLabel("Appearance") }
        item {
            GlassCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onOpenTheme)
                        .padding(vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Palette, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Theme & colours", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                        Text(
                            "${AppPrefs.themeMode.label}${if (AppPrefs.amoled) " · AMOLED" else ""}",
                            style = MaterialTheme.typography.bodySmall,
                            color = CronosCyan,
                        )
                    }
                    Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(20.dp))
                }
            }
        }

        item { SectionLabel("Space safety") }
        item {
            GlassCard(contentPadding = PaddingValues(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Shield, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(9.dp))
                    Text("Always keep free", style = MaterialTheme.typography.titleMedium, color = TextPrimary, modifier = Modifier.weight(1f))
                    Text("${settings.keepFreeGb} GB", style = MaterialTheme.typography.titleMedium, color = CronosCyan, fontWeight = FontWeight.Bold)
                }
                Text("Extraction stops before the device runs out of space.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                Slider(
                    value = settings.keepFreeGb.toFloat(),
                    onValueChange = { value ->
                        val gb = value.roundToInt().coerceIn(1, 50)
                        if (gb != settings.keepFreeGb) viewModel.updateSettings(settings.copy(keepFreeGb = gb))
                    },
                    valueRange = 1f..50f,
                    steps = 48,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("1 GB", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                    Text("Reserve ${formatBytes(settings.keepFreeBytes)}", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                    Text("50 GB", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                }
            }
        }

        item { SectionLabel("Extraction defaults") }
        item {
            GlassCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)) {
                SettingSwitch(
                    title = "Keep archives by default",
                    detail = "Keep the original archive after extraction.",
                    checked = settings.keepArchiveByDefault,
                    onCheckedChange = { viewModel.updateSettings(settings.copy(keepArchiveByDefault = it)) },
                )
                SettingSwitch(
                    title = "Verify before extracting",
                    detail = "Check archive data before writing extracted files.",
                    checked = settings.verifyFirstByDefault,
                    onCheckedChange = { viewModel.updateSettings(settings.copy(verifyFirstByDefault = it)) },
                    last = true,
                )
            }
        }

        item { SectionLabel("About") }
        item {
            GlassCard(glow = CronosCyan, contentPadding = PaddingValues(18.dp)) {
                Text("Cronos Manager", style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Cronos Manager is built by AizenEMU YT",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextPrimary,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "Version ${BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                )
                Spacer(Modifier.height(14.dp))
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

@Composable
private fun SettingSwitch(
    title: String,
    detail: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    last: Boolean = false,
    enabled: Boolean = true,
) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(enabled = enabled) { onCheckedChange(!checked) }.padding(vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
    }
    if (!last) Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.07f)))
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
