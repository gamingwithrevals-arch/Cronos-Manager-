package com.cronosmanager.app.ui.viewer

import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import com.cronosmanager.app.data.AppPrefs
import com.cronosmanager.app.data.ThemeMode
import com.cronosmanager.app.media.AudioEqPreset
import com.cronosmanager.app.media.MusicLibraryRepository
import com.cronosmanager.app.media.MusicLibrarySnapshot
import com.cronosmanager.app.media.PlaybackEngine
import com.cronosmanager.app.media.PlaybackUiState
import com.cronosmanager.app.media.SleepTimerOption
import com.cronosmanager.app.ui.background.LiquidBackground
import com.cronosmanager.app.ui.components.CronosBottomSheet
import com.cronosmanager.app.ui.components.CronosMotion
import com.cronosmanager.app.ui.components.CronosSegmentedPill
import com.cronosmanager.app.ui.components.LocalSheetOverlayHost
import com.cronosmanager.app.ui.components.MotionPrefs
import com.cronosmanager.app.ui.components.bounceClick
import com.cronosmanager.app.ui.components.cronosLayoutSwitchTransform
import com.cronosmanager.app.ui.components.cronosSpecularBorder
import com.cronosmanager.app.ui.components.glassHairlineColor
import com.cronosmanager.app.ui.components.glassTrackColor
import com.cronosmanager.app.ui.theme.CronosBlue
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.IsLightTheme
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun MusicPlayerScreen(
    state: PlaybackUiState,
    initialShowLibrary: Boolean = false,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val meta by PlaybackEngine.audioMeta.collectAsState()
    val hazeState = remember { HazeState() }
    val isLight = IsLightTheme

    var showLibrary by rememberSaveable { mutableStateOf(initialShowLibrary) }
    var showQueueSheet by rememberSaveable { mutableStateOf(false) }
    var showToolsSheet by rememberSaveable { mutableStateOf(false) }
    var library by remember { mutableStateOf<MusicLibrarySnapshot?>(null) }

    LaunchedEffect(showLibrary) {
        if (showLibrary && library == null) {
            library = withContext(Dispatchers.IO) { MusicLibraryRepository.loadLibrary(context) }
        }
    }

    val artScale by animateFloatAsState(
        targetValue = if (state.isPlaying && MotionPrefs.enabled) 1.0f else 0.93f,
        animationSpec = if (MotionPrefs.enabled) CronosMotion.iosSheetSpring() else tween(0),
        label = "musicArtScale",
    )

    Box(modifier = Modifier.fillMaxSize()) {
        // Isolated local Haze source for floating docks; detached while any sheet is open (single GPU pass)
        val hostHasSheets = LocalSheetOverlayHost.current?.entries?.isNotEmpty() == true
        val anySheetOpen = showQueueSheet || showToolsSheet || hostHasSheets
        val localBlurActive = !anySheetOpen
        val bgMod = if (localBlurActive) Modifier.fillMaxSize().haze(state = hazeState) else Modifier.fillMaxSize()
        Box(modifier = bgMod) {
            when {
                AppPrefs.themeMode == ThemeMode.PureMaterial -> Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
                AppPrefs.amoled && !isLight -> Box(Modifier.fillMaxSize().background(Color.Black))
                else -> LiquidBackground(animate = false)
            }

            // Ambient artwork wash — airy pastel in Light Mode, rich deep vignette in Dark/AMOLED
            val art = meta?.artwork
            if (art != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Image(
                    bitmap = art,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .blur(54.dp)
                        .graphicsLayer { alpha = if (isLight) 0.20f else 0.36f },
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        if (isLight) {
                            Brush.verticalGradient(
                                listOf(
                                    MaterialTheme.colorScheme.background.copy(alpha = 0.72f),
                                    MaterialTheme.colorScheme.background.copy(alpha = 0.92f),
                                ),
                            )
                        } else {
                            Brush.verticalGradient(
                                listOf(Color.Black.copy(alpha = 0.38f), Color.Black.copy(alpha = 0.80f)),
                            )
                        },
                    ),
            )

            // Main content area: Now Playing OR Music Library
            AnimatedContent(
                targetState = showLibrary,
                transitionSpec = { cronosLayoutSwitchTransform() },
                label = "musicStageSwitch",
                modifier = Modifier.fillMaxSize(),
            ) { inLibrary ->
                if (inLibrary) {
                    MusicLibraryBrowser(
                        snapshot = library,
                        onPlaySongs = { paths, startIdx ->
                            PlaybackEngine.playPlaylist(context, paths, startIdx)
                            showLibrary = false
                        },
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 28.dp)
                            .padding(top = 92.dp, bottom = 196.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        AnimatedContent(
                            targetState = state.currentPath,
                            transitionSpec = { cronosLayoutSwitchTransform() },
                            label = "musicCoverMorph",
                        ) { _ ->
                            Box(
                                modifier = Modifier
                                    .widthIn(max = 276.dp)
                                    .fillMaxWidth(0.76f)
                                    .aspectRatio(1f)
                                    .graphicsLayer {
                                        scaleX = artScale
                                        scaleY = artScale
                                    }
                                    .shadow(elevation = if (isLight) 18.dp else 24.dp, shape = RoundedCornerShape(32.dp), clip = false)
                                    .clip(RoundedCornerShape(32.dp))
                                    .background(
                                        Brush.linearGradient(
                                            listOf(
                                                CronosBlue.copy(alpha = if (isLight) 0.22f else 0.38f),
                                                CronosCyan.copy(alpha = if (isLight) 0.14f else 0.18f),
                                            ),
                                        ),
                                    )
                                    .border(1.dp, cronosSpecularBorder(isLight), RoundedCornerShape(32.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                val cover = meta?.artwork
                                if (cover != null) {
                                    Image(
                                        bitmap = cover,
                                        contentDescription = "Album art",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Rounded.MusicNote,
                                        contentDescription = null,
                                        tint = CronosCyan,
                                        modifier = Modifier.size(92.dp),
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(26.dp))
                        Text(
                            text = meta?.title?.takeIf { it.isNotBlank() } ?: state.currentTitle.ifBlank { "Now Playing" },
                            style = MaterialTheme.typography.headlineSmall,
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(6.dp))
                        val subLine = buildList {
                            meta?.artist?.takeIf { it.isNotBlank() }?.let { add(it) }
                            meta?.album?.takeIf { it.isNotBlank() }?.let { add(it) }
                            if (isEmpty() && state.playlist.isNotEmpty()) add("Track ${state.currentIndex + 1} of ${state.playlist.size}")
                        }.joinToString(" · ")
                        Text(
                            text = subLine,
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )

                        // Active badges (EQ / Sleep Timer / Speed)
                        val badges = buildList {
                            if (state.eqPreset != AudioEqPreset.FLAT) add("EQ · ${state.eqPreset.label}")
                            if (state.sleepTimer != SleepTimerOption.OFF) add("Sleep · ${state.sleepTimer.label}")
                            if (kotlin.math.abs(state.playbackSpeed - 1f) > 0.02f) add("${state.playbackSpeed}x")
                        }
                        if (badges.isNotEmpty()) {
                            Spacer(Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                badges.forEach { badge ->
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(CronosCyan.copy(alpha = if (isLight) 0.14f else 0.18f))
                                            .border(0.8.dp, CronosCyan.copy(alpha = 0.45f), RoundedCornerShape(999.dp))
                                            .padding(horizontal = 11.dp, vertical = 4.dp),
                                    ) {
                                        Text(badge, style = MaterialTheme.typography.labelSmall, color = CronosCyan)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Top Floating Smoked-Glass Bar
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
                Text(
                    text = if (showLibrary) "Music Library" else "Now Playing",
                    style = MaterialTheme.typography.titleSmall,
                    color = TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                PlayerRoundButton(
                    icon = Icons.Rounded.LibraryMusic,
                    description = "Music Library",
                    size = 36.dp,
                    filled = showLibrary,
                    onClick = { showLibrary = !showLibrary },
                )
                Spacer(Modifier.width(6.dp))
                PlayerRoundButton(
                    icon = Icons.AutoMirrored.Rounded.QueueMusic,
                    description = "Queue",
                    size = 36.dp,
                    onClick = { showQueueSheet = true },
                )
                Spacer(Modifier.width(6.dp))
                PlayerRoundButton(
                    icon = Icons.Rounded.Equalizer,
                    description = "Audio FX, Sleep & Tags",
                    size = 36.dp,
                    onClick = { showToolsSheet = true },
                )
            }
        }

        // Bottom Floating Smoked-Glass Transport Dock
        if (!showLibrary) {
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
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    IsolatedSeekBar(durationMs = state.durationMs, seekable = state.isSeekable, mediaKey = state.currentPath)
                    Spacer(Modifier.height(10.dp))
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        val compactDock = maxWidth < 360.dp
                        val shuffleBtn: @Composable () -> Unit = {
                            PlayerRoundButton(
                                icon = Icons.Rounded.Shuffle,
                                description = "Shuffle",
                                size = 38.dp,
                                filled = state.shuffleEnabled,
                                onClick = { PlaybackEngine.toggleShuffle() },
                            )
                        }
                        val repeatBtn: @Composable () -> Unit = {
                            PlayerRoundButton(
                                icon = if (state.repeatMode == Player.REPEAT_MODE_ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                                description = "Repeat",
                                size = 38.dp,
                                filled = state.repeatMode != Player.REPEAT_MODE_OFF,
                                onClick = { PlaybackEngine.cycleRepeatMode() },
                            )
                        }
                        val transportCluster: @Composable () -> Unit = {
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
                                    size = 52.dp,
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

                        if (compactDock) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                transportCluster()
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    shuffleBtn()
                                    repeatBtn()
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                shuffleBtn()
                                transportCluster()
                                repeatBtn()
                            }
                        }
                    }
                }
            }
        }

        if (showQueueSheet) {
            CronosBottomSheet(onDismissRequest = { showQueueSheet = false }) {
                MusicQueueSheet(
                    playlist = state.playlist,
                    currentIndex = state.currentIndex,
                    onJump = { PlaybackEngine.jumpToQueueIndex(it); showQueueSheet = false },
                    onMove = { from, to -> PlaybackEngine.moveQueueItem(from, to) },
                    onRemove = { PlaybackEngine.removeQueueItem(it) },
                )
            }
        }

        if (showToolsSheet) {
            CronosBottomSheet(onDismissRequest = { showToolsSheet = false }) {
                MusicToolsAndTagSheet(
                    state = state,
                    meta = meta,
                    onEqChange = { PlaybackEngine.setEqPreset(context, it) },
                    onCustomEqBandChange = { band, db -> PlaybackEngine.setCustomEqBand(context, band, db) },
                    onLoudnessBoostChange = { pct -> PlaybackEngine.setLoudnessBoostPercent(context, pct) },
                    onSpeedChange = { PlaybackEngine.setPlaybackSpeed(it) },
                    onSleepTimerChange = { PlaybackEngine.setSleepTimer(it) },
                    onSaveTags = { t, a, al ->
                        val err = MusicLibraryRepository.saveMp3Tags(File(state.currentPath), t, a, al)
                        if (err == null) PlaybackEngine.refreshCurrentAudioMetadata()
                        err
                    },
                )
            }
        }
    }
}

@Composable
private fun MusicLibraryBrowser(
    snapshot: MusicLibrarySnapshot?,
    onPlaySongs: (List<String>, Int) -> Unit,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val tabs = listOf("Songs", "Folders", "Albums", "Artists", "Recent")

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(top = 74.dp, start = 14.dp, end = 14.dp, bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CronosSegmentedPill(items = tabs, selectedIndex = tab, onSelect = { tab = it }, labelOf = { it })

        if (snapshot == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Scanning music library...", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
            }
            return
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            when (tab) {
                0 -> {
                    val allPaths = snapshot.songs.map { it.path }
                    items(snapshot.songs, key = { it.path }) { song ->
                        LibraryRow(
                            title = song.title,
                            subtitle = "${song.artist} · ${formatMediaDuration(song.durationMs)}",
                            isFolder = false,
                            onClick = { onPlaySongs(allPaths, snapshot.songs.indexOf(song).coerceAtLeast(0)) },
                        )
                    }
                }
                1 -> items(snapshot.folders, key = { it.name }) { grp ->
                    LibraryRow(grp.name, grp.subtitle, true) { onPlaySongs(grp.songs.map { it.path }, 0) }
                }
                2 -> items(snapshot.albums, key = { it.name }) { grp ->
                    LibraryRow(grp.name, "${grp.subtitle} · ${grp.songs.size} track(s)", true) { onPlaySongs(grp.songs.map { it.path }, 0) }
                }
                3 -> items(snapshot.artists, key = { it.name }) { grp ->
                    LibraryRow(grp.name, grp.subtitle, true) { onPlaySongs(grp.songs.map { it.path }, 0) }
                }
                else -> {
                    val recPaths = snapshot.recentlyPlayed.map { it.path }
                    items(snapshot.recentlyPlayed, key = { it.path }) { entry ->
                        LibraryRow(
                            title = entry.title,
                            subtitle = entry.artist.ifBlank { "Recently played" },
                            isFolder = false,
                            onClick = { onPlaySongs(recPaths, snapshot.recentlyPlayed.indexOf(entry).coerceAtLeast(0)) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LibraryRow(
    title: String,
    subtitle: String,
    isFolder: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(glassTrackColor(0.07f))
            .border(0.7.dp, glassHairlineColor(0.11f), RoundedCornerShape(14.dp))
            .bounceClick(pressedScale = 0.985f, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = if (isFolder) Icons.Rounded.Folder else Icons.Rounded.MusicNote,
            contentDescription = null,
            tint = CronosCyan,
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = TextPrimary, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
