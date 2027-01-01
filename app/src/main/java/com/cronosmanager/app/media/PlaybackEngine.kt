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
import androidx.media3.common.Timeline
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.mkv.MatroskaExtractor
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
    val isSeekable: Boolean = false,
    val playbackSpeed: Float = 1f,
    val videoAspect: Float = 16f / 9f,
    val videoFps: Float = 23.976f,
    val decoderMode: VideoDecoderMode = VideoDecoderMode.AUTO,
    val eqPreset: AudioEqPreset = AudioEqPreset.FLAT,
    val customEqBands: List<Int> = listOf(0, 0, 0, 0, 0),
    val loudnessBoostPercent: Int = 0,
    val audioFxStatus: AudioFxStatus = AudioFxStatus(),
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
    val externalAudioName: String? = null,
    val error: String? = null,
    val resumeBanner: String? = null,
) {
    val hasActiveAudio: Boolean get() = currentPath.isNotBlank() && !isVideo
    val hasActiveMedia: Boolean get() = currentPath.isNotBlank()
}

/**
 * Process-scoped playback engine backed by Media3 ExoPlayer 1.5.1.
 * Handles embedded subtitle cue emission (onCues), remembered embedded tracks,
 * MergingMediaSource external audio attachment, A-B repeat, frame stepping,
 * and seamless rotation/theme-switch survival.
 */
@OptIn(UnstableApi::class)
object PlaybackEngine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(PlaybackUiState())
    val state: StateFlow<PlaybackUiState> = _state.asStateFlow()

    /** Isolated high-frequency flow so 200ms ticks only recompose seekbars & active subtitle cues. */
    private val _positionMs = MutableStateFlow(0L)
    val positionMs: StateFlow<Long> = _positionMs.asStateFlow()

    /** Isolated flow for Media3 embedded subtitle cues (MKV/MP4/WebM text tracks). */
    private val _embeddedCueText = MutableStateFlow<String?>(null)
    val embeddedCueText: StateFlow<String?> = _embeddedCueText.asStateFlow()

    private val _audioMeta = MutableStateFlow<AudioTrackMeta?>(null)
    val audioMeta: StateFlow<AudioTrackMeta?> = _audioMeta.asStateFlow()

    private data class PendingFxPersist(
        val preset: AudioEqPreset,
        val customBands: List<Int>,
        val loudnessPercent: Int,
    )

    private var appContext: Context? = null
    private var player: ExoPlayer? = null
    private var activePlayerListener: Player.Listener? = null
    private var boundTextureView: TextureView? = null
    private val audioFx = AudioFxController()
    private val delayProcessor = AudioDelayProcessor()
    private var pollJob: Job? = null
    private var sleepJob: Job? = null
    private var fxPersistJob: Job? = null
    private var fxPersistSeq: Long = 0L
    private var pendingFxPersist: PendingFxPersist? = null
    private var savedSeekParametersBeforeStep: SeekParameters? = null
    private var frameStepSeekInFlight: Boolean = false
    private var appliedTrackMemoryForPath: String? = null

    init {
        scope.launch {
            audioFx.status.collect { fxStatus ->
                _state.update { it.copy(audioFxStatus = fxStatus) }
            }
        }
    }

    private val embeddedBrRegex = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE)
    // Allowlist of known subtitle markup tags (WebVTT/SRT/TTML) so ordinary dialogue like "x < y > z" or "<3" is preserved
    private val embeddedHtmlTagRegex = Regex("</?(?:i|b|u|s|font|span|c|v|ruby|rt|lang|div|p)(?:\\b[^>]*)?>", RegexOption.IGNORE_CASE)
    // Match ASS/SSA override blocks ({\...}) only, preserving ordinary {braces} in dialogue
    private val embeddedAssTagRegex = Regex("\\{\\\\[^}]*\\}")

    internal fun sanitizeEmbeddedCueText(raw: String): String =
        raw.replace(embeddedBrRegex, "\n")
            .replace(embeddedHtmlTagRegex, "")
            .replace(embeddedAssTagRegex, "")
            .replace("&nbsp;", " ", ignoreCase = true)
            .replace("&amp;", "&", ignoreCase = true)
            .replace("&lt;", "<", ignoreCase = true)
            .replace("&gt;", ">", ignoreCase = true)
            .replace("&quot;", "\"", ignoreCase = true)
            .replace("&#39;", "'", ignoreCase = true)
            .trim()

    private val videoExts = setOf(
        "mp4", "mkv", "webm", "mov", "m4v", "3gp", "ts", "mts", "m2ts",
        "avi", "flv", "mpg", "mpeg", "vob",
    )

    private fun isVideoPath(path: String): Boolean =
        path.substringAfterLast('.', "").lowercase(Locale.ROOT) in videoExts

    fun ensurePlayer(context: Context): ExoPlayer {
        val ctx = context.applicationContext
        appContext = ctx
        player?.let { return it }

        val savedDecoder = PlaybackStore.loadDecoderMode(ctx)
        val savedEq = PlaybackStore.loadEqPreset(ctx)
        val savedCustomBands = PlaybackStore.loadCustomEqBands(ctx)
        val savedLoudness = PlaybackStore.loadLoudnessBoost(ctx)
        _state.update {
            it.copy(
                decoderMode = savedDecoder,
                eqPreset = savedEq,
                customEqBands = savedCustomBands,
                loudnessBoostPercent = savedLoudness,
            )
        }
        audioFx.applyEq(savedEq, savedCustomBands)
        audioFx.applyLoudness(savedLoudness)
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

        // Enables approximate CBR seeking for MP3/AAC/AMR audio extractors, and wraps
        // MatroskaExtractor with SeekableMatroskaExtractor for local MKVs missing SeekHead/Cues.
        val baseExtractorsFactory = DefaultExtractorsFactory()
            .setConstantBitrateSeekingEnabled(true)
            .setConstantBitrateSeekingAlwaysEnabled(true)
        val extractorsFactory = object : ExtractorsFactory {
            override fun createExtractors(): Array<Extractor> = baseExtractorsFactory.createExtractors()
            override fun createExtractors(
                uri: Uri,
                responseHeaders: Map<String, List<String>>,
            ): Array<Extractor> {
                val localFile = if (uri.scheme == "file") uri.path?.let { File(it) } else null
                return baseExtractorsFactory.createExtractors(uri, responseHeaders).map { ext ->
                    if (localFile != null && ext is MatroskaExtractor) {
                        SeekableMatroskaExtractor(ext, localFile)
                    } else {
                        ext
                    }
                }.toTypedArray()
            }
        }
        val exo = ExoPlayer.Builder(ctx, rf)
            .setMediaSourceFactory(DefaultMediaSourceFactory(ctx, extractorsFactory))
            .setAudioAttributes(audioAttrs, true)
            .setHandleAudioBecomingNoisy(true)
            .build()

        val listener = createPlayerListener(exo)
        activePlayerListener = listener
        exo.addListener(listener)
        player = exo
        if (exo.audioSessionId > 0) {
            audioFx.attachSession(exo.audioSessionId)
        }
        boundTextureView?.let { exo.setVideoTextureView(it) }
        return exo
    }

    private fun createPlayerListener(owner: ExoPlayer): Player.Listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (owner !== player) return
            val pos = owner.currentPosition.coerceAtLeast(0L)
            val dur = owner.duration.coerceAtLeast(0L)
            _positionMs.value = pos
            _state.update { it.copy(isPlaying = isPlaying, durationMs = dur) }
            if (isPlaying) {
                if (owner.audioSessionId > 0) {
                    audioFx.attachSession(owner.audioSessionId)
                }
                startPolling()
            } else {
                stopPolling()
                flushPendingFxPersistence()
                persistCurrentPosition()
            }
            notifyService()
        }

        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            if (owner !== player) return
            val dur = owner.duration.coerceAtLeast(0L)
            val seekable = owner.isCurrentMediaItemSeekable
            _state.update { it.copy(durationMs = dur, isSeekable = seekable) }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (owner !== player) return
            val dur = owner.duration.coerceAtLeast(0L)
            val seekable = owner.isCurrentMediaItemSeekable
            _state.update { it.copy(durationMs = dur, isSeekable = seekable) }
            if (playbackState == Player.STATE_READY && frameStepSeekInFlight) {
                restoreSeekParametersAfterStep(owner)
            }
            if (playbackState == Player.STATE_ENDED) {
                flushPendingFxPersistence()
                persistCurrentPosition()
                notifyService()
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (owner !== player) return
            val exo = owner
            if (_state.value.sleepTimer == SleepTimerOption.END_OF_TRACK && reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                exo.pause()
                setSleepTimer(SleepTimerOption.OFF)
            }
            val idx = exo.currentMediaItemIndex
            val list = _state.value.playlist
            val path = list.getOrElse(idx) { _state.value.currentPath }
            val isVid = isVideoPath(path)
            _positionMs.value = exo.currentPosition.coerceAtLeast(0L)
            _embeddedCueText.value = null
            appliedTrackMemoryForPath = null
            _state.update {
                it.copy(
                    currentIndex = idx.coerceIn(0, (list.size - 1).coerceAtLeast(0)),
                    currentPath = path,
                    currentTitle = File(path).nameWithoutExtension,
                    isVideo = isVid,
                    pointAMs = null,
                    pointBMs = null,
                    isSeekable = exo.isCurrentMediaItemSeekable,
                    externalAudioName = null,
                    error = null,
                    resumeBanner = null,
                )
            }
            refreshMetadataAndHistory(path, isVid)
            notifyService()
        }

        override fun onVideoSizeChanged(size: VideoSize) {
            if (owner !== player) return
            if (size.width > 0 && size.height > 0) {
                val ratio = (size.width * size.pixelWidthHeightRatio) / size.height.toFloat()
                _state.update { it.copy(videoAspect = ratio.coerceIn(0.3f, 4.0f)) }
            }
        }

        override fun onCues(cueGroup: CueGroup) {
            if (owner !== player) return
            if (_state.value.embeddedSubtitlesDisabled) {
                _embeddedCueText.value = null
                return
            }
            val combined = cueGroup.cues
                .mapNotNull { cue ->
                    val raw = cue.text?.toString() ?: return@mapNotNull null
                    sanitizeEmbeddedCueText(raw).takeIf { it.isNotEmpty() }
                }
                .joinToString("\n")
                .ifBlank { null }
            _embeddedCueText.value = combined
        }

        override fun onTracksChanged(tracks: Tracks) {
            if (owner !== player) return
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
                            val lang = friendlyLangName(f.language) ?: if (audioOpts.isEmpty()) "Original Audio" else "Audio ${audioOpts.size + 1}"
                            val ch = when (f.channelCount) {
                                1 -> " · Mono"
                                2 -> " · Stereo"
                                6 -> " · 5.1"
                                8 -> " · 7.1"
                                else -> if (f.channelCount > 0) " · ${f.channelCount}ch" else ""
                            }
                            val cleanLabel = f.label?.takeIf { it.isNotBlank() && it.all { c -> c.code >= 32 && c != '`' } }
                            val lbl = listOfNotNull(cleanLabel, "$lang$ch").joinToString(" · ")
                            audioOpts.add(EmbeddedTrackOption(gIdx, t, C.TRACK_TYPE_AUDIO, lbl, group.isTrackSelected(t)))
                        }
                    }
                    C.TRACK_TYPE_TEXT -> {
                        for (t in 0 until group.length) {
                            val f = group.getTrackFormat(t)
                            val lang = friendlyLangName(f.language) ?: "Subtitle ${subOpts.size + 1}"
                            val cleanLabel = f.label?.takeIf { it.isNotBlank() && it.all { c -> c.code >= 32 && c != '`' } }
                            val lbl = listOfNotNull(cleanLabel, lang).joinToString(" · ")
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

            // Restore remembered embedded audio / subtitle track once per media item
            val ctx = appContext
            val path = _state.value.currentPath
            if (ctx != null && path.isNotBlank() && appliedTrackMemoryForPath != path && (audioOpts.isNotEmpty() || subOpts.isNotEmpty())) {
                appliedTrackMemoryForPath = path
                val mem = PlaybackStore.getTrackMemory(ctx, path)
                if (mem != null) {
                    mem.preferredAudioLabel?.let { savedAudio ->
                        audioOpts.firstOrNull { it.label == savedAudio && !it.selected }?.let {
                            applyTrackOverrideInternal(it, persist = false)
                        }
                    }
                    if (mem.subtitleDisabled || mem.externalSubPath != null || mem.externalSubUri != null) {
                        disableEmbeddedSubtitles(persist = false)
                    } else {
                        mem.preferredEmbeddedSubLabel?.let { savedSub ->
                            subOpts.firstOrNull { it.label == savedSub && !it.selected }?.let {
                                applyTrackOverrideInternal(it, persist = false)
                            }
                        }
                    }
                }
            }
        }

        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            if (owner !== player) return
            audioFx.attachSession(audioSessionId)
        }

        override fun onPlayerError(error: PlaybackException) {
            if (owner !== player) return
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

        if (_state.value.currentPath == targetPath && _state.value.playlist == playlist && exo.playbackState != Player.STATE_IDLE) {
            return
        }

        persistCurrentPosition()

        val isVid = isVideoPath(targetPath)
        val resumeMs = if (autoResume && isVid) PlaybackStore.getResumePositionMs(ctx, File(targetPath)) else 0L
        appliedTrackMemoryForPath = null
        _embeddedCueText.value = null

        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .build()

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
                embeddedSubtitlesDisabled = false,
                externalAudioName = null,
                error = null,
                isSeekable = exo.isCurrentMediaItemSeekable,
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

    /**
     * Attaches an external audio file (via SAF Uri) to the currently playing video using
     * Media3's MergingMediaSource, preserving playback position, speed, and play state.
     */
    fun attachExternalAudio(context: Context, audioUri: Uri, displayName: String): Boolean {
        val exo = player ?: return false
        val videoPath = _state.value.currentPath
        if (videoPath.isBlank() || !_state.value.isVideo) return false

        return runCatching {
            val ctx = context.applicationContext
            val savedPos = exo.currentPosition.coerceAtLeast(0L)
            val wasPlaying = exo.playWhenReady
            val savedSpeed = _state.value.playbackSpeed

            val factory = DefaultMediaSourceFactory(ctx)
            val videoSource = factory.createMediaSource(MediaItem.fromUri(Uri.fromFile(File(videoPath))))
            val audioSource = factory.createMediaSource(MediaItem.fromUri(audioUri))
            val merged = MergingMediaSource(true, videoSource, audioSource)

            exo.setMediaSource(merged, savedPos)
            exo.setPlaybackSpeed(savedSpeed)
            exo.prepare()
            exo.playWhenReady = wasPlaying
            _state.update { it.copy(externalAudioName = displayName, isSeekable = exo.isCurrentMediaItemSeekable, error = null) }
            true
        }.getOrDefault(false)
    }

    /** Detaches external audio and restores the normal video playlist at the exact timestamp. */
    fun clearExternalAudio(context: Context) {
        val exo = player ?: return
        val list = _state.value.playlist
        if (list.isEmpty()) return
        val savedPos = exo.currentPosition.coerceAtLeast(0L)
        val savedIdx = _state.value.currentIndex.coerceIn(0, list.lastIndex)
        val wasPlaying = exo.playWhenReady
        val savedSpeed = _state.value.playbackSpeed

        exo.setMediaItems(
            list.map { MediaItem.fromUri(Uri.fromFile(File(it))) },
            savedIdx,
            savedPos,
        )
        exo.setPlaybackSpeed(savedSpeed)
        exo.prepare()
        exo.playWhenReady = wasPlaying
        _state.update { it.copy(externalAudioName = null, isSeekable = exo.isCurrentMediaItemSeekable) }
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
        if (exo.isPlaying) {
            pause()
        } else {
            play()
        }
    }

    fun pause() {
        flushPendingFxPersistence()
        player?.pause()
    }

    fun play() {
        val exo = player ?: return
        if (frameStepSeekInFlight) restoreSeekParametersAfterStep(exo)
        exo.play()
    }

    fun seekTo(ms: Long): Boolean {
        val exo = player ?: return false
        if (!exo.isCurrentMediaItemSeekable) {
            _state.update { it.copy(resumeBanner = "Cannot seek: video has no seek index") }
            return false
        }
        if (frameStepSeekInFlight) restoreSeekParametersAfterStep(exo)
        val dur = exo.duration
        val clamped = if (dur > 0L && dur != C.TIME_UNSET) ms.coerceIn(0L, dur) else ms.coerceAtLeast(0L)
        exo.seekTo(clamped)
        _positionMs.value = clamped
        notifyService()
        return true
    }

    fun seekBy(deltaMs: Long): Boolean {
        val exo = player ?: return false
        return seekTo(exo.currentPosition + deltaMs)
    }

    /**
     * Approximate time-step using nominal container FPS (`1000 / fps`). On variable-frame-rate
     * (VFR) streams, exact per-frame boundaries are not guaranteed by Media3's seek API.
     * Restores the previous SeekParameters asynchronously when STATE_READY arrives (even while paused).
     */
    fun stepFrame(forward: Boolean) {
        val exo = player ?: return
        if (!exo.isCurrentMediaItemSeekable) {
            _state.update { it.copy(resumeBanner = "Cannot step: video has no seek index") }
            return
        }
        exo.pause()
        val frameMs = (1000.0 / _state.value.videoFps.coerceIn(12f, 120f)).toLong().coerceAtLeast(16L)
        val rawTarget = exo.currentPosition + if (forward) frameMs else -frameMs
        val dur = exo.duration
        val target = if (dur > 0L && dur != C.TIME_UNSET) rawTarget.coerceIn(0L, dur) else rawTarget.coerceAtLeast(0L)
        if (savedSeekParametersBeforeStep == null) {
            savedSeekParametersBeforeStep = exo.seekParameters
        }
        frameStepSeekInFlight = true
        exo.setSeekParameters(SeekParameters.EXACT)
        exo.seekTo(target)
        _positionMs.value = target
    }

    private fun restoreSeekParametersAfterStep(exo: ExoPlayer) {
        val prev = savedSeekParametersBeforeStep ?: SeekParameters.DEFAULT
        savedSeekParametersBeforeStep = null
        frameStepSeekInFlight = false
        exo.setSeekParameters(prev)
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
        val ctx = context.applicationContext
        appContext = ctx
        if (_state.value.eqPreset == preset) return
        val bands = if (preset == AudioEqPreset.CUSTOM) _state.value.customEqBands else preset.bandOffsetsDb.toList()
        _state.update { it.copy(eqPreset = preset) }
        player?.audioSessionId?.takeIf { it > 0 }?.let { audioFx.attachSession(it) }
        audioFx.applyEq(preset, bands)
        scheduleFxPersist(ctx, immediate = true)
    }

    fun setCustomEqBand(context: Context, bandIndex: Int, db: Int) {
        if (bandIndex !in 0..4) return
        val ctx = context.applicationContext
        appContext = ctx
        val clamped = db.coerceIn(-12, 12)
        val currentBands = if (_state.value.eqPreset == AudioEqPreset.CUSTOM) {
            _state.value.customEqBands
        } else {
            _state.value.eqPreset.bandOffsetsDb.toList()
        }
        if (_state.value.eqPreset == AudioEqPreset.CUSTOM && currentBands.getOrNull(bandIndex) == clamped) {
            return
        }
        val updated = currentBands.toMutableList()
        updated[bandIndex] = clamped
        _state.update { it.copy(eqPreset = AudioEqPreset.CUSTOM, customEqBands = updated) }
        player?.audioSessionId?.takeIf { it > 0 }?.let { audioFx.attachSession(it) }
        audioFx.applyEq(AudioEqPreset.CUSTOM, updated)
        scheduleFxPersist(ctx, immediate = false)
    }

    fun setLoudnessBoostPercent(context: Context, percent: Int) {
        val ctx = context.applicationContext
        appContext = ctx
        val clamped = percent.coerceIn(0, 100)
        if (_state.value.loudnessBoostPercent == clamped) return
        _state.update { it.copy(loudnessBoostPercent = clamped) }
        player?.audioSessionId?.takeIf { it > 0 }?.let { audioFx.attachSession(it) }
        audioFx.applyLoudness(clamped)
        scheduleFxPersist(ctx, immediate = false)
    }

    private fun scheduleFxPersist(ctx: Context, immediate: Boolean) {
        val st = _state.value
        val snapshot = PendingFxPersist(
            preset = st.eqPreset,
            customBands = st.customEqBands.toList(),
            loudnessPercent = st.loudnessBoostPercent,
        )
        pendingFxPersist = snapshot
        val seq = ++fxPersistSeq
        fxPersistJob?.cancel()
        if (immediate) {
            writeFxSnapshotIfLatest(ctx, seq, snapshot)
        } else {
            fxPersistJob = scope.launch {
                delay(250L)
                writeFxSnapshotIfLatest(ctx, seq, snapshot)
            }
        }
    }

    private fun writeFxSnapshotIfLatest(ctx: Context, seq: Long, snapshot: PendingFxPersist) {
        if (seq != fxPersistSeq) return
        pendingFxPersist = null
        PlaybackStore.saveEqPreset(ctx, snapshot.preset)
        PlaybackStore.saveCustomEqBands(ctx, snapshot.customBands)
        PlaybackStore.saveLoudnessBoost(ctx, snapshot.loudnessPercent)
    }

    private fun flushPendingFxPersistence() {
        val ctx = appContext ?: return
        val pending = pendingFxPersist ?: return
        val seq = ++fxPersistSeq
        fxPersistJob?.cancel()
        fxPersistJob = null
        writeFxSnapshotIfLatest(ctx, seq, pending)
    }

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

        flushPendingFxPersistence()
        activePlayerListener?.let { old?.removeListener(it) }
        activePlayerListener = null
        savedSeekParametersBeforeStep = null
        frameStepSeekInFlight = false
        old?.release()
        player = null
        audioFx.release()

        _state.update { it.copy(decoderMode = mode, isSeekable = false, externalAudioName = null, error = null) }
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
        applyTrackOverrideInternal(option, persist = true)
    }

    private fun applyTrackOverrideInternal(option: EmbeddedTrackOption, persist: Boolean) {
        val exo = player ?: return
        val group = exo.currentTracks.groups.getOrNull(option.groupIndex) ?: return
        val builder = exo.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(option.trackType, false)
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, option.trackIndex))
        exo.trackSelectionParameters = builder.build()
        if (option.trackType == C.TRACK_TYPE_TEXT) {
            _state.update { it.copy(embeddedSubtitlesDisabled = false) }
        }
        if (persist) {
            val ctx = appContext
            val path = _state.value.currentPath
            if (ctx != null && path.isNotBlank()) {
                val existing = PlaybackStore.getTrackMemory(ctx, path) ?: MediaTrackMemory()
                val updated = if (option.trackType == C.TRACK_TYPE_AUDIO) {
                    existing.copy(preferredAudioLabel = option.label)
                } else {
                    existing.copy(
                        preferredEmbeddedSubLabel = option.label,
                        externalSubPath = null,
                        externalSubUri = null,
                        externalSubName = null,
                        subtitleDisabled = false,
                    )
                }
                PlaybackStore.saveTrackMemory(ctx, path, updated)
            }
        }
    }

    fun disableEmbeddedSubtitles(persist: Boolean = true) {
        val exo = player ?: return
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()
        _embeddedCueText.value = null
        _state.update { it.copy(embeddedSubtitlesDisabled = true) }
        if (persist) {
            val ctx = appContext
            val path = _state.value.currentPath
            if (ctx != null && path.isNotBlank()) {
                val existing = PlaybackStore.getTrackMemory(ctx, path) ?: MediaTrackMemory()
                PlaybackStore.saveTrackMemory(ctx, path, existing.copy(preferredEmbeddedSubLabel = null))
            }
        }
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
        flushPendingFxPersistence()
        persistCurrentPosition()
        stopPolling()
        sleepJob?.cancel()
        player?.let { if (frameStepSeekInFlight) restoreSeekParametersAfterStep(it) }
        player?.stop()
        player?.clearMediaItems()
        audioFx.release()
        _positionMs.value = 0L
        _embeddedCueText.value = null
        _audioMeta.value = null
        appliedTrackMemoryForPath = null
        _state.update {
            it.copy(
                playlist = emptyList(),
                currentIndex = 0,
                currentPath = "",
                currentTitle = "",
                currentArtist = "",
                isPlaying = false,
                durationMs = 0L,
                isSeekable = false,
                pointAMs = null,
                pointBMs = null,
                sleepTimer = SleepTimerOption.OFF,
                sleepRemainingMs = 0L,
                externalAudioName = null,
                error = null,
            )
        }
        appContext?.let { ctx ->
            runCatching { ctx.stopService(Intent(ctx, CronosMediaService::class.java)) }
        }
    }

    fun persistCurrentPosition() {
        flushPendingFxPersistence()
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

    private fun friendlyLangName(raw: String?): String? {
        val s = raw?.trim()?.lowercase(Locale.ROOT) ?: return null
        if (s.length !in 2..3 || !s.all { it in 'a'..'z' } || s == "und" || s == "unk" || s == "mul") return null
        return when (s) {
            "en", "eng" -> "English"
            "hi", "hin" -> "Hindi"
            "es", "spa" -> "Spanish"
            "fr", "fre", "fra" -> "French"
            "ja", "jpn" -> "Japanese"
            "ko", "kor" -> "Korean"
            "de", "deu", "ger" -> "German"
            "zh", "zho", "chi" -> "Chinese"
            "ar", "ara" -> "Arabic"
            "ru", "rus" -> "Russian"
            "pt", "por" -> "Portuguese"
            "it", "ita" -> "Italian"
            else -> s.uppercase(Locale.ROOT)
        }
    }

    private fun formatShortTime(ms: Long): String {
        val sec = (ms / 1000L).coerceAtLeast(0L)
        val m = sec / 60L
        val s = sec % 60L
        return String.format(Locale.US, "%02d:%02d", m, s)
    }
}
