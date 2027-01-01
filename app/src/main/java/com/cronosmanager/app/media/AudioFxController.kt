package com.cronosmanager.app.media

import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer

/**
 * Reactive Equalizer + BassBoost controller bound to ExoPlayer's actual audioSessionId
 * (via onAudioSessionIdChanged) with guaranteed resource cleanup and OEM error guarding.
 */
class AudioFxController {
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var boundSessionId: Int = 0
    private var activePreset: AudioEqPreset = AudioEqPreset.FLAT

    fun attachSession(sessionId: Int) {
        if (sessionId == 0 || sessionId == boundSessionId) return
        release()
        boundSessionId = sessionId
        applyPreset(activePreset)
    }

    fun applyPreset(preset: AudioEqPreset) {
        activePreset = preset
        if (boundSessionId == 0) return

        if (preset == AudioEqPreset.FLAT) {
            releaseEffectsOnly()
            return
        }

        runCatching {
            val eq = equalizer ?: Equalizer(0, boundSessionId).also { equalizer = it }
            eq.enabled = true
            val bands = eq.numberOfBands.toInt()
            val range = eq.bandLevelRange
            val minLv = range[0].toInt()
            val maxLv = range[1].toInt()
            for (b in 0 until bands) {
                val dbMillibels = preset.bandOffsetsDb.getOrElse(b) { 0 } * 100
                eq.setBandLevel(b.toShort(), dbMillibels.coerceIn(minLv, maxLv).toShort())
            }
        }

        runCatching {
            val bb = bassBoost ?: BassBoost(0, boundSessionId).also { bassBoost = it }
            bb.enabled = preset.bassBoost > 0
            if (bb.strengthSupported) {
                bb.setStrength(preset.bassBoost.coerceIn(0, 1000).toShort())
            }
        }
    }

    private fun releaseEffectsOnly() {
        runCatching { equalizer?.release() }
        runCatching { bassBoost?.release() }
        equalizer = null
        bassBoost = null
    }

    fun release() {
        releaseEffectsOnly()
        boundSessionId = 0
    }
}
