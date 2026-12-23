package com.cronosmanager.app.ui.viewer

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

/** Opens one file in Cronos Manager's own viewer: a photo viewer or a text editor. */
class ViewerActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppPrefs.load(this)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        val path = intent.getStringExtra(EXTRA_PATH).orEmpty()
        setContent {
            CronosManagerTheme {
                ViewerRoot(path = path, onClose = { finish() })
            }
        }
    }

    companion object {
        const val EXTRA_PATH = "com.cronosmanager.app.viewer.PATH"
    }
}

@Composable
private fun ViewerRoot(path: String, onClose: () -> Unit) {
    CronosSmokedActivityHost {
        when {
            AppPrefs.themeMode == ThemeMode.PureMaterial -> Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
            AppPrefs.amoled && !AppPrefs.lightMode -> Box(Modifier.fillMaxSize().background(Color.Black))
            else -> LiquidBackground(animate = false)
        }
        if (ViewerTypes.isImage(path)) {
            PhotoViewerScreen(path = path, onClose = onClose)
        } else {
            TextEditorScreen(path = path, onClose = onClose)
        }
    }
}
