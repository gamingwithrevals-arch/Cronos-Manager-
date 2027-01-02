package com.cronosmanager.app.ui

import com.cronosmanager.app.ui.components.cronosTabExit
import com.cronosmanager.app.ui.components.cronosTabEnter
import com.cronosmanager.app.ui.components.ArchivePasswordDialog
import com.cronosmanager.app.ui.components.MotionPrefs
import com.cronosmanager.app.ui.components.CronosMotion
import com.cronosmanager.app.ui.components.glassTrackColor
import com.cronosmanager.app.download.DownloadManager
import com.cronosmanager.app.download.DownloadNavigationBridge
import com.cronosmanager.app.lan.LanShare
import com.cronosmanager.app.lan.LanTransferManager
import com.cronosmanager.app.ui.components.LocalChromeVisibilityHost
import com.cronosmanager.app.ui.components.ChromeVisibilityHost
import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.cronosmanager.app.ExternalArchiveBridge
import com.cronosmanager.app.data.AppPrefs
import com.cronosmanager.app.data.AppUpdateInfo
import com.cronosmanager.app.data.AppUpdater
import com.cronosmanager.app.data.BatchExtractor
import com.cronosmanager.app.data.BrowserMode
import com.cronosmanager.app.data.CheckData
import com.cronosmanager.app.data.LiveTaskStore
import com.cronosmanager.app.data.ThemeMode
import com.cronosmanager.app.data.UiEffect
import com.cronosmanager.app.service.ExtractionNotifications
import com.cronosmanager.app.service.ExtractionService
import com.cronosmanager.app.service.etaText
import com.cronosmanager.app.ui.background.LiquidBackground
import com.cronosmanager.app.ui.components.BottomNav
import com.cronosmanager.app.ui.components.LocalFloatingFabHost
import com.cronosmanager.app.ui.components.FloatingFabHost
import com.cronosmanager.app.ui.components.SheetOverlayHost
import com.cronosmanager.app.ui.components.LocalSheetOverlayHost
import com.cronosmanager.app.ui.components.LocalContentHazeState
import dev.chrisbanes.haze.haze
import dev.chrisbanes.haze.HazeState
import com.cronosmanager.app.ui.components.CheckingOverlay
import com.cronosmanager.app.ui.components.CronosStatusState
import com.cronosmanager.app.ui.components.CronosSwipeToast
import com.cronosmanager.app.ui.components.cronosDockEnter
import com.cronosmanager.app.ui.components.cronosDockExit
import com.cronosmanager.app.media.PlaybackEngine
import com.cronosmanager.app.ui.components.MiniPlayerBar
import com.cronosmanager.app.ui.components.CronosBottomSheet
import com.cronosmanager.app.ui.components.CronosBottomSheetSurface
import com.cronosmanager.app.ui.components.GlassModalCard
import com.cronosmanager.app.ui.components.MainTab
import com.cronosmanager.app.ui.components.cronosOverlayEnter
import com.cronosmanager.app.ui.components.dialogPopIn
import com.cronosmanager.app.ui.components.cronosOverlayExit
import com.cronosmanager.app.ui.components.cronosPopEnter
import com.cronosmanager.app.ui.components.cronosPopExit
import com.cronosmanager.app.ui.components.cronosPushEnter
import com.cronosmanager.app.ui.components.cronosPushExit
import com.cronosmanager.app.ui.components.PlanBar
import com.cronosmanager.app.ui.components.PrimaryButton
import com.cronosmanager.app.ui.components.SecondaryButton
import com.cronosmanager.app.ui.screens.AppUpdateDialog
import com.cronosmanager.app.ui.screens.ArchiveViewerScreen
import com.cronosmanager.app.ui.screens.BatchExtractScreen
import com.cronosmanager.app.ui.screens.BrowseRequest
import com.cronosmanager.app.ui.screens.BrowseRequests
import com.cronosmanager.app.ui.screens.DashboardScreen
import com.cronosmanager.app.ui.screens.DownloadManagerScreen
import com.cronosmanager.app.ui.screens.FileBrowserScreen
import com.cronosmanager.app.ui.screens.FileManagerScreen
import com.cronosmanager.app.ui.screens.InstalledAppsScreen
import com.cronosmanager.app.ui.screens.LanTransferScreen
import com.cronosmanager.app.ui.screens.OnboardingScreen
import com.cronosmanager.app.ui.screens.SettingsScreen
import com.cronosmanager.app.ui.screens.TasksScreen
import com.cronosmanager.app.ui.screens.ThemeScreen
import com.cronosmanager.app.ui.theme.IsLightTheme
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.Danger
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary
import com.cronosmanager.app.util.XapkInstaller
import com.cronosmanager.app.util.formatBytes
import com.cronosmanager.app.viewmodel.CronosViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.cronosmanager.app.data.CacheCleaner
import androidx.compose.ui.platform.LocalConfiguration

private object Routes {
    const val Onboarding = "onboarding"
    const val Home = "home"
    const val Settings = "settings"
    const val Files = "files"
    const val ThemePicker = "theme"
    const val Lan = "lan"
    const val Apps = "apps"
    const val Tasks = "tasks"
    const val Downloads = "downloads"

    fun browser(mode: BrowserMode) = "browser/${mode.name}"
}

private fun Context.findAppActivity(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}

@Composable
fun CronosApp(viewModel: CronosViewModel = viewModel()) {
    val appContext = LocalContext.current
    remember { AppPrefs.load(appContext) }
    val pendingExternalArchive by ExternalArchiveBridge.pendingArchive.collectAsState()
    val pendingDownloadsSeq by DownloadNavigationBridge.requestSeq.collectAsState()
    val animateNav = MotionPrefs.enabled
    val nav = rememberNavController()
    var archiveSheetPath by remember { mutableStateOf<String?>(null) }
    var batchSheetOpen by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var passwordDialog by remember { mutableStateOf(false) }
    var wrongPassword by remember { mutableStateOf(false) }
    var noSpaceCheck by remember { mutableStateOf<CheckData?>(null) }
    var homeExitArmed by remember { mutableStateOf(false) }
    var availableUpdate by remember { mutableStateOf<AppUpdateInfo?>(null) }

    LaunchedEffect(Unit) {
        AppUpdater.cleanupInstalledApks(appContext)
        AppUpdater.checkForUpdate().onSuccess { update ->
            if (update != null) availableUpdate = update
        }
    }

    val backStack by nav.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route
    val currentTab: MainTab? = when (currentRoute) {
        Routes.Home -> MainTab.Home
        Routes.Files -> MainTab.Browse
        Routes.Tasks -> MainTab.Tasks
        Routes.Settings -> MainTab.Settings
        else -> null
    }
    CronosBackgroundServiceHost(viewModel = viewModel)

    LaunchedEffect(homeExitArmed) {
        if (homeExitArmed) {
            delay(2_000)
            homeExitArmed = false
        }
    }

    BackHandler(enabled = currentRoute == Routes.Home) {
        val liveWork = isAnyBackgroundWorkActive(viewModel)
        if (homeExitArmed) {
            val activity = appContext.findAppActivity()
            if (liveWork) {
                activity?.moveTaskToBack(true)
            } else {
                activity?.finish()
            }
            homeExitArmed = false
        } else {
            homeExitArmed = true
            val exitHint = if (liveWork) {
                "Tasks running in background — press back again to minimize."
            } else {
                "Press back again to exit."
            }
            scope.launch {
                snackbar.currentSnackbarData?.dismiss()
                snackbar.showSnackbar(exitHint, duration = SnackbarDuration.Short)
            }
        }
    }

    LaunchedEffect(pendingDownloadsSeq) {
        if (!DownloadNavigationBridge.consumeIfPending(pendingDownloadsSeq)) return@LaunchedEffect
        nav.navigate(Routes.Downloads) { launchSingleTop = true }
    }

    LaunchedEffect(pendingExternalArchive) {
        val archivePath = pendingExternalArchive ?: return@LaunchedEffect
        ExternalArchiveBridge.consume()
        archiveSheetPath = archivePath
    }

    val pendingBrowse = BrowseRequests.pending
    LaunchedEffect(pendingBrowse) {
        if (pendingBrowse != null) {
            archiveSheetPath = null
            batchSheetOpen = false
            openFilesTab(nav)
        }
    }



    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is UiEffect.OpenSetup -> {
                    // Always open in the unified Extract Archive popup (never the legacy full-screen setup)
                    if (archiveSheetPath != effect.check.archive) {
                        archiveSheetPath = effect.check.archive
                    }
                }
                is UiEffect.NoSpace -> noSpaceCheck = effect.check
                is UiEffect.PasswordNeeded -> {
                    wrongPassword = effect.wrong
                    passwordDialog = true
                }
                is UiEffect.Message -> scope.launch { snackbar.showSnackbar(effect.text) }
                is UiEffect.ExtractionStarted -> {
                    if (archiveSheetPath == null) {
                        archiveSheetPath = viewModel.extraction.value.archive.ifBlank { viewModel.currentCheck?.archive }
                    }
                }
                is UiEffect.RestoreCompleted -> {
                    viewModel.resetExtraction()
                    scope.launch { snackbar.showSnackbar(effect.message) }
                    openFilesTab(nav)
                }
            }
        }
    }

    val contentHazeState = remember { HazeState() }
    val sheetHost = remember { SheetOverlayHost() }
    val fabHost = remember { FloatingFabHost() }
    val chromeHost = remember { ChromeVisibilityHost() }
    CompositionLocalProvider(
        LocalContentHazeState provides contentHazeState,
        LocalSheetOverlayHost provides sheetHost,
        LocalFloatingFabHost provides fabHost,
        LocalChromeVisibilityHost provides chromeHost,
    ) {
    Box(Modifier.fillMaxSize()) {

        val configuration = LocalConfiguration.current
        val compactHeight = configuration.screenHeightDp < 480
        var lastTab by remember { mutableStateOf(MainTab.Home) }
        if (currentTab != null) lastTab = currentTab

        val navHostContent: @Composable (Modifier) -> Unit = { hostMod ->
            NavHost(
                navController = nav,
                startDestination = remember { if (AppPrefs.onboardingCompleted) Routes.Home else Routes.Onboarding },
                modifier = hostMod,
                enterTransition = {
                    if (!animateNav) EnterTransition.None
                    else if (isMainTabRoute(initialState.destination.route) && isMainTabRoute(targetState.destination.route)) {
                        val dir = if (mainTabIndex(targetState.destination.route) >= mainTabIndex(initialState.destination.route)) 1 else -1
                        cronosTabEnter(dir)
                    } else cronosPushEnter()
                },
                exitTransition = {
                    if (!animateNav) ExitTransition.None
                    else if (isMainTabRoute(initialState.destination.route) && isMainTabRoute(targetState.destination.route)) {
                        val dir = if (mainTabIndex(targetState.destination.route) >= mainTabIndex(initialState.destination.route)) 1 else -1
                        cronosTabExit(dir)
                    } else cronosPushExit()
                },
                popEnterTransition = {
                    if (!animateNav) EnterTransition.None
                    else if (isMainTabRoute(initialState.destination.route) && isMainTabRoute(targetState.destination.route)) {
                        val dir = if (mainTabIndex(targetState.destination.route) >= mainTabIndex(initialState.destination.route)) 1 else -1
                        cronosTabEnter(dir)
                    } else cronosPopEnter()
                },
                popExitTransition = {
                    if (!animateNav) ExitTransition.None
                    else if (isMainTabRoute(initialState.destination.route) && isMainTabRoute(targetState.destination.route)) {
                        val dir = if (mainTabIndex(targetState.destination.route) >= mainTabIndex(initialState.destination.route)) 1 else -1
                        cronosTabExit(dir)
                    } else cronosPopExit()
                },
            ) {
                composable(Routes.Onboarding) {
                    OnboardingScreen(
                        onFinished = {
                            nav.navigate(Routes.Home) {
                                popUpTo(Routes.Onboarding) { inclusive = true }
                                launchSingleTop = true
                            }
                        },
                    )
                }
                composable(Routes.Home) {
                    DashboardScreen(
                        onOpenBrowse = { category, folder ->
                            BrowseRequests.pending = BrowseRequest(category, folder)
                            openFilesTab(nav)
                        },
                        onOpenSearch = {
                            BrowseRequests.pending = BrowseRequest(category = null, folder = null, focusSearch = true)
                            openFilesTab(nav)
                        },
                        onOpenExtract = { nav.navigate(Routes.browser(BrowserMode.Archive)) },
                        onOpenBackupApps = { nav.navigate(Routes.Apps) { launchSingleTop = true } },
                        onOpenLan = { nav.navigate(Routes.Lan) { launchSingleTop = true } },
                        onOpenDownloads = { nav.navigate(Routes.Downloads) { launchSingleTop = true } },
                        onOpenArchive = { archiveSheetPath = it },
                    )
                }
                composable(Routes.Files) {
                    FileManagerScreen(
                        viewModel = viewModel,
                        onOpenArchive = { archiveSheetPath = it },
                        onOpenBatchExtract = { batchSheetOpen = true },
                        onBackToHome = { nav.popBackStack(Routes.Home, inclusive = false) },
                    )
                }
                composable(Routes.Tasks) {
                    TasksScreen(
                        viewModel = viewModel,
                        onOpenExtractScreen = {
                            val activePath = viewModel.extraction.value.archive.ifBlank { viewModel.currentCheck?.archive }
                            if (!activePath.isNullOrBlank()) {
                                archiveSheetPath = activePath
                            }
                        },
                        onOpenBatchScreen = { batchSheetOpen = true },
                        onOpenLan = { nav.navigate(Routes.Lan) },
                        onOpenDownloads = { nav.navigate(Routes.Downloads) },
                    )
                }
                composable(Routes.Settings) {
                    SettingsScreen(
                        viewModel = viewModel,
                        onOpenTheme = { nav.navigate(Routes.ThemePicker) },
                    )
                }
                composable(Routes.browser(BrowserMode.Archive)) {
                    FileBrowserScreen(viewModel, BrowserMode.Archive, { nav.popBackStack() }) { }
                }
                composable(Routes.browser(BrowserMode.Folder)) {
                    FileBrowserScreen(viewModel, BrowserMode.Folder, { nav.popBackStack() }) { path ->
                        viewModel.applyOutputFolder(path)
                        nav.popBackStack()
                    }
                }
                composable(Routes.ThemePicker) { ThemeScreen(viewModel = viewModel) { nav.popBackStack() } }
                composable(Routes.Lan) { LanTransferScreen { nav.popBackStack() } }
                composable(Routes.Apps) { InstalledAppsScreen { nav.popBackStack() } }
                composable(Routes.Downloads) {
                    DownloadManagerScreen(
                        onBack = { nav.popBackStack() },
                        onOpenDownloadsFolder = {
                            BrowseRequests.pending = BrowseRequest("Downloads", null)
                            openFilesTab(nav)
                        },
                    )
                }
            }
        }

        // Live Haze source layer for smoked-blur chrome; skipped in PureMaterial (zero wasted offscreen pass)
        val hazeEnabled = AppPrefs.themeMode != ThemeMode.PureMaterial
        val rootContentMod = if (hazeEnabled) Modifier.fillMaxSize().haze(state = contentHazeState) else Modifier.fillMaxSize()
        Box(rootContentMod) {
            when {
                AppPrefs.themeMode == ThemeMode.PureMaterial -> Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
                AppPrefs.amoled && !AppPrefs.lightMode -> Box(Modifier.fillMaxSize().background(Color.Black))
                else -> LiquidBackground(animate = animateNav)
            }

            navHostContent(Modifier.fillMaxSize())
        }

        // Unified floating smoked-blur bottom pill dock (Portrait, Landscape, Foldable & Tablet)
        AnimatedVisibility(
            visible = currentTab != null && sheetHost.entries.isEmpty() && !chromeHost.hideBottomChrome,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = if (animateNav) slideInVertically(CronosMotion.iosSheetOffsetSpring()) { it } + fadeIn(tween(160)) else EnterTransition.None,
            exit = if (animateNav) slideOutVertically(CronosMotion.iosDismissOffsetSpring()) { it } + fadeOut(tween(120)) else ExitTransition.None,
        ) {
            CronosBottomNavHost(
                viewModel = viewModel,
                selected = currentTab ?: lastTab,
                onSelect = { navigateTab(nav, it) },
                hazeState = contentHazeState,
            )
        }

        // Screen-provided smoked-blur FAB rendered outside Haze source (single GPU blur pass)
        val activeFabSlot = fabHost.slot
        if (activeFabSlot != null) {
            activeFabSlot.draw(this, contentHazeState)
        }

        CronosMiniPlayerAndToastOverlay(
            currentTab = currentTab,
            compactHeight = compactHeight,
            hideOverlay = sheetHost.entries.isNotEmpty() || chromeHost.hideBottomChrome,
            snackbar = snackbar,
            hazeState = contentHazeState,
            modifier = Modifier.align(Alignment.BottomCenter),
        )

        // All CronosBottomSheet popups rendered in-window with real GPU smoked-black Haze blur
        sheetHost.entries.forEach { entry ->
            key(entry.key) {
                CronosBottomSheetSurface(
                    entry = entry,
                    hazeState = contentHazeState,
                )
            }
        }

        AnimatedVisibility(
            visible = viewModel.isChecking,
            enter = cronosOverlayEnter(),
            exit = cronosOverlayExit(),
        ) {
            CheckingOverlay()
        }

        CronosXapkModalOverlay()
    }

    LaunchedEffect(viewModel.lastCheckFailure, archiveSheetPath) {
        val failed = viewModel.lastCheckFailure ?: return@LaunchedEffect
        if (archiveSheetPath == failed.first) {
            archiveSheetPath = null
            viewModel.clearCheckFailure()
        }
    }

    val activeSheetArchive = archiveSheetPath
    if (activeSheetArchive != null && currentRoute != Routes.browser(BrowserMode.Folder)) {
        val dismissArchiveSheet = {
            val stillExtracting = viewModel.extraction.value.running
            archiveSheetPath = null
            if (stillExtracting) {
                scope.launch {
                    snackbar.currentSnackbarData?.dismiss()
                    snackbar.showSnackbar("Extraction continues in background — check Tasks.", duration = SnackbarDuration.Short)
                }
            }
        }
        CronosBottomSheet(
            onDismissRequest = dismissArchiveSheet,
            glow = CronosCyan,
        ) {
            ArchiveViewerScreen(
                viewModel = viewModel,
                path = activeSheetArchive,
                onBack = dismissArchiveSheet,
                onChooseFolder = { nav.navigate(Routes.browser(BrowserMode.Folder)) },
                onDone = {
                    val outDir = viewModel.extraction.value.output.takeIf { it.isNotBlank() }
                    if (outDir != null) {
                        BrowseRequests.pending = BrowseRequest(folder = outDir)
                    }
                    archiveSheetPath = null
                    openFilesTab(nav)
                },
                asPopup = true,
            )
        }
    }
    if (batchSheetOpen) {
        CronosBottomSheet(
            onDismissRequest = { batchSheetOpen = false },
            glow = CronosCyan,
        ) {
            BatchExtractScreen(
                viewModel = viewModel,
                onBack = { batchSheetOpen = false },
                onDone = {
                    batchSheetOpen = false
                    openFilesTab(nav)
                },
                asPopup = true,
            )
        }
    }

    if (passwordDialog) {
        val pwdArchiveName = (archiveSheetPath ?: viewModel.currentCheck?.archive)
            ?.substringAfterLast('/')
            ?.ifBlank { null }
            ?: "Encrypted archive"
        ArchivePasswordDialog(
            archiveName = pwdArchiveName,
            wrong = wrongPassword,
            busy = viewModel.isChecking,
            onUnlock = { attempt ->
                passwordDialog = false
                viewModel.retryPassword(attempt)
            },
            onCancel = {
                passwordDialog = false
                viewModel.cancelPassword()
            },
        )
    }

    noSpaceCheck?.let { check ->
        CronosBottomSheet(onDismissRequest = { noSpaceCheck = null }, glow = Danger) {
                Text("Not enough room", style = MaterialTheme.typography.headlineSmall, color = TextPrimary)
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "The engine proved the plan before changing anything. Cronos Manager will not start this extraction yet.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                )
                Spacer(Modifier.height(14.dp))
                PlanBar(check.plan.free, check.plan.needed, check.plan.keepFree, false)
                Spacer(Modifier.height(14.dp))
                SpaceRow("Free now", formatBytes(check.plan.free))
                SpaceRow("Archive peak needed", formatBytes(check.plan.needed))
                SpaceRow("Kept free (reserve)", formatBytes(check.plan.keepFree))
                SpaceRow("Total free required", formatBytes(check.plan.required))
                SpaceRow("Still needed", formatBytes((check.plan.required - check.plan.free).coerceAtLeast(0L)), true)
                if (check.plan.inPlaceNeeds > check.plan.normalNeeds) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Keeping the archive uses more room. Shrinking in place needs less.",
                        style = MaterialTheme.typography.bodySmall,
                        color = CronosCyan,
                    )
                }
                Spacer(Modifier.height(18.dp))
                PrimaryButton("Check again", Modifier.fillMaxWidth()) {
                    noSpaceCheck = null
                    viewModel.recheckCurrent()
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SecondaryButton("Open plan", Modifier.weight(1f)) {
                        noSpaceCheck = null
                        archiveSheetPath = check.archive
                    }
                    SecondaryButton("Pick another", Modifier.weight(1f)) {
                        noSpaceCheck = null
                        nav.navigate(Routes.browser(BrowserMode.Archive))
                    }
                }
        }
    }

    availableUpdate?.let { updateInfo ->
        AppUpdateDialog(
            info = updateInfo,
            onDismiss = { availableUpdate = null },
        )
    }
    }
}

@Composable
private fun SpaceRow(label: String, value: String, danger: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = TextSecondary, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(10.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium, color = if (danger) Danger else TextPrimary)
    }
}

private fun openFilesTab(nav: NavHostController) {
    if (nav.currentBackStackEntry?.destination?.route == Routes.Files) return
    nav.navigate(Routes.Files) {
        popUpTo(Routes.Home) { inclusive = false }
        launchSingleTop = true
    }
}

private fun navigateTab(nav: NavHostController, tab: MainTab) {
    val route = when (tab) {
        MainTab.Home -> Routes.Home
        MainTab.Browse -> Routes.Files
        MainTab.Tasks -> Routes.Tasks
        MainTab.Settings -> Routes.Settings
    }
    nav.navigate(route) {
        popUpTo(Routes.Home) { inclusive = false }
        launchSingleTop = true
    }
}

private fun isMainTabRoute(route: String?): Boolean =
    route == Routes.Home || route == Routes.Files || route == Routes.Tasks || route == Routes.Settings

private fun mainTabIndex(route: String?): Int = when (route) {
    Routes.Home -> 0
    Routes.Files -> 1
    Routes.Tasks -> 2
    Routes.Settings -> 3
    else -> 0
}

private fun isAnyBackgroundWorkActive(viewModel: CronosViewModel): Boolean {
    val ext = viewModel.extraction.value
    val batch = BatchExtractor.state.value
    val transfer = LiveTaskStore.transfer.value
    val comp = LiveTaskStore.compression.value
    val cache = CacheCleaner.progress.value
    val lanTx = LanTransferManager.state.value
    val lanSrv = LanShare.status.value
    val lanAct = LanShare.activity.value
    return ext.running || ext.paused || batch.running || transfer != null || comp != null ||
        cache?.running == true || lanTx.active || lanAct.activeTransfer != null || lanSrv.running || DownloadManager.hasActiveDownloads
}

/**
 * Isolated leaf collector for background extraction notifications & KeepScreenOn.
 * Prevents background progress updates from recomposing root CronosApp or NavHost.
 */
@Composable
private fun CronosBackgroundServiceHost(viewModel: CronosViewModel) {
    val appContext = LocalContext.current
    val extraction by viewModel.extraction.collectAsState()
    val batchState by BatchExtractor.state.collectAsState()
    val activeTransfer by LiveTaskStore.transfer.collectAsState()
    val activeCompression by LiveTaskStore.compression.collectAsState()

    var wasRunning by remember { mutableStateOf(false) }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val percentNow = (extraction.fraction.coerceIn(0f, 1f) * 100f).toInt()

    KeepScreenOn(active = extraction.running || batchState.running || activeTransfer != null || activeCompression != null)

    val anyExtractionRunning = extraction.running || batchState.running
    val batchDoneCount = batchState.items.count {
        it.status != com.cronosmanager.app.data.BatchStatus.Waiting &&
            it.status != com.cronosmanager.app.data.BatchStatus.Working
    }
    val batchPercent = if (batchState.items.isNotEmpty()) {
        (batchDoneCount * 100) / batchState.items.size
    } else {
        0
    }

    LaunchedEffect(anyExtractionRunning) {
        if (anyExtractionRunning) {
            wasRunning = true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            runCatching { ExtractionService.start(appContext) }
        } else if (wasRunning) {
            wasRunning = false
            runCatching { ExtractionService.stop(appContext) }
            when {
                extraction.success -> ExtractionNotifications.finished(appContext, "Extraction complete", extraction.output)
                extraction.paused -> ExtractionNotifications.finished(appContext, "Extraction paused", "Open the app to resume.")
                extraction.errorMessage != null -> ExtractionNotifications.finished(appContext, "Extraction stopped", extraction.errorMessage.orEmpty())
                batchState.finished && batchState.items.isNotEmpty() -> ExtractionNotifications.finished(
                    appContext,
                    "Batch extraction finished",
                    "$batchDoneCount of ${batchState.items.size} archives processed.",
                )
            }
        }
    }

    LaunchedEffect(percentNow, extraction.running, batchDoneCount, batchState.running) {
        when {
            extraction.running -> ExtractionNotifications.update(
                appContext,
                percentNow,
                "$percentNow% · ${etaText(extraction.done, extraction.total, extraction.speed)}",
            )
            batchState.running -> ExtractionNotifications.update(
                appContext,
                batchPercent,
                "Batch: $batchDoneCount of ${batchState.items.size} archives done",
            )
        }
    }
}

/** Isolated leaf collector for BottomNav's active-task indicator dot. */
@Composable
private fun CronosBottomNavHost(
    viewModel: CronosViewModel,
    selected: MainTab,
    onSelect: (MainTab) -> Unit,
    hazeState: HazeState,
) {
    val extraction by viewModel.extraction.collectAsState()
    val batchState by BatchExtractor.state.collectAsState()
    val activeTransfer by LiveTaskStore.transfer.collectAsState()
    val activeCompression by LiveTaskStore.compression.collectAsState()
    val cacheProgress by CacheCleaner.progress.collectAsState()
    val lanTransferState by LanTransferManager.state.collectAsState()
    val lanServerActivity by LanShare.activity.collectAsState()
    val downloadSummary by DownloadManager.summary.collectAsState()
    val hasActiveTasks = extraction.running || extraction.paused || batchState.running ||
        activeTransfer != null || activeCompression != null || cacheProgress?.running == true ||
        lanTransferState.active || lanServerActivity.activeTransfer != null || downloadSummary.hasActiveWork

    BottomNav(
        selected = selected,
        onSelect = onSelect,
        hasActiveTasks = hasActiveTasks,
        hazeState = hazeState,
    )
}

/** Isolated leaf collector for MiniPlayerBar & SnackbarHost. */
@Composable
private fun CronosMiniPlayerAndToastOverlay(
    currentTab: MainTab?,
    compactHeight: Boolean,
    hideOverlay: Boolean,
    snackbar: SnackbarHostState,
    hazeState: HazeState,
    modifier: Modifier = Modifier,
) {
    val mediaState by PlaybackEngine.state.collectAsState()
    val showMiniPlayer = mediaState.hasActiveAudio && !hideOverlay
    val miniPlayerBottom = when {
        currentTab == null -> 12.dp
        compactHeight -> 70.dp
        else -> 92.dp
    }
    val snackbarBottom = when {
        showMiniPlayer -> miniPlayerBottom + 72.dp
        currentTab == null -> 16.dp
        compactHeight -> 76.dp
        else -> 98.dp
    }
    Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
        AnimatedVisibility(
            visible = showMiniPlayer,
            modifier = Modifier
                .safeDrawingPadding()
                .padding(start = 12.dp, end = 12.dp, bottom = miniPlayerBottom),
            enter = cronosDockEnter(),
            exit = cronosDockExit(),
        ) {
            MiniPlayerBar(hazeState = hazeState)
        }
        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier
                .safeDrawingPadding()
                .padding(start = 16.dp, end = 16.dp, bottom = snackbarBottom),
        ) { data ->
            val msg = data.visuals.message
            val low = msg.lowercase()
            val toastStatus = when {
                low.contains("fail") || low.contains("error") || low.contains("denied") || low.contains("cannot") || low.contains("couldn't") ->
                    CronosStatusState.Failed
                low.contains("continu") || low.contains("prepar") || low.contains("check") || low.contains("background") ->
                    CronosStatusState.Running
                else -> CronosStatusState.Done
            }
            key(data) {
                CronosSwipeToast(
                    message = msg,
                    status = toastStatus,
                    onDismiss = { data.dismiss() },
                    hazeState = hazeState,
                )
            }
        }
    }
}

/** Isolated leaf collector for XAPK install modal. */
@Composable
private fun CronosXapkModalOverlay() {
    val xapkState by XapkInstaller.state.collectAsState()
    val showXapkModal = xapkState.active || xapkState.done || xapkState.error != null
    var lastXapkState by remember { mutableStateOf(xapkState) }
    if (showXapkModal) lastXapkState = xapkState
    if (showXapkModal) {
        BackHandler(enabled = true) {
            if (!xapkState.active) XapkInstaller.dismiss()
        }
    }
    AnimatedVisibility(
        visible = showXapkModal,
        enter = cronosOverlayEnter(),
        exit = cronosOverlayExit(),
    ) {
        val shownXapk = lastXapkState
        val xapkScrimInteraction = remember { MutableInteractionSource() }
        val xapkCardInteraction = remember { MutableInteractionSource() }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = if (IsLightTheme) 0.28f else 0.48f))
                .clickable(interactionSource = xapkScrimInteraction, indication = null) {
                    if (!shownXapk.active) XapkInstaller.dismiss()
                }
                .padding(horizontal = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            GlassModalCard(
                modifier = Modifier
                    .widthIn(max = 380.dp)
                    .fillMaxWidth()
                    .dialogPopIn()
                    .clickable(interactionSource = xapkCardInteraction, indication = null, onClick = {}),
                glow = if (shownXapk.error != null) Danger else CronosCyan,
                useHaze = true,
            ) {
                Text(
                    text = shownXapk.title.ifBlank { "Installing app bundle" },
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = shownXapk.error ?: shownXapk.stage,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (shownXapk.error != null) Danger else TextSecondary,
                )
                if (shownXapk.active) {
                    Spacer(Modifier.height(12.dp))
                    LinearProgressIndicator(
                        progress = { shownXapk.progress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                        color = CronosCyan,
                        trackColor = glassTrackColor(0.08f),
                    )
                } else {
                    Spacer(Modifier.height(16.dp))
                    PrimaryButton(
                        text = if (shownXapk.done) "Done" else "Close",
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { XapkInstaller.dismiss() },
                    )
                }
            }
        }
    }
}
