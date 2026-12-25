package com.cronosmanager.app.ui.viewer

import java.io.File
import com.cronosmanager.app.ui.screens.FileTextEditor
import com.cronosmanager.app.data.FileItem
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.remember
import android.widget.Toast
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.cronosmanager.app.data.AppPrefs
import com.cronosmanager.app.data.ThemeMode
import com.cronosmanager.app.ui.background.LiquidBackground
import com.cronosmanager.app.ui.components.CronosSmokedActivityHost
import com.cronosmanager.app.ui.theme.CronosManagerTheme

/** Opens one file in Cronos Manager's own viewer: photo, SVG vector, font preview, or text editor. */
class ViewerActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppPrefs.load(this)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        val path = intent.getStringExtra(EXTRA_PATH).orEmpty()
        if (path.isBlank()) {
            finish()
            return
        }
        val forceMode = intent.getStringExtra(EXTRA_FORCE_MODE)
        setContent {
            CronosManagerTheme {
                ViewerRoot(path = path, forceMode = forceMode, onClose = { finish() })
            }
        }
    }

    companion object {
        const val EXTRA_PATH = "com.cronosmanager.app.viewer.PATH"
        const val EXTRA_FORCE_MODE = "com.cronosmanager.app.viewer.FORCE_MODE"
        const val MODE_IMAGE = "image"
        const val MODE_SVG = "svg"
        const val MODE_FONT = "font"
        const val MODE_TEXT = "text"
    }
}

@Composable
private fun ViewerRoot(path: String, forceMode: String?, onClose: () -> Unit) {
    val ext = path.substringAfterLast('.', "").lowercase()
    CronosSmokedActivityHost {
        when {
            AppPrefs.themeMode == ThemeMode.PureMaterial -> Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
            AppPrefs.amoled && !AppPrefs.lightMode -> Box(Modifier.fillMaxSize().background(Color.Black))
            else -> LiquidBackground(animate = false)
        }
        when {
            forceMode == ViewerActivity.MODE_SVG || (forceMode == null && (ext == "svg" || ext == "svgz")) ->
                SvgViewerScreen(path = path, onClose = onClose)
            forceMode == ViewerActivity.MODE_FONT || (forceMode == null && ext in setOf("ttf", "otf", "ttc", "woff", "woff2")) ->
                FontViewerScreen(path = path, onClose = onClose)
            forceMode == ViewerActivity.MODE_IMAGE || (forceMode == null && ViewerTypes.isImage(path)) ->
                PhotoViewerScreen(path = path, onClose = onClose)
            else -> {
                val context = LocalContext.current
                val item = remember(path) {
                    val f = File(path)
                    FileItem(
                        name = f.name.ifBlank { path },
                        path = path,
                        directory = false,
                        size = 0L,
                        modified = 0L,
                        archive = false,
                    )
                }
                FileTextEditor(
                    item = item,
                    onSaved = {
                        Toast.makeText(context, "Saved ${item.name}", Toast.LENGTH_SHORT).show()
                    },
                    onError = { err ->
                        Toast.makeText(context, err, Toast.LENGTH_LONG).show()
                    },
                    onDismiss = onClose,
                )
            }
        }
    }
}
