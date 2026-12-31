package com.cronosmanager.app.ui.viewer

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cronosmanager.app.media.LoadedSubtitle
import com.cronosmanager.app.media.SubtitleEngine
import com.cronosmanager.app.media.SubtitleFpsSync
import com.cronosmanager.app.media.VideoFileReport
import com.cronosmanager.app.ui.components.CronosElasticSlider
import com.cronosmanager.app.ui.components.CronosSegmentedPill
import com.cronosmanager.app.ui.components.CronosSquishSwitch
import com.cronosmanager.app.ui.components.PrimaryButton
import com.cronosmanager.app.ui.components.SecondaryButton
import com.cronosmanager.app.ui.components.bounceClick
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.GlassWhite
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary

data class SubtitleStyleState(
    val enabled: Boolean = true,
    val fontSizeSp: Float = 20f,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val textColor: Color = Color.White,
    val bgAlpha: Float = 0.55f,
    val bottomPaddingPercent: Float = 0.09f,
    val offsetMs: Long = 0L,
    val fpsSync: SubtitleFpsSync = SubtitleFpsSync.NONE,
    val encodingCode: String = "auto",
)

val SUBTITLE_COLOR_PRESETS = listOf(
    Color.White,
    Color(0xFFFFE57F),
    Color(0xFF80DEEA),
    Color(0xFFA5D6A7),
)

/**
 * Lightweight SharedPreferences persistence for subtitle appearance and default encoding.
 * Per-video timing (offsetMs / fpsSync) intentionally stays session-scoped so one movie's
 * delay never skews another video.
 */
object SubtitlePrefsStore {
    private const val PREF_NAME = "cronos_subtitle_prefs"
    private const val KEY_ENABLED = "sub_enabled"
    private const val KEY_FONT_SIZE = "sub_font_size"
    private const val KEY_BOLD = "sub_bold"
    private const val KEY_ITALIC = "sub_italic"
    private const val KEY_COLOR = "sub_color_argb"
    private const val KEY_BG_ALPHA = "sub_bg_alpha"
    private const val KEY_BOTTOM_PAD = "sub_bottom_pad"
    private const val KEY_ENCODING = "sub_encoding"

    fun load(context: Context): SubtitleStyleState {
        val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        return SubtitleStyleState(
            enabled = sp.getBoolean(KEY_ENABLED, true),
            fontSizeSp = sp.getFloat(KEY_FONT_SIZE, 20f).coerceIn(14f, 36f),
            bold = sp.getBoolean(KEY_BOLD, false),
            italic = sp.getBoolean(KEY_ITALIC, false),
            textColor = Color(sp.getInt(KEY_COLOR, Color.White.toArgb())),
            bgAlpha = sp.getFloat(KEY_BG_ALPHA, 0.55f).coerceIn(0f, 0.85f),
            bottomPaddingPercent = sp.getFloat(KEY_BOTTOM_PAD, 0.09f).coerceIn(0.04f, 0.40f),
            encodingCode = sp.getString(KEY_ENCODING, "auto") ?: "auto",
        )
    }

    fun save(context: Context, state: SubtitleStyleState) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ENABLED, state.enabled)
            .putFloat(KEY_FONT_SIZE, state.fontSizeSp)
            .putBoolean(KEY_BOLD, state.bold)
            .putBoolean(KEY_ITALIC, state.italic)
            .putInt(KEY_COLOR, state.textColor.toArgb())
            .putFloat(KEY_BG_ALPHA, state.bgAlpha)
            .putFloat(KEY_BOTTOM_PAD, state.bottomPaddingPercent)
            .putString(KEY_ENCODING, state.encodingCode)
            .apply()
    }
}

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
        Text(
            text = text,
            color = style.textColor,
            fontSize = style.fontSizeSp.sp,
            lineHeight = (style.fontSizeSp * 1.28f).sp,
            fontWeight = if (style.bold) FontWeight.Bold else FontWeight.Medium,
            fontStyle = if (style.italic) FontStyle.Italic else FontStyle.Normal,
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodyLarge.copy(
                shadow = Shadow(
                    color = Color.Black.copy(alpha = 0.9f),
                    offset = Offset(1.5f, 1.5f),
                    blurRadius = 4f,
                ),
            ),
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(Color.Black.copy(alpha = style.bgAlpha.coerceIn(0f, 0.85f)))
                .padding(horizontal = 12.dp, vertical = 5.dp),
        )
    }
}

@Composable
fun SubtitleControlSheetContent(
    loaded: LoadedSubtitle?,
    style: SubtitleStyleState,
    onStyleChange: (SubtitleStyleState) -> Unit,
    onPickExternalSubtitle: () -> Unit,
    onClearSubtitle: () -> Unit,
    onSnapSyncNow: () -> Unit,
    onEncodingChange: (String) -> Unit,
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
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Subtitles", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                Text(
                    text = loaded?.let { "${it.displayName} (${it.cues.size} cues · ${it.detectedCharset})" }
                        ?: "No subtitle loaded",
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

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PrimaryButton(
                text = "Add External (.srt/.ass/.vtt)",
                modifier = Modifier.weight(1f),
                onClick = onPickExternalSubtitle,
            )
            if (loaded != null) {
                SecondaryButton(text = "Clear", onClick = onClearSubtitle)
            }
        }

        Text(
            "Sync Offset: ${if (style.offsetMs >= 0) "+${style.offsetMs}" else "${style.offsetMs}"} ms",
            style = MaterialTheme.typography.labelLarge,
            color = TextPrimary,
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(-500L to "-0.5s", -100L to "-0.1s", 100L to "+0.1s", 500L to "+0.5s").forEach { (delta, lbl) ->
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(GlassWhite.copy(alpha = 0.08f))
                        .bounceClick { onStyleChange(style.copy(offsetMs = (style.offsetMs + delta).coerceIn(-60_000L, 60_000L))) }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(lbl, style = MaterialTheme.typography.labelMedium, color = TextPrimary)
                }
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton(
                text = "Smart Sync Here",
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

        Text("FPS Drift Sync", style = MaterialTheme.typography.labelLarge, color = TextPrimary)
        val fpsEntries = SubtitleFpsSync.entries
        CronosSegmentedPill(
            items = fpsEntries,
            selectedIndex = fpsEntries.indexOf(style.fpsSync).coerceAtLeast(0),
            onSelect = { onStyleChange(style.copy(fpsSync = fpsEntries[it])) },
            labelOf = { it.label },
        )

        Text("Size: ${style.fontSizeSp.toInt()} sp", style = MaterialTheme.typography.labelLarge, color = TextPrimary)
        CronosElasticSlider(
            value = style.fontSizeSp,
            onValueChange = { onStyleChange(style.copy(fontSizeSp = it)) },
            valueRange = 14f..36f,
        )

        Text("Vertical Position: ${(style.bottomPaddingPercent * 100).toInt()}%", style = MaterialTheme.typography.labelLarge, color = TextPrimary)
        CronosElasticSlider(
            value = style.bottomPaddingPercent,
            onValueChange = { onStyleChange(style.copy(bottomPaddingPercent = it)) },
            valueRange = 0.04f..0.40f,
        )

        Text("Background Scrim: ${(style.bgAlpha * 100).toInt()}%", style = MaterialTheme.typography.labelLarge, color = TextPrimary)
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
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Color", style = MaterialTheme.typography.labelLarge, color = TextPrimary)
            SUBTITLE_COLOR_PRESETS.forEach { swatch ->
                val selected = style.textColor == swatch
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(swatch)
                        .border(if (selected) 2.dp else 1.dp, if (selected) CronosCyan else Color.White.copy(alpha = 0.35f), CircleShape)
                        .bounceClick { onStyleChange(style.copy(textColor = swatch)) },
                )
            }
        }

        Text("Character Encoding", style = MaterialTheme.typography.labelLarge, color = TextPrimary)
        val topEncodings = SubtitleEngine.ENCODINGS.take(4)
        CronosSegmentedPill(
            items = topEncodings,
            selectedIndex = topEncodings.indexOfFirst { it.code == style.encodingCode }.coerceAtLeast(0),
            onSelect = { onEncodingChange(topEncodings[it].code) },
            labelOf = { it.label },
        )
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
fun VideoInfoSheetContent(report: VideoFileReport) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Media & Codec Info", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        Text(
            "${report.fileName} · ${"%.1f".format(report.fileSizeBytes / (1024f * 1024f))} MB",
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
        )
        if (report.tracks.isNotEmpty()) {
            Text("Tracks", style = MaterialTheme.typography.labelLarge, color = CronosCyan)
            report.tracks.forEach { tr ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(GlassWhite.copy(alpha = 0.06f))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("${tr.kind} · ${tr.mime}", style = MaterialTheme.typography.bodySmall, color = TextPrimary, fontWeight = FontWeight.SemiBold)
                    Text(tr.detail, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                }
            }
        }
        Text(
            "HW Decode: ${report.hwDecoders.joinToString(", ").ifEmpty { "Software only" }}",
            style = MaterialTheme.typography.bodySmall,
            color = TextPrimary,
        )
        Text(
            "HW Encode: ${report.hwEncoders.joinToString(", ").ifEmpty { "None" }}",
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
        )
        Spacer(Modifier.height(8.dp))
    }
}
