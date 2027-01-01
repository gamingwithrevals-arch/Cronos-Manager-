package com.cronosmanager.app.ui.screens

import com.cronosmanager.app.ui.components.MotionPrefs
import com.cronosmanager.app.ui.components.glassTrackColor
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.luminance
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.expandVertically
import androidx.compose.animation.AnimatedVisibility
import com.cronosmanager.app.ui.components.glassHairlineColor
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
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.QueryStats
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.PauseCircle
import androidx.compose.material.icons.rounded.PhonelinkLock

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
        val lockPagerForColorWheel = pagerState.currentPage == 3 && AppPrefs.themeMode == ThemeMode.Custom
        HorizontalPager(
            state = pagerState,
            userScrollEnabled = !lockPagerForColorWheel,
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
    val glowScaleState = if (MotionPrefs.enabled) {
        rememberInfiniteTransition(label = "welcomePulse").animateFloat(
            initialValue = 0.94f,
            targetValue = 1.07f,
            animationSpec = infiniteRepeatable(
                animation = tween(2200, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "glowScale",
        )
    } else {
        null
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Spacer(Modifier.height(24.dp))

        // Animated glowing Cronos app logo
        Box(contentAlignment = Alignment.Center) {
            Box(
                modifier = Modifier
                    .size(144.dp)
                    .graphicsLayer {
                        val s = glowScaleState?.value ?: 1f
                        scaleX = s
                        scaleY = s
                    }
                    .clip(CircleShape)
                    .background(
                        Brush.radialGradient(
                            colors = listOf(CronosCyan.copy(alpha = 0.30f), Color.Transparent),
                        ),
                    ),
            )
            AnimatedCronosLogo(size = 92.dp, cornerRadius = 26.dp)
        }

        Spacer(Modifier.height(26.dp))

        Text(
            text = "Welcome to",
            style = MaterialTheme.typography.titleMedium,
            color = CronosCyan,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "Cronos Manager",
            style = MaterialTheme.typography.headlineLarge,
            color = TextPrimary,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = "The ultimate file, archive & sharing tool for Android.",
            style = MaterialTheme.typography.bodyLarge,
            color = TextSecondary,
            textAlign = TextAlign.Center,
            lineHeight = 23.sp,
            modifier = Modifier.padding(horizontal = 24.dp),
        )

        Spacer(Modifier.height(26.dp))

        // Clean single-line highlight pills
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WelcomeMiniPill(Icons.Rounded.Bolt, "Blazing Fast", CronosCyan)
            WelcomeMiniPill(Icons.Rounded.AutoAwesome, "Saves Space", Color(0xFFA78BFA))
            WelcomeMiniPill(Icons.Rounded.Shield, "Private", Success)
        }

        Spacer(Modifier.height(28.dp))
    }
}

@Composable
private fun WelcomeMiniPill(icon: ImageVector, label: String, accent: Color) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(accent.copy(alpha = 0.14f))
            .border(0.9.dp, accent.copy(alpha = 0.36f), RoundedCornerShape(50))
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(5.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = TextPrimary,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private enum class PerkCategory(val label: String) {
    Archives("Archives"),
    FilesShare("Files & Share"),
    ToolsApps("Tools & Apps"),
    SmartUi("Smart & Smooth"),
}

private data class OnboardingPerk(
    val category: PerkCategory,
    val icon: ImageVector,
    val accent: Color,
    val title: String,
    val summary: String,
    val howItWorks: String,
)

private val onboardingPerks: List<OnboardingPerk>
    get() = listOf(
        // 1. Archives — Rust shrink-in-place powerhouse
        OnboardingPerk(
            category = PerkCategory.Archives,
            icon = Icons.Rounded.Archive,
            accent = CronosCyan,
            title = "Shrink-in-Place Extract & Pack",
            summary = "Unpack & pack huge ZIP, 7Z, RAR5, PS4 PKG, ISO & macOS DMG without double space.",
            howItWorks = "Reclaims archive space progressively as data writes, checks exact peak room with a 1 GB safety shield before starting, and runs multi-core Rust engines at full speed.",
        ),
        OnboardingPerk(
            category = PerkCategory.Archives,
            icon = Icons.Rounded.AutoAwesome,
            accent = Color(0xFF34D399),
            title = "Create Any Format + Encryption",
            summary = "Native ZIP, 7Z, RAR5, TAR & ZST with AES-256, split volumes & background packing.",
            howItWorks = "Samples real compressibility before packing, suggests Store on already-compressed game assets, and keeps packing in the background even when your screen is locked.",
        ),
        OnboardingPerk(
            category = PerkCategory.Archives,
            icon = Icons.Rounded.PauseCircle,
            accent = Warning,
            title = "Pause, Resume, Batch & Salvage",
            summary = "Pause solid 7Z & RAR5 mid-block, batch-unzip queues, or rescue broken ZIPs.",
            howItWorks = "Crash-safe journaling lets you pause huge game extractions anytime, repair interrupted RARs, or salvage readable files from incomplete downloads.",
        ),

        // 2. Files & Share
        OnboardingPerk(
            category = PerkCategory.FilesShare,
            icon = Icons.Rounded.SwapHoriz,
            accent = CronosCyan,
            title = "Dual-Pane & Instant Moves",
            summary = "Side-by-side folders, tap-icon quick select, combined sizes & millisecond moves.",
            howItWorks = "Tap any file icon to select, tap the selected count pill for combined folder sizes, pin 1-tap bookmarks, and move folders safely with Space Plan.",
        ),
        OnboardingPerk(
            category = PerkCategory.FilesShare,
            icon = Icons.Rounded.Wifi,
            accent = Color(0xFF2DD4BF),
            title = "Cronos Share",
            summary = "Send photos, videos, installed APKs, folders & text locally — zero cables or mobile data.",
            howItWorks = "Auto-discovers nearby Cronos phones over Wi-Fi or Hotspot, pairs in 1 second via QR, bundles split APKs automatically, and protects active transfers with smart guards.",
        ),
        OnboardingPerk(
            category = PerkCategory.FilesShare,
            icon = Icons.Rounded.PhonelinkLock,
            accent = Warning,
            title = "Shizuku, Root & Floating Unzip",
            summary = "Access Android/data & obb folders, plus unzip from any browser in a floating popup.",
            howItWorks = "Manage game saves, mods, and emulator folders effortlessly, or open archives straight over Chrome, Telegram, and download managers.",
        ),

        // 3. Tools & Apps
        OnboardingPerk(
            category = PerkCategory.ToolsApps,
            icon = Icons.Rounded.CleaningServices,
            accent = Success,
            title = "Storage Map & Cache Cleaner",
            summary = "Visual storage treemap, exact duplicate finder & safe one-tap app cache cleanup.",
            howItWorks = "Spot giant files and duplicate copies instantly across your phone and reclaim gigabytes safely.",
        ),
        OnboardingPerk(
            category = PerkCategory.ToolsApps,
            icon = Icons.Rounded.Android,
            accent = Color(0xFF4ADE80),
            title = "APK Inspector & XAPK Installer",
            summary = "Back up installed apps, inspect/sign APKs, or install XAPK/APKS bundles in one tap.",
            howItWorks = "View permissions, native ABIs, and signatures, edit metadata, or install multi-split game bundles directly.",
        ),
        OnboardingPerk(
            category = PerkCategory.ToolsApps,
            icon = Icons.Rounded.CompareArrows,
            accent = Color(0xFFA78BFA),
            title = "Pro Text, Hex & Side-by-Side Diff",
            summary = "Edit game configs & binary files with syntax highlighting, or compare two files/APKs.",
            howItWorks = "Includes find/replace, undo/redo, config backup snapshots, and atomic 2-pass batch renaming.",
        ),

        // 4. Smart & Smooth
        OnboardingPerk(
            category = PerkCategory.SmartUi,
            icon = Icons.Rounded.Shield,
            accent = Success,
            title = "Background Tasks & Smart Guards",
            summary = "WakeLock services keep jobs alive while locked, with smart exit & transfer protection.",
            howItWorks = "Track extractions, packing, copies & Cronos Share live in the Activity tab without losing work to accidental swipes.",
        ),
        OnboardingPerk(
            category = PerkCategory.SmartUi,
            icon = Icons.Rounded.PlayCircle,
            accent = Color(0xFF60A5FA),
            title = "Built-in Media, PDF & Office",
            summary = "Videos, music, PDFs, EPUBs, Word, Excel, SVG & fonts open natively inside Cronos.",
            howItWorks = "Even PDFs and EPUBs render real live thumbnails right inside your file browser.",
        ),
        OnboardingPerk(
            category = PerkCategory.SmartUi,
            icon = Icons.Rounded.Palette,
            accent = Color(0xFFFF4D8D),
            title = "Smoked Glass & Full Color Wheel",
            summary = "120Hz smoked-glass UI with Dark Glass, Pure Black, Light Mode, Material You & HSV wheel.",
            howItWorks = "Customize your exact look on the final step — every surface, hairline, and icon adapts live.",
        ),
    )

@Composable
private fun HowItWorksStep() {
    var selectedCategory by remember { mutableStateOf(PerkCategory.Archives) }
    var expandedTitle by remember { mutableStateOf<String?>(null) }
    val haptic = LocalHapticFeedback.current

    Column(
        modifier = Modifier.fillMaxSize(),
    ) {
        Spacer(Modifier.height(4.dp))
        Text(
            text = "What makes Cronos special",
            style = MaterialTheme.typography.headlineSmall,
            color = TextPrimary,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = "Pick a category and tap any card to see how it works.",
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
        )
        Spacer(Modifier.height(12.dp))

        // Interactive category filter pills
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            items(PerkCategory.entries, key = { it.name }) { cat ->
                val active = cat == selectedCategory
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (active) CronosCyan.copy(alpha = 0.22f) else GlassWhite.copy(alpha = 0.06f))
                        .border(
                            width = if (active) 1.2.dp else 0.8.dp,
                            color = if (active) CronosCyan else GlassWhite.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(50),
                        )
                        .bounceClick(pressedScale = 0.94f) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            selectedCategory = cat
                            expandedTitle = null
                        }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = cat.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (active) TextPrimary else TextSecondary,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        // Animated category transition — only 3–4 clean cards on screen at once!
        AnimatedContent(
            targetState = selectedCategory,
            transitionSpec = {
                val forward = targetState.ordinal >= initialState.ordinal
                val dir = if (forward) 1 else -1
                (fadeIn(tween(200)) + slideInHorizontally(tween(220)) { dir * it / 5 }) togetherWith
                    (fadeOut(tween(140)) + slideOutHorizontally(tween(180)) { -dir * it / 5 })
            },
            label = "perkCategorySwitch",
            modifier = Modifier.weight(1f),
        ) { cat ->
            val perks = onboardingPerks.filter { it.category == cat }
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
            ) {
                perks.forEachIndexed { index, perk ->
                    if (index > 0) Spacer(Modifier.height(9.dp))
                    val isExpanded = expandedTitle == perk.title || (expandedTitle == null && index == 0)
                    InteractivePerkCard(
                        perk = perk,
                        expanded = isExpanded,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            expandedTitle = if (isExpanded) "" else perk.title
                        },
                        modifier = Modifier.staggeredEntrance(index),
                    )
                }
                Spacer(Modifier.height(10.dp))
            }
        }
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
                    text = perk.howItWorks,
                    style = MaterialTheme.typography.labelSmall,
                    color = TextPrimary,
                    lineHeight = 17.sp,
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
    val haptics = LocalHapticFeedback.current
    val grantedCount = listOf(storageGranted, notifGranted, usageGranted, shizukuGranted).count { it }
    val surfaceLabel = when {
        lightMode -> "Light Mode"
        amoled -> "Pure Black"
        else -> "Dark Glass"
    }
    val accentBrush = remember(CronosBlue, CronosCyan) {
        Brush.horizontalGradient(listOf(CronosBlue, CronosCyan))
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(6.dp))
        Text(
            text = "Style your Cronos",
            style = MaterialTheme.typography.headlineSmall,
            color = TextPrimary,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = if (storageGranted) {
                "$grantedCount permissions ready · Changes preview live below."
            } else {
                "Storage access can be enabled anytime inside Files."
            },
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        Spacer(Modifier.height(12.dp))

        // Live Interactive Theme Preview Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .onboardingGlass(20.dp)
                .border(1.dp, CronosCyan.copy(alpha = 0.34f), RoundedCornerShape(20.dp))
                .padding(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AnimatedCronosLogo(size = 42.dp, cornerRadius = 12.dp)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Cronos Manager",
                        style = MaterialTheme.typography.titleSmall,
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "${themeMode.label} · $surfaceLabel",
                        style = MaterialTheme.typography.labelSmall,
                        color = CronosCyan,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Success.copy(alpha = 0.16f))
                        .border(0.8.dp, Success.copy(alpha = 0.36f), RoundedCornerShape(50))
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = "Live",
                        style = MaterialTheme.typography.labelSmall,
                        color = Success,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(50))
                    .background(glassTrackColor(0.10f)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.72f)
                        .height(6.dp)
                        .clip(RoundedCornerShape(50))
                        .background(accentBrush),
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        // Canvas Style: Dark Glass / Pure Black / Light Mode
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .onboardingGlass(18.dp)
                .border(0.8.dp, glassHairlineColor(0.09f), RoundedCornerShape(18.dp))
                .padding(14.dp),
        ) {
            Text(
                text = "Background",
                style = MaterialTheme.typography.titleSmall,
                color = TextPrimary,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OnboardingChoiceChip(
                    label = "Dark Glass",
                    selected = !amoled && !lightMode,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSelectDarkGlass()
                    },
                )
                OnboardingChoiceChip(
                    label = "Pure Black",
                    selected = amoled && !lightMode,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSelectAmoled()
                    },
                )
                OnboardingChoiceChip(
                    label = "Light Mode",
                    selected = lightMode,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSelectLight()
                    },
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        // Color Style: Cronos / Material You / Pure Material / Custom Color + Full Interactive HSV Wheel
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .onboardingGlass(18.dp)
                .border(0.8.dp, glassHairlineColor(0.09f), RoundedCornerShape(18.dp))
                .animateContentSize(animationSpec = spring(dampingRatio = 0.85f, stiffness = 420f))
                .padding(14.dp),
        ) {
            Text(
                text = "Color theme",
                style = MaterialTheme.typography.titleSmall,
                color = TextPrimary,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OnboardingChoiceChip(
                    label = "Cronos",
                    selected = themeMode == ThemeMode.Cronos,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSelectThemeMode(ThemeMode.Cronos)
                    },
                )
                OnboardingChoiceChip(
                    label = "Material You",
                    selected = themeMode == ThemeMode.Material,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSelectThemeMode(ThemeMode.Material)
                    },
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
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSelectThemeMode(ThemeMode.PureMaterial)
                    },
                )
                OnboardingChoiceChip(
                    label = "Custom Color",
                    selected = themeMode == ThemeMode.Custom,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSelectThemeMode(ThemeMode.Custom)
                    },
                )
            }

            AnimatedVisibility(
                visible = themeMode == ThemeMode.Custom,
                enter = fadeIn(tween(180)) + expandVertically(tween(220)),
                exit = fadeOut(tween(140)) + shrinkVertically(tween(180)),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Spacer(Modifier.height(12.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        items(customThemeSwatches, key = { it }) { argb ->
                            val picked = argb == customColor
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(Color(argb))
                                    .border(
                                        width = if (picked) 2.5.dp else 1.dp,
                                        color = if (picked) TextPrimary else glassHairlineColor(0.22f),
                                        shape = CircleShape,
                                    )
                                    .bounceClick(pressedScale = 0.9f) {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onSelectCustomColor(argb)
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (picked) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = null,
                                        tint = if (Color(argb).luminance() > 0.45f) Color(0xFF0A0D14) else Color.White,
                                        modifier = Modifier.size(17.dp),
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    HsvColorWheelPicker(
                        colorArgb = customColor,
                        onColorChanged = onSelectCustomColor,
                        wheelSize = 176.dp,
                    )
                }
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
                if (granted) Success.copy(alpha = 0.36f) else glassHairlineColor(0.08f),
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
