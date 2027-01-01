package com.cronosmanager.app.ui.viewer

import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cronosmanager.app.media.AudioEqPreset
import com.cronosmanager.app.media.EffectAvailability
import com.cronosmanager.app.media.AudioTrackMeta
import com.cronosmanager.app.media.EmbeddedTrackOption
import com.cronosmanager.app.media.LoadedSubtitle
import com.cronosmanager.app.media.PlaybackUiState
import com.cronosmanager.app.media.SidecarSubtitleCandidate
import com.cronosmanager.app.media.SleepTimerOption
import com.cronosmanager.app.media.SubtitleEngine
import com.cronosmanager.app.media.SubtitleFpsSync
import com.cronosmanager.app.media.SubtitleStyleState
import com.cronosmanager.app.media.VideoColorState
import com.cronosmanager.app.media.VideoDecoderMode
import com.cronosmanager.app.media.VideoFileReport
import com.cronosmanager.app.ui.components.CronosElasticSlider
import com.cronosmanager.app.ui.components.CronosSegmentedPill
import com.cronosmanager.app.ui.components.CronosSquishSwitch
import com.cronosmanager.app.ui.components.PrimaryButton
import com.cronosmanager.app.ui.components.SecondaryButton
import com.cronosmanager.app.ui.components.bounceClick
import com.cronosmanager.app.ui.components.cronosLayoutSwitchTransform
import com.cronosmanager.app.ui.components.glassHairlineColor
import com.cronosmanager.app.ui.components.glassTrackColor
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.Danger
import com.cronosmanager.app.ui.theme.IsLightTheme
import com.cronosmanager.app.ui.theme.Success
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

val SUBTITLE_COLOR_PRESETS = listOf(
    Color.White,
    Color(0xFFFFE57F),
    Color(0xFF80DEEA),
    Color(0xFFA5D6A7),
    Color(0xFFFFAB91),
)

private val eqBandLabels = listOf("Sub", "Bass", "Mid", "Voice", "Treble")

@Composable
fun CronosSubtitleOverlay(
    text: String?,
    style: SubtitleStyleState,
    modifier: Modifier = Modifier,
) {
    if (!style.enabled || text.isNullOrBlank()) return
    val bottomPad = (style.bottomPaddingPercent.coerceIn(0.04f, 0.42f) * 260f).dp
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .padding(bottom = bottomPad),
        contentAlignment = Alignment.BottomCenter,
    ) {
        SubtitleStyledText(text = text, style = style, scale = 1f)
    }
}

@Composable
private fun SubtitleStyledText(
    text: String,
    style: SubtitleStyleState,
    scale: Float,
) {
    val fontSize = (style.fontSizeSp * scale).sp
    val lineHeight = (style.fontSizeSp * scale * 1.28f).sp
    val weight = if (style.bold) FontWeight.Bold else FontWeight.Medium
    val fontStyle = if (style.italic) FontStyle.Italic else FontStyle.Normal
    val shadow = if (style.shadowEnabled) {
        Shadow(
            color = Color.Black.copy(alpha = 0.92f),
            offset = Offset(1.5f, 1.8f),
            blurRadius = 4f,
        )
    } else {
        null
    }

    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color.Black.copy(alpha = style.bgAlpha.coerceIn(0f, 0.85f)))
            .padding(horizontal = 12.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (style.outlineEnabled) {
            Text(
                text = text,
                color = Color.Black.copy(alpha = 0.92f),
                fontSize = fontSize,
                lineHeight = lineHeight,
                fontWeight = weight,
                fontStyle = fontStyle,
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodyLarge.copy(
                    drawStyle = Stroke(
                        width = (style.fontSizeSp * scale * 0.16f).coerceIn(2f, 5f),
                        join = StrokeJoin.Round,
                    ),
                ),
            )
        }
        Text(
            text = text,
            color = style.textColor,
            fontSize = fontSize,
            lineHeight = lineHeight,
            fontWeight = weight,
            fontStyle = fontStyle,
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodyLarge.copy(shadow = shadow),
        )
    }
}

/** Horizontally scrollable full-text chips — guarantees ZERO "..." text clipping at any font scale. */
@Composable
private fun <T> ScrollableChipRow(
    items: List<T>,
    selectedItem: T,
    labelOf: (T) -> String,
    onSelect: (T) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items.forEach { item ->
            val selected = item == selectedItem
            Box(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .widthIn(min = 48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        if (selected) CronosCyan.copy(alpha = if (IsLightTheme) 0.18f else 0.25f)
                        else glassTrackColor(0.08f),
                    )
                    .border(
                        width = if (selected) 1.dp else 0.7.dp,
                        color = if (selected) CronosCyan.copy(alpha = 0.65f) else glassHairlineColor(0.14f),
                        shape = RoundedCornerShape(14.dp),
                    )
                    .selectable(
                        selected = selected,
                        role = Role.RadioButton,
                        onClick = { onSelect(item) },
                    )
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = labelOf(item),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (selected) TextPrimary else TextSecondary,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun ValueBadge(text: String) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(CronosCyan.copy(alpha = if (IsLightTheme) 0.15f else 0.20f))
            .border(0.7.dp, CronosCyan.copy(alpha = 0.45f), RoundedCornerShape(999.dp))
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = CronosCyan,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@Composable
fun VideoTracksAndSubtitlesSheet(
    state: PlaybackUiState,
    loaded: LoadedSubtitle?,
    sidecarCandidates: List<SidecarSubtitleCandidate>,
    preferredLang: String,
    style: SubtitleStyleState,
    onStyleChange: (SubtitleStyleState) -> Unit,
    onPreferredLangChange: (String) -> Unit,
    onSelectSidecar: (SidecarSubtitleCandidate) -> Unit,
    onPickExternalSubtitle: () -> Unit,
    onClearExternalSubtitle: () -> Unit,
    onPickExternalAudio: () -> Unit,
    onClearExternalAudio: () -> Unit,
    onSnapSyncNow: () -> Unit,
    onEncodingChange: (String) -> Unit,
    onSelectEmbeddedTrack: (EmbeddedTrackOption) -> Unit,
    onDisableAllSubtitles: () -> Unit,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val tabs = listOf("Tracks", "Sync", "Look")

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Subtitles & Audio", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                Text(
                    text = loaded?.let { "${it.displayName} · ${it.cues.size} lines" }
                        ?: if (state.subtitleTracks.any { it.selected && !state.embeddedSubtitlesDisabled }) "Built-in subtitles active"
                        else if (sidecarCandidates.isNotEmpty()) "${sidecarCandidates.size} subtitle file(s) found in folder"
                        else "No subtitles loaded",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(10.dp))
            CronosSquishSwitch(
                checked = style.enabled,
                onCheckedChange = { onStyleChange(style.copy(enabled = it)) },
            )
        }

        CronosSegmentedPill(
            items = tabs,
            selectedIndex = tab,
            onSelect = { tab = it },
            labelOf = { it },
        )

        AnimatedContent(
            targetState = tab,
            transitionSpec = { cronosLayoutSwitchTransform() },
            label = "subSheetTab",
        ) { activeTab ->
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (activeTab) {
                    0 -> {
                        Text("Audio", style = MaterialTheme.typography.labelLarge, color = CronosCyan)
                        if (state.externalAudioName != null) {
                            SheetSelectableRow(
                                label = "External: ${state.externalAudioName}",
                                selected = true,
                                onClick = {},
                            )
                        }
                        state.audioTracks.forEach { tr ->
                            SheetSelectableRow(
                                label = tr.label,
                                selected = tr.selected && state.externalAudioName == null,
                                onClick = { onSelectEmbeddedTrack(tr) },
                            )
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            SecondaryButton(
                                text = "Add External Audio",
                                modifier = Modifier.weight(1f),
                                onClick = onPickExternalAudio,
                            )
                            if (state.externalAudioName != null) {
                                SecondaryButton(text = "Clear", onClick = onClearExternalAudio)
                            }
                        }

                        if (sidecarCandidates.isNotEmpty()) {
                            Text("Found in Folder", style = MaterialTheme.typography.labelLarge, color = CronosCyan)
                            sidecarCandidates.forEach { cand ->
                                val isSelected = loaded?.sourcePath == cand.file.absolutePath
                                SheetSelectableRow(
                                    label = "${cand.languageLabel} · ${cand.file.name}",
                                    selected = isSelected,
                                    onClick = { onSelectSidecar(cand) },
                                )
                            }
                        }

                        if (state.subtitleTracks.isNotEmpty()) {
                            Text("Built-in Subtitles", style = MaterialTheme.typography.labelLarge, color = CronosCyan)
                            state.subtitleTracks.forEach { tr ->
                                SheetSelectableRow(
                                    label = tr.label,
                                    selected = loaded == null && tr.selected && !state.embeddedSubtitlesDisabled,
                                    onClick = { onSelectEmbeddedTrack(tr) },
                                )
                            }
                        }

                        Text("Add Subtitle File", style = MaterialTheme.typography.labelLarge, color = TextPrimary)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            PrimaryButton(
                                text = "Browse Subtitle File",
                                modifier = Modifier.weight(1f),
                                onClick = onPickExternalSubtitle,
                            )
                            if (loaded != null || !state.embeddedSubtitlesDisabled) {
                                SecondaryButton(
                                    text = "Turn Off",
                                    onClick = {
                                        onClearExternalSubtitle()
                                        onDisableAllSubtitles()
                                    },
                                )
                            }
                        }
                        Text(
                            text = "Supports SRT, ASS, SSA, VTT, SMI and text SUB",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary,
                        )

                        Text("Preferred Language", style = MaterialTheme.typography.labelLarge, color = TextPrimary)
                        ScrollableChipRow(
                            items = SubtitleEngine.PREFERRED_LANGUAGES,
                            selectedItem = SubtitleEngine.PREFERRED_LANGUAGES.firstOrNull { it.first == preferredLang }
                                ?: SubtitleEngine.PREFERRED_LANGUAGES.first(),
                            labelOf = { it.second },
                            onSelect = { onPreferredLangChange(it.first) },
                        )

                        Text("Text Encoding", style = MaterialTheme.typography.labelLarge, color = TextPrimary)
                        val encodingOpts = SubtitleEngine.ENCODINGS.take(6)
                        ScrollableChipRow(
                            items = encodingOpts,
                            selectedItem = encodingOpts.firstOrNull { it.code == style.encodingCode } ?: encodingOpts.first(),
                            labelOf = { it.label },
                            onSelect = { onEncodingChange(it.code) },
                        )
                    }

                    1 -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Timing Shift", style = MaterialTheme.typography.labelLarge, color = TextPrimary)
                            ValueBadge("${if (style.offsetMs >= 0) "+${style.offsetMs}" else "${style.offsetMs}"} ms")
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(-500L to "-0.5s", -100L to "-0.1s", 100L to "+0.1s", 500L to "+0.5s").forEach { (delta, lbl) ->
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(glassTrackColor(0.09f))
                                        .border(0.6.dp, glassHairlineColor(0.14f), RoundedCornerShape(10.dp))
                                        .bounceClick { onStyleChange(style.copy(offsetMs = (style.offsetMs + delta).coerceIn(-60_000L, 60_000L))) }
                                        .padding(vertical = 10.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(lbl, style = MaterialTheme.typography.labelMedium, color = TextPrimary, maxLines = 1)
                                }
                            }
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PrimaryButton(
                                text = "Align Nearest Line",
                                modifier = Modifier.weight(1f),
                                enabled = loaded != null,
                                onClick = onSnapSyncNow,
                            )
                            SecondaryButton(
                                text = "Reset",
                                enabled = style.offsetMs != 0L || style.fpsSync != SubtitleFpsSync.NONE,
                                onClick = { onStyleChange(style.copy(offsetMs = 0L, fpsSync = SubtitleFpsSync.NONE)) },
                            )
                        }
                        Text("Frame-Rate Match", style = MaterialTheme.typography.labelLarge, color = TextPrimary)
                        ScrollableChipRow(
                            items = SubtitleFpsSync.entries,
                            selectedItem = style.fpsSync,
                            labelOf = { if (it == SubtitleFpsSync.NONE) "Normal (1:1)" else it.label },
                            onSelect = { onStyleChange(style.copy(fpsSync = it)) },
                        )
                    }

                    else -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFF101216))
                                .border(0.8.dp, glassHairlineColor(0.20f), RoundedCornerShape(12.dp))
                                .padding(vertical = 14.dp, horizontal = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            SubtitleStyledText(text = "Live Subtitle Preview", style = style, scale = 0.85f)
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Text Size", style = MaterialTheme.typography.labelLarge, color = TextPrimary)
                            ValueBadge("${style.fontSizeSp.toInt()} sp")
                        }
                        CronosElasticSlider(
                            value = style.fontSizeSp,
                            onValueChange = { onStyleChange(style.copy(fontSizeSp = it)) },
                            valueRange = 14f..36f,
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Height", style = MaterialTheme.typography.labelLarge, color = TextPrimary)
                            ValueBadge("${(style.bottomPaddingPercent * 100).toInt()}%")
                        }
                        CronosElasticSlider(
                            value = style.bottomPaddingPercent,
                            onValueChange = { onStyleChange(style.copy(bottomPaddingPercent = it)) },
                            valueRange = 0.04f..0.40f,
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Background Box", style = MaterialTheme.typography.labelLarge, color = TextPrimary)
                            ValueBadge("${(style.bgAlpha * 100).toInt()}%")
                        }
                        CronosElasticSlider(
                            value = style.bgAlpha,
                            onValueChange = { onStyleChange(style.copy(bgAlpha = it)) },
                            valueRange = 0f..0.85f,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Bold", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                                CronosSquishSwitch(checked = style.bold, onCheckedChange = { onStyleChange(style.copy(bold = it)) })
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Italic", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                                CronosSquishSwitch(checked = style.italic, onCheckedChange = { onStyleChange(style.copy(italic = it)) })
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Outline", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                                CronosSquishSwitch(checked = style.outlineEnabled, onCheckedChange = { onStyleChange(style.copy(outlineEnabled = it)) })
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Shadow", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                                CronosSquishSwitch(checked = style.shadowEnabled, onCheckedChange = { onStyleChange(style.copy(shadowEnabled = it)) })
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text("Color", style = MaterialTheme.typography.labelLarge, color = TextPrimary)
                            SUBTITLE_COLOR_PRESETS.forEach { swatch ->
                                val selected = style.textColor == swatch
                                Box(
                                    modifier = Modifier
                                        .size(30.dp)
                                        .clip(CircleShape)
                                        .background(swatch)
                                        .border(
                                            width = if (selected) 2.5.dp else 1.dp,
                                            color = if (selected) CronosCyan else glassHairlineColor(0.35f),
                                            shape = CircleShape,
                                        )
                                        .bounceClick { onStyleChange(style.copy(textColor = swatch)) },
                                )
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
fun VideoPictureSheet(
    colorState: VideoColorState,
    onColorChange: (VideoColorState) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Picture & Color", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
            SecondaryButton(
                text = "Reset",
                enabled = !colorState.isDefault,
                onClick = { onColorChange(VideoColorState()) },
            )
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            Text(
                text = "Live color adjustments require Android 12 or newer.",
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary,
            )
            return
        }

        val presets = listOf(
            "Standard" to VideoColorState(),
            "Vivid" to VideoColorState(brightness = 0.03f, contrast = 1.14f, saturation = 1.28f),
            "Cinema" to VideoColorState(brightness = -0.02f, contrast = 1.10f, saturation = 0.94f, warmth = 0.08f),
            "Night" to VideoColorState(brightness = -0.08f, contrast = 0.95f, saturation = 0.88f, warmth = 0.16f),
        )
        ScrollableChipRow(
            items = presets,
            selectedItem = presets.firstOrNull { it.second == colorState } ?: presets.first(),
            labelOf = { it.first },
            onSelect = { onColorChange(it.second) },
        )

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Brightness", style = MaterialTheme.typography.labelLarge, color = TextPrimary)
            ValueBadge("${(colorState.brightness * 100).toInt()}%")
        }
        CronosElasticSlider(value = colorState.brightness, onValueChange = { onColorChange(colorState.copy(brightness = it)) }, valueRange = -0.35f..0.35f)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Contrast", style = MaterialTheme.typography.labelLarge, color = TextPrimary)
            ValueBadge("${(colorState.contrast * 100).toInt()}%")
        }
        CronosElasticSlider(value = colorState.contrast, onValueChange = { onColorChange(colorState.copy(contrast = it)) }, valueRange = 0.6f..1.5f)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Color Pop", style = MaterialTheme.typography.labelLarge, color = TextPrimary)
            ValueBadge("${(colorState.saturation * 100).toInt()}%")
        }
        CronosElasticSlider(value = colorState.saturation, onValueChange = { onColorChange(colorState.copy(saturation = it)) }, valueRange = 0f..1.8f)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Warmth", style = MaterialTheme.typography.labelLarge, color = TextPrimary)
            ValueBadge("${(colorState.warmth * 100).toInt()}%")
        }
        CronosElasticSlider(value = colorState.warmth, onValueChange = { onColorChange(colorState.copy(warmth = it)) }, valueRange = -0.25f..0.25f)
        Spacer(Modifier.height(6.dp))
    }
}

/** Shared interactive 5-band Equalizer + Presets + Volume Boost panel used by both Video & Music players. */
@Composable
private fun SoundEqualizerPanel(
    state: PlaybackUiState,
    onEqPresetChange: (AudioEqPreset) -> Unit,
    onCustomEqBandChange: (Int, Int) -> Unit,
    onLoudnessBoostChange: (Int) -> Unit,
) {
    val activeBands = if (state.eqPreset == AudioEqPreset.CUSTOM) {
        state.customEqBands
    } else {
        state.eqPreset.bandOffsetsDb.toList()
    }

    Text("Sound Style", style = MaterialTheme.typography.labelLarge, color = TextPrimary)
    ScrollableChipRow(
        items = AudioEqPreset.entries,
        selectedItem = state.eqPreset,
        labelOf = { it.label },
        onSelect = onEqPresetChange,
    )

    val fxStatus = state.audioFxStatus
    val eqNotice = when (fxStatus.eq.availability) {
        EffectAvailability.UNSUPPORTED -> "Equalizer is not supported on this device."
        EffectAvailability.LOST_CONTROL -> "Another app currently controls audio effects."
        EffectAvailability.CONFIG_FAILED -> "Could not apply equalizer settings right now."
        else -> null
    }
    val loudnessNotice = when (fxStatus.loudness.availability) {
        EffectAvailability.UNSUPPORTED -> "Volume boost is not supported on this device."
        EffectAvailability.LOST_CONTROL -> "Volume boost control was taken by another app."
        EffectAvailability.CONFIG_FAILED -> "Could not apply volume boost right now."
        else -> null
    }

    // Live 5-Band Equalizer Sliders
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(glassTrackColor(0.06f))
            .border(0.7.dp, glassHairlineColor(0.12f), RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("5-Band Equalizer", style = MaterialTheme.typography.labelMedium, color = CronosCyan, fontWeight = FontWeight.SemiBold)
            if (state.eqPreset != AudioEqPreset.FLAT) {
                Box(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .widthIn(min = 48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .bounceClick { onEqPresetChange(AudioEqPreset.FLAT) }
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Reset",
                        style = MaterialTheme.typography.labelMedium,
                        color = TextSecondary,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
        eqBandLabels.forEachIndexed { idx, bandName ->
            val db = activeBands.getOrElse(idx) { 0 }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = bandName,
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                    modifier = Modifier.width(46.dp),
                    maxLines = 1,
                )
                Box(modifier = Modifier.weight(1f)) {
                    CronosElasticSlider(
                        value = db.toFloat(),
                        onValueChange = { onCustomEqBandChange(idx, it.roundToInt()) },
                        valueRange = -12f..12f,
                    )
                }
                Text(
                    text = if (db > 0) "+$db" else "$db",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (db != 0) CronosCyan else TextSecondary,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.End,
                    modifier = Modifier.width(28.dp),
                    maxLines = 1,
                )
            }
        }
        if (eqNotice != null) {
            Text(eqNotice, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
        }
    }

    // Volume Boost with honest status reporting
    val boostBadge = when {
        state.loudnessBoostPercent == 0 -> "Off"
        fxStatus.loudness.availability == EffectAvailability.UNSUPPORTED -> "Unavailable"
        fxStatus.loudness.availability == EffectAvailability.LOST_CONTROL -> "Blocked"
        fxStatus.loudness.availability == EffectAvailability.CONFIG_FAILED -> "Failed"
        else -> "+${state.loudnessBoostPercent}%"
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text("Volume Boost", style = MaterialTheme.typography.labelLarge, color = TextPrimary)
        ValueBadge(boostBadge)
    }
    CronosElasticSlider(
        value = state.loudnessBoostPercent.toFloat(),
        onValueChange = { onLoudnessBoostChange(((it / 5f).roundToInt() * 5).coerceIn(0, 100)) },
        valueRange = 0f..100f,
    )
    if (loudnessNotice != null) {
        Text(loudnessNotice, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
    }
}

@Composable
fun VideoToolsAndDecoderSheet(
    state: PlaybackUiState,
    report: VideoFileReport?,
    onSpeedChange: (Float) -> Unit,
    onSetA: () -> Unit,
    onSetB: () -> Unit,
    onClearAb: () -> Unit,
    onStepFrame: (Boolean) -> Unit,
    onAudioDelayChange: (Long) -> Unit,
    onDecoderModeChange: (VideoDecoderMode) -> Unit,
    onEqPresetChange: (AudioEqPreset) -> Unit,
    onCustomEqBandChange: (Int, Int) -> Unit,
    onLoudnessBoostChange: (Int) -> Unit,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val tabs = listOf("Play", "Sound", "Info")

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Player Settings", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        CronosSegmentedPill(items = tabs, selectedIndex = tab, onSelect = { tab = it }, labelOf = { it })

        AnimatedContent(
            targetState = tab,
            transitionSpec = { cronosLayoutSwitchTransform() },
            label = "videoToolsTab",
        ) { activeTab ->
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (activeTab) {
                    0 -> {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Playback Speed", style = MaterialTheme.typography.labelLarge, color = TextPrimary)
                            ValueBadge("${String.format(Locale.US, "%.2g", state.playbackSpeed)}×")
                        }
                        val speedPresets = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
                        ScrollableChipRow(
                            items = speedPresets,
                            selectedItem = speedPresets.firstOrNull { kotlin.math.abs(it - state.playbackSpeed) < 0.03f } ?: -1f,
                            labelOf = { "${String.format(Locale.US, "%.2g", it)}×" },
                            onSelect = onSpeedChange,
                        )
                        CronosElasticSlider(
                            value = state.playbackSpeed,
                            onValueChange = { onSpeedChange((it * 20f).toInt() / 20f) },
                            valueRange = 0.25f..3.0f,
                        )

                        Text("Loop a Section", style = MaterialTheme.typography.labelLarge, color = TextPrimary)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SecondaryButton(
                                text = state.pointAMs?.let { "Start: ${formatCompactMs(it)}" } ?: "Set Start",
                                modifier = Modifier.weight(1f),
                                onClick = onSetA,
                            )
                            SecondaryButton(
                                text = state.pointBMs?.let { "End: ${formatCompactMs(it)}" } ?: "Set End",
                                modifier = Modifier.weight(1f),
                                onClick = onSetB,
                            )
                            if (state.pointAMs != null || state.pointBMs != null) {
                                SecondaryButton(text = "Clear", onClick = onClearAb)
                            }
                        }

                        Text("Frame Step", style = MaterialTheme.typography.labelLarge, color = TextPrimary)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SecondaryButton(text = "◀ Step Back", modifier = Modifier.weight(1f), onClick = { onStepFrame(false) })
                            SecondaryButton(text = "Step Forward ▶", modifier = Modifier.weight(1f), onClick = { onStepFrame(true) })
                        }
                    }

                    1 -> {
                        SoundEqualizerPanel(
                            state = state,
                            onEqPresetChange = onEqPresetChange,
                            onCustomEqBandChange = onCustomEqBandChange,
                            onLoudnessBoostChange = onLoudnessBoostChange,
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Audio Sync Delay", style = MaterialTheme.typography.labelLarge, color = TextPrimary)
                            ValueBadge("+${state.audioDelayMs} ms")
                        }
                        CronosElasticSlider(
                            value = state.audioDelayMs.toFloat(),
                            onValueChange = { onAudioDelayChange((it.toLong() / 25L) * 25L) },
                            valueRange = 0f..2000f,
                        )
                    }

                    else -> {
                        Text("Video Decoder", style = MaterialTheme.typography.labelLarge, color = TextPrimary)
                        val modes = VideoDecoderMode.entries
                        CronosSegmentedPill(
                            items = modes,
                            selectedIndex = modes.indexOf(state.decoderMode).coerceAtLeast(0),
                            onSelect = { onDecoderModeChange(modes[it]) },
                            labelOf = {
                                when (it) {
                                    VideoDecoderMode.AUTO -> "Auto"
                                    VideoDecoderMode.HW_STRICT -> "Hardware"
                                    VideoDecoderMode.SW_FALLBACK -> "Software"
                                }
                            },
                        )

                        if (report != null) {
                            Text(
                                "${report.fileName} · ${String.format(Locale.US, "%.1f", report.fileSizeBytes / (1024f * 1024f))} MB",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            report.tracks.forEach { tr ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(glassTrackColor(0.07f))
                                        .padding(horizontal = 12.dp, vertical = 9.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text("${tr.kind} · ${tr.mime}", style = MaterialTheme.typography.bodySmall, color = TextPrimary, fontWeight = FontWeight.SemiBold)
                                    Text(tr.detail, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                                }
                            }
                            Text("HW Decode: ${report.hwDecoders.joinToString(", ").ifEmpty { "Software only" }}", style = MaterialTheme.typography.bodySmall, color = TextPrimary)
                            Text("HW Encode: ${report.hwEncoders.joinToString(", ").ifEmpty { "None" }}", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
fun MusicQueueSheet(
    playlist: List<String>,
    currentIndex: Int,
    onJump: (Int) -> Unit,
    onMove: (Int, Int) -> Unit,
    onRemove: (Int) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Up Next Queue", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
            ValueBadge("${playlist.size} tracks")
        }
        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            itemsIndexed(playlist, key = { idx, path -> "$idx:$path" }) { idx, path ->
                val active = idx == currentIndex
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .animateItem()
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (active) CronosCyan.copy(alpha = if (IsLightTheme) 0.16f else 0.22f) else glassTrackColor(0.06f))
                        .border(0.7.dp, if (active) CronosCyan.copy(alpha = 0.50f) else glassHairlineColor(0.10f), RoundedCornerShape(12.dp))
                        .bounceClick(pressedScale = 0.985f) { onJump(idx) }
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (active) {
                        Icon(Icons.Rounded.GraphicEq, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(
                        text = File(path).nameWithoutExtension,
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextPrimary,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (idx > 0) {
                        Icon(
                            Icons.Rounded.ArrowUpward,
                            contentDescription = "Move up",
                            tint = TextSecondary,
                            modifier = Modifier.size(28.dp).bounceClick { onMove(idx, idx - 1) }.padding(5.dp),
                        )
                    }
                    if (idx < playlist.lastIndex) {
                        Icon(
                            Icons.Rounded.ArrowDownward,
                            contentDescription = "Move down",
                            tint = TextSecondary,
                            modifier = Modifier.size(28.dp).bounceClick { onMove(idx, idx + 1) }.padding(5.dp),
                        )
                    }
                    if (playlist.size > 1) {
                        Icon(
                            Icons.Rounded.Close,
                            contentDescription = "Remove from queue",
                            tint = TextSecondary,
                            modifier = Modifier.size(28.dp).bounceClick { onRemove(idx) }.padding(5.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun MusicToolsAndTagSheet(
    state: PlaybackUiState,
    meta: AudioTrackMeta?,
    onEqChange: (AudioEqPreset) -> Unit,
    onCustomEqBandChange: (Int, Int) -> Unit,
    onLoudnessBoostChange: (Int) -> Unit,
    onSpeedChange: (Float) -> Unit,
    onSleepTimerChange: (SleepTimerOption) -> Unit,
    onSaveTags: (title: String, artist: String, album: String) -> String?,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val tabs = listOf("Sound", "Sleep & Speed", "Tags")
    var editTitle by remember(meta?.path) { mutableStateOf(meta?.title ?: state.currentTitle) }
    var editArtist by remember(meta?.path) { mutableStateOf(meta?.artist ?: state.currentArtist) }
    var editAlbum by remember(meta?.path) { mutableStateOf(meta?.album ?: "") }
    var tagStatus by remember(meta?.path) { mutableStateOf<Pair<Boolean, String>?>(null) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Music Controls", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        CronosSegmentedPill(items = tabs, selectedIndex = tab, onSelect = { tab = it }, labelOf = { it })

        AnimatedContent(
            targetState = tab,
            transitionSpec = { cronosLayoutSwitchTransform() },
            label = "musicToolsTab",
        ) { activeTab ->
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (activeTab) {
                    0 -> {
                        SoundEqualizerPanel(
                            state = state,
                            onEqPresetChange = onEqChange,
                            onCustomEqBandChange = onCustomEqBandChange,
                            onLoudnessBoostChange = onLoudnessBoostChange,
                        )
                        if (meta != null && meta.bitrateKbps > 0) {
                            Text("Audio Quality: ${meta.bitrateKbps} kbps", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        }
                    }

                    1 -> {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Sleep Timer", style = MaterialTheme.typography.labelLarge, color = TextPrimary)
                            ValueBadge(
                                when {
                                    state.sleepTimer == SleepTimerOption.END_OF_TRACK -> "End of song"
                                    state.sleepRemainingMs > 0L -> formatCompactMs(state.sleepRemainingMs)
                                    else -> "Off"
                                },
                            )
                        }
                        ScrollableChipRow(
                            items = SleepTimerOption.entries,
                            selectedItem = state.sleepTimer,
                            labelOf = { it.label },
                            onSelect = onSleepTimerChange,
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Playback Speed", style = MaterialTheme.typography.labelLarge, color = TextPrimary)
                            ValueBadge("${String.format(Locale.US, "%.2g", state.playbackSpeed)}×")
                        }
                        CronosElasticSlider(
                            value = state.playbackSpeed,
                            onValueChange = { onSpeedChange((it * 20f).toInt() / 20f) },
                            valueRange = 0.5f..2.0f,
                        )
                    }

                    else -> {
                        val isMp3 = state.currentPath.endsWith(".mp3", ignoreCase = true)
                        if (!isMp3) {
                            Text(
                                "Safe tag editing is available for MP3 files to protect lossless audio integrity.",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary,
                            )
                        } else {
                            OutlinedTextField(value = editTitle, onValueChange = { editTitle = it }, label = { Text("Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(value = editArtist, onValueChange = { editArtist = it }, label = { Text("Artist") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(value = editAlbum, onValueChange = { editAlbum = it }, label = { Text("Album") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            PrimaryButton(
                                text = "Save MP3 Tags Safely",
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    val err = onSaveTags(editTitle, editArtist, editAlbum)
                                    tagStatus = if (err == null) (true to "Tags saved safely.") else (false to err)
                                },
                            )
                            tagStatus?.let { (ok, msg) ->
                                Text(msg, style = MaterialTheme.typography.bodySmall, color = if (ok) Success else Danger)
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun SheetSelectableRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) CronosCyan.copy(alpha = if (IsLightTheme) 0.16f else 0.22f) else glassTrackColor(0.06f))
            .border(0.7.dp, if (selected) CronosCyan.copy(alpha = 0.50f) else glassHairlineColor(0.10f), RoundedCornerShape(12.dp))
            .bounceClick(pressedScale = 0.985f, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = TextPrimary,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (selected) {
            Icon(Icons.Rounded.Check, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(18.dp))
        }
    }
}

private fun formatCompactMs(ms: Long): String {
    val sec = (ms / 1000L).coerceAtLeast(0L)
    val m = sec / 60L
    val s = sec % 60L
    return String.format(Locale.US, "%02d:%02d", m, s)
}
