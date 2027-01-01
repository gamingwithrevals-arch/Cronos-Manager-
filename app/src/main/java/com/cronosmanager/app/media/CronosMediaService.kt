package com.cronosmanager.app.media

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import com.cronosmanager.app.ui.viewer.MediaPlayerActivity

/**
 * Foreground media playback service using core Android SDK MediaSession & Notification.MediaStyle.
 * Provides background audio playback, lock-screen metadata/controls, Bluetooth/headset keys,
 * and notification shade actions with zero extra Gradle dependencies.
 */
class CronosMediaService : Service() {

    private var mediaSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        ensureChannel()
        mediaSession = MediaSession(this, "CronosMediaSession").apply {
            setCallback(
                object : MediaSession.Callback() {
                    override fun onPlay() = PlaybackEngine.play()
                    override fun onPause() = PlaybackEngine.pause()
                    override fun onSkipToNext() = PlaybackEngine.skipNext()
                    override fun onSkipToPrevious() = PlaybackEngine.skipPrevious()
                    override fun onSeekTo(pos: Long) {
            PlaybackEngine.seekTo(pos)
        }
                    override fun onStop() {
                        PlaybackEngine.stopAndDismiss()
                        stopSelf()
                    }
                },
            )
            isActive = true
        }
        updateNotificationAndSession()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY_PAUSE -> PlaybackEngine.togglePlayPause()
            ACTION_NEXT -> PlaybackEngine.skipNext()
            ACTION_PREV -> PlaybackEngine.skipPrevious()
            ACTION_STOP -> {
                PlaybackEngine.stopAndDismiss()
                stopSelf()
                return START_NOT_STICKY
            }
        }
        updateNotificationAndSession()
        return START_STICKY
    }

    override fun onDestroy() {
        activeInstance = null
        runCatching {
            mediaSession?.isActive = false
            mediaSession?.release()
        }
        mediaSession = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun updateNotificationAndSession() {
        val st = PlaybackEngine.state.value
        val meta = PlaybackEngine.audioMeta.value
        if (!st.hasActiveAudio) {
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            stopSelf()
            return
        }

        val session = mediaSession ?: return
        val pbState = PlaybackState.Builder()
            .setActions(
                PlaybackState.ACTION_PLAY or
                    PlaybackState.ACTION_PAUSE or
                    PlaybackState.ACTION_PLAY_PAUSE or
                    PlaybackState.ACTION_SKIP_TO_NEXT or
                    PlaybackState.ACTION_SKIP_TO_PREVIOUS or
                    PlaybackState.ACTION_SEEK_TO or
                    PlaybackState.ACTION_STOP,
            )
            .setState(
                if (st.isPlaying) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                PlaybackEngine.positionMs.value,
                st.playbackSpeed,
            )
            .build()
        session.setPlaybackState(pbState)

        val mdBuilder = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, st.currentTitle.ifBlank { "Now Playing" })
            .putString(MediaMetadata.METADATA_KEY_ARTIST, st.currentArtist.ifBlank { "Cronos Music" })
            .putLong(MediaMetadata.METADATA_KEY_DURATION, st.durationMs)
        meta?.artworkBitmap?.let { mdBuilder.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, it) }
        session.setMetadata(mdBuilder.build())

        val openIntent = PendingIntent.getActivity(
            this,
            100,
            Intent(this, MediaPlayerActivity::class.java).apply {
                putExtra(MediaPlayerActivity.EXTRA_PATH, st.currentPath)
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val prevPi = serviceActionPi(ACTION_PREV, 101)
        val playPausePi = serviceActionPi(ACTION_PLAY_PAUSE, 102)
        val nextPi = serviceActionPi(ACTION_NEXT, 103)
        val stopPi = serviceActionPi(ACTION_STOP, 104)

        val playIcon = if (st.isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        val playLabel = if (st.isPlaying) "Pause" else "Play"

        val notif = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(st.currentTitle.ifBlank { "Cronos Music" })
            .setContentText(st.currentArtist.ifBlank { "Playing audio" })
            .setContentIntent(openIntent)
            .setOngoing(st.isPlaying)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setLargeIcon(meta?.artworkBitmap)
            .addAction(Notification.Action.Builder(android.R.drawable.ic_media_previous, "Previous", prevPi).build())
            .addAction(Notification.Action.Builder(playIcon, playLabel, playPausePi).build())
            .addAction(Notification.Action.Builder(android.R.drawable.ic_media_next, "Next", nextPi).build())
            .addAction(Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopPi).build())
            .setStyle(
                Notification.MediaStyle()
                    .setMediaSession(session.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2),
            )
            .build()

        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else {
                startForeground(NOTIF_ID, notif)
            }
        }
    }

    private fun serviceActionPi(action: String, code: Int): PendingIntent {
        val intent = Intent(this, CronosMediaService::class.java).apply { this.action = action }
        return PendingIntent.getService(
            this,
            code,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            val ch = NotificationChannel(CHANNEL_ID, "Media Playback", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Background music playback controls"
                setShowBadge(false)
            }
            nm.createNotificationChannel(ch)
        }
    }

    companion object {
        private const val CHANNEL_ID = "cronos_media_playback"
        private const val NOTIF_ID = 4401
        private const val ACTION_PLAY_PAUSE = "com.cronosmanager.app.media.ACTION_PLAY_PAUSE"
        private const val ACTION_NEXT = "com.cronosmanager.app.media.ACTION_NEXT"
        private const val ACTION_PREV = "com.cronosmanager.app.media.ACTION_PREV"
        private const val ACTION_STOP = "com.cronosmanager.app.media.ACTION_STOP"

        @Volatile
        private var activeInstance: CronosMediaService? = null

        fun syncNow() {
            activeInstance?.updateNotificationAndSession()
        }
    }
}
