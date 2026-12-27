package com.cronosmanager.app.ui.screens

import com.cronosmanager.app.ui.components.glassHairlineColor
import com.cronosmanager.app.ui.components.glassTrackColor
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cronosmanager.app.BuildConfig
import com.cronosmanager.app.data.AppUpdateInfo
import com.cronosmanager.app.data.AppUpdater
import com.cronosmanager.app.data.UpdateDownloadProgress
import com.cronosmanager.app.ui.components.CronosBottomSheet
import com.cronosmanager.app.ui.components.PrimaryButton
import com.cronosmanager.app.ui.components.SecondaryButton
import com.cronosmanager.app.ui.components.StatusPill
import com.cronosmanager.app.ui.components.bounceClick
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.Danger
import com.cronosmanager.app.ui.theme.GlassWhite
import com.cronosmanager.app.ui.theme.Success
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary
import com.cronosmanager.app.util.formatBytes
import kotlinx.coroutines.launch
import java.io.File

@Composable
fun AppUpdateDialog(
    info: AppUpdateInfo,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()

    var downloading by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<UpdateDownloadProgress?>(null) }
    var downloadedApk by remember(info.versionName) {
        mutableStateOf<File?>(AppUpdater.existingUpdateApk(context, info.versionName))
    }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    CronosBottomSheet(
        onDismissRequest = { if (!downloading) onDismiss() },
        glow = CronosCyan,
    ) {
        // Header with GitHub manual fallback icon button
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(CronosCyan.copy(alpha = 0.14f))
                    .border(1.dp, CronosCyan.copy(alpha = 0.35f), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.SystemUpdate,
                    contentDescription = null,
                    tint = CronosCyan,
                    modifier = Modifier.size(22.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Update Available",
                    style = MaterialTheme.typography.titleLarge,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "v${BuildConfig.VERSION_NAME} → v${info.versionName}",
                    style = MaterialTheme.typography.labelMedium,
                    color = CronosCyan,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            // GitHub manual download button
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(GlassWhite.copy(alpha = 0.08f))
                    .border(0.8.dp, glassHairlineColor(0.14f), RoundedCornerShape(12.dp))
                    .bounceClick(pressedScale = 0.94f) {
                        runCatching { uriHandler.openUri(info.releaseUrl) }
                    }
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Code,
                    contentDescription = "Open on GitHub",
                    tint = TextPrimary,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = "GitHub",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        // Release summary box
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlass(18.dp, glow = CronosCyan)
                .padding(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = info.releaseName,
                    style = MaterialTheme.typography.titleSmall,
                    color = TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (info.apkSize > 0L) {
                    Spacer(Modifier.width(8.dp))
                    StatusPill(text = formatBytes(info.apkSize), color = Success)
                }
            }
            Spacer(Modifier.height(8.dp))
            val cleanNotes = remember(info.releaseNotes) {
                AppUpdater.formatReleaseNotes(info.releaseNotes)
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 60.dp, max = 220.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                cleanNotes.lines().forEach { line ->
                    when {
                        line.isBlank() -> Spacer(Modifier.height(4.dp))
                        line.startsWith("• ") -> {
                            val body = line.removePrefix("• ")
                            val colonIdx = body.indexOf(':')
                            val styled = buildAnnotatedString {
                                withStyle(SpanStyle(color = CronosCyan, fontWeight = FontWeight.Bold)) {
                                    append("• ")
                                }
                                if (colonIdx in 1..40) {
                                    withStyle(SpanStyle(color = TextPrimary, fontWeight = FontWeight.SemiBold)) {
                                        append(body.substring(0, colonIdx + 1))
                                    }
                                    append(body.substring(colonIdx + 1))
                                } else {
                                    append(body)
                                }
                            }
                            Text(
                                text = styled,
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary,
                            )
                        }
                        else -> Text(
                            text = line,
                            style = MaterialTheme.typography.labelMedium,
                            color = TextPrimary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }

        if (downloading) {
            Spacer(Modifier.height(10.dp))
            val p = progress
            val total = p?.total ?: info.apkSize
            val done = p?.done ?: 0L
            val determinate = total > 0L
            val frac = if (determinate) (done.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlass(16.dp, glow = CronosCyan)
                    .padding(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val speedBps = p?.speedBps ?: 0L
                    Text(
                        text = if (speedBps > 0L) {
                            "Downloading · ${formatBytes(speedBps)}/s"
                        } else {
                            "Downloading update…"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = if (determinate) "${(frac * 100f).toInt()}%" else "…",
                        style = MaterialTheme.typography.labelMedium,
                        color = CronosCyan,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Spacer(Modifier.height(6.dp))
                if (determinate) {
                    LinearProgressIndicator(
                        progress = { frac },
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(4.dp)),
                        color = CronosCyan,
                        trackColor = glassTrackColor(0.10f),
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(4.dp)),
                        color = CronosCyan,
                        trackColor = glassTrackColor(0.10f),
                    )
                }
                Spacer(Modifier.height(5.dp))
                Text(
                    text = if (total > 0L) "${formatBytes(done)} / ${formatBytes(total)}" else formatBytes(done),
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                )
            }
        }

        errorMsg?.let { err ->
            Spacer(Modifier.height(8.dp))
            Text(
                text = "$err Tap GitHub above to download manually.",
                style = MaterialTheme.typography.bodySmall,
                color = Danger,
            )
        }

        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton(
                text = if (downloading) "Cancel" else "Later",
                modifier = Modifier.weight(0.38f),
                onClick = {
                    if (downloading) {
                        AppUpdater.cancelDownload()
                    } else {
                        onDismiss()
                    }
                },
            )
            PrimaryButton(
                text = when {
                    downloading -> "Downloading…"
                    downloadedApk != null -> "Install now"
                    errorMsg != null -> "Retry"
                    else -> "Update now"
                },
                modifier = Modifier.weight(0.62f),
                enabled = !downloading,
                onClick = {
                    errorMsg = null
                    val ready = downloadedApk
                    if (ready != null && ready.isFile) {
                        AppUpdater.launchApkInstaller(context, ready).onFailure {
                            errorMsg = it.message ?: "Could not open Android installer."
                        }
                    } else {
                        downloading = true
                        progress = UpdateDownloadProgress(total = info.apkSize)
                        scope.launch {
                            val res = AppUpdater.downloadUpdateApk(
                                context = context,
                                info = info,
                                onProgress = { p ->
                                    scope.launch { progress = p }
                                },
                            )
                            downloading = false
                            progress = null
                            res.fold(
                                onSuccess = { apk ->
                                    downloadedApk = apk
                                    AppUpdater.launchApkInstaller(context, apk).onFailure {
                                        errorMsg = it.message ?: "Could not open Android installer."
                                    }
                                },
                                onFailure = { err ->
                                    errorMsg = err.message ?: "Download failed."
                                },
                            )
                        }
                    }
                },
            )
        }
    }
}
