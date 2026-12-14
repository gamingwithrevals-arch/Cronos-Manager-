package com.cronosmanager.app.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.QueryStats
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.cronosmanager.app.data.AppPrefs
import com.cronosmanager.app.data.ShizukuHelper
import com.cronosmanager.app.data.hasUsageStatsPermission
import com.cronosmanager.app.ui.components.MotionPrefs
import com.cronosmanager.app.ui.components.PrimaryButton
import com.cronosmanager.app.ui.components.SecondaryButton
import com.cronosmanager.app.ui.components.bounceClick
import com.cronosmanager.app.ui.components.staggeredEntrance
import com.cronosmanager.app.ui.theme.CronosBlue
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.GlassWhite
import com.cronosmanager.app.ui.theme.Success
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary
import com.cronosmanager.app.ui.theme.Warning
import com.cronosmanager.app.util.hasStorageAccess
import com.cronosmanager.app.util.requestAllFilesAccess
import kotlinx.coroutines.launch
import kotlin.math.absoluteValue
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.CompareArrows
import androidx.compose.material.icons.rounded.PlayCircle

@Composable
fun OnboardingScreen(
    onFinished: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val pagerState = rememberPagerState(pageCount = { 4 })

    var refreshTick by remember { mutableIntStateOf(0) }
    var storageGranted by remember(refreshTick) { mutableStateOf(hasStorageAccess(context)) }
    var notifGranted by remember(refreshTick) {
        mutableStateOf(
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED,
        )
    }
    var usageGranted by remember(refreshTick) { mutableStateOf(hasUsageStatsPermission(context)) }
    var shizukuRunning by remember(refreshTick) { mutableStateOf(ShizukuHelper.isRunning()) }
    var shizukuGranted by remember(refreshTick) { mutableStateOf(ShizukuHelper.hasPermission()) }

    val legacyStorageLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        refreshTick++
    }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        refreshTick++
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshTick++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun finishSetup() {
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        AppPrefs.setOnboardingCompleted(context, true)
        onFinished()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 18.dp, vertical = 14.dp),
    ) {
        // Top bar: Step indicator + Skip
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(CronosCyan.copy(alpha = 0.14f))
                    .border(0.8.dp, CronosCyan.copy(alpha = 0.34f), RoundedCornerShape(50))
                    .padding(horizontal = 11.dp, vertical = 5.dp),
            ) {
                Text(
                    text = "Step ${pagerState.currentPage + 1} of 4",
                    style = MaterialTheme.typography.labelSmall,
                    color = CronosCyan,
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.weight(1f))
            if (pagerState.currentPage < 3) {
                Text(
                    text = "Skip",
                    style = MaterialTheme.typography.labelLarge,
                    color = TextSecondary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .bounceClick(pressedScale = 0.92f, onClick = ::finishSetup)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        // Interactive 120Hz Pager
        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) { page ->
            val pageOffset = ((pagerState.currentPage - page) + pagerState.currentPageOffsetFraction).absoluteValue
            val scale = 1f - (pageOffset.coerceIn(0f, 1f) * 0.045f)
            val alpha = 1f - (pageOffset.coerceIn(0f, 1f) * 0.38f)

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        this.alpha = alpha
                    },
            ) {
                when (page) {
                    0 -> WelcomeStep()
                    1 -> HowItWorksStep()
                    2 -> PermissionsStep(
                        storageGranted = storageGranted,
                        notifGranted = notifGranted,
                        usageGranted = usageGranted,
                        shizukuRunning = shizukuRunning,
                        shizukuGranted = shizukuGranted,
                        onRequestStorage = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                requestAllFilesAccess(context)
                            } else {
                                legacyStorageLauncher.launch(
                                    arrayOf(
                                        Manifest.permission.READ_EXTERNAL_STORAGE,
                                        Manifest.permission.WRITE_EXTERNAL_STORAGE,
                                    ),
                                )
                            }
                        },
                        onRequestNotif = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        },
                        onRequestUsage = {
                            runCatching {
                                context.startActivity(
                                    Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            }
                        },
                        onRequestShizuku = {
                            if (ShizukuHelper.isRunning()) {
                                ShizukuHelper.requestPermission()
                            }
                            refreshTick++
                        },
                    )
                    else -> ReadyStep(
                        storageGranted = storageGranted,
                        notifGranted = notifGranted,
                        usageGranted = usageGranted,
                        shizukuGranted = shizukuGranted,
                        amoled = AppPrefs.amoled,
                        onToggleAmoled = { AppPrefs.setAmoled(context, it) },
                    )
                }
            }
        }

        Spacer(Modifier.height(14.dp))

        // Animated glowing pill indicators
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            repeat(4) { index ->
                val active = pagerState.currentPage == index
                val width by animateDpAsState(
                    targetValue = if (active) 26.dp else 8.dp,
                    animationSpec = spring(dampingRatio = 0.72f, stiffness = 420f),
                    label = "dotWidth",
                )
                val color by animateColorAsState(
                    targetValue = if (active) CronosCyan else GlassWhite.copy(alpha = 0.22f),
                    animationSpec = tween(200),
                    label = "dotColor",
                )
                Box(
                    modifier = Modifier
                        .padding(horizontal = 4.dp)
                        .height(8.dp)
                        .width(width)
                        .clip(CircleShape)
                        .background(color)
                        .bounceClick(pressedScale = 0.88f) {
                            scope.launch { pagerState.animateScrollToPage(index) }
                        },
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        // Bottom navigation actions
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (pagerState.currentPage > 0) {
                SecondaryButton(
                    text = "Back",
                    modifier = Modifier.weight(0.38f),
                ) {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    scope.launch { pagerState.animateScrollToPage(pagerState.currentPage - 1) }
                }
            }
            val isLast = pagerState.currentPage == 3
            PrimaryButton(
                text = when (pagerState.currentPage) {
                    0 -> "Get started"
                    1 -> "Set up permissions"
                    2 -> if (storageGranted) "Continue" else "Continue anyway"
                    else -> "Launch Cronos Manager"
                },
                modifier = Modifier.weight(if (pagerState.currentPage > 0) 0.62f else 1f),
            ) {
                if (isLast) {
                    finishSetup()
                } else {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) }
                }
            }
        }
    }
}

@Composable
private fun WelcomeStep() {
    val infinite = rememberInfiniteTransition(label = "heroPulse")
    val floatY by infinite.animateFloat(
        initialValue = -5f,
        targetValue = 5f,
        animationSpec = infiniteRepeatable(
            animation = tween(2200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "heroFloat",
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(12.dp))
        Box(
            modifier = Modifier
                .size(86.dp)
                .graphicsLayer {
                    if (MotionPrefs.enabled) translationY = floatY
                }
                .clip(RoundedCornerShape(26.dp))
                .background(
                    Brush.linearGradient(
                        listOf(CronosCyan.copy(alpha = 0.28f), CronosBlue.copy(alpha = 0.26f)),
                    ),
                )
                .border(1.2.dp, CronosCyan.copy(alpha = 0.55f), RoundedCornerShape(26.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.FolderOpen,
                contentDescription = null,
                tint = CronosCyan,
                modifier = Modifier.size(42.dp),
            )
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = "Cronos Manager",
            style = MaterialTheme.typography.headlineMedium,
            color = TextPrimary,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "Fast Rust-powered archive engine, dual-pane file manager, and local LAN transfer — all in one.",
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 10.dp),
        )
        Spacer(Modifier.height(22.dp))

        OnboardingFeatureCard(
            icon = Icons.Rounded.Archive,
            accent = CronosCyan,
            title = "In-Place Archive Engine",
            subtitle = "Unpack massive ZIP, 7Z, RAR, TAR & PKG files while shrinking them on the fly to save space.",
            modifier = Modifier.staggeredEntrance(0),
        )
        Spacer(Modifier.height(10.dp))
        OnboardingFeatureCard(
            icon = Icons.Rounded.Bolt,
            accent = CronosBlue,
            title = "120Hz Dual-Pane Browser",
            subtitle = "Swipe actions, persistent paste queue, APK editor, and Shizuku access for Android/data.",
            modifier = Modifier.staggeredEntrance(1),
        )
        Spacer(Modifier.height(10.dp))
        OnboardingFeatureCard(
            icon = Icons.Rounded.Wifi,
            accent = Success,
            title = "Instant LAN & FTP Transfer",
            subtitle = "Beam files between phone, tablet, or PC over Wi-Fi at full local speed with zero cables.",
            modifier = Modifier.staggeredEntrance(2),
        )
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun HowItWorksStep() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        Spacer(Modifier.height(6.dp))
        Text(
            text = "Everything you can do",
            style = MaterialTheme.typography.headlineSmall,
            color = TextPrimary,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "Here is a simple guide to every tool built into Cronos Manager.",
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
        )
        Spacer(Modifier.height(14.dp))

        OnboardingFeatureCard(
            icon = Icons.Rounded.SwapHoriz,
            accent = CronosCyan,
            title = "Smart File Manager & Dual Pane",
            subtitle = "Browse internal storage, USB drives, or two folders side by side. Swipe left on any file to copy, rename, or delete fast.",
            modifier = Modifier.staggeredEntrance(0),
        )
        Spacer(Modifier.height(9.dp))
        OnboardingFeatureCard(
            icon = Icons.Rounded.Archive,
            accent = CronosBlue,
            title = "Fast Archive & Space-Saving Unpack",
            subtitle = "Open, create, or batch-extract ZIP, 7Z, RAR, TAR & PKG files. Huge archives can shrink as they unpack so you don't run out of space.",
            modifier = Modifier.staggeredEntrance(1),
        )
        Spacer(Modifier.height(9.dp))
        OnboardingFeatureCard(
            icon = Icons.Rounded.CleaningServices,
            accent = Success,
            title = "Storage Heat-Map & Cache Cleaner",
            subtitle = "See what is eating your storage with a visual map, find big or duplicate files, and clear app caches safely.",
            modifier = Modifier.staggeredEntrance(2),
        )
        Spacer(Modifier.height(9.dp))
        OnboardingFeatureCard(
            icon = Icons.Rounded.Wifi,
            accent = CronosCyan,
            title = "Wireless LAN & FTP Transfer",
            subtitle = "Send or receive files over Wi-Fi between your phone, tablet, or PC using a QR code or local link — no cables needed.",
            modifier = Modifier.staggeredEntrance(3),
        )
        Spacer(Modifier.height(9.dp))
        OnboardingFeatureCard(
            icon = Icons.Rounded.Android,
            accent = Success,
            title = "APK Editor, Bundles & App Backup",
            subtitle = "Inspect or edit APK files, install XAPK/APKS app bundles, and back up your installed apps in one tap.",
            modifier = Modifier.staggeredEntrance(4),
        )
        Spacer(Modifier.height(9.dp))
        OnboardingFeatureCard(
            icon = Icons.Rounded.PlayCircle,
            accent = CronosBlue,
            title = "Built-in Media, PDF & Text Editor",
            subtitle = "Watch videos, listen to music, read PDFs, view photos, and edit text or config files right inside the app.",
            modifier = Modifier.staggeredEntrance(5),
        )
        Spacer(Modifier.height(9.dp))
        OnboardingFeatureCard(
            icon = Icons.Rounded.CompareArrows,
            accent = Warning,
            title = "File Compare (Diff) & Shizuku Access",
            subtitle = "Compare two text or APK files side by side to spot changes, and use Shizuku or Root to browse Android/data folders.",
            modifier = Modifier.staggeredEntrance(6),
        )
        Spacer(Modifier.height(14.dp))
    }
}

@Composable
private fun PermissionsStep(
    storageGranted: Boolean,
    notifGranted: Boolean,
    usageGranted: Boolean,
    shizukuRunning: Boolean,
    shizukuGranted: Boolean,
    onRequestStorage: () -> Unit,
    onRequestNotif: () -> Unit,
    onRequestUsage: () -> Unit,
    onRequestShizuku: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        Spacer(Modifier.height(6.dp))
        Text(
            text = "Permissions",
            style = MaterialTheme.typography.headlineSmall,
            color = TextPrimary,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "Grant only what you need. You can change these anytime in Settings.",
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
        )
        Spacer(Modifier.height(14.dp))

        PermissionSetupRow(
            icon = Icons.Rounded.Storage,
            title = "All Files Access",
            badge = "Required",
            subtitle = "Needed to browse storage, manage folders, and extract archives anywhere.",
            granted = storageGranted,
            actionLabel = "Grant",
            onClick = onRequestStorage,
        )
        Spacer(Modifier.height(9.dp))

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            PermissionSetupRow(
                icon = Icons.Rounded.Notifications,
                title = "Notifications",
                badge = "Recommended",
                subtitle = "Shows live progress for background extractions, copies, and LAN transfers.",
                granted = notifGranted,
                actionLabel = "Allow",
                onClick = onRequestNotif,
            )
            Spacer(Modifier.height(9.dp))
        }

        PermissionSetupRow(
            icon = Icons.Rounded.QueryStats,
            title = "Usage Access",
            badge = "Optional",
            subtitle = "Unlocks exact per-app storage breakdown and cache size scanning.",
            granted = usageGranted,
            actionLabel = "Enable",
            onClick = onRequestUsage,
        )
        Spacer(Modifier.height(9.dp))

        PermissionSetupRow(
            icon = Icons.Rounded.Shield,
            title = "Shizuku Access",
            badge = "Optional",
            subtitle = if (shizukuRunning) {
                "Shizuku detected! Grant permission to browse Android/data and trim app caches."
            } else {
                "Optional power-user bridge for Android/data & cache trimming (start Shizuku app anytime)."
            },
            granted = shizukuGranted,
            actionLabel = if (shizukuRunning) "Authorize" else "Not running",
            enabled = shizukuRunning && !shizukuGranted,
            onClick = onRequestShizuku,
        )
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun ReadyStep(
    storageGranted: Boolean,
    notifGranted: Boolean,
    usageGranted: Boolean,
    shizukuGranted: Boolean,
    amoled: Boolean,
    onToggleAmoled: (Boolean) -> Unit,
) {
    val grantedCount = listOf(storageGranted, notifGranted, usageGranted, shizukuGranted).count { it }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(20.dp))
        Box(
            modifier = Modifier
                .size(82.dp)
                .clip(RoundedCornerShape(26.dp))
                .background(Success.copy(alpha = 0.16f))
                .border(1.2.dp, Success.copy(alpha = 0.48f), RoundedCornerShape(26.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.RocketLaunch,
                contentDescription = null,
                tint = Success,
                modifier = Modifier.size(40.dp),
            )
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = "You're all set!",
            style = MaterialTheme.typography.headlineMedium,
            color = TextPrimary,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = if (storageGranted) {
                "$grantedCount permissions active. Cronos Manager is ready to roll."
            } else {
                "Storage access isn't granted yet — you can still grant it anytime inside Files."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        Spacer(Modifier.height(22.dp))

        // Quick look preference right on final step
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .onboardingGlass(18.dp)
                .border(0.8.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(18.dp))
                .bounceClick(pressedScale = 0.98f) { onToggleAmoled(!amoled) }
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Pure AMOLED Black",
                    style = MaterialTheme.typography.titleSmall,
                    color = TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "Switch between liquid glass backdrop and true black background.",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                )
            }
            Spacer(Modifier.width(10.dp))
            Switch(checked = amoled, onCheckedChange = onToggleAmoled)
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun OnboardingFeatureCard(
    icon: ImageVector,
    accent: Color,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .onboardingGlass(18.dp)
            .border(0.8.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(18.dp))
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(RoundedCornerShape(13.dp))
                .background(accent.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(imageVector = icon, contentDescription = null, tint = accent, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = TextPrimary,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
            )
        }
    }
}

@Composable
private fun PermissionSetupRow(
    icon: ImageVector,
    title: String,
    badge: String,
    subtitle: String,
    granted: Boolean,
    actionLabel: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val accent by animateColorAsState(
        targetValue = if (granted) Success else CronosCyan,
        animationSpec = tween(220),
        label = "permAccent",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .onboardingGlass(16.dp)
            .border(
                0.9.dp,
                if (granted) Success.copy(alpha = 0.36f) else Color.White.copy(alpha = 0.08f),
                RoundedCornerShape(16.dp),
            )
            .bounceClick(enabled = !granted && enabled, pressedScale = 0.98f, onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(accent.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (granted) Icons.Rounded.CheckCircle else icon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(Modifier.width(11.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.width(6.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(
                            if (badge == "Required") Warning.copy(alpha = 0.16f) else GlassWhite.copy(alpha = 0.08f),
                        )
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                ) {
                    Text(
                        text = badge,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (badge == "Required") Warning else TextSecondary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
            )
        }
        Spacer(Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(
                    when {
                        granted -> Success.copy(alpha = 0.16f)
                        enabled -> CronosCyan.copy(alpha = 0.16f)
                        else -> GlassWhite.copy(alpha = 0.06f)
                    },
                )
                .padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
            Text(
                text = if (granted) "Granted" else actionLabel,
                style = MaterialTheme.typography.labelSmall,
                color = when {
                    granted -> Success
                    enabled -> CronosCyan
                    else -> TextSecondary
                },
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

private fun Modifier.onboardingGlass(radius: Dp): Modifier =
    this
        .clip(RoundedCornerShape(radius))
        .background(GlassWhite.copy(alpha = 0.06f))
