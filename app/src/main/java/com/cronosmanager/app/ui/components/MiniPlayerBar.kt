package com.cronosmanager.app.ui.components

import android.content.Intent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.cronosmanager.app.data.AppPrefs
import com.cronosmanager.app.data.ThemeMode
import com.cronosmanager.app.media.PlaybackEngine
import com.cronosmanager.app.ui.theme.CronosBlue
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.IsLightTheme
import com.cronosmanager.app.ui.theme.SolidSurface
import com.cronosmanager.app.ui.theme.SolidSurfaceRim
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary
import com.cronosmanager.app.ui.viewer.MediaPlayerActivity
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeChild
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * Persistent floating smoked-glass mini-player docked above BottomNav whenever audio
 * is active in PlaybackEngine. Adapts cleanly to Light, Dark, AMOLED, Custom & PureMaterial.
 */
@Composable
fun MiniPlayerBar(
    hazeState: HazeState,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val state by PlaybackEngine.state.collectAsState()
    val meta by PlaybackEngine.audioMeta.collectAsState()
    if (!state.hasActiveAudio) return

    val scope = rememberCoroutineScope()
    val dragX = remember { Animatable(0f) }
    val shape = RoundedCornerShape(22.dp)
    val isLight = IsLightTheme

    val surfaceMod = if (AppPrefs.themeMode == ThemeMode.PureMaterial) {
        Modifier
            .shadow(elevation = if (isLight) 10.dp else 16.dp, shape = shape, clip = false)
            .clip(shape)
            .background(SolidSurface)
            .border(0.8.dp, SolidSurfaceRim, shape)
    } else {
        Modifier
            .shadow(elevation = if (isLight) 10.dp else 18.dp, shape = shape, clip = false)
            .clip(shape)
            .hazeChild(state = hazeState, style = cronosSheetHazeStyle(isLight))
            .border(0.9.dp, cronosSpecularBorder(isLight), shape)
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .offset { IntOffset(dragX.value.roundToInt(), 0) }
            .then(surfaceMod)
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragEnd = {
                        scope.launch {
                            if (abs(dragX.value) > 220f) {
                                PlaybackEngine.stopAndDismiss()
                                dragX.snapTo(0f)
                            } else {
                                dragX.animateTo(0f, spring(0.82f, 450f))
                            }
                        }
                    },
                    onDragCancel = {
                        scope.launch { dragX.animateTo(0f, spring(0.82f, 450f)) }
                    },
                    onHorizontalDrag = { change, amount ->
                        change.consume()
                        scope.launch { dragX.snapTo(dragX.value + amount) }
                    },
                )
            }
            .bounceClick(pressedScale = 0.985f) {
                context.startActivity(
                    Intent(context, MediaPlayerActivity::class.java).apply {
                        putExtra(MediaPlayerActivity.EXTRA_PATH, state.currentPath)
                        putStringArrayListExtra(MediaPlayerActivity.EXTRA_PLAYLIST, ArrayList(state.playlist))
                    },
                )
            },
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Brush.linearGradient(listOf(CronosBlue.copy(alpha = 0.30f), CronosCyan.copy(alpha = 0.16f)))),
                    contentAlignment = Alignment.Center,
                ) {
                    val art = meta?.artwork
                    if (art != null) {
                        Image(bitmap = art, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    } else {
                        Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(22.dp))
                    }
                }
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = state.currentTitle.ifBlank { "Now Playing" },
                        style = MaterialTheme.typography.titleSmall,
                        color = TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = state.currentArtist.ifBlank { "Cronos Music" },
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(Brush.linearGradient(listOf(CronosBlue, CronosCyan)))
                            .bounceClick { PlaybackEngine.togglePlayPause() },
                        contentAlignment = Alignment.Center,
                    ) {
                        AnimatedContent(
                            targetState = state.isPlaying,
                            transitionSpec = { cronosIconMorphTransform() },
                            label = "miniPlayIcon",
                        ) { playing ->
                            Icon(
                                imageVector = if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = if (playing) "Pause" else "Play",
                                tint = onAccentColor(),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .bounceClick { PlaybackEngine.skipNext() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.SkipNext, contentDescription = "Next", tint = TextPrimary, modifier = Modifier.size(20.dp))
                    }
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .bounceClick { PlaybackEngine.stopAndDismiss() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = "Dismiss", tint = TextSecondary, modifier = Modifier.size(16.dp))
                    }
                }
            }
            MiniPlayerProgressLine(durationMs = state.durationMs)
        }
    }
}

@Composable
private fun MiniPlayerProgressLine(durationMs: Long) {
    val pos by PlaybackEngine.positionMs.collectAsState()
    val frac = if (durationMs > 0L) (pos.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(2.dp)
            .background(glassTrackColor(0.10f)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .fillMaxWidth(frac)
                .background(Brush.horizontalGradient(listOf(CronosBlue, CronosCyan))),
        )
    }
}
