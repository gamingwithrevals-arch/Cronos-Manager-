package com.cronosmanager.app.ui.viewer

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.cronosmanager.app.data.AppPrefs
import com.cronosmanager.app.media.PlaybackEngine
import com.cronosmanager.app.ui.components.CronosSmokedActivityHost
import com.cronosmanager.app.ui.components.MotionPrefs
import com.cronosmanager.app.ui.theme.CronosManagerTheme
import com.cronosmanager.app.ui.theme.IsLightTheme
import java.util.Locale

/** Which files the built-in player understands. Preserved for all existing callers. */
object MediaKinds {
    private val videoExt = setOf("mp4", "mkv", "webm", "mov", "m4v", "3gp", "ts", "mts", "m2ts", "avi", "flv", "mpg", "mpeg", "vob")
    private val audioExt = setOf("mp3", "m4a", "aac", "ogg", "opus", "wav", "flac", "amr", "3ga")

    fun isVideo(name: String): Boolean = extension(name) in videoExt
    fun isAudio(name: String): Boolean = extension(name) in audioExt
    fun isMedia(name: String): Boolean = isVideo(name) || isAudio(name)

    fun isSameKind(other: String, name: String): Boolean =
        isMedia(other) && isVideo(other) == isVideo(name)

    private fun extension(name: String): String = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
}

/**
 * Thin lifecycle-safe media host backed by process-scoped [PlaybackEngine].
 * Rotation, live Cronos theme switches, and background audio continue uninterrupted
 * without relying on configChanges shortcuts.
 */
class MediaPlayerActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppPrefs.load(this)
        MotionPrefs.syncFromSystem(this)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )

        val openLibrary = intent.getBooleanExtra(EXTRA_OPEN_LIBRARY, false)
        if (!handleIncomingIntent(intent) && !openLibrary && !PlaybackEngine.state.value.hasActiveMedia) {
            finish()
            return
        }

        setContent {
            CronosManagerTheme {
                val state by PlaybackEngine.state.collectAsState()
                val light = IsLightTheme && !state.isVideo
                LaunchedEffect(light) {
                    val style = if (light) {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    }
                    enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                }

                CronosSmokedActivityHost {
                    if (state.isVideo) {
                        VideoPlayerScreen(state = state, onClose = {
                            PlaybackEngine.pause()
                            PlaybackEngine.persistCurrentPosition()
                            finish()
                        })
                    } else {
                        MusicPlayerScreen(
                            state = state,
                            initialShowLibrary = openLibrary,
                            onClose = { finish() },
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        MotionPrefs.syncFromSystem(this)
    }

    override fun onStop() {
        super.onStop()
        val st = PlaybackEngine.state.value
        if (st.isVideo && !isChangingConfigurations) {
            PlaybackEngine.pause()
            PlaybackEngine.persistCurrentPosition()
        }
    }

    private fun handleIncomingIntent(intent: Intent?): Boolean {
        if (intent == null) return false
        val path = intent.getStringExtra(EXTRA_PATH).orEmpty()
        val playlist: List<String> = intent.getStringArrayListExtra(EXTRA_PLAYLIST)
            ?.filter { it.isNotBlank() }
            ?.takeIf { it.isNotEmpty() }
            ?: listOfNotNull(path.takeIf { it.isNotBlank() })
        if (playlist.isEmpty()) return false
        val startIndex = playlist.indexOf(path).coerceAtLeast(0)
        PlaybackEngine.playPlaylist(this, playlist, startIndex)
        return true
    }

    companion object {
        const val EXTRA_PATH = "com.cronosmanager.app.media.PATH"
        const val EXTRA_PLAYLIST = "com.cronosmanager.app.media.PLAYLIST"
        const val EXTRA_OPEN_LIBRARY = "com.cronosmanager.app.media.OPEN_LIBRARY"
    }
}
