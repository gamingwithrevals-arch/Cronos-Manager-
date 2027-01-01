package com.cronosmanager.app.ui.viewer

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect
import android.media.AudioManager
import android.net.Uri
import android.os.Build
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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.ui.AspectRatioFrameLayout
import com.cronosmanager.app.media.LoadedSubtitle
import com.cronosmanager.app.media.PlaybackEngine
import com.cronosmanager.app.media.PlaybackStore
import com.cronosmanager.app.media.PlaybackUiState
import com.cronosmanager.app.media.SubtitleEngine
import com.cronosmanager.app.media.SubtitleFpsSync
import com.cronosmanager.app.media.SubtitleStyleState
import com.cronosmanager.app.media.VideoCapabilityProbe
import com.cronosmanager.app.media.VideoColorState
import com.cronosmanager.app.media.VideoFileReport
import com.cronosmanager.app.ui.components.CronosBottomSheet
import com.cronosmanager.app.ui.components.CronosElasticSlider
import com.cronosmanager.app.ui.components.LocalContentHazeState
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
    val hazeState = LocalContentHazeState.current ?: remember { HazeState() }

    var controlsVisible by remember { mutableStateOf(true) }
    var controlsLocked by remember { mutableStateOf(false) }
    var resizeMode by remember {
        mutableIntStateOf(
            when (PlaybackStore.loadAspectMode(context)) {
                1 -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                2 -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
            },
        )
    }
    var isLandscapeForced by remember { mutableStateOf(false) }
    var colorState by remember { mutableStateOf(VideoColorState()) }
    var loadedSubtitle by remember { mutableStateOf<LoadedSubtitle?>(null) }
    var customSubtitleUri by remember { mutableStateOf<Uri?>(null) }
    var customSubtitleName by remember { mutableStateOf<String?>(null) }
    var subStyle by remember { mutableStateOf(PlaybackStore.loadSubtitleStyle(context)) }
    var showTracksSheet by remember { mutableStateOf(false) }
    var showColorSheet by remember { mutableStateOf(false) }
    var showToolsSheet by remember { mutableStateOf(false) }
    var videoReport by remember { mutableStateOf<VideoFileReport?>(null) }
    var gestureHud by remember { mutableStateOf<String?>(null) }

    val updateSubStyle: (SubtitleStyleState) -> Unit = { next ->
        subStyle = next
        PlaybackStore.saveSubtitleStyle(context, next)
    }

    val subPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            customSubtitleUri = uri
            customSubtitleName = uri.lastPathSegment?.substringAfterLast('/') ?: "external.srt"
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

    LaunchedEffect(state.currentPath) {
        customSubtitleUri = null
        customSubtitleName = null
        if (subStyle.offsetMs != 0L || subStyle.fpsSync != SubtitleFpsSync.NONE) {
            subStyle = subStyle.copy(offsetMs = 0L, fpsSync = SubtitleFpsSync.NONE)
        }
    }

    LaunchedEffect(state.currentPath, subStyle.encodingCode, customSubtitleUri) {
        if (state.currentPath.isBlank()) {
            loadedSubtitle = null
            return@LaunchedEffect
        }
        loadedSubtitle = withContext(Dispatchers.IO) {
            val extUri = customSubtitleUri
            if (extUri != null) {
                SubtitleEngine.loadFromUri(context, extUri, customSubtitleName ?: "subtitle.srt", subStyle.encodingCode)
            } else {
                val match = SubtitleEngine.findBestMatchingSubtitle(File(state.currentPath))
                match?.let { SubtitleEngine.loadFromFile(it, subStyle.encodingCode) }
            }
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
            delay(950L)
            gestureHud = null
        }
    }

    val blurActive = controlsVisible || gestureHud != null || showTracksSheet || showColorSheet || showToolsSheet
    val stageMod = if (blurActive) {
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

            // Isolated leaf composable for 200ms subtitle cue lookup
            ActiveSubtitleCueLayer(
                loaded = loadedSubtitle,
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
                            PlaybackEngine.seekBy(delta)
                            gestureHud = if (delta < 0) "-10s" else "+10s"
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
                AdaptivePlayerPill(hazeState = hazeState, shape = RoundedCornerShape(16.dp)) {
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
                        shape = CircleShape,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .statusBarsPadding()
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
                    // Floating Top Bar
                    AdaptivePlayerPill(
                        hazeState = hazeState,
                        shape = RoundedCornerShape(22.dp),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .statusBarsPadding()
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
                                    isLandscapeForced = !isLandscapeForced
                                    activity?.requestedOrientation = if (isLandscapeForced) {
                                        ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                                    } else {
                                        ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                                    }
                                    gestureHud = if (isLandscapeForced) "Landscape" else "Portrait"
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

                    // Floating Bottom Dock
                    AdaptivePlayerPill(
                        hazeState = hazeState,
                        shape = RoundedCornerShape(26.dp),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        ) {
                            IsolatedSeekBar(durationMs = state.durationMs)
                            Spacer(Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                // Speed pill
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(glassTrackColor(0.12f))
                                        .bounceClick {
                                            val curIdx = quickSpeeds.indexOfFirst { kotlin.math.abs(it - state.playbackSpeed) < 0.05f }
                                            val next = quickSpeeds[(curIdx + 1) % quickSpeeds.size]
                                            PlaybackEngine.setPlaybackSpeed(next)
                                            gestureHud = "Speed ${next}x"
                                        }
                                        .padding(horizontal = 11.dp, vertical = 7.dp),
                                ) {
                                    Text(
                                        text = "${String.format(Locale.US, "%.2g", state.playbackSpeed)}x",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = TextPrimary,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }

                                // Transport cluster
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    PlayerRoundButton(
                                        icon = Icons.Rounded.SkipPrevious,
                                        description = "Previous",
                                        size = 40.dp,
                                        enabled = state.currentIndex > 0,
                                        onClick = { PlaybackEngine.skipPrevious() },
                                    )
                                    PlayerRoundButton(
                                        icon = Icons.Rounded.Replay10,
                                        description = "Back 10s",
                                        size = 40.dp,
                                        onClick = { PlaybackEngine.seekBy(-10_000L) },
                                    )
                                    PlayPauseMorphButton(
                                        isPlaying = state.isPlaying,
                                        size = 54.dp,
                                        onClick = { PlaybackEngine.togglePlayPause() },
                                    )
                                    PlayerRoundButton(
                                        icon = Icons.Rounded.Forward10,
                                        description = "Forward 10s",
                                        size = 40.dp,
                                        onClick = { PlaybackEngine.seekBy(10_000L) },
                                    )
                                    PlayerRoundButton(
                                        icon = Icons.Rounded.SkipNext,
                                        description = "Next",
                                        size = 40.dp,
                                        enabled = state.currentIndex < state.playlist.lastIndex,
                                        onClick = { PlaybackEngine.skipNext() },
                                    )
                                }

                                // Aspect + Lock
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    PlayerRoundButton(
                                        icon = Icons.Rounded.AspectRatio,
                                        description = "Aspect ratio",
                                        size = 38.dp,
                                        onClick = {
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
                                        },
                                    )
                                    PlayerRoundButton(
                                        icon = Icons.Rounded.LockOpen,
                                        description = "Lock",
                                        size = 38.dp,
                                        onClick = { controlsLocked = true; gestureHud = "Controls Locked" },
                                    )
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
                    style = subStyle,
                    onStyleChange = updateSubStyle,
                    onPickExternalSubtitle = { subPicker.launch(arrayOf("*/*")) },
                    onClearExternalSubtitle = {
                        customSubtitleUri = null
                        customSubtitleName = null
                        loadedSubtitle = null
                    },
                    onSnapSyncNow = {
                        loadedSubtitle?.let { sub ->
                            val snapped = SubtitleEngine.estimateSnapOffsetMs(
                                sub.cues,
                                PlaybackEngine.positionMs.value,
                                subStyle.offsetMs,
                                subStyle.fpsSync,
                            )
                            subStyle = subStyle.copy(offsetMs = snapped)
                        }
                    },
                    onEncodingChange = { enc -> updateSubStyle(subStyle.copy(encodingCode = enc)) },
                    onSelectEmbeddedTrack = { PlaybackEngine.selectEmbeddedTrack(it) },
                    onDisableEmbeddedSubtitles = { PlaybackEngine.disableEmbeddedSubtitles() },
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
                    onEqPresetChange = { PlaybackEngine.setEqPreset(context, it); gestureHud = "EQ: ${it.label}" },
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
    decoderMode: com.cronosmanager.app.media.VideoDecoderMode,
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
    style: SubtitleStyleState,
    modifier: Modifier = Modifier,
) {
    if (loaded == null || !style.enabled) return
    val pos by PlaybackEngine.positionMs.collectAsState()
    val cue = remember(loaded, pos, style.offsetMs, style.fpsSync) {
        SubtitleEngine.findCueAt(loaded.cues, pos, style.offsetMs, style.fpsSync)
    }
    CronosSubtitleOverlay(text = cue, style = style, modifier = modifier)
}

@Composable
fun IsolatedSeekBar(durationMs: Long) {
    val pos by PlaybackEngine.positionMs.collectAsState()
    val frac = if (durationMs > 0L) (pos.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
    CronosElasticSlider(
        value = frac,
        onValueChange = { if (durationMs > 0L) PlaybackEngine.seekTo((it * durationMs).toLong()) },
        activeColor = CronosCyan,
        trackColor = glassTrackColor(0.20f),
    )
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(formatMediaDuration(pos), style = MaterialTheme.typography.labelSmall, color = TextSecondary)
        Text(formatMediaDuration(durationMs), style = MaterialTheme.typography.labelSmall, color = TextSecondary)
    }
}

@Composable
fun AdaptivePlayerPill(
    hazeState: HazeState,
    shape: RoundedCornerShape,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val isLight = IsLightTheme
    Box(
        modifier = modifier
            .shadow(elevation = if (isLight) 10.dp else 18.dp, shape = shape, clip = false)
            .clip(shape)
            .hazeChild(state = hazeState, style = cronosSheetHazeStyle(isLight))
            .border(0.9.dp, cronosSpecularBorder(isLight), shape),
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
