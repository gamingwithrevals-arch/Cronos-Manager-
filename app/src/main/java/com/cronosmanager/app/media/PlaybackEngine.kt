package com.cronosmanager.app.media

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class EmbeddedTrackOption(
    val groupIndex: Int,
    val trackIndex: Int,
    val trackType: Int,
    val label: String,
    val selected: Boolean,
)

enum class SleepTimerOption(val label: String, val minutes: Int) {
    OFF("Off", 0),
    MIN_15("15 min", 15),
    MIN_30("30 min", 30),
    MIN_60("60 min", 60),
    END_OF_TRACK("End of track", -1),
}

data class PlaybackUiState(
    val playlist: List<String> = emptyList(),
    val currentIndex: Int = 0,
    val currentPath: String = "",
    val currentTitle: String = "",
    val currentArtist: String = "",
    val isVideo: Boolean = false,
    val isPlaying: Boolean = false,
    val durationMs: Long = 0L,
    val playbackSpeed: Float = 1f,
    val videoAspect: Float = 16f / 9f,
    val videoFps: Float = 30f,
    val decoderMode: VideoDecoderMode = VideoDecoderMode.AUTO,
    val eqPreset: AudioEqPreset = AudioEqPreset.FLAT,
    val audioDelayMs: Long = 0L,
    val shuffleEnabled: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val pointAMs: Long? = null,
    val pointBMs: Long? = null,
    val sleepTimer: SleepTimerOption = SleepTimerOption.OFF,
    val sleepRemainingMs: Long = 0L,
    val audioTracks: List<EmbeddedTrackOption> = emptyList(),
    val subtitleTracks: List<EmbeddedTrackOption> = emptyList(),
    val embeddedSubtitlesDisabled: Boolean = false,
    val error: String? = null,
    val resumeBanner: String? = null,
) {
    val hasActiveAudio: Boolean get() = currentPath.isNotBlank() && !isVideo
    val hasActiveMedia: Boolean get() = currentPath.isNotBlank()
}

/**
 * Process-scoped playback engine backed by Media3 ExoPlayer 1.5.1.
 * Survives Activity rotation, live theme switches, and background audio cleanly
 * without relying on configChanges shortcuts.
 */
@OptIn(UnstableApi::class)
object PlaybackEngine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(PlaybackUiState())
    val state: StateFlow<PlaybackUiState> = _state.asStateFlow()

    /** Isolated high-frequency flow so 200ms ticks only recompose seekbars & active subtitle cues. */
    private val _positionMs = MutableStateFlow(0L)
    val positionMs: StateFlow<Long> = _positionMs.asStateFlow()

    private val _audioMeta = MutableStateFlow<AudioTrackMeta?>(null)
    val audioMeta: StateFlow<AudioTrackMeta?> = _audioMeta.asStateFlow()

    private var appContext: Context? = null
    private var player: ExoPlayer? = null
    private var boundTextureView: TextureView? = null
    private val audioFx = AudioFxController()
    private val delayProcessor = AudioDelayProcessor()
    private var pollJob: Job? = null
    private var sleepJob: Job? = null

    private val videoExts = setOf("mp4", "mkv", "webm", "mov", "m4v", "3gp", "ts")

    private fun isVideoPath(path: String): Boolean =
        path.substringAfterLast('.', "").lowercase(Locale.ROOT) in videoExts

    fun ensurePlayer(context: Context): ExoPlayer {
        val ctx = context.applicationContext
        appContext = ctx
        player?.let { return it }

        val savedDecoder = PlaybackStore.loadDecoderMode(ctx)
        val savedEq = PlaybackStore.loadEqPreset(ctx)
        _state.update { it.copy(decoderMode = savedDecoder, eqPreset = savedEq) }
        audioFx.applyPreset(savedEq)
        return buildExoPlayer(ctx, savedDecoder)
    }

    private fun buildExoPlayer(ctx: Context, mode: VideoDecoderMode): ExoPlayer {
        val rf = object : DefaultRenderersFactory(ctx) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink {
                return DefaultAudioSink.Builder(context)
                    .setAudioProcessors(arrayOf(delayProcessor))
                    .build()
            }
        }.apply {
            setEnableDecoderFallback(true)
            setExtensionRendererMode(
                when (mode) {
                    VideoDecoderMode.SW_FALLBACK -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER
                    VideoDecoderMode.HW_STRICT -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF
                    VideoDecoderMode.AUTO -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
                },
            )
        }

        val audioAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        val exo = ExoPlayer.Builder(ctx, rf)
            .setAudioAttributes(audioAttrs, true)
            .setHandleAudioBecomingNoisy(true)
            .build()

        exo.addListener(playerListener)
        player = exo
        if (exo.audioSessionId != 0) {
            audioFx.attachSession(exo.audioSessionId)
        }
        boundTextureView?.let { exo.setVideoTextureView(it) }
        return exo
    }

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            val exo = player ?: return
            val pos = exo.currentPosition.coerceAtLeast(0L)
            val dur = exo.duration.coerceAtLeast(0L)
            _positionMs.value = pos
            _state.update { it.copy(isPlaying = isPlaying, durationMs = dur) }
            if (isPlaying) {
                startPolling()
            } else {
                stopPolling()
                persistCurrentPosition()
            }
            notifyService()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val exo = player ?: return
            val dur = exo.duration.coerceAtLeast(0L)
            _state.update { it.copy(durationMs = dur) }
            if (playbackState == Player.STATE_ENDED) {
                persistCurrentPosition()
                notifyService()
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val exo = player ?: return
            if (_state.value.sleepTimer == SleepTimerOption.END_OF_TRACK && reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                exo.pause()
                setSleepTimer(SleepTimerOption.OFF)
            }
            val idx = exo.currentMediaItemIndex
            val list = _state.value.playlist
            val path = list.getOrElse(idx) { "" }
            val isVid = isVideoPath(path)
            _positionMs.value = exo.currentPosition.coerceAtLeast(0L)
            _state.update {
                it.copy(
                    currentIndex = idx,
                    currentPath = path,
                    currentTitle = File(path).nameWithoutExtension,
                    isVideo = isVid,
                    pointAMs = null,
                    pointBMs = null,
                    error = null,
                    resumeBanner = null,
                )
            }
            refreshMetadataAndHistory(path, isVid)
            notifyService()
        }

        override fun onVideoSizeChanged(size: VideoSize) {
            if (size.width > 0 && size.height > 0) {
                val ratio = (size.width * size.pixelWidthHeightRatio) / size.height.toFloat()
                _state.update { it.copy(videoAspect = ratio.coerceIn(0.3f, 4.0f)) }
            }
        }

        override fun onTracksChanged(tracks: Tracks) {
            val audioOpts = mutableListOf<EmbeddedTrackOption>()
            val subOpts = mutableListOf<EmbeddedTrackOption>()
            var detectedFps = _state.value.videoFps

            tracks.groups.forEachIndexed { gIdx, group ->
                when (group.type) {
                    C.TRACK_TYPE_VIDEO -> {
                        for (t in 0 until group.length) {
                            val fps = group.getTrackFormat(t).frameRate
                            if (fps > 1f && fps <= 240f) detectedFps = fps
                        }
                    }
                    C.TRACK_TYPE_AUDIO -> {
                        for (t in 0 until group.length) {
                            val f = group.getTrackFormat(t)
                            val lang = f.language?.uppercase(Locale.ROOT) ?: "Track ${audioOpts.size + 1}"
                            val ch = if (f.channelCount > 0) " · ${f.channelCount}ch" else ""
                            val lbl = listOfNotNull(f.label, "$lang$ch").joinToString(" · ")
                            audioOpts.add(EmbeddedTrackOption(gIdx, t, C.TRACK_TYPE_AUDIO, lbl, group.isTrackSelected(t)))
                        }
                    }
                    C.TRACK_TYPE_TEXT -> {
                        for (t in 0 until group.length) {
                            val f = group.getTrackFormat(t)
                            val lang = f.language?.uppercase(Locale.ROOT) ?: "Sub ${subOpts.size + 1}"
                            val lbl = listOfNotNull(f.label, lang).joinToString(" · ")
                            subOpts.add(EmbeddedTrackOption(gIdx, t, C.TRACK_TYPE_TEXT, lbl, group.isTrackSelected(t)))
                        }
                    }
                }
            }

            _state.update {
                it.copy(
                    videoFps = detectedFps,
                    audioTracks = audioOpts,
                    subtitleTracks = subOpts,
                )
            }
        }

        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            if (audioSessionId != 0) {
                audioFx.attachSession(audioSessionId)
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            _state.update {
                it.copy(error = "Playback failed (${error.errorCodeName}). Try switching Decoder Mode to SW Safe.")
            }
        }
    }

    fun playPlaylist(context: Context, playlist: List<String>, startIndex: Int, autoResume: Boolean = true) {
        if (playlist.isEmpty()) return
        val ctx = context.applicationContext
        val exo = ensurePlayer(ctx)
        val safeIdx = startIndex.coerceIn(0, playlist.lastIndex)
        val targetPath = playlist[safeIdx]

        // If already playing this exact item and playlist, do not interrupt!
        if (_state.value.currentPath == targetPath && _state.value.playlist == playlist && exo.playbackState != Player.STATE_IDLE) {
            return
        }

        persistCurrentPosition()

        val isVid = isVideoPath(targetPath)
        val resumeMs = if (autoResume && isVid) PlaybackStore.getResumePositionMs(ctx, File(targetPath)) else 0L

        exo.setMediaItems(
            playlist.map { MediaItem.fromUri(Uri.fromFile(File(it))) },
            safeIdx,
            resumeMs,
        )
        exo.prepare()
        exo.playWhenReady = true

        _positionMs.value = resumeMs
        _state.update {
            it.copy(
                playlist = playlist,
                currentIndex = safeIdx,
                currentPath = targetPath,
                currentTitle = File(targetPath).nameWithoutExtension,
                currentArtist = "",
                isVideo = isVid,
                pointAMs = null,
                pointBMs = null,
                error = null,
                resumeBanner = if (resumeMs > 3000L) "Resumed from ${formatShortTime(resumeMs)}" else null,
            )
        }

        if (!isVid) {
            PlaybackStore.saveAudioQueue(ctx, playlist, safeIdx)
            startMediaService(ctx)
        }
        refreshMetadataAndHistory(targetPath, isVid)
        notifyService()
    }

    fun attachTextureView(tv: TextureView?) {
        if (boundTextureView === tv) return
        boundTextureView = tv
        player?.setVideoTextureView(tv)
    }

    fun detachTextureView(tv: TextureView?) {
        if (boundTextureView === tv) {
            player?.clearVideoTextureView(tv)
            boundTextureView = null
        }
    }

    fun togglePlayPause() {
        val exo = player ?: return
        if (exo.isPlaying) exo.pause() else exo.play()
    }

    fun pause() {
        player?.pause()
    }

    fun play() {
        player?.play()
    }

    fun seekTo(ms: Long) {
        val exo = player ?: return
        val max = exo.duration.coerceAtLeast(0L)
        val clamped = if (max > 0L) ms.coerceIn(0L, max) else ms.coerceAtLeast(0L)
        exo.setSeekParameters(SeekParameters.DEFAULT)
        exo.seekTo(clamped)
        _positionMs.value = clamped
        notifyService()
    }

    fun seekBy(deltaMs: Long) {
        val exo = player ?: return
        seekTo(exo.currentPosition + deltaMs)
    }

    fun stepFrame(forward: Boolean) {
        val exo = player ?: return
        exo.pause()
        val frameMs = (1000.0 / _state.value.videoFps.coerceIn(12f, 120f)).toLong().coerceAtLeast(16L)
        val target = (exo.currentPosition + if (forward) frameMs else -frameMs).coerceAtLeast(0L)
        exo.setSeekParameters(SeekParameters.EXACT)
        exo.seekTo(target)
        _positionMs.value = target
    }

    fun skipNext() {
        val exo = player ?: return
        if (exo.hasNextMediaItem()) exo.seekToNextMediaItem()
    }

    fun skipPrevious() {
        val exo = player ?: return
        if (exo.currentPosition > 3500L) {
            seekTo(0L)
        } else if (exo.hasPreviousMediaItem()) {
            exo.seekToPreviousMediaItem()
        }
    }

    fun jumpToQueueIndex(index: Int) {
        val exo = player ?: return
        if (index in _state.value.playlist.indices) {
            exo.seekTo(index, 0L)
            exo.playWhenReady = true
        }
    }

    fun moveQueueItem(from: Int, to: Int) {
        val exo = player ?: return
        val list = _state.value.playlist.toMutableList()
        if (from !in list.indices || to !in list.indices || from == to) return
        val item = list.removeAt(from)
        list.add(to, item)
        exo.moveMediaItem(from, to)
        val newIdx = exo.currentMediaItemIndex
        _state.update { it.copy(playlist = list, currentIndex = newIdx) }
        appContext?.let { if (!_state.value.isVideo) PlaybackStore.saveAudioQueue(it, list, newIdx) }
    }

    fun addPlayNext(path: String) {
        val exo = player ?: return
        val list = _state.value.playlist.toMutableList()
        val insertAt = (_state.value.currentIndex + 1).coerceIn(0, list.size)
        list.add(insertAt, path)
        exo.addMediaItem(insertAt, MediaItem.fromUri(Uri.fromFile(File(path))))
        _state.update { it.copy(playlist = list) }
        appContext?.let { if (!_state.value.isVideo) PlaybackStore.saveAudioQueue(it, list, _state.value.currentIndex) }
    }

    fun removeQueueItem(index: Int) {
        val exo = player ?: return
        val list = _state.value.playlist.toMutableList()
        if (index !in list.indices || list.size <= 1) return
        list.removeAt(index)
        exo.removeMediaItem(index)
        val newIdx = exo.currentMediaItemIndex.coerceIn(0, list.lastIndex)
        _state.update { it.copy(playlist = list, currentIndex = newIdx, currentPath = list[newIdx]) }
        appContext?.let { if (!_state.value.isVideo) PlaybackStore.saveAudioQueue(it, list, newIdx) }
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.25f, 3.0f)
        player?.setPlaybackSpeed(clamped)
        _state.update { it.copy(playbackSpeed = clamped) }
        notifyService()
    }

    fun toggleShuffle() {
        val next = !_state.value.shuffleEnabled
        player?.shuffleModeEnabled = next
        _state.update { it.copy(shuffleEnabled = next) }
    }

    fun cycleRepeatMode() {
        val next = when (_state.value.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
        player?.repeatMode = next
        _state.update { it.copy(repeatMode = next) }
    }

    fun setPointA() {
        val pos = player?.currentPosition ?: _positionMs.value
        _state.update { it.copy(pointAMs = pos, pointBMs = it.pointBMs?.takeIf { b -> b > pos }) }
    }

    fun setPointB() {
        val pos = player?.currentPosition ?: _positionMs.value
        val a = _state.value.pointAMs ?: 0L
        if (pos > a + 300L) {
            _state.update { it.copy(pointAMs = a, pointBMs = pos) }
        }
    }

    fun clearAbRepeat() {
        _state.update { it.copy(pointAMs = null, pointBMs = null) }
    }

    fun setAudioDelayMs(ms: Long) {
        val clamped = ms.coerceIn(0L, 2000L)
        delayProcessor.setDelayMs(clamped)
        _state.update { it.copy(audioDelayMs = clamped) }
    }

    fun setEqPreset(context: Context, preset: AudioEqPreset) {
        PlaybackStore.saveEqPreset(context, preset)
        audioFx.applyPreset(preset)
        _state.update { it.copy(eqPreset = preset) }
    }

    /** Seamlessly rebuilds ExoPlayer with the new decoder mode, preserving exact index & timestamp. */
    fun setDecoderMode(context: Context, mode: VideoDecoderMode) {
        if (mode == _state.value.decoderMode) return
        val ctx = context.applicationContext
        PlaybackStore.saveDecoderMode(ctx, mode)
        val old = player
        val savedList = _state.value.playlist
        val savedIdx = old?.currentMediaItemIndex ?: _state.value.currentIndex
        val savedPos = old?.currentPosition?.coerceAtLeast(0L) ?: _positionMs.value
        val wasPlaying = old?.playWhenReady ?: true
        val savedSpeed = _state.value.playbackSpeed

        old?.removeListener(playerListener)
        old?.release()
        player = null
        audioFx.release()

        _state.update { it.copy(decoderMode = mode, error = null) }
        val fresh = buildExoPlayer(ctx, mode)
        if (savedList.isNotEmpty()) {
            fresh.setMediaItems(
                savedList.map { MediaItem.fromUri(Uri.fromFile(File(it))) },
                savedIdx.coerceIn(0, savedList.lastIndex),
                savedPos,
            )
            fresh.setPlaybackSpeed(savedSpeed)
            fresh.prepare()
            fresh.playWhenReady = wasPlaying
        }
    }

    fun selectEmbeddedTrack(option: EmbeddedTrackOption) {
        val exo = player ?: return
        val group = exo.currentTracks.groups.getOrNull(option.groupIndex) ?: return
        val builder = exo.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(option.trackType, false)
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, option.trackIndex))
        exo.trackSelectionParameters = builder.build()
        if (option.trackType == C.TRACK_TYPE_TEXT) {
            _state.update { it.copy(embeddedSubtitlesDisabled = false) }
        }
    }

    fun disableEmbeddedSubtitles() {
        val exo = player ?: return
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()
        _state.update { it.copy(embeddedSubtitlesDisabled = true) }
    }

    fun setSleepTimer(option: SleepTimerOption) {
        sleepJob?.cancel()
        sleepJob = null
        if (option == SleepTimerOption.OFF) {
            _state.update { it.copy(sleepTimer = SleepTimerOption.OFF, sleepRemainingMs = 0L) }
            return
        }
        if (option == SleepTimerOption.END_OF_TRACK) {
            _state.update { it.copy(sleepTimer = option, sleepRemainingMs = -1L) }
            return
        }
        val totalMs = option.minutes * 60_000L
        _state.update { it.copy(sleepTimer = option, sleepRemainingMs = totalMs) }
        sleepJob = scope.launch {
            var remaining = totalMs
            while (remaining > 0L) {
                delay(1000L)
                remaining = (remaining - 1000L).coerceAtLeast(0L)
                _state.update { it.copy(sleepRemainingMs = remaining) }
            }
            player?.pause()
            _state.update { it.copy(sleepTimer = SleepTimerOption.OFF, sleepRemainingMs = 0L) }
        }
    }

    fun clearResumeBanner() {
        _state.update { it.copy(resumeBanner = null) }
    }

    fun stopAndDismiss() {
        persistCurrentPosition()
        stopPolling()
        sleepJob?.cancel()
        player?.stop()
        player?.clearMediaItems()
        _positionMs.value = 0L
        _audioMeta.value = null
        _state.update {
            it.copy(
                playlist = emptyList(),
                currentIndex = 0,
                currentPath = "",
                currentTitle = "",
                currentArtist = "",
                isPlaying = false,
                durationMs = 0L,
                pointAMs = null,
                pointBMs = null,
                sleepTimer = SleepTimerOption.OFF,
                sleepRemainingMs = 0L,
                error = null,
            )
        }
        appContext?.let { ctx ->
            runCatching { ctx.stopService(Intent(ctx, CronosMediaService::class.java)) }
        }
    }

    fun persistCurrentPosition() {
        val ctx = appContext ?: return
        val exo = player ?: return
        val path = _state.value.currentPath
        if (path.isBlank()) return
        val pos = exo.currentPosition.coerceAtLeast(0L)
        val dur = exo.duration.coerceAtLeast(0L)
        if (_state.value.isVideo && dur > 0L) {
            scope.launch(Dispatchers.IO) {
                PlaybackStore.saveResumePosition(ctx, File(path), pos, dur)
            }
        }
    }

    fun refreshCurrentAudioMetadata() {
        val path = _state.value.currentPath
        if (path.isNotBlank() && !_state.value.isVideo) {
            refreshMetadataAndHistory(path, false)
        }
    }

    private fun refreshMetadataAndHistory(path: String, isVid: Boolean) {
        val ctx = appContext ?: return
        if (path.isBlank()) return
        scope.launch {
            val file = File(path)
            if (!isVid) {
                val meta = withContext(Dispatchers.IO) { ArtworkCache.loadMeta(file) }
                if (_state.value.currentPath == path) {
                    _audioMeta.value = meta
                    _state.update { it.copy(currentTitle = meta.title, currentArtist = meta.artist) }
                    withContext(Dispatchers.IO) {
                        PlaybackStore.recordPlayed(ctx, path, meta.title, meta.artist, false, meta.durationMs)
                    }
                    notifyService()
                }
            } else {
                _audioMeta.value = null
                withContext(Dispatchers.IO) {
                    PlaybackStore.recordPlayed(ctx, path, file.nameWithoutExtension, "", true, _state.value.durationMs)
                }
            }
        }
    }

    private fun startPolling() {
        if (pollJob?.isActive == true) return
        pollJob = scope.launch {
            while (true) {
                val exo = player ?: break
                val pos = exo.currentPosition.coerceAtLeast(0L)
                _positionMs.value = pos
                val st = _state.value
                if (st.pointAMs != null && st.pointBMs != null && pos >= st.pointBMs) {
                    exo.seekTo(st.pointAMs)
                    _positionMs.value = st.pointAMs
                }
                delay(200L)
            }
        }
    }

    private fun stopPolling() {
        pollJob?.cancel()
        pollJob = null
    }

    private fun startMediaService(ctx: Context) {
        runCatching {
            val intent = Intent(ctx, CronosMediaService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.startForegroundService(intent)
            } else {
                ctx.startService(intent)
            }
        }
    }

    private fun notifyService() {
        CronosMediaService.syncNow()
    }

    private fun formatShortTime(ms: Long): String {
        val sec = (ms / 1000L).coerceAtLeast(0L)
        val m = sec / 60L
        val s = sec % 60L
        return String.format(Locale.US, "%02d:%02d", m, s)
    }
}
