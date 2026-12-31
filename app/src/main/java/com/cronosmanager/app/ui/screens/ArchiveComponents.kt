package com.cronosmanager.app.ui.screens

import com.cronosmanager.app.ui.components.CronosSquishSwitch
import com.cronosmanager.app.ui.components.cronosExpandExit
import com.cronosmanager.app.ui.components.cronosExpandEnter
import com.cronosmanager.app.ui.components.CronosMotion
import com.cronosmanager.app.ui.components.glassTrackColor
import com.cronosmanager.app.ui.components.glassHairlineColor
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cronosmanager.app.data.EntryData
import com.cronosmanager.app.data.PlanData
import com.cronosmanager.app.ui.components.GlassChip
import com.cronosmanager.app.ui.components.MotionPrefs
import com.cronosmanager.app.ui.components.PlanBar
import com.cronosmanager.app.ui.components.StatusPill
import com.cronosmanager.app.ui.components.bounceClick
import com.cronosmanager.app.ui.components.onAccentColor
import com.cronosmanager.app.ui.theme.CronosBlue
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.Danger
import com.cronosmanager.app.ui.theme.GlassWhite
import com.cronosmanager.app.ui.theme.Success
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary
import com.cronosmanager.app.ui.theme.Warning
import com.cronosmanager.app.util.formatBytes
import com.cronosmanager.app.util.formatCount
import com.cronosmanager.app.util.prettyFormat

@Composable
fun ArchiveSectionLabel(title: String) {
    Text(
        text = title.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = TextSecondary.copy(alpha = 0.85f),
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 1.2.sp,
        modifier = Modifier.padding(top = 14.dp, bottom = 6.dp, start = 4.dp),
    )
}

@Composable
fun ArchiveStatBox(label: String, value: String, modifier: Modifier = Modifier, highlight: Boolean = false) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(GlassWhite.copy(alpha = 0.05f))
            .border(0.8.dp, glassHairlineColor(0.08f), RoundedCornerShape(16.dp))
            .padding(horizontal = 11.dp, vertical = 9.dp),
    ) {
        Text(text = label.uppercase(), style = MaterialTheme.typography.labelSmall, color = TextSecondary, maxLines = 1)
        Spacer(Modifier.height(3.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall,
            color = if (highlight) CronosCyan else TextPrimary,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun ArchiveHeroCard(name: String, format: String, entries: Int, packed: Long, unpacked: Long) {
    val fmtLabel = if (format.isBlank()) "ARCHIVE" else prettyFormat(format)
    Column(modifier = Modifier.fillMaxWidth().liquidGlass(24.dp, glow = CronosCyan).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Brush.linearGradient(listOf(CronosBlue.copy(alpha = 0.32f), CronosCyan.copy(alpha = 0.16f))))
                    .border(0.8.dp, CronosCyan.copy(alpha = 0.30f), RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Archive, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(23.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = name,
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "$fmtLabel · ${formatCount(entries)} ${if (entries == 1) "entry" else "entries"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ArchiveStatBox("Packed", formatBytes(packed), Modifier.weight(1f))
            ArchiveStatBox("Unpacked", formatBytes(unpacked), Modifier.weight(1f), highlight = true)
            ArchiveStatBox("Items", formatCount(entries), Modifier.weight(0.75f))
        }
    }
}

@Composable
fun ArchivePlanCard(
    plan: PlanData?,
    refreshing: Boolean = false,
    inPlaceRefusal: String? = null,
    error: String? = null,
) {
    val glowColor = when {
        error != null -> Danger
        plan == null -> CronosBlue
        plan.fits -> CronosCyan
        else -> Danger
    }
    Column(modifier = Modifier.fillMaxWidth().liquidGlass(24.dp, glow = glowColor).padding(16.dp)) {
        if (plan == null && error != null) {
            Text(
                text = "Could not analyze archive",
                style = MaterialTheme.typography.titleSmall,
                color = Danger,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = error,
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
            )
        } else if (plan == null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    color = CronosCyan,
                    strokeWidth = 2.dp,
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "Analyzing storage & safety plan…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                )
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Space Plan",
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                if (refreshing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        color = CronosCyan,
                        strokeWidth = 2.dp,
                    )
                    Spacer(Modifier.width(8.dp))
                }
                StatusPill(
                    text = if (plan.fits) "Fits" else "Low space",
                    color = if (plan.fits) Success else Danger,
                )
            }

            Spacer(Modifier.height(12.dp))
            PlanBar(
                free = plan.free,
                needed = plan.needed,
                keepFree = plan.keepFree,
                fits = plan.fits,
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PlanLegendDot(
                    color = if (plan.fits) CronosCyan else Danger,
                    label = "Peak ${formatBytes(plan.needed)}",
                )
                PlanLegendDot(
                    color = Warning,
                    label = "Reserve ${formatBytes(plan.keepFree)}",
                )
                PlanLegendDot(
                    color = TextPrimary.copy(alpha = 0.72f),
                    label = "Free ${formatBytes(plan.free)}",
                )
            }

            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PlanHighlightTile(
                    label = "Peak needed",
                    value = formatBytes(plan.needed),
                    caption = "Total: ${formatBytes(plan.required)}",
                    valueColor = TextPrimary,
                    modifier = Modifier.weight(1f),
                )
                if (plan.fits) {
                    PlanHighlightTile(
                        label = "Free after",
                        value = formatBytes(plan.freeAfter),
                        caption = "Free now: ${formatBytes(plan.free)}",
                        valueColor = Success,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    PlanHighlightTile(
                        label = "Short by",
                        value = formatBytes((plan.required - plan.free).coerceAtLeast(0L)),
                        caption = "Free now: ${formatBytes(plan.free)}",
                        valueColor = Danger,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            val note = when {
                inPlaceRefusal != null && !plan.keepArchive ->
                    "$inPlaceRefusal Enable \"Keep archive\" below to extract."
                plan.archiveKeptWhole ->
                    "Compressed tar streams stay whole until finished, so standard extraction space is needed."
                !plan.reclaims ->
                    "Destination is on another volume, so standard extraction space is needed."
                plan.solidBlockBound ->
                    "A solid block is larger than free space; space is freed once that block finishes."
                else -> null
            }
            if (note != null) {
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Warning.copy(alpha = 0.09f))
                        .border(0.8.dp, Warning.copy(alpha = 0.22f), RoundedCornerShape(12.dp))
                        .padding(10.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Icon(Icons.Rounded.Info, contentDescription = null, tint = Warning, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(text = note, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                }
            }
        }
    }
}

@Composable
private fun PlanLegendDot(
    color: Color,
    label: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
            fontSize = 9.5.sp,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PlanHighlightTile(
    label: String,
    value: String,
    caption: String,
    valueColor: Color,
    modifier: Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(GlassWhite.copy(alpha = 0.05f))
            .border(0.8.dp, glassHairlineColor(0.08f), RoundedCornerShape(16.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(
            text = label.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
            fontSize = 10.sp,
            maxLines = 1,
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            color = valueColor,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = caption,
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary.copy(alpha = 0.8f),
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun ArchiveSegmentedBar(
    options: List<Pair<String, String>>,
    selectedKey: String,
    enabled: Boolean,
    onSelect: (String) -> Unit,
) {
    if (options.isEmpty()) return
    val fgSelected = onAccentColor()
    val selectedIdx = options.indexOfFirst { it.first == selectedKey }.coerceAtLeast(0)
    val animatedIdx by animateFloatAsState(
        targetValue = selectedIdx.toFloat(),
        animationSpec = if (MotionPrefs.enabled) spring(dampingRatio = 0.76f, stiffness = 440f) else tween(0),
        label = "segSlide",
    )

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(GlassWhite.copy(alpha = 0.06f))
            .border(0.8.dp, glassHairlineColor(0.09f), RoundedCornerShape(14.dp))
            .padding(3.dp),
    ) {
        val slotWidth = maxWidth / options.size
        val slotPx = with(LocalDensity.current) { slotWidth.toPx() }
        val pillBrush = remember(CronosBlue, CronosCyan) { Brush.horizontalGradient(listOf(CronosBlue, CronosCyan)) }

        Box(
            modifier = Modifier
                .width(slotWidth)
                .height(36.dp)
                .graphicsLayer { translationX = animatedIdx * slotPx }
                .padding(horizontal = 1.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(pillBrush),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            options.forEach { (key, label) ->
                val selected = key == selectedKey
                val labelColor by animateColorAsState(
                    targetValue = if (selected) fgSelected else TextSecondary,
                    animationSpec = tween(160),
                    label = "segLabel",
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(36.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .bounceClick(enabled = enabled, pressedScale = 0.95f) { onSelect(key) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        color = labelColor,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private val ZIP_NAME_ENCODINGS = listOf(
    "auto" to "Auto",
    "utf-8" to "UTF-8",
    "cp932" to "Shift-JIS",
    "gbk" to "GBK",
    "big5" to "Big5",
    "euc-kr" to "EUC-KR",
    "cp866" to "CP866",
    "cp1251" to "CP1251",
)

@Composable
fun ArchiveUnifiedSettingsCard(
    output: String,
    keepArchive: Boolean,
    keepFreeBytes: Long,
    replaceMode: String,
    enabled: Boolean,
    canChangeOptions: Boolean,
    onChangeFolder: () -> Unit,
    onKeepArchive: (Boolean) -> Unit,
    onKeepFree: (Long) -> Unit,
    onReplaceMode: (String) -> Unit,
    skipDamaged: Boolean = false,
    onSkipDamaged: (Boolean) -> Unit = {},
    showNameEncoding: Boolean = false,
    nameEncoding: String? = null,
    onNameEncoding: (String?) -> Unit = {},
) {
    val dupOptions = listOf(
        "none" to "Ask",
        "replace" to "Replace",
        "skip" to "Skip",
        "both" to "Both",
    )

    Column(modifier = Modifier.fillMaxWidth().liquidGlass(24.dp).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(CronosCyan.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.FolderOpen, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(19.dp))
            }
            Spacer(Modifier.width(11.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(text = "Extract into", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                Text(
                    text = output.ifBlank { "Next to archive" },
                    style = MaterialTheme.typography.bodySmall,
                    color = TextPrimary,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (enabled) {
                Spacer(Modifier.width(8.dp))
                GlassChip(text = "Change", onClick = onChangeFolder)
            }
        }

        Spacer(Modifier.height(12.dp))
        Box(Modifier.fillMaxWidth().height(0.6.dp).background(glassHairlineColor(0.08f)))
        Spacer(Modifier.height(12.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = "Keep archive", style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.SemiBold)
                Text(
                    text = if (keepArchive) "Keeps the original file untouched." else "Frees storage while extracting.",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                )
            }
            Spacer(Modifier.width(10.dp))
            CronosSquishSwitch(checked = keepArchive, enabled = canChangeOptions, onCheckedChange = onKeepArchive)
        }

        Spacer(Modifier.height(12.dp))
        Box(Modifier.fillMaxWidth().height(0.6.dp).background(glassHairlineColor(0.08f)))
        Spacer(Modifier.height(12.dp))

        Text(text = "If files already exist", style = MaterialTheme.typography.labelSmall, color = TextSecondary, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(7.dp))
        ArchiveSegmentedBar(
            options = dupOptions,
            selectedKey = replaceMode,
            enabled = enabled,
            onSelect = onReplaceMode,
        )

        Spacer(Modifier.height(10.dp))
        Box(Modifier.fillMaxWidth().height(0.6.dp).background(glassHairlineColor(0.08f)))
        Spacer(Modifier.height(6.dp))

        var showMoreOptions by remember { mutableStateOf(false) }
        val activeEnc = nameEncoding?.lowercase() ?: "auto"
        val moreSummary = buildList {
            if (skipDamaged) add("Skip damaged")
            if (showNameEncoding && activeEnc != "auto") {
                ZIP_NAME_ENCODINGS.firstOrNull { it.first == activeEnc }?.let { add(it.second) }
            }
        }.joinToString(" · ")

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .bounceClick(pressedScale = 0.98f) { showMoreOptions = !showMoreOptions }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "More options",
                    style = MaterialTheme.typography.labelMedium,
                    color = TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                )
                if (moreSummary.isNotEmpty()) {
                    Text(text = moreSummary, style = MaterialTheme.typography.labelSmall, color = CronosCyan)
                }
            }
            val moreChevDeg by animateFloatAsState(
                targetValue = if (showMoreOptions) 180f else 0f,
                animationSpec = if (MotionPrefs.enabled) CronosMotion.iosMicroSpring() else tween(0),
                label = "archiveMoreChevron",
            )
            Icon(
                imageVector = Icons.Rounded.ExpandMore,
                contentDescription = null,
                tint = TextSecondary,
                modifier = Modifier.size(20.dp).graphicsLayer { rotationZ = moreChevDeg },
            )
        }

        AnimatedVisibility(
            visible = showMoreOptions,
            enter = cronosExpandEnter(),
            exit = cronosExpandExit(),
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(text = "Skip damaged files", style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = if (skipDamaged) "Keeps partial data instead of stopping." else "Stops safely if any file is corrupted.",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (skipDamaged) Warning else TextSecondary,
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    CronosSquishSwitch(checked = skipDamaged, enabled = enabled, onCheckedChange = onSkipDamaged)
                }

                if (showNameEncoding) {
                    Spacer(Modifier.height(10.dp))
                    Text(text = "Filename language", style = MaterialTheme.typography.labelSmall, color = TextSecondary, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(7.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ZIP_NAME_ENCODINGS.forEach { (id, label) ->
                            val picked = activeEnc == id
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (picked) CronosCyan.copy(alpha = 0.22f) else GlassWhite.copy(alpha = 0.05f))
                                    .border(
                                        0.8.dp,
                                        if (picked) CronosCyan.copy(alpha = 0.55f) else GlassWhite.copy(alpha = 0.09f),
                                        RoundedCornerShape(10.dp),
                                    )
                                    .bounceClick(enabled = canChangeOptions, pressedScale = 0.94f) {
                                        onNameEncoding(if (id == "auto") null else id)
                                    }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (picked) CronosCyan else TextSecondary,
                                    fontWeight = if (picked) FontWeight.Bold else FontWeight.Medium,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ArchiveEntryLine(entry: EntryData) {
    val isDir = entry.kind == "dir"
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(GlassWhite.copy(alpha = 0.04f))
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = if (isDir) Icons.Rounded.Folder else Icons.Rounded.Description,
            contentDescription = null,
            tint = if (isDir) CronosCyan else Color(0xFF9CC7FF),
            modifier = Modifier.size(19.dp),
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.path.substringAfterLast('/').ifEmpty { entry.path },
                style = MaterialTheme.typography.bodyMedium,
                color = TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val parent = entry.path.substringBeforeLast('/', "")
            if (parent.isNotEmpty()) {
                Text(
                    text = parent,
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = if (isDir) "Folder" else formatBytes(entry.size),
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
        )
    }
}

@Composable
fun ArchiveProgressCard(
    status: String,
    fraction: Float,
    done: Long,
    total: Long,
    speed: Double,
    latest: String?,
    count: Int,
) {
    val safeFraction = fraction.coerceIn(0f, 1f)
    val animatedFraction by animateFloatAsState(
        targetValue = safeFraction,
        animationSpec = if (MotionPrefs.enabled) tween(200) else tween(0),
        label = "extractProgress",
    )
    Column(modifier = Modifier.fillMaxWidth().liquidGlass(24.dp, glow = CronosCyan).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = status,
                style = MaterialTheme.typography.titleSmall,
                color = TextPrimary,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "${(safeFraction * 100).toInt()}%",
                style = MaterialTheme.typography.labelLarge,
                color = CronosCyan,
                fontWeight = FontWeight.Bold,
            )
        }
        Spacer(Modifier.height(10.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(50))
                .background(glassTrackColor(0.08f)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(animatedFraction)
                    .height(8.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Brush.horizontalGradient(listOf(CronosBlue, CronosCyan))),
            ) {}
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = "${formatBytes(done)} of ${formatBytes(total)} · ${formatBytes(speed.toLong())}/s",
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
        )
        if (latest != null) {
            Spacer(Modifier.height(5.dp))
            Text(
                text = "Latest: $latest",
                style = MaterialTheme.typography.labelMedium,
                color = Success,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = "$count extracted so far",
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
        )
    }
}
