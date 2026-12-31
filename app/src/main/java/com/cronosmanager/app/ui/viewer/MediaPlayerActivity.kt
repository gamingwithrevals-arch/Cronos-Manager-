package com.cronosmanager.app.ui.viewer

import com.cronosmanager.app.ui.components.CronosElasticSlider
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Subtitles
import com.cronosmanager.app.ui.components.CronosBottomSheet
import com.cronosmanager.app.ui.components.CronosSmokedActivityHost
import com.cronosmanager.app.media.LoadedSubtitle
import com.cronosmanager.app.media.SubtitleEngine
import com.cronosmanager.app.media.SubtitleFpsSync
import com.cronosmanager.app.media.VideoCapabilityProbe
import com.cronosmanager.app.media.VideoFileReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.cronosmanager.app.data.AppPrefs
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import android.media.AudioManager
import android.content.Context
import android.app.Activity
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.cronosmanager.app.ui.background.LiquidBackground
import com.cronosmanager.app.ui.theme.CronosBlue
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.CronosManagerTheme
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary
import java.io.File
import java.util.Locale
import kotlinx.coroutines.delay
import com.cronosmanager.app.ui.components.bounceClick

/** Which files the built-in player understands. Both video and music use one player. */
object MediaKinds {
    private val videoExt = setOf("mp4", "mkv", "webm", "mov", "m4v", "3gp", "ts")
    private val audioExt = setOf("mp3", "m4a", "aac", "ogg", "opus", "wav", "flac")

    fun isVideo(name: String): Boolean = extension(name) in videoExt
    fun isAudio(name: String): Boolean = extension(name) in audioExt
    fun isMedia(name: String): Boolean = isVideo(name) || isAudio(name)

    /** True when [other] is playable media of the same kind (video or music) as [name]. */
    fun isSameKind(other: String, name: String): Boolean =
        isMedia(other) && isVideo(other) == isVideo(name)

    private fun extension(name: String): String = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
}

private val speeds = listOf(0.5f, 1f, 1.25f, 1.5f, 2f)

/** Built-in player for video and music files in a folder. */
class MediaPlayerActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppPrefs.load(this)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )

        val path = intent.getStringExtra(EXTRA_PATH).orEmpty()
        val playlist: List<String> = intent.getStringArrayListExtra(EXTRA_PLAYLIST)
            ?.filter { it.isNotBlank() }
            ?.takeIf { it.isNotEmpty() }
            ?: listOfNotNull(path.takeIf { it.isNotBlank() })
        if (playlist.isEmpty()) {
            finish()
            return
        }
        val startIndex = playlist.indexOf(path).coerceAtLeast(0)

        setContent {
            CronosManagerTheme {
                CronosSmokedActivityHost {
                    MediaRoot(playlist = playlist, startIndex = startIndex, onClose = { finish() })
                }
            }
        }
    }

    companion object {
        const val EXTRA_PATH = "com.cronosmanager.app.media.PATH"
        const val EXTRA_PLAYLIST = "com.cronosmanager.app.media.PLAYLIST"
    }
}

@Composable
private fun MediaRoot(playlist: List<String>, startIndex: Int, onClose: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    val exo = remember {
        ExoPlayer.Builder(context).build().apply {
            setMediaItems(
                playlist.map { MediaItem.fromUri(Uri.fromFile(File(it))) },
                startIndex,
                0L,
            )
            prepare()
            playWhenReady = true
        }
    }

    var index by remember { mutableIntStateOf(startIndex) }
    var isPlaying by remember { mutableStateOf(false) }
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var speedIndex by remember { mutableIntStateOf(1) }
    var controlsVisible by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }

    val name = File(playlist.getOrElse(index) { playlist.first() }).name
    val isVideo = MediaKinds.isVideo(name)
    val currentFile = File(playlist.getOrElse(index) { playlist.first() })
    var loadedSubtitle by remember { mutableStateOf<LoadedSubtitle?>(null) }
    var customSubtitleUri by remember { mutableStateOf<Uri?>(null) }
    var customSubtitleName by remember { mutableStateOf<String?>(null) }
    var subStyle by remember { mutableStateOf(SubtitlePrefsStore.load(context)) }
    val updateSubStyle: (SubtitleStyleState) -> Unit = { next ->
        subStyle = next
        SubtitlePrefsStore.save(context, next)
    }

    LaunchedEffect(currentFile.absolutePath) {
        customSubtitleUri = null
        customSubtitleName = null
        if (subStyle.offsetMs != 0L || subStyle.fpsSync != SubtitleFpsSync.NONE) {
            subStyle = subStyle.copy(offsetMs = 0L, fpsSync = SubtitleFpsSync.NONE)
        }
    }
    var showSubtitleSheet by remember { mutableStateOf(false) }
    var showInfoSheet by remember { mutableStateOf(false) }
    var videoReport by remember { mutableStateOf<VideoFileReport?>(null) }
    var resizeMode by remember { mutableIntStateOf(AspectRatioFrameLayout.RESIZE_MODE_FIT) }

    val subPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            customSubtitleUri = uri
            customSubtitleName = uri.lastPathSegment?.substringAfterLast('/') ?: "external.srt"
        }
    }

    LaunchedEffect(currentFile.absolutePath, subStyle.encodingCode, customSubtitleUri) {
        if (!isVideo) {
            loadedSubtitle = null
            return@LaunchedEffect
        }
        loadedSubtitle = withContext(Dispatchers.IO) {
            val extUri = customSubtitleUri
            if (extUri != null) {
                SubtitleEngine.loadFromUri(context, extUri, customSubtitleName ?: "subtitle.srt", subStyle.encodingCode)
            } else {
                val match = SubtitleEngine.findBestMatchingSubtitle(currentFile)
                match?.let { SubtitleEngine.loadFromFile(it, subStyle.encodingCode) }
            }
        }
    }

    LaunchedEffect(showInfoSheet, currentFile.absolutePath) {
        if (showInfoSheet) {
            videoReport = withContext(Dispatchers.IO) { VideoCapabilityProbe.inspect(currentFile) }
        }
    }

    DisposableEffect(isVideo, isPlaying) {
        view.keepScreenOn = isVideo && isPlaying
        onDispose { view.keepScreenOn = false }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, exo, isVideo) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && isVideo && exo.isPlaying) {
                exo.pause()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(exo) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                position = exo.currentPosition.coerceAtLeast(0L)
                duration = exo.duration.coerceAtLeast(0L)
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                index = exo.currentMediaItemIndex
                error = null
            }

            override fun onPlayerError(playerError: PlaybackException) {
                error = "This file cannot be played by the built-in player. Its format may not be supported."
            }
        }
        exo.addListener(listener)
        onDispose {
            exo.removeListener(listener)
            exo.release()
        }
    }

    // Only polls while actively playing to avoid idle recompositions.
    LaunchedEffect(exo, isPlaying) {
        position = exo.currentPosition.coerceAtLeast(0L)
        duration = exo.duration.coerceAtLeast(0L)
        while (isPlaying) {
            delay(250)
            position = exo.currentPosition.coerceAtLeast(0L)
            duration = exo.duration.coerceAtLeast(0L)
        }
    }

    // Controls fade after a few seconds of playback. A tap brings them back.
    LaunchedEffect(controlsVisible, isPlaying) {
        if (controlsVisible && isPlaying) {
            delay(3500)
            controlsVisible = false
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(if (isVideo) Color.Black else Color.Transparent)) {
        if (!isVideo) LiquidBackground(animate = false)

        if (isVideo) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { viewContext ->
                    PlayerView(viewContext).apply {
                        useController = false
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        this.player = exo
                    }
                },
                update = { playerView -> playerView.player = exo; playerView.resizeMode = resizeMode },
            )
        } else {
            AudioCover(name = name, index = index, total = playlist.size)
        }

        if (isVideo) {
            val activeCue = remember(loadedSubtitle, position, subStyle.offsetMs, subStyle.fpsSync) {
                loadedSubtitle?.let {
                    SubtitleEngine.findCueAt(it.cues, position, subStyle.offsetMs, subStyle.fpsSync)
                }
            }
            CronosSubtitleOverlay(
                text = activeCue,
                style = subStyle,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }

        error?.let {
            Box(modifier = Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodyLarge,
                    color = TextPrimary,
                    textAlign = TextAlign.Center,
                )
            }
        }

        var gestureHud by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(gestureHud) {
            if (gestureHud != null) {
                delay(900)
                gestureHud = null
            }
        }

        // Full-screen gesture layer: tap toggles controls, double-tap left/right seeks ±10s,
        // left vertical drag adjusts brightness, right vertical drag adjusts volume.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(isVideo, exo) {
                    detectTapGestures(
                        onTap = { controlsVisible = !controlsVisible },
                        onDoubleTap = { tapOffset ->
                            val deltaMs = if (tapOffset.x < size.width / 2f) -10_000L else 10_000L
                            val maxDur = exo.duration.coerceAtLeast(0L)
                            val target = (exo.currentPosition + deltaMs).coerceIn(0L, if (maxDur > 0L) maxDur else Long.MAX_VALUE)
                            exo.seekTo(target)
                            position = target
                            gestureHud = if (deltaMs > 0L) "+10s" else "−10s"
                        },
                    )
                }
                .pointerInput(isVideo) {
                    if (!isVideo) return@pointerInput
                    val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                    val activity = context as? Activity
                    var startX = 0f
                    var accum = 0f
                    detectVerticalDragGestures(
                        onDragStart = { pos ->
                            startX = pos.x
                            accum = 0f
                        },
                        onVerticalDrag = { _, dragAmount ->
                            accum -= dragAmount
                            val stepThreshold = (size.height * 0.045f).coerceAtLeast(18f)
                            if (startX < size.width / 2f && activity != null) {
                                val delta = (-dragAmount / (size.height * 0.65f))
                                val lp = activity.window.attributes
                                val cur = if (lp.screenBrightness < 0f) 0.5f else lp.screenBrightness
                                val next = (cur + delta).coerceIn(0.05f, 1f)
                                lp.screenBrightness = next
                                activity.window.attributes = lp
                                gestureHud = "Brightness ${(next * 100).toInt()}%"
                            } else if (audio != null && kotlin.math.abs(accum) >= stepThreshold) {
                                val maxVol = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                val curVol = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                                val step = if (accum > 0f) 1 else -1
                                val nextVol = (curVol + step).coerceIn(0, maxVol)
                                audio.setStreamVolume(AudioManager.STREAM_MUSIC, nextVol, 0)
                                accum = 0f
                                gestureHud = "Volume ${(nextVol * 100) / maxVol}%"
                            }
                        },
                    )
                },
        )

        gestureHud?.let { label ->
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.Black.copy(alpha = 0.72f))
                    .padding(horizontal = 18.dp, vertical = 10.dp),
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleSmall,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        if (controlsVisible) {
            TopBar(
                title = if (isVideo) name else "Now playing",
                isVideo = isVideo,
                hasSubtitle = loadedSubtitle != null,
                onSubtitles = { showSubtitleSheet = true },
                onToggleAspect = {
                    resizeMode = when (resizeMode) {
                        AspectRatioFrameLayout.RESIZE_MODE_FIT -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                        AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                        else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                    }
                    gestureHud = when (resizeMode) {
                        AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> "Zoom (Full Screen)"
                        AspectRatioFrameLayout.RESIZE_MODE_FILL -> "Stretch Fill"
                        else -> "Original Fit"
                    }
                },
                onInfo = { showInfoSheet = true },
                onClose = onClose,
                modifier = Modifier.align(Alignment.TopCenter),
            )
            BottomControls(
                exo = exo,
                isPlaying = isPlaying,
                position = position,
                duration = duration,
                speedLabel = "${speeds[speedIndex]}x",
                canPrevious = index > 0,
                canNext = index < playlist.lastIndex,
                onSeek = { target ->
                    exo.seekTo(target)
                    position = target
                },
                onSpeed = {
                    speedIndex = (speedIndex + 1) % speeds.size
                    exo.setPlaybackSpeed(speeds[speedIndex])
                },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }

        if (showSubtitleSheet) {
            CronosBottomSheet(
                onDismissRequest = { showSubtitleSheet = false },
            ) {
                SubtitleControlSheetContent(
                    loaded = loadedSubtitle,
                    style = subStyle,
                    onStyleChange = updateSubStyle,
                    onPickExternalSubtitle = { subPicker.launch(arrayOf("*/*")) },
                    onClearSubtitle = {
                        customSubtitleUri = null
                        customSubtitleName = null
                        loadedSubtitle = null
                    },
                    onSnapSyncNow = {
                        loadedSubtitle?.let { sub ->
                            val snapped = SubtitleEngine.estimateSnapOffsetMs(sub.cues, position, subStyle.offsetMs, subStyle.fpsSync)
                            subStyle = subStyle.copy(offsetMs = snapped)
                        }
                    },
                    onEncodingChange = { enc -> updateSubStyle(subStyle.copy(encodingCode = enc)) },
                )
            }
        }

        if (showInfoSheet) {
            CronosBottomSheet(
                onDismissRequest = { showInfoSheet = false },
            ) {
                videoReport?.let { VideoInfoSheetContent(it) }
            }
        }
    }
}

@Composable
private fun TopBar(
    title: String,
    isVideo: Boolean,
    hasSubtitle: Boolean,
    onSubtitles: () -> Unit,
    onToggleAspect: () -> Unit,
    onInfo: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(Color.Black.copy(alpha = 0.45f))
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RoundControl(
            icon = Icons.Rounded.Close,
            description = "Close player",
            size = 42.dp,
            onClick = onClose,
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (isVideo) {
            Spacer(Modifier.width(6.dp))
            RoundControl(
                icon = Icons.Rounded.Subtitles,
                description = "Subtitles",
                size = 38.dp,
                filled = hasSubtitle,
                onClick = onSubtitles,
            )
            Spacer(Modifier.width(6.dp))
            RoundControl(
                icon = Icons.Rounded.AspectRatio,
                description = "Aspect ratio",
                size = 38.dp,
                onClick = onToggleAspect,
            )
        }
        Spacer(Modifier.width(6.dp))
        RoundControl(
            icon = Icons.Rounded.Info,
            description = "Media info",
            size = 38.dp,
            onClick = onInfo,
        )
    }
}

@Composable
private fun BottomControls(
    exo: ExoPlayer,
    isPlaying: Boolean,
    position: Long,
    duration: Long,
    speedLabel: String,
    canPrevious: Boolean,
    canNext: Boolean,
    onSeek: (Long) -> Unit,
    onSpeed: () -> Unit,
    modifier: Modifier,
) {
    val fraction = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Color.Black.copy(alpha = 0.5f))
            .navigationBarsPadding()
            .padding(horizontal = 18.dp, vertical = 14.dp),
    ) {
        CronosElasticSlider(
            value = fraction,
            onValueChange = { if (duration > 0) onSeek((it * duration).toLong()) },
            activeColor = CronosCyan,
            trackColor = Color.White.copy(alpha = 0.2f),
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                text = formatTime(position),
                style = MaterialTheme.typography.labelMedium,
                color = TextSecondary,
            )
            Text(
                text = formatTime(duration),
                style = MaterialTheme.typography.labelMedium,
                color = TextSecondary,
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color.White.copy(alpha = 0.1f))
                    .bounceClick(pressedScale = 0.92f, onClick = onSpeed)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Text(
                    text = speedLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = TextPrimary,
                )
            }
            RoundControl(
                icon = Icons.Rounded.SkipPrevious,
                description = "Previous",
                size = 46.dp,
                enabled = canPrevious,
                onClick = { exo.seekToPrevious() },
            )
            RoundControl(
                icon = Icons.Rounded.Replay10,
                description = "Back 10 seconds",
                size = 46.dp,
                onClick = { onSeek((exo.currentPosition - 10_000L).coerceAtLeast(0L)) },
            )
            RoundControl(
                icon = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                description = if (isPlaying) "Pause" else "Play",
                size = 62.dp,
                filled = true,
                onClick = { if (exo.isPlaying) exo.pause() else exo.play() },
            )
            RoundControl(
                icon = Icons.Rounded.Forward10,
                description = "Forward 10 seconds",
                size = 46.dp,
                onClick = { onSeek(exo.currentPosition + 10_000L) },
            )
            RoundControl(
                icon = Icons.Rounded.SkipNext,
                description = "Next",
                size = 46.dp,
                enabled = canNext,
                onClick = { exo.seekToNext() },
            )
        }
    }
}

@Composable
private fun AudioCover(name: String, index: Int, total: Int) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(230.dp)
                .clip(RoundedCornerShape(32.dp))
                .background(CronosBlue.copy(alpha = 0.22f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.MusicNote,
                contentDescription = null,
                tint = CronosCyan,
                modifier = Modifier.size(104.dp),
            )
        }
        Spacer(Modifier.height(28.dp))
        Text(
            text = name,
            style = MaterialTheme.typography.headlineSmall,
            color = TextPrimary,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "Track ${index + 1} of $total",
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary,
        )
    }
}

@Composable
private fun RoundControl(
    icon: ImageVector,
    description: String,
    size: Dp,
    enabled: Boolean = true,
    filled: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(
                when {
                    filled -> CronosBlue
                    enabled -> Color.White.copy(alpha = 0.1f)
                    else -> Color.White.copy(alpha = 0.04f)
                },
            )
            .bounceClick(enabled = enabled, pressedScale = 0.90f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = if (enabled) TextPrimary else TextSecondary.copy(alpha = 0.4f),
            modifier = Modifier.size(size * 0.5f),
        )
    }
}

private fun formatTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0L)
    val hours = total / 3600
    val minutes = (total % 3600) / 60
    val seconds = total % 60
    return if (hours > 0) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%02d:%02d".format(minutes, seconds)
    }
}
