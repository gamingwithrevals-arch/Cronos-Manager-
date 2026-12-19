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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.rounded.Check
import com.cronosmanager.app.data.ThemeMode
import com.cronosmanager.app.ui.theme.IsLightTheme
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Palette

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
                        lightMode = AppPrefs.lightMode,
                        themeMode = AppPrefs.themeMode,
                        customColor = AppPrefs.customThemeColor,
                        onSelectDarkGlass = {
                            AppPrefs.setLightMode(context, false)
                            AppPrefs.setAmoled(context, false)
                        },
                        onSelectAmoled = { AppPrefs.setAmoled(context, true) },
                        onSelectLight = { AppPrefs.setLightMode(context, true) },
                        onSelectThemeMode = { AppPrefs.setTheme(context, it) },
                        onSelectCustomColor = { AppPrefs.setCustomThemeColor(context, it) },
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
                    else -> "Launch Cronos"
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
            text = "Your super smooth and fast file manager, space-saving zip extractor, and instant Wi-Fi file sharing — all in one.",
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 10.dp),
        )
        Spacer(Modifier.height(22.dp))

        OnboardingFeatureCard(
            icon = Icons.Rounded.Archive,
            accent = CronosCyan,
            title = "Space-Saving Zip Extractor",
            subtitle = "Unpack huge ZIP, 7Z, RAR, TAR & PKG files even when storage is low — archives shrink as they unpack.",
            modifier = Modifier.staggeredEntrance(0),
        )
        Spacer(Modifier.height(10.dp))
        OnboardingFeatureCard(
            icon = Icons.Rounded.Bolt,
            accent = CronosBlue,
            title = "Super Smooth & Fast Browser",
            subtitle = "Open two folders side by side, swipe to copy or delete fast, edit APKs, and browse Android/data with Shizuku.",
            modifier = Modifier.staggeredEntrance(1),
        )
        Spacer(Modifier.height(10.dp))
        OnboardingFeatureCard(
            icon = Icons.Rounded.Wifi,
            accent = Success,
            title = "Instant File Transfer (FTP)",
            subtitle = "Send big files between your phone, tablet, or PC over Wi-Fi at full speed — no cables, no internet data used.",
            modifier = Modifier.staggeredEntrance(2),
        )
        Spacer(Modifier.height(12.dp))
    }
}

private data class OnboardingPerk(
    val icon: ImageVector,
    val accent: Color,
    val title: String,
    val summary: String,
    val tip: String,
)

private val onboardingPerks: List<OnboardingPerk>
    get() = listOf(
        OnboardingPerk(
            icon = Icons.Rounded.SwapHoriz,
            accent = CronosCyan,
            title = "Super Smooth File Manager",
            summary = "Browse your phone, USB drives, or two folders side by side.",
            tip = "Swipe left on any file to copy, move, rename, or delete in one tap — and pull down anytime to refresh.",
        ),
        OnboardingPerk(
            icon = Icons.Rounded.Archive,
            accent = CronosBlue,
            title = "Space-Saving Zip Extractor",
            summary = "Unpack huge ZIP, 7Z, RAR, TAR & PKG files even when storage is low.",
            tip = "Archives can shrink as they unpack, so you don't need double the space for big games or movies.",
        ),
        OnboardingPerk(
            icon = Icons.Rounded.Layers,
            accent = Color(0xFFA78BFA),
            title = "Floating Quick-Unzip Popup",
            summary = "Open zips from Chrome, 1DM, or chat apps right on top.",
            tip = "Unzip without even leaving your download app — or tap Fullscreen anytime to jump into Cronos.",
        ),
        OnboardingPerk(
            icon = Icons.Rounded.Shield,
            accent = Success,
            title = "Smart Space Plan & 1 GB Safety Shield",
            summary = "Checks free space before every big move or unpack.",
            tip = "Always keeps 1 GB free automatically so your phone never slows down or runs out of room mid-transfer.",
        ),
        OnboardingPerk(
            icon = Icons.Rounded.Wifi,
            accent = Color(0xFF2DD4BF),
            title = "Instant File Transfer (Based on FTP)",
            summary = "Send files over Wi-Fi between phone, tablet, or PC.",
            tip = "Scan a QR code or type a short link — full Wi-Fi speed, zero cables, and zero mobile data used.",
        ),
        OnboardingPerk(
            icon = Icons.Rounded.CleaningServices,
            accent = Success,
            title = "Storage Map & One-Tap Cache Cleaner",
            summary = "See what's filling up your phone in a colorful visual map.",
            tip = "Find giant or duplicate files fast and clear leftover app caches safely with one tap.",
        ),
        OnboardingPerk(
            icon = Icons.Rounded.Android,
            accent = Color(0xFF4ADE80),
            title = "App Backup & APK Tools",
            summary = "Back up your installed apps or install XAPK & APKS bundles.",
            tip = "You can even inspect or edit APK files right inside Cronos without needing a PC.",
        ),
        OnboardingPerk(
            icon = Icons.Rounded.PlayCircle,
            accent = Color(0xFF60A5FA),
            title = "Built-in Video, Music, PDF & Text Viewer",
            summary = "Watch videos, play music, read PDFs, and edit notes or configs.",
            tip = "Everything opens right inside Cronos — super handy for tweaking game settings or reading docs.",
        ),
        OnboardingPerk(
            icon = Icons.Rounded.CompareArrows,
            accent = Warning,
            title = "Compare Files & Protected Folders",
            summary = "Spot changes between two files side by side.",
            tip = "Connect Shizuku or Root to browse protected Android/data folders smoothly.",
        ),
        OnboardingPerk(
            icon = Icons.Rounded.Palette,
            accent = Color(0xFFFF4D8D),
            title = "Custom Color Wheel & Awake Mode",
            summary = "Dark Glass, Pure Black, White Mode, or any color you pick.",
            tip = "Your screen automatically stays awake during big copies, moves, and unzips so nothing gets cut off.",
        ),
    )

@Composable
private fun HowItWorksStep() {
    val perks = onboardingPerks
    var expandedIndex by remember { mutableIntStateOf(0) }
    val haptic = LocalHapticFeedback.current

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
            text = "Tap any perk below to see how it helps you.",
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
        )
        Spacer(Modifier.height(14.dp))

        perks.forEachIndexed { index, perk ->
            if (index > 0) Spacer(Modifier.height(9.dp))
            InteractivePerkCard(
                perk = perk,
                expanded = expandedIndex == index,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    expandedIndex = if (expandedIndex == index) -1 else index
                },
                modifier = Modifier.staggeredEntrance(index.coerceAtMost(6)),
            )
        }
        Spacer(Modifier.height(14.dp))
    }
}

@Composable
private fun InteractivePerkCard(
    perk: OnboardingPerk,
    expanded: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val arrowRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = spring(dampingRatio = 0.8f, stiffness = 420f),
        label = "perkArrow",
    )
    Column(
        modifier = modifier
            .fillMaxWidth()
            .onboardingGlass(18.dp)
            .border(
                width = if (expanded) 1.1.dp else 0.8.dp,
                color = if (expanded) perk.accent.copy(alpha = 0.50f) else perk.accent.copy(alpha = 0.20f),
                shape = RoundedCornerShape(18.dp),
            )
            .animateContentSize(animationSpec = spring(dampingRatio = 0.85f, stiffness = 420f))
            .bounceClick(pressedScale = 0.98f, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(perk.accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = perk.icon,
                    contentDescription = null,
                    tint = perk.accent,
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = perk.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = perk.summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    lineHeight = 17.sp,
                )
            }
            Spacer(Modifier.width(6.dp))
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                tint = if (expanded) perk.accent else TextSecondary,
                modifier = Modifier
                    .size(20.dp)
                    .graphicsLayer { rotationZ = arrowRotation },
            )
        }
        if (expanded) {
            Spacer(Modifier.height(10.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(perk.accent.copy(alpha = 0.11f))
                    .padding(horizontal = 11.dp, vertical = 8.dp),
            ) {
                Text(
                    text = "Tip: ${perk.tip}",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextPrimary,
                    lineHeight = 16.sp,
                )
            }
        }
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

private val onboardingSwatches = listOf(
    0xFF2F7CFF.toInt(),
    0xFF00C2FF.toInt(),
    0xFF7C4DFF.toInt(),
    0xFFFF4D8D.toInt(),
    0xFFFF6B6B.toInt(),
    0xFFFF9F43.toInt(),
    0xFF4ADE80.toInt(),
    0xFF14B8A6.toInt(),
)

@Composable
private fun ReadyStep(
    storageGranted: Boolean,
    notifGranted: Boolean,
    usageGranted: Boolean,
    shizukuGranted: Boolean,
    amoled: Boolean,
    lightMode: Boolean,
    themeMode: ThemeMode,
    customColor: Int,
    onSelectDarkGlass: () -> Unit,
    onSelectAmoled: () -> Unit,
    onSelectLight: () -> Unit,
    onSelectThemeMode: (ThemeMode) -> Unit,
    onSelectCustomColor: (Int) -> Unit,
) {
    val grantedCount = listOf(storageGranted, notifGranted, usageGranted, shizukuGranted).count { it }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(14.dp))
        Box(
            modifier = Modifier
                .size(74.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(Success.copy(alpha = 0.16f))
                .border(1.2.dp, Success.copy(alpha = 0.48f), RoundedCornerShape(24.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.RocketLaunch,
                contentDescription = null,
                tint = Success,
                modifier = Modifier.size(36.dp),
            )
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = "You're all set!",
            style = MaterialTheme.typography.headlineMedium,
            color = TextPrimary,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = if (storageGranted) {
                "$grantedCount permissions active. Pick your favorite look below!"
            } else {
                "Storage access isn't granted yet — you can grant it anytime inside Files."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        Spacer(Modifier.height(16.dp))

        // Canvas Style: Dark Glass / Pure Black / Light Mode
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .onboardingGlass(18.dp)
                .border(0.8.dp, GlassWhite.copy(alpha = 0.09f), RoundedCornerShape(18.dp))
                .padding(14.dp),
        ) {
            Text(
                text = "Choose your background",
                style = MaterialTheme.typography.titleSmall,
                color = TextPrimary,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = "Switch anytime in Settings → Appearance.",
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
            )
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OnboardingChoiceChip(
                    label = "Dark Glass",
                    selected = !amoled && !lightMode,
                    modifier = Modifier.weight(1f),
                    onClick = onSelectDarkGlass,
                )
                OnboardingChoiceChip(
                    label = "Pure Black",
                    selected = amoled && !lightMode,
                    modifier = Modifier.weight(1f),
                    onClick = onSelectAmoled,
                )
                OnboardingChoiceChip(
                    label = "Light Mode",
                    selected = lightMode,
                    modifier = Modifier.weight(1f),
                    onClick = onSelectLight,
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        // Color Style: Cronos / Material You / Pure Material / Custom Color + Swatches
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .onboardingGlass(18.dp)
                .border(0.8.dp, GlassWhite.copy(alpha = 0.09f), RoundedCornerShape(18.dp))
                .padding(14.dp),
        ) {
            Text(
                text = "Choose your color theme",
                style = MaterialTheme.typography.titleSmall,
                color = TextPrimary,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OnboardingChoiceChip(
                    label = "Cronos",
                    selected = themeMode == ThemeMode.Cronos,
                    modifier = Modifier.weight(1f),
                    onClick = { onSelectThemeMode(ThemeMode.Cronos) },
                )
                OnboardingChoiceChip(
                    label = "Material You",
                    selected = themeMode == ThemeMode.Material,
                    modifier = Modifier.weight(1f),
                    onClick = { onSelectThemeMode(ThemeMode.Material) },
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OnboardingChoiceChip(
                    label = "Pure Material",
                    selected = themeMode == ThemeMode.PureMaterial,
                    modifier = Modifier.weight(1f),
                    onClick = { onSelectThemeMode(ThemeMode.PureMaterial) },
                )
                OnboardingChoiceChip(
                    label = "Custom Color",
                    selected = themeMode == ThemeMode.Custom,
                    modifier = Modifier.weight(1f),
                    onClick = { onSelectThemeMode(ThemeMode.Custom) },
                )
            }

            if (themeMode == ThemeMode.Custom) {
                Spacer(Modifier.height(12.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    items(onboardingSwatches, key = { it }) { argb ->
                        val picked = argb == customColor
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(Color(argb))
                                .border(
                                    width = if (picked) 2.5.dp else 1.dp,
                                    color = if (picked) TextPrimary else GlassWhite.copy(alpha = 0.25f),
                                    shape = CircleShape,
                                )
                                .bounceClick(pressedScale = 0.9f) { onSelectCustomColor(argb) },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (picked) {
                                Icon(Icons.Rounded.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Tip: Open Settings → Appearance for the full color wheel!",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                )
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun OnboardingChoiceChip(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(if (selected) CronosCyan.copy(alpha = 0.20f) else GlassWhite.copy(alpha = 0.05f))
            .border(
                width = if (selected) 1.2.dp else 0.8.dp,
                color = if (selected) CronosCyan else GlassWhite.copy(alpha = 0.14f),
                shape = shape,
            )
            .bounceClick(pressedScale = 0.96f, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) TextPrimary else TextSecondary,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
        )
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
