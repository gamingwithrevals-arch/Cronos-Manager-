package com.cronosmanager.app.ui.viewer

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.view.TextureView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VideoSettings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.ui.AspectRatioFrameLayout
import com.cronosmanager.app.media.LoadedSubtitle
import com.cronosmanager.app.media.MediaTrackMemory
import com.cronosmanager.app.media.PlaybackEngine
import com.cronosmanager.app.media.PlaybackStore
import com.cronosmanager.app.media.PlaybackUiState
import com.cronosmanager.app.media.SidecarSubtitleCandidate
import com.cronosmanager.app.media.SubtitleEngine
import com.cronosmanager.app.media.SubtitleFpsSync
import com.cronosmanager.app.media.SubtitleStyleState
import com.cronosmanager.app.media.VideoCapabilityProbe
import com.cronosmanager.app.media.VideoColorState
import com.cronosmanager.app.media.VideoDecoderMode
import com.cronosmanager.app.media.VideoFileReport
import com.cronosmanager.app.ui.components.CronosBottomSheet
import com.cronosmanager.app.ui.components.CronosElasticSlider
import com.cronosmanager.app.ui.components.LocalSheetOverlayHost
import com.cronosmanager.app.ui.components.bounceClick
import com.cronosmanager.app.ui.components.cronosDockEnter
import com.cronosmanager.app.ui.components.cronosDockExit
import com.cronosmanager.app.ui.components.cronosIconMorphTransform
import com.cronosmanager.app.ui.components.cronosSheetHazeStyle
import com.cronosmanager.app.ui.components.cronosSpecularBorder
import com.cronosmanager.app.ui.components.glassTrackColor
import com.cronosmanager.app.ui.components.onAccentColor
import com.cronosmanager.app.ui.theme.CronosBlue
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.IsLightTheme
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze
import dev.chrisbanes.haze.hazeChild
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private val quickSpeeds = listOf(0.5f, 1.0f, 1.25f, 1.5f, 2.0f)

@Composable
fun VideoPlayerScreen(
    state: PlaybackUiState,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val view = LocalView.current
    val hazeState = remember { HazeState() }
    val isCurrentlyLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    val colorStateSaver = remember {
        listSaver<VideoColorState, Float>(
            save = { listOf(it.brightness, it.contrast, it.saturation, it.warmth) },
            restore = { VideoColorState(it[0], it[1], it[2], it[3]) },
        )
    }
    var controlsVisible by rememberSaveable { mutableStateOf(true) }
    var controlsLocked by rememberSaveable { mutableStateOf(false) }
    var resizeMode by rememberSaveable {
        mutableIntStateOf(
            when (PlaybackStore.loadAspectMode(context)) {
                1 -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                2 -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
            },
        )
    }
    var colorState by rememberSaveable(stateSaver = colorStateSaver) { mutableStateOf(VideoColorState()) }
    var loadedSubtitle by remember { mutableStateOf<LoadedSubtitle?>(null) }
    var sidecarCandidates by remember { mutableStateOf<List<SidecarSubtitleCandidate>>(emptyList()) }
    var preferredLang by remember { mutableStateOf(PlaybackStore.loadPreferredSubtitleLang(context)) }
    var subReloadNonce by remember { mutableIntStateOf(0) }
    var subStyle by remember { mutableStateOf(PlaybackStore.loadSubtitleStyle(context)) }
    var showTracksSheet by rememberSaveable { mutableStateOf(false) }
    var showColorSheet by rememberSaveable { mutableStateOf(false) }
    var showToolsSheet by rememberSaveable { mutableStateOf(false) }
    var videoReport by remember { mutableStateOf<VideoFileReport?>(null) }
    var gestureHud by remember { mutableStateOf<String?>(null) }

    val persistSubtitleMemory: (MediaTrackMemory.() -> MediaTrackMemory) -> Unit = { transform ->
        val path = state.currentPath
        if (path.isNotBlank()) {
            val existing = PlaybackStore.getTrackMemory(context, path) ?: MediaTrackMemory()
            PlaybackStore.saveTrackMemory(context, path, existing.transform())
        }
    }

    val updateSubStyle: (SubtitleStyleState) -> Unit = { next ->
        subStyle = next
        PlaybackStore.saveSubtitleStyle(context, next)
        persistSubtitleMemory {
            copy(
                subtitleOffsetMs = next.offsetMs,
                fpsSyncName = next.fpsSync.name,
            )
        }
    }

    // SAF External Subtitle Picker with persistable URI permission
    val subPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val displayName = queryDisplayName(context, uri) ?: "external.srt"
            persistSubtitleMemory {
                copy(
                    externalSubPath = null,
                    externalSubUri = uri.toString(),
                    externalSubName = displayName,
                    subtitleDisabled = false,
                )
            }
            PlaybackEngine.disableEmbeddedSubtitles(persist = false)
            subReloadNonce++
        }
    }

    // SAF External Audio Picker with persistable URI permission
    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val displayName = queryDisplayName(context, uri) ?: "external_audio"
            val ok = PlaybackEngine.attachExternalAudio(context, uri, displayName)
            gestureHud = if (ok) "Audio: $displayName" else "Could not attach external audio"
        }
    }

    DisposableEffect(state.isPlaying) {
        view.keepScreenOn = state.isPlaying
        onDispose { view.keepScreenOn = false }
    }

    LaunchedEffect(state.resumeBanner) {
        if (state.resumeBanner != null) {
            gestureHud = state.resumeBanner
            PlaybackEngine.clearResumeBanner()
        }
    }

    // Smart per-media subtitle restoration & multi-subtitle folder detection
    LaunchedEffect(state.currentPath, subStyle.encodingCode, preferredLang, subReloadNonce) {
        val path = state.currentPath
        if (path.isBlank()) {
            loadedSubtitle = null
            sidecarCandidates = emptyList()
            return@LaunchedEffect
        }
        val videoFile = File(path)
        val fps = state.videoFps.toDouble().coerceIn(12.0, 120.0)
        val mem = withContext(Dispatchers.IO) { PlaybackStore.getTrackMemory(context, path) }

        // Restore per-media offset & FPS sync
        val restoredOffset = mem?.subtitleOffsetMs ?: 0L
        val restoredFps = SubtitleFpsSync.entries.firstOrNull { it.name == mem?.fpsSyncName } ?: SubtitleFpsSync.NONE
        if (subStyle.offsetMs != restoredOffset || subStyle.fpsSync != restoredFps) {
            subStyle = subStyle.copy(offsetMs = restoredOffset, fpsSync = restoredFps)
        }

        // Always scan all matching sidecar subtitles so user can inspect & switch in the Tracks sheet
        val candidates = withContext(Dispatchers.IO) {
            SubtitleEngine.findAllMatchingSubtitles(videoFile, preferredLang)
        }
        sidecarCandidates = candidates

        if (mem?.subtitleDisabled == true) {
            loadedSubtitle = null
            return@LaunchedEffect
        }

        // 1. Try remembered SAF URI
        val savedUriStr = mem?.externalSubUri
        if (!savedUriStr.isNullOrBlank()) {
            val loaded = withContext(Dispatchers.IO) {
                SubtitleEngine.loadFromUri(
                    context = context,
                    uri = Uri.parse(savedUriStr),
                    displayName = mem.externalSubName ?: "subtitle.srt",
                    encodingCode = subStyle.encodingCode,
                    videoFps = fps,
                )
            }
            if (loaded != null) {
                loadedSubtitle = loaded
                PlaybackEngine.disableEmbeddedSubtitles(persist = false)
                return@LaunchedEffect
            } else {
                // Gracefully clear stale/revoked SAF URI
                persistSubtitleMemory { copy(externalSubUri = null, externalSubName = null) }
                gestureHud = "Saved subtitle unavailable"
            }
        }

        // 2. Try remembered local sidecar file path
        val savedPath = mem?.externalSubPath
        if (!savedPath.isNullOrBlank()) {
            val f = File(savedPath)
            val loaded = withContext(Dispatchers.IO) {
                if (f.exists()) SubtitleEngine.loadFromFile(f, subStyle.encodingCode, fps) else null
            }
            if (loaded != null) {
                loadedSubtitle = loaded
                PlaybackEngine.disableEmbeddedSubtitles(persist = false)
                return@LaunchedEffect
            } else {
                persistSubtitleMemory { copy(externalSubPath = null) }
            }
        }

        // 3. Respect remembered embedded subtitle preference
        if (!mem?.preferredEmbeddedSubLabel.isNullOrBlank()) {
            loadedSubtitle = null
            return@LaunchedEffect
        }

        // 4. Smart auto-load from folder candidates without silently picking an ambiguous wrong file
        if (candidates.isEmpty()) {
            loadedSubtitle = null
            return@LaunchedEffect
        }
        val top = candidates.first()
        val hasClearWinner = candidates.size == 1 ||
            top.score >= 1000 ||
            (preferredLang != "auto" && top.languageCode == preferredLang) ||
            (candidates.size > 1 && top.score - candidates[1].score >= 80)

        if (hasClearWinner) {
            val loaded = withContext(Dispatchers.IO) {
                SubtitleEngine.loadFromFile(top.file, subStyle.encodingCode, fps)
            }
            loadedSubtitle = loaded
            if (loaded != null) {
                PlaybackEngine.disableEmbeddedSubtitles(persist = false)
            }
        } else {
            loadedSubtitle = null
            gestureHud = "${candidates.size} subtitles found — tap CC"
        }
    }

    LaunchedEffect(showToolsSheet, state.currentPath) {
        if (showToolsSheet && state.currentPath.isNotBlank()) {
            videoReport = withContext(Dispatchers.IO) { VideoCapabilityProbe.inspect(File(state.currentPath)) }
        }
    }

    LaunchedEffect(controlsVisible, state.isPlaying, showTracksSheet, showColorSheet, showToolsSheet) {
        if (controlsVisible && state.isPlaying && !showTracksSheet && !showColorSheet && !showToolsSheet) {
            delay(3800L)
            controlsVisible = false
        }
    }

    LaunchedEffect(gestureHud) {
        if (gestureHud != null) {
            delay(1100L)
            gestureHud = null
        }
    }

    val hostHasSheets = LocalSheetOverlayHost.current?.entries?.isNotEmpty() == true
    val anySheetOpen = showTracksSheet || showColorSheet || showToolsSheet || hostHasSheets
    val localBlurActive = (controlsVisible || gestureHud != null) && !anySheetOpen
    val stageMod = if (localBlurActive) {
        Modifier.fillMaxSize().haze(state = hazeState)
    } else {
        Modifier.fillMaxSize()
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        // Video Stage (conditional Haze source — ZERO GPU blur burn during clean fullscreen playback!)
        Box(modifier = stageMod) {
            VideoTextureSurface(
                aspectRatio = state.videoAspect,
                resizeMode = resizeMode,
                colorState = colorState,
                decoderMode = state.decoderMode,
            )

            // Isolated leaf composable rendering external OR Media3 embedded (onCues) subtitles
            ActiveSubtitleCueLayer(
                loaded = loadedSubtitle,
                embeddedEnabled = !state.embeddedSubtitlesDisabled,
                style = subStyle,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }

        state.error?.let { err ->
            Box(modifier = Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Text(err, style = MaterialTheme.typography.bodyLarge, color = Color.White, textAlign = TextAlign.Center)
            }
        }

        // Gesture Layer (Tap, Double-Tap ±10s, Vertical Brightness/Volume)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(controlsLocked) {
                    detectTapGestures(
                        onTap = { controlsVisible = !controlsVisible },
                        onDoubleTap = { offset ->
                            if (controlsLocked) return@detectTapGestures
                            val delta = if (offset.x < size.width / 2f) -10_000L else 10_000L
                            if (PlaybackEngine.seekBy(delta)) {
                                gestureHud = if (delta < 0) "-10s" else "+10s"
                            }
                        },
                    )
                }
                .pointerInput(controlsLocked) {
                    if (controlsLocked) return@pointerInput
                    val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                    val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                    var isLeft = true
                    var startVal = 0.5f
                    var accum = 0f
                    detectVerticalDragGestures(
                        onDragStart = { start ->
                            isLeft = start.x < size.width / 2f
                            accum = 0f
                            startVal = if (isLeft) {
                                val lp = activity?.window?.attributes
                                if (lp != null && lp.screenBrightness >= 0f) lp.screenBrightness else 0.5f
                            } else {
                                am.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxVol.toFloat()
                            }
                        },
                        onVerticalDrag = { _, dragAmount ->
                            accum -= dragAmount
                            val norm = (startVal + accum / (size.height * 0.65f)).coerceIn(0f, 1f)
                            if (isLeft) {
                                activity?.window?.let { win ->
                                    val lp = win.attributes
                                    lp.screenBrightness = norm.coerceIn(0.05f, 1f)
                                    win.attributes = lp
                                }
                                gestureHud = "Brightness ${(norm * 100).toInt()}%"
                            } else {
                                val vol = (norm * maxVol).toInt().coerceIn(0, maxVol)
                                am.setStreamVolume(AudioManager.STREAM_MUSIC, vol, 0)
                                gestureHud = "Volume ${(vol * 100) / maxVol}%"
                            }
                        },
                    )
                },
        )

        // Theme-adaptive Gesture HUD
        AnimatedVisibility(
            visible = gestureHud != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center),
        ) {
            gestureHud?.let { hud ->
                AdaptivePlayerPill(hazeState = hazeState, blurEnabled = localBlurActive, shape = RoundedCornerShape(16.dp)) {
                    Text(
                        text = hud,
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                    )
                }
            }
        }

        // Top & Bottom Floating Smoked-Glass Chrome
        AnimatedVisibility(
            visible = controlsVisible,
            enter = cronosDockEnter(),
            exit = cronosDockExit(),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                if (controlsLocked) {
                    AdaptivePlayerPill(
                        hazeState = hazeState,
                        blurEnabled = localBlurActive,
                        shape = CircleShape,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Start))
                            .padding(16.dp),
                    ) {
                        PlayerRoundButton(
                            icon = Icons.Rounded.Lock,
                            description = "Unlock controls",
                            size = 44.dp,
                            filled = true,
                            onClick = { controlsLocked = false; gestureHud = "Unlocked" },
                        )
                    }
                } else {
                    AdaptivePlayerPill(
                        hazeState = hazeState,
                        blurEnabled = localBlurActive,
                        shape = RoundedCornerShape(22.dp),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .widthIn(max = 680.dp)
                            .fillMaxWidth()
                            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PlayerRoundButton(Icons.Rounded.Close, "Close", 38.dp, onClick = onClose)
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = state.currentTitle.ifBlank { File(state.currentPath).name },
                                    style = MaterialTheme.typography.titleSmall,
                                    color = TextPrimary,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (state.pointAMs != null) {
                                    Text(
                                        text = if (state.pointBMs != null) "A-B Loop Active" else "Point A Set",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = CronosCyan,
                                    )
                                }
                            }
                            Spacer(Modifier.width(6.dp))
                            PlayerRoundButton(
                                icon = Icons.Rounded.ScreenRotation,
                                description = "Rotate",
                                size = 36.dp,
                                onClick = {
                                    val targetLandscape = !isCurrentlyLandscape
                                    activity?.requestedOrientation = if (targetLandscape) {
                                        ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                                    } else {
                                        ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                                    }
                                    gestureHud = if (targetLandscape) "Landscape" else "Portrait"
                                },
                            )
                            Spacer(Modifier.width(6.dp))
                            PlayerRoundButton(
                                icon = Icons.Rounded.Tune,
                                description = "Picture & color",
                                size = 36.dp,
                                filled = !colorState.isDefault,
                                onClick = { showColorSheet = true },
                            )
                            Spacer(Modifier.width(6.dp))
                            PlayerRoundButton(
                                icon = Icons.Rounded.Subtitles,
                                description = "Tracks & subtitles",
                                size = 36.dp,
                                filled = loadedSubtitle != null || state.subtitleTracks.any { it.selected && !state.embeddedSubtitlesDisabled },
                                onClick = { showTracksSheet = true },
                            )
                            Spacer(Modifier.width(6.dp))
                            PlayerRoundButton(
                                icon = Icons.Rounded.VideoSettings,
                                description = "Tools, decoder & info",
                                size = 36.dp,
                                onClick = { showToolsSheet = true },
                            )
                        }
                    }

                    AdaptivePlayerPill(
                        hazeState = hazeState,
                        blurEnabled = localBlurActive,
                        shape = RoundedCornerShape(26.dp),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .widthIn(max = 680.dp)
                            .fillMaxWidth()
                            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        val onCycleSpeed = {
                            val curIdx = quickSpeeds.indexOfFirst { kotlin.math.abs(it - state.playbackSpeed) < 0.05f }
                            val next = quickSpeeds[(curIdx + 1) % quickSpeeds.size]
                            PlaybackEngine.setPlaybackSpeed(next)
                            gestureHud = "Speed ${next}x"
                        }
                        val onCycleAspect = {
                            val nextInt = when (resizeMode) {
                                AspectRatioFrameLayout.RESIZE_MODE_FIT -> 1
                                AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> 2
                                else -> 0
                            }
                            PlaybackStore.saveAspectMode(context, nextInt)
                            resizeMode = when (nextInt) {
                                1 -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                                2 -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                                else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                            }
                            gestureHud = when (nextInt) {
                                1 -> "Zoom (Full Screen)"
                                2 -> "Stretch Fill"
                                else -> "Original Fit"
                            }
                        }
                        val onLockControls = {
                            controlsLocked = true
                            gestureHud = "Controls Locked"
                        }

                        Column(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        ) {
                            IsolatedSeekBar(durationMs = state.durationMs, seekable = state.isSeekable, mediaKey = state.currentPath)
                            Spacer(Modifier.height(10.dp))
                            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                                val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
                                val singleRowMinWidth = (368f + fontScale * 32f).dp
                                val compactDock = maxWidth < singleRowMinWidth
                                val speedPill: @Composable () -> Unit = {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(glassTrackColor(0.12f))
                                            .bounceClick(onClick = onCycleSpeed)
                                            .padding(horizontal = 11.dp, vertical = 7.dp),
                                    ) {
                                        Text(
                                            text = "${String.format(Locale.US, "%.2g", state.playbackSpeed)}x",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = TextPrimary,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                        )
                                    }
                                }
                                val transportRow: @Composable () -> Unit = {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(if (compactDock) 10.dp else 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        PlayerRoundButton(
                                            icon = Icons.Rounded.SkipPrevious,
                                            description = "Previous",
                                            size = 38.dp,
                                            enabled = state.currentIndex > 0,
                                            onClick = { PlaybackEngine.skipPrevious() },
                                        )
                                        PlayerRoundButton(
                                            icon = Icons.Rounded.Replay10,
                                            description = "Back 10s",
                                            size = 38.dp,
                                            onClick = { PlaybackEngine.seekBy(-10_000L) },
                                        )
                                        PlayPauseMorphButton(
                                            isPlaying = state.isPlaying,
                                            size = 50.dp,
                                            onClick = { PlaybackEngine.togglePlayPause() },
                                        )
                                        PlayerRoundButton(
                                            icon = Icons.Rounded.Forward10,
                                            description = "Forward 10s",
                                            size = 38.dp,
                                            onClick = { PlaybackEngine.seekBy(10_000L) },
                                        )
                                        PlayerRoundButton(
                                            icon = Icons.Rounded.SkipNext,
                                            description = "Next",
                                            size = 38.dp,
                                            enabled = state.currentIndex < state.playlist.lastIndex,
                                            onClick = { PlaybackEngine.skipNext() },
                                        )
                                    }
                                }
                                val utilityButtons: @Composable () -> Unit = {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        PlayerRoundButton(
                                            icon = Icons.Rounded.AspectRatio,
                                            description = "Aspect ratio",
                                            size = 36.dp,
                                            onClick = onCycleAspect,
                                        )
                                        PlayerRoundButton(
                                            icon = Icons.Rounded.LockOpen,
                                            description = "Lock",
                                            size = 36.dp,
                                            onClick = onLockControls,
                                        )
                                    }
                                }

                                if (compactDock) {
                                    Column(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                    ) {
                                        transportRow()
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            speedPill()
                                            utilityButtons()
                                        }
                                    }
                                } else {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        speedPill()
                                        transportRow()
                                        utilityButtons()
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (showTracksSheet) {
            CronosBottomSheet(onDismissRequest = { showTracksSheet = false }) {
                VideoTracksAndSubtitlesSheet(
                    state = state,
                    loaded = loadedSubtitle,
                    sidecarCandidates = sidecarCandidates,
                    preferredLang = preferredLang,
                    style = subStyle,
                    onStyleChange = updateSubStyle,
                    onPreferredLangChange = { lang ->
                        preferredLang = lang
                        PlaybackStore.savePreferredSubtitleLang(context, lang)
                    },
                    onSelectSidecar = { cand ->
                        persistSubtitleMemory {
                            copy(
                                externalSubPath = cand.file.absolutePath,
                                externalSubUri = null,
                                externalSubName = cand.file.name,
                                subtitleDisabled = false,
                            )
                        }
                        PlaybackEngine.disableEmbeddedSubtitles(persist = false)
                        subReloadNonce++
                    },
                    onPickExternalSubtitle = { subPicker.launch(arrayOf("*/*")) },
                    onClearExternalSubtitle = {
                        loadedSubtitle = null
                        persistSubtitleMemory {
                            copy(
                                externalSubPath = null,
                                externalSubUri = null,
                                externalSubName = null,
                                subtitleDisabled = true,
                            )
                        }
                    },
                    onPickExternalAudio = { audioPicker.launch(arrayOf("audio/*", "*/*")) },
                    onClearExternalAudio = {
                        PlaybackEngine.clearExternalAudio(context)
                        gestureHud = "External audio cleared"
                    },
                    onSnapSyncNow = {
                        loadedSubtitle?.let { sub ->
                            val snapped = SubtitleEngine.estimateSnapOffsetMs(
                                sub.cues,
                                PlaybackEngine.positionMs.value,
                                subStyle.offsetMs,
                                subStyle.fpsSync,
                            )
                            updateSubStyle(subStyle.copy(offsetMs = snapped))
                        }
                    },
                    onEncodingChange = { enc -> updateSubStyle(subStyle.copy(encodingCode = enc)) },
                    onSelectEmbeddedTrack = { opt ->
                        if (opt.trackType == androidx.media3.common.C.TRACK_TYPE_TEXT) {
                            loadedSubtitle = null
                        } else if (state.externalAudioName != null) {
                            PlaybackEngine.clearExternalAudio(context)
                        }
                        PlaybackEngine.selectEmbeddedTrack(opt)
                    },
                    onDisableAllSubtitles = {
                        PlaybackEngine.disableEmbeddedSubtitles(persist = true)
                    },
                )
            }
        }

        if (showColorSheet) {
            CronosBottomSheet(onDismissRequest = { showColorSheet = false }) {
                VideoPictureSheet(colorState = colorState, onColorChange = { colorState = it })
            }
        }

        if (showToolsSheet) {
            CronosBottomSheet(onDismissRequest = { showToolsSheet = false }) {
                VideoToolsAndDecoderSheet(
                    state = state,
                    report = videoReport,
                    onSpeedChange = { PlaybackEngine.setPlaybackSpeed(it) },
                    onSetA = { PlaybackEngine.setPointA(); gestureHud = "Point A set" },
                    onSetB = { PlaybackEngine.setPointB(); gestureHud = "A-B Loop Active" },
                    onClearAb = { PlaybackEngine.clearAbRepeat(); gestureHud = "A-B Cleared" },
                    onStepFrame = { fwd -> PlaybackEngine.stepFrame(fwd); gestureHud = if (fwd) "Frame +1" else "Frame -1" },
                    onAudioDelayChange = { PlaybackEngine.setAudioDelayMs(it) },
                    onDecoderModeChange = { PlaybackEngine.setDecoderMode(context, it); gestureHud = "Decoder: ${it.label}" },
                    onEqPresetChange = { PlaybackEngine.setEqPreset(context, it); gestureHud = "Sound: ${it.label}" },
                    onCustomEqBandChange = { band, db -> PlaybackEngine.setCustomEqBand(context, band, db) },
                    onLoudnessBoostChange = { pct -> PlaybackEngine.setLoudnessBoostPercent(context, pct) },
                )
            }
        }
    }
}

@Composable
private fun VideoTextureSurface(
    aspectRatio: Float,
    resizeMode: Int,
    colorState: VideoColorState,
    decoderMode: VideoDecoderMode,
) {
    var textureViewRef by remember { mutableStateOf<TextureView?>(null) }

    DisposableEffect(decoderMode) {
        textureViewRef?.let { PlaybackEngine.attachTextureView(it) }
        onDispose {
            PlaybackEngine.detachTextureView(textureViewRef)
        }
    }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { viewContext ->
            AspectRatioFrameLayout(viewContext).apply {
                this.resizeMode = resizeMode
                setAspectRatio(aspectRatio)
                val tv = TextureView(viewContext)
                textureViewRef = tv
                addView(tv)
                PlaybackEngine.attachTextureView(tv)
            }
        },
        update = { container ->
            container.resizeMode = resizeMode
            container.setAspectRatio(aspectRatio)
            val tv = container.getChildAt(0) as? TextureView
            if (tv != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                tv.setRenderEffect(
                    if (colorState.isDefault) null
                    else RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(buildColorMatrix(colorState))),
                )
            }
        },
    )
}

@Composable
private fun ActiveSubtitleCueLayer(
    loaded: LoadedSubtitle?,
    embeddedEnabled: Boolean,
    style: SubtitleStyleState,
    modifier: Modifier = Modifier,
) {
    if (!style.enabled) return
    if (loaded != null) {
        val pos by PlaybackEngine.positionMs.collectAsState()
        val cue = remember(loaded, pos, style.offsetMs, style.fpsSync) {
            SubtitleEngine.findCueAt(loaded.cues, pos, style.offsetMs, style.fpsSync)
        }
        CronosSubtitleOverlay(text = cue, style = style, modifier = modifier)
    } else if (embeddedEnabled) {
        val embeddedCue by PlaybackEngine.embeddedCueText.collectAsState()
        CronosSubtitleOverlay(text = embeddedCue, style = style, modifier = modifier)
    }
}

@Composable
fun IsolatedSeekBar(durationMs: Long, seekable: Boolean = true, mediaKey: String = "") {
    val pos by PlaybackEngine.positionMs.collectAsState()
    var scrubFraction by remember(mediaKey, durationMs, seekable) { mutableStateOf<Float?>(null) }
    var lastLiveSeekAt by remember { mutableStateOf(0L) }
    val liveFrac = if (durationMs > 0L) (pos.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
    val displayFrac = scrubFraction ?: liveFrac
    val displayPosMs = if (scrubFraction != null && durationMs > 0L) {
        (displayFrac * durationMs.toFloat()).toLong().coerceIn(0L, durationMs)
    } else {
        pos
    }

    CronosElasticSlider(
        value = displayFrac,
        onValueChange = { nextFrac ->
            if (seekable && durationMs > 0L) {
                scrubFraction = nextFrac
                val now = android.os.SystemClock.uptimeMillis()
                if (now - lastLiveSeekAt >= 90L) {
                    lastLiveSeekAt = now
                    PlaybackEngine.seekTo((nextFrac * durationMs.toFloat()).toLong())
                }
            }
        },
        onValueChangeFinished = {
            val targetFrac = scrubFraction
            scrubFraction = null
            if (targetFrac != null && seekable && durationMs > 0L) {
                PlaybackEngine.seekTo((targetFrac * durationMs.toFloat()).toLong())
            }
        },
        enabled = seekable && durationMs > 0L,
        activeColor = CronosCyan,
        trackColor = glassTrackColor(0.20f),
    )
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(formatMediaDuration(displayPosMs), style = MaterialTheme.typography.labelSmall, color = TextSecondary)
        Text(formatMediaDuration(durationMs), style = MaterialTheme.typography.labelSmall, color = TextSecondary)
    }
}

@Composable
fun AdaptivePlayerPill(
    hazeState: HazeState,
    shape: RoundedCornerShape,
    modifier: Modifier = Modifier,
    blurEnabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val isLight = IsLightTheme
    val surfaceMod = if (blurEnabled) {
        Modifier
            .shadow(elevation = if (isLight) 10.dp else 18.dp, shape = shape, clip = false)
            .clip(shape)
            .hazeChild(state = hazeState, style = cronosSheetHazeStyle(isLight))
            .border(0.9.dp, cronosSpecularBorder(isLight), shape)
    } else {
        val fallbackBg = if (isLight) Color(0xEEF2F5FA) else Color(0xE611131A)
        Modifier
            .shadow(elevation = if (isLight) 8.dp else 14.dp, shape = shape, clip = false)
            .clip(shape)
            .background(fallbackBg)
            .border(0.9.dp, cronosSpecularBorder(isLight), shape)
    }
    Box(
        modifier = modifier
            .then(surfaceMod)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        event.changes.forEach { it.consume() }
                    }
                }
            },
    ) {
        content()
    }
}

@Composable
fun PlayPauseMorphButton(
    isPlaying: Boolean,
    size: Dp,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(Brush.linearGradient(listOf(CronosBlue, CronosCyan)))
            .bounceClick(pressedScale = 0.92f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            targetState = isPlaying,
            transitionSpec = { cronosIconMorphTransform() },
            label = "playPauseMorph",
        ) { playing ->
            Icon(
                imageVector = if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = if (playing) "Pause" else "Play",
                tint = onAccentColor(),
                modifier = Modifier.size(size * 0.50f),
            )
        }
    }
}

@Composable
fun PlayerRoundButton(
    icon: ImageVector,
    description: String,
    size: Dp,
    enabled: Boolean = true,
    filled: Boolean = false,
    onClick: () -> Unit,
) {
    val bgBrush = if (filled) {
        Brush.linearGradient(listOf(CronosBlue, CronosCyan))
    } else {
        val c = glassTrackColor(0.11f)
        Brush.linearGradient(listOf(c, c))
    }
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(bgBrush)
            .bounceClick(enabled = enabled, pressedScale = 0.92f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = when {
                !enabled -> TextSecondary.copy(alpha = 0.35f)
                filled -> onAccentColor()
                else -> TextPrimary
            },
            modifier = Modifier.size(size * 0.48f),
        )
    }
}

private fun queryDisplayName(context: Context, uri: Uri): String? {
    return runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotBlank() } else null
        }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')
}

private fun buildColorMatrix(state: VideoColorState): ColorMatrix {
    val cm = ColorMatrix()
    cm.setSaturation(state.saturation.coerceIn(0f, 2f))
    val c = state.contrast.coerceIn(0.5f, 1.8f)
    val t = (-0.5f * c + 0.5f) * 255f + (state.brightness * 255f)
    val rWarm = 1f + state.warmth.coerceIn(-0.25f, 0.25f) * 0.5f
    val bWarm = 1f - state.warmth.coerceIn(-0.25f, 0.25f) * 0.5f
    val contrastWarm = ColorMatrix(
        floatArrayOf(
            c * rWarm, 0f, 0f, 0f, t,
            0f, c, 0f, 0f, t,
            0f, 0f, c * bWarm, 0f, t,
            0f, 0f, 0f, 1f, 0f,
        ),
    )
    cm.postConcat(contrastWarm)
    return cm
}

fun formatMediaDuration(ms: Long): String {
    if (ms <= 0L) return "00:00"
    val totalSeconds = ms / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}
