package com.cronosmanager.app

import com.cronosmanager.app.ui.theme.Warning
import com.cronosmanager.app.ui.components.SecondaryButton
import com.cronosmanager.app.ui.components.PrimaryButton
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Arrangement
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.cronosmanager.app.data.AppPrefs
import com.cronosmanager.app.data.ThemeMode
import com.cronosmanager.app.data.UiEffect
import com.cronosmanager.app.download.DownloadIntentActivity
import com.cronosmanager.app.ui.KeepScreenOn
import com.cronosmanager.app.ui.components.ArchivePasswordDialog
import com.cronosmanager.app.ui.components.CronosBottomSheet
import com.cronosmanager.app.ui.components.CronosBottomSheetSurface
import com.cronosmanager.app.ui.components.LocalSheetOverlayHost
import com.cronosmanager.app.ui.components.NativeWindowBlur
import com.cronosmanager.app.ui.components.SamsungSemBlurBackdrop
import com.cronosmanager.app.ui.components.SheetOverlayHost
import com.cronosmanager.app.ui.components.WindowBlurTier
import com.cronosmanager.app.ui.components.cronosSpecularBorder
import com.cronosmanager.app.ui.screens.ArchiveViewerScreen
import com.cronosmanager.app.ui.screens.BrowseRequest
import com.cronosmanager.app.ui.screens.BrowseRequests
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.CronosManagerTheme
import com.cronosmanager.app.ui.theme.IsLightTheme
import com.cronosmanager.app.ui.theme.SolidSurface
import com.cronosmanager.app.ui.theme.SolidSurfaceRim
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary
import com.cronosmanager.app.util.UriResolver
import com.cronosmanager.app.viewmodel.CronosViewModel
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/** Bridges external "Open With" archive intents cleanly into CronosApp when user taps Fullscreen. */
object ExternalArchiveBridge {
    private val _pendingArchive = MutableStateFlow<String?>(null)
    val pendingArchive = _pendingArchive.asStateFlow()

    fun push(path: String) {
        _pendingArchive.value = path
    }

    fun consume() {
        _pendingArchive.value = null
    }
}

/**
 * Handles ACTION_VIEW / ACTION_SEND for archives opened from external apps.
 * Opens directly as a floating smoked-blur popup over the caller app with 120Hz swipe-to-dismiss
 * and native hardware GPU blur (AOSP Cross-Window Blur on Pixel/Xiaomi/OnePlus + Samsung One UI
 * SemBlurInfo on Galaxy devices), with a Fullscreen button to jump into Cronos Manager.
 */
private data class IncomingArchiveRequest(val uri: Uri, val seq: Long)

class QuickExtractActivity : ComponentActivity() {
    private val blurTierState = mutableStateOf(WindowBlurTier.None)
    private val activeRequestState = mutableStateOf<IncomingArchiveRequest?>(null)
    private var requestSeq: Long = 0L
    private var unbindBlur: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppPrefs.load(this)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )

        window.setFormat(PixelFormat.TRANSLUCENT)
        unbindBlur = NativeWindowBlur.bindCrossWindowBlur(
            context = this,
            window = window,
            windowManager = windowManager,
            onTierChanged = { tier -> blurTierState.value = tier },
        )

        if (forwardHttpDownloadIfPresent(intent)) {
            closeActivity()
            return
        }

        val initialUri = extractUri(intent)
        if (initialUri == null) {
            closeActivity()
            return
        }
        activeRequestState.value = IncomingArchiveRequest(initialUri, ++requestSeq)

        setContent {
            CronosManagerTheme {
                val vm: CronosViewModel = viewModel()
                val extraction by vm.extraction.collectAsState()
                KeepScreenOn(active = extraction.running)
                val sheetHost = remember { SheetOverlayHost() }
                val activeBlurTier = blurTierState.value
                val request = activeRequestState.value
                var resolvedPath by remember { mutableStateOf<String?>(null) }
                var resolveFailed by remember { mutableStateOf(false) }
                var dismissed by remember { mutableStateOf(false) }
                var passwordDialog by remember { mutableStateOf(false) }
                var wrongPassword by remember { mutableStateOf(false) }
                var confirmCloseRunning by remember { mutableStateOf(false) }

                fun dismissPopup() {
                    if (!dismissed) {
                        dismissed = true
                        closeActivity()
                    }
                }

                fun requestDismissPopup() {
                    if (vm.extraction.value.running) {
                        confirmCloseRunning = true
                    } else {
                        dismissPopup()
                    }
                }

                LaunchedEffect(request) {
                    if (request == null) {
                        dismissPopup()
                        return@LaunchedEffect
                    }
                    if (vm.extraction.value.running) {
                        return@LaunchedEffect
                    }
                    if (request.seq > 1L) {
                        vm.resetExtraction()
                    }
                    resolvedPath = null
                    resolveFailed = false
                    dismissed = false
                    passwordDialog = false
                    wrongPassword = false
                    try {
                        val resolved = withContext(Dispatchers.IO) {
                            UriResolver.resolveToLocalFile(this@QuickExtractActivity, request.uri)
                        }
                        if (resolved != null) {
                            resolvedPath = resolved.absolutePath
                        } else {
                            resolveFailed = true
                            dismissPopup()
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        resolveFailed = true
                        dismissPopup()
                    }
                }

                LaunchedEffect(vm) {
                    vm.effects.collect { effect ->
                        if (effect is UiEffect.PasswordNeeded) {
                            wrongPassword = effect.wrong
                            passwordDialog = true
                        }
                    }
                }

                fun openInFullApp(path: String) {
                    ExternalArchiveBridge.push(path)
                    runCatching {
                        startActivity(
                            Intent(this@QuickExtractActivity, MainActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                            },
                        )
                    }
                    dismissPopup()
                }

                CompositionLocalProvider(LocalSheetOverlayHost provides sheetHost) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        val activePath = resolvedPath
                        if (activePath == null && !resolveFailed && !dismissed) {
                            val cardShape = RoundedCornerShape(26.dp)
                            var loadingSemApplied by remember(activeBlurTier) { mutableStateOf(false) }
                            val loadingUseSem = AppPrefs.themeMode != ThemeMode.PureMaterial &&
                                activeBlurTier == WindowBlurTier.SamsungSemBlur
                            val loadingHasBlur = (activeBlurTier == WindowBlurTier.AndroidCrossWindow) ||
                                (loadingUseSem && loadingSemApplied)
                            val cardBorder = if (AppPrefs.themeMode == ThemeMode.PureMaterial) {
                                Brush.verticalGradient(listOf(SolidSurfaceRim, SolidSurfaceRim))
                            } else {
                                cronosSpecularBorder(IsLightTheme)
                            }
                            val cardBg = when {
                                AppPrefs.themeMode == ThemeMode.PureMaterial -> SolidSurface
                                IsLightTheme -> androidx.compose.ui.graphics.Color(0xFFF2F5FA).copy(
                                    alpha = if (loadingHasBlur) 0.66f else 0.97f,
                                )
                                loadingHasBlur -> androidx.compose.ui.graphics.Color(0xFF060606).copy(alpha = 0.42f)
                                else -> androidx.compose.ui.graphics.Color(0xFF0B0B0B).copy(alpha = 0.97f)
                            }
                            val loadingCardMod = if (loadingHasBlur) {
                                Modifier
                                    .clip(cardShape)
                                    .background(cardBg)
                                    .border(1.dp, cardBorder, cardShape)
                            } else {
                                Modifier
                                    .shadow(elevation = 20.dp, shape = cardShape, clip = false)
                                    .clip(cardShape)
                                    .background(cardBg)
                                    .border(1.dp, cardBorder, cardShape)
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = if (IsLightTheme) 0.20f else 0.36f))
                                    .padding(24.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(modifier = Modifier.widthIn(max = 330.dp)) {
                                    if (loadingUseSem) {
                                        SamsungSemBlurBackdrop(
                                            enabled = true,
                                            cornerRadius = 26.dp,
                                            modifier = Modifier.matchParentSize(),
                                            onAppliedChanged = { applied -> loadingSemApplied = applied },
                                        )
                                    }
                                    Row(
                                        modifier = loadingCardMod.padding(20.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(34.dp),
                                            color = CronosCyan,
                                            strokeWidth = 3.dp,
                                        )
                                        Spacer(Modifier.width(16.dp))
                                        Column {
                                            Text("Opening archive", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                                            Text("Preparing popup…", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                                        }
                                    }
                                }
                            }
                        } else if (activePath != null && !dismissed) {
                            CronosBottomSheet(
                                onDismissRequest = { requestDismissPopup() },
                                glow = CronosCyan,
                            ) {
                                ArchiveViewerScreen(
                                    viewModel = vm,
                                    path = activePath,
                                    onBack = { requestDismissPopup() },
                                    onChooseFolder = { openInFullApp(activePath) },
                                    onDone = {
                                        val outDir = vm.extraction.value.output.takeIf { it.isNotBlank() }
                                            ?: File(activePath).parent
                                        ExternalArchiveBridge.consume()
                                        if (!outDir.isNullOrBlank()) {
                                            BrowseRequests.pending = BrowseRequest(folder = outDir)
                                            runCatching {
                                                startActivity(
                                                    Intent(this@QuickExtractActivity, MainActivity::class.java).apply {
                                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                                    },
                                                )
                                            }
                                        }
                                        dismissPopup()
                                    },
                                    asPopup = true,
                                    onFullscreen = { openInFullApp(activePath) },
                                )
                            }
                        }

                        if (confirmCloseRunning && !dismissed) {
                            CronosBottomSheet(
                                onDismissRequest = { confirmCloseRunning = false },
                                glow = Warning,
                            ) {
                                Text(
                                    text = "Extraction in progress",
                                    style = MaterialTheme.typography.titleLarge,
                                    color = TextPrimary,
                                    fontWeight = FontWeight.Bold,
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = "Closing this popup will pause extraction (progress is safely saved so you can resume anytime). Keep it open to finish?",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = TextSecondary,
                                )
                                Spacer(Modifier.height(16.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    SecondaryButton(
                                        text = "Pause & close",
                                        modifier = Modifier.weight(0.95f),
                                        onClick = {
                                            confirmCloseRunning = false
                                            vm.cancelExtraction()
                                            dismissPopup()
                                        },
                                    )
                                    PrimaryButton(
                                        text = "Keep open",
                                        modifier = Modifier.weight(1.05f),
                                        onClick = { confirmCloseRunning = false },
                                    )
                                }
                            }
                        }

                        if (passwordDialog && !dismissed) {
                            ArchivePasswordDialog(
                                archiveName = activePath?.substringAfterLast('/').orEmpty().ifBlank { "Archive" },
                                wrong = wrongPassword,
                                busy = false,
                                onUnlock = { attempt ->
                                    passwordDialog = false
                                    vm.retryPassword(attempt)
                                },
                                onCancel = {
                                    passwordDialog = false
                                    vm.cancelPassword()
                                },
                            )
                        }

                        sheetHost.entries.forEach { entry ->
                            key(entry.key) {
                                CronosBottomSheetSurface(
                                    entry = entry,
                                    hazeState = null,
                                    windowBlurTier = activeBlurTier,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (forwardHttpDownloadIfPresent(intent)) {
            closeActivity()
            return
        }
        val nextUri = extractUri(intent)
        if (nextUri != null) {
            activeRequestState.value = IncomingArchiveRequest(nextUri, ++requestSeq)
        }
    }

    private fun closeActivity() {
        if (isTaskRoot) {
            finishAndRemoveTask()
        } else {
            finish()
        }
    }

    override fun onDestroy() {
        unbindBlur?.invoke()
        unbindBlur = null
        super.onDestroy()
    }

    private fun forwardHttpDownloadIfPresent(intent: Intent?): Boolean {
        val url = DownloadIntentActivity.extractDownloadUrl(intent) ?: return false
        val forward = Intent(this, DownloadIntentActivity::class.java).apply {
            action = intent?.action ?: Intent.ACTION_VIEW
            data = Uri.parse(url)
            intent?.extras?.let { putExtras(it) }
            putExtra("extra_url", url)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        runCatching { startActivity(forward) }
        return true
    }

    private fun extractUri(intent: Intent?): Uri? {
        if (intent == null) return null
        intent.data?.let { return it }
        if (intent.action == Intent.ACTION_SEND) {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
        }
        return null
    }
}
