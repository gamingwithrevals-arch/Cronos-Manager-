package com.cronosmanager.app.download

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cronosmanager.app.data.AppPrefs
import com.cronosmanager.app.ui.components.GlassModalCard
import com.cronosmanager.app.ui.components.PrimaryButton
import com.cronosmanager.app.ui.components.SecondaryButton
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.CronosTheme
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary

/**
 * Lightweight external download confirmation dialog for browser ACTION_VIEW / ACTION_SEND handoffs.
 * Treats all incoming intent extras as untrusted; never logs cookies or auth headers.
 */
class DownloadIntentActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppPrefs.load(this)
        DownloadManager.init(this)

        val parsed = parseIncomingIntent(intent)
        if (parsed == null) {
            finish()
            return
        }

        setContent {
            CronosTheme {
                DownloadConfirmOverlay(
                    initialUrl = parsed.url,
                    initialFileName = parsed.suggestedFileName.orEmpty(),
                    mimeType = parsed.mimeType,
                    headers = parsed.headers,
                    onCancel = { finish() },
                    onStart = { fileName, connections, wifiOnly ->
                        DownloadManager.enqueue(
                            DownloadRequestSpec(
                                url = parsed.url,
                                suggestedFileName = fileName.takeIf { it.isNotBlank() },
                                mimeType = parsed.mimeType,
                                maxConnections = connections,
                                wifiOnly = wifiOnly,
                                headers = parsed.headers,
                                startImmediately = true,
                            ),
                        )
                        finish()
                    },
                )
            }
        }
    }

    private fun parseIncomingIntent(intent: Intent?): DownloadRequestSpec? {
        if (intent == null) return null
        val url: String? = when (intent.action) {
            Intent.ACTION_VIEW -> intent.dataString?.takeIf(DownloadFilenameResolver::isValidHttpUrl)
            Intent.ACTION_SEND -> {
                val shared = intent.getStringExtra(Intent.EXTRA_TEXT)
                DownloadFilenameResolver.extractValidUrlFromText(shared)
            }
            else -> null
        }
        if (url == null) return null

        val rawName = intent.getStringExtra("extra_filename")
            ?: intent.getStringExtra("filename")
            ?: intent.getStringExtra("android.intent.extra.TITLE")
        val safeName = rawName?.let(DownloadFilenameResolver::sanitize)?.takeIf { it.isNotBlank() }

        val headers = linkedMapOf<String, String>()
        intent.getStringExtra("User-Agent")?.takeIf { it.isNotBlank() }?.let { headers["User-Agent"] = it }
        intent.getStringExtra("Referer")?.takeIf { it.isNotBlank() }?.let { headers["Referer"] = it }
        intent.getStringExtra("Cookie")?.takeIf { it.isNotBlank() }?.let { headers["Cookie"] = it }

        return DownloadRequestSpec(
            url = url,
            suggestedFileName = safeName ?: DownloadFilenameResolver.resolve(url = url, mimeType = intent.type),
            mimeType = intent.type?.takeIf { it != "text/plain" },
            headers = headers,
        )
    }
}

@Composable
private fun DownloadConfirmOverlay(
    initialUrl: String,
    initialFileName: String,
    mimeType: String?,
    headers: Map<String, String>,
    onCancel: () -> Unit,
    onStart: (fileName: String, connections: Int, wifiOnly: Boolean) -> Unit,
) {
    var fileName by remember { mutableStateOf(initialFileName) }
    var connections by remember { mutableIntStateOf(4) }
    var wifiOnly by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.52f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onCancel)
            .padding(20.dp),
        contentAlignment = Alignment.Center,
    ) {
        GlassModalCard(
            modifier = Modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = {}),
            glow = CronosCyan,
            useHaze = false,
        ) {
            Text(
                text = "Download with Cronos",
                style = MaterialTheme.typography.titleMedium,
                color = TextPrimary,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = initialUrl.substringBefore('?'),
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = fileName,
                onValueChange = { fileName = it },
                label = { Text("File name") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Connections: $connections", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(1, 4, 8).forEach { count ->
                        val selected = connections == count
                        SecondaryButton(
                            text = "${count}x",
                            onClick = { connections = count },
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Wi-Fi only", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                Switch(checked = wifiOnly, onCheckedChange = { wifiOnly = it })
            }
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SecondaryButton(text = "Cancel", modifier = Modifier.weight(1f), onClick = onCancel)
                PrimaryButton(
                    text = "Download",
                    modifier = Modifier.weight(1f),
                    onClick = { onStart(fileName, connections, wifiOnly) },
                )
            }
        }
    }
}
