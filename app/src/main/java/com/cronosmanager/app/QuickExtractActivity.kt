package com.cronosmanager.app

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.cronosmanager.app.ui.components.GlassModalCard
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.CronosManagerTheme
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary
import com.cronosmanager.app.util.UriResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/** Bridges external "Open With" archive intents cleanly into CronosApp's ArchiveViewerScreen. */
object ExternalArchiveBridge {
    private val _pendingArchive = MutableStateFlow<String?>(null)
    val pendingArchive = _pendingArchive.asStateFlow()

    fun push(path: String) {
        _pendingArchive.value = path
    }

    fun consume() {
        _pendingArchive.value = null
    }
}

/** Handles ACTION_VIEW / ACTION_SEND for archives tapped in browsers, download managers, or chat apps. */
class QuickExtractActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )

        val uri = extractUri(intent)
        if (uri == null) {
            finish()
            return
        }

        setContent {
            CronosManagerTheme {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.65f))
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    GlassModalCard(modifier = Modifier.widthIn(max = 330.dp), glow = CronosCyan) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(34.dp),
                                color = CronosCyan,
                                strokeWidth = 3.dp,
                            )
                            Spacer(Modifier.width(16.dp))
                            Column {
                                Text("Opening archive", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                                Text("Preparing file for Cronos Manager…", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                            }
                        }
                    }
                }

                LaunchedEffect(uri) {
                    val resolved = withContext(Dispatchers.IO) {
                        UriResolver.resolveToLocalFile(this@QuickExtractActivity, uri)
                    }
                    if (resolved != null) {
                        ExternalArchiveBridge.push(resolved.absolutePath)
                        startActivity(
                            Intent(this@QuickExtractActivity, MainActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                            },
                        )
                    }
                    finish()
                }
            }
        }
    }

    private fun extractUri(intent: Intent?): Uri? {
        if (intent == null) return null
        intent.data?.let { return it }
        if (intent.action == Intent.ACTION_SEND) {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
        }
        return null
    }
}
