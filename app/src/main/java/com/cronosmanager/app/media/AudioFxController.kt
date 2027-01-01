package com.cronosmanager.app.media

import android.media.audiofx.AudioEffect
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class EffectAvailability {
    UNKNOWN,
    SUPPORTED,
    UNSUPPORTED,
    LOST_CONTROL,
    TEMPORARILY_UNAVAILABLE,
    CONFIG_FAILED,
}

data class SingleEffectStatus(
    val availability: EffectAvailability = EffectAvailability.UNKNOWN,
    val enabled: Boolean = false,
)

data class AudioFxStatus(
    val eq: SingleEffectStatus = SingleEffectStatus(),
    val bass: SingleEffectStatus = SingleEffectStatus(),
    val loudness: SingleEffectStatus = SingleEffectStatus(),
    val requestedLoudnessMb: Int = 0,
    val configuredLoudnessMb: Int? = null,
)

/**
 * Single-owner serialized native audio-effect controller (Equalizer, BassBoost, LoudnessEnhancer).
 *
 * Concurrency model:
 * - All Binder IPC and native effect lifecycle mutations run sequentially on a dedicated
 *   single-threaded IO dispatcher (`Dispatchers.IO.limitedParallelism(1)`), never blocking Main
 *   and requiring zero `synchronized` locks.
 * - A monotonically increasing `sessionGeneration` token discards stale queued jobs across
 *   session replacement or release.
 * - User-requested 5-band EQ values are preserved untouched (no silent curve mutation).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AudioFxController {
    private val fxDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val fxScope = CoroutineScope(SupervisorJob() + fxDispatcher)
    private val sessionGeneration = AtomicLong(0L)

    private val _status = MutableStateFlow(AudioFxStatus())
    val status: StateFlow<AudioFxStatus> = _status.asStateFlow()

    // Owned exclusively by fxDispatcher
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var loudness: LoudnessEnhancer? = null
    private var boundSessionId: Int = 0
    private var requestedPreset: AudioEqPreset = AudioEqPreset.FLAT
    private var requestedCustomBandsDb: List<Int> = listOf(0, 0, 0, 0, 0)
    private var requestedLoudnessPercent: Int = 0

    // Cached hardware values to coalesce redundant Binder IPC
    private var lastAppliedBandLevelsMb: IntArray? = null
    private var lastAppliedEqEnabled: Boolean? = null
    private var lastAppliedBassStrength: Int? = null
    private var lastAppliedBassEnabled: Boolean? = null
    private var lastAppliedLoudnessMb: Int? = null
    private var lastAppliedLoudnessEnabled: Boolean? = null

    /** Reference 5-band anchor frequencies in Hertz (Hz). */
    private val anchorFreqHz = doubleArrayOf(60.0, 230.0, 910.0, 3600.0, 14000.0)

    fun attachSession(sessionId: Int) {
        val gen = sessionGeneration.get()
        fxScope.launch {
            if (gen != sessionGeneration.get()) return@launch
            if (sessionId <= 0) {
                if (boundSessionId == 0) {
                    _status.value = _status.value.copy(
                        eq = SingleEffectStatus(EffectAvailability.TEMPORARILY_UNAVAILABLE, false),
                        bass = SingleEffectStatus(EffectAvailability.TEMPORARILY_UNAVAILABLE, false),
                        loudness = SingleEffectStatus(EffectAvailability.TEMPORARILY_UNAVAILABLE, false),
                        configuredLoudnessMb = null,
                    )
                }
                return@launch
            }
            if (sessionId == boundSessionId) return@launch

            releaseHandlesOnOwner()
            boundSessionId = sessionId
            applyEqOnOwner()
            applyBassOnOwner()
            applyLoudnessOnOwner()
        }
    }

    fun applyEq(preset: AudioEqPreset, customBands: List<Int>) {
        val snapshotBands = if (customBands.size == 5) customBands.toList() else null
        val gen = sessionGeneration.get()
        fxScope.launch {
            if (gen != sessionGeneration.get()) return@launch
            requestedPreset = preset
            if (snapshotBands != null) {
                requestedCustomBandsDb = snapshotBands
            }
            if (boundSessionId <= 0) {
                _status.value = _status.value.copy(
                    eq = SingleEffectStatus(EffectAvailability.TEMPORARILY_UNAVAILABLE, false),
                    bass = SingleEffectStatus(EffectAvailability.TEMPORARILY_UNAVAILABLE, false),
                )
                return@launch
            }
            applyEqOnOwner()
            applyBassOnOwner()
        }
    }

    fun applyLoudness(percent: Int) {
        val clamped = percent.coerceIn(0, 100)
        val gen = sessionGeneration.get()
        fxScope.launch {
            if (gen != sessionGeneration.get()) return@launch
            requestedLoudnessPercent = clamped
            if (boundSessionId <= 0) {
                _status.value = _status.value.copy(
                    loudness = SingleEffectStatus(EffectAvailability.TEMPORARILY_UNAVAILABLE, false),
                    requestedLoudnessMb = clamped * 10,
                    configuredLoudnessMb = null,
                )
                return@launch
            }
            applyLoudnessOnOwner()
        }
    }

    fun release() {
        sessionGeneration.incrementAndGet()
        fxScope.launch {
            releaseHandlesOnOwner()
            boundSessionId = 0
            _status.value = AudioFxStatus(
                requestedLoudnessMb = requestedLoudnessPercent * 10,
            )
        }
    }

    private fun applyEqOnOwner() {
        val targetBands = if (requestedPreset == AudioEqPreset.CUSTOM) {
            requestedCustomBandsDb
        } else {
            requestedPreset.bandOffsetsDb.toList()
        }
        val shouldDisable = requestedPreset == AudioEqPreset.FLAT || targetBands.all { it == 0 }

        if (shouldDisable) {
            val eq = equalizer
            if (eq == null) {
                lastAppliedEqEnabled = false
                lastAppliedBandLevelsMb = null
                val prevAvail = _status.value.eq.availability
                _status.value = _status.value.copy(
                    eq = SingleEffectStatus(prevAvail, enabled = false),
                )
                return
            }
            if (lastAppliedEqEnabled == false) return
            try {
                if (!eq.hasControl()) {
                    _status.value = _status.value.copy(
                        eq = SingleEffectStatus(EffectAvailability.LOST_CONTROL, false),
                    )
                    return
                }
                val rc = eq.setEnabled(false)
                if (rc == AudioEffect.SUCCESS) {
                    lastAppliedEqEnabled = false
                    _status.value = _status.value.copy(
                        eq = SingleEffectStatus(EffectAvailability.SUPPORTED, false),
                    )
                } else {
                    _status.value = _status.value.copy(
                        eq = SingleEffectStatus(EffectAvailability.CONFIG_FAILED, eq.enabled),
                    )
                }
            } catch (_: Throwable) {
                _status.value = _status.value.copy(
                    eq = SingleEffectStatus(EffectAvailability.CONFIG_FAILED, false),
                )
            }
            return
        }

        val eq = equalizer ?: try {
            Equalizer(0, boundSessionId).also { equalizer = it }
        } catch (_: UnsupportedOperationException) {
            _status.value = _status.value.copy(
                eq = SingleEffectStatus(EffectAvailability.UNSUPPORTED, false),
            )
            return
        } catch (_: RuntimeException) {
            _status.value = _status.value.copy(
                eq = SingleEffectStatus(EffectAvailability.TEMPORARILY_UNAVAILABLE, false),
            )
            return
        }

        try {
            if (!eq.hasControl()) {
                _status.value = _status.value.copy(
                    eq = SingleEffectStatus(EffectAvailability.LOST_CONTROL, false),
                )
                return
            }
            val numBands = eq.numberOfBands.toInt()
            val range = eq.bandLevelRange
            if (numBands <= 0 || range == null || range.size < 2 || range[1] < range[0]) {
                _status.value = _status.value.copy(
                    eq = SingleEffectStatus(EffectAvailability.UNSUPPORTED, false),
                )
                return
            }
            val minLv = range[0].toInt()
            val maxLv = range[1].toInt()
            val computed = IntArray(numBands)
            var validBandCount = 0

            for (b in 0 until numBands) {
                val centerMilliHz = eq.getCenterFreq(b.toShort())
                if (centerMilliHz <= 0) continue
                validBandCount++
                val centerHz = centerMilliHz / 1000.0
                val db = interpolateDbLog(centerHz, targetBands)
                computed[b] = (db * 100.0).roundToInt().coerceIn(minLv, maxLv)
            }

            if (validBandCount == 0) {
                _status.value = _status.value.copy(
                    eq = SingleEffectStatus(EffectAvailability.UNSUPPORTED, false),
                )
                return
            }

            val prevBands = lastAppliedBandLevelsMb
            val bandsChanged = prevBands == null || !prevBands.contentEquals(computed)
            if (bandsChanged) {
                for (b in 0 until numBands) {
                    val centerMilliHz = eq.getCenterFreq(b.toShort())
                    if (centerMilliHz <= 0) continue
                    eq.setBandLevel(b.toShort(), computed[b].toShort())
                }
                lastAppliedBandLevelsMb = computed
            }

            if (lastAppliedEqEnabled != true || !eq.enabled) {
                val rc = eq.setEnabled(true)
                if (rc != AudioEffect.SUCCESS) {
                    val avail = if (!eq.hasControl()) EffectAvailability.LOST_CONTROL else EffectAvailability.CONFIG_FAILED
                    _status.value = _status.value.copy(eq = SingleEffectStatus(avail, false))
                    return
                }
                lastAppliedEqEnabled = true
            }

            _status.value = _status.value.copy(
                eq = SingleEffectStatus(EffectAvailability.SUPPORTED, eq.enabled),
            )
        } catch (_: UnsupportedOperationException) {
            runCatching { eq.release() }
            equalizer = null
            lastAppliedBandLevelsMb = null
            lastAppliedEqEnabled = null
            _status.value = _status.value.copy(
                eq = SingleEffectStatus(EffectAvailability.UNSUPPORTED, false),
            )
        } catch (_: RuntimeException) {
            val avail = if (runCatching { !eq.hasControl() }.getOrDefault(false)) {
                EffectAvailability.LOST_CONTROL
            } else {
                EffectAvailability.CONFIG_FAILED
            }
            _status.value = _status.value.copy(
                eq = SingleEffectStatus(avail, false),
            )
        }
    }

    private fun applyBassOnOwner() {
        val targetStrength = if (requestedPreset == AudioEqPreset.FLAT) {
            0
        } else if (requestedPreset == AudioEqPreset.CUSTOM) {
            0
        } else {
            requestedPreset.bassBoost.coerceIn(0, 1000)
        }

        if (targetStrength <= 0) {
            val bb = bassBoost
            if (bb == null) {
                lastAppliedBassEnabled = false
                lastAppliedBassStrength = 0
                val prevAvail = _status.value.bass.availability
                _status.value = _status.value.copy(
                    bass = SingleEffectStatus(prevAvail, enabled = false),
                )
                return
            }
            if (lastAppliedBassEnabled == false) return
            try {
                if (!bb.hasControl()) {
                    _status.value = _status.value.copy(
                        bass = SingleEffectStatus(EffectAvailability.LOST_CONTROL, false),
                    )
                    return
                }
                val rc = bb.setEnabled(false)
                if (rc == AudioEffect.SUCCESS) {
                    lastAppliedBassEnabled = false
                    _status.value = _status.value.copy(
                        bass = SingleEffectStatus(EffectAvailability.SUPPORTED, false),
                    )
                } else {
                    _status.value = _status.value.copy(
                        bass = SingleEffectStatus(EffectAvailability.CONFIG_FAILED, bb.enabled),
                    )
                }
            } catch (_: Throwable) {
                _status.value = _status.value.copy(
                    bass = SingleEffectStatus(EffectAvailability.CONFIG_FAILED, false),
                )
            }
            return
        }

        val bb = bassBoost ?: try {
            BassBoost(0, boundSessionId).also { bassBoost = it }
        } catch (_: UnsupportedOperationException) {
            _status.value = _status.value.copy(
                bass = SingleEffectStatus(EffectAvailability.UNSUPPORTED, false),
            )
            return
        } catch (_: RuntimeException) {
            _status.value = _status.value.copy(
                bass = SingleEffectStatus(EffectAvailability.TEMPORARILY_UNAVAILABLE, false),
            )
            return
        }

        try {
            if (!bb.strengthSupported) {
                runCatching { bb.release() }
                bassBoost = null
                lastAppliedBassStrength = null
                lastAppliedBassEnabled = null
                _status.value = _status.value.copy(
                    bass = SingleEffectStatus(EffectAvailability.UNSUPPORTED, false),
                )
                return
            }
            if (!bb.hasControl()) {
                _status.value = _status.value.copy(
                    bass = SingleEffectStatus(EffectAvailability.LOST_CONTROL, false),
                )
                return
            }
            if (lastAppliedBassStrength != targetStrength) {
                bb.setStrength(targetStrength.toShort())
                lastAppliedBassStrength = targetStrength
            }
            if (lastAppliedBassEnabled != true || !bb.enabled) {
                val rc = bb.setEnabled(true)
                if (rc != AudioEffect.SUCCESS) {
                    val avail = if (!bb.hasControl()) EffectAvailability.LOST_CONTROL else EffectAvailability.CONFIG_FAILED
                    _status.value = _status.value.copy(bass = SingleEffectStatus(avail, false))
                    return
                }
                lastAppliedBassEnabled = true
            }
            _status.value = _status.value.copy(
                bass = SingleEffectStatus(EffectAvailability.SUPPORTED, bb.enabled),
            )
        } catch (_: UnsupportedOperationException) {
            runCatching { bb.release() }
            bassBoost = null
            lastAppliedBassStrength = null
            lastAppliedBassEnabled = null
            _status.value = _status.value.copy(
                bass = SingleEffectStatus(EffectAvailability.UNSUPPORTED, false),
            )
        } catch (_: RuntimeException) {
            val avail = if (runCatching { !bb.hasControl() }.getOrDefault(false)) {
                EffectAvailability.LOST_CONTROL
            } else {
                EffectAvailability.CONFIG_FAILED
            }
            _status.value = _status.value.copy(
                bass = SingleEffectStatus(avail, false),
            )
        }
    }

    private fun applyLoudnessOnOwner() {
        val requestedMb = requestedLoudnessPercent * 10

        if (requestedMb <= 0) {
            val le = loudness
            if (le == null) {
                lastAppliedLoudnessMb = 0
                lastAppliedLoudnessEnabled = false
                val prevAvail = _status.value.loudness.availability
                _status.value = _status.value.copy(
                    loudness = SingleEffectStatus(prevAvail, enabled = false),
                    requestedLoudnessMb = 0,
                    configuredLoudnessMb = 0,
                )
                return
            }
            if (lastAppliedLoudnessEnabled == false && lastAppliedLoudnessMb == 0) return
            try {
                if (!le.hasControl()) {
                    _status.value = _status.value.copy(
                        loudness = SingleEffectStatus(EffectAvailability.LOST_CONTROL, false),
                        requestedLoudnessMb = 0,
                        configuredLoudnessMb = null,
                    )
                    return
                }
                le.setTargetGain(0)
                val rc = le.setEnabled(false)
                if (rc == AudioEffect.SUCCESS) {
                    lastAppliedLoudnessMb = 0
                    lastAppliedLoudnessEnabled = false
                    _status.value = _status.value.copy(
                        loudness = SingleEffectStatus(EffectAvailability.SUPPORTED, false),
                        requestedLoudnessMb = 0,
                        configuredLoudnessMb = 0,
                    )
                } else {
                    _status.value = _status.value.copy(
                        loudness = SingleEffectStatus(EffectAvailability.CONFIG_FAILED, le.enabled),
                        requestedLoudnessMb = 0,
                        configuredLoudnessMb = runCatching { le.targetGain.toInt() }.getOrNull(),
                    )
                }
            } catch (_: Throwable) {
                _status.value = _status.value.copy(
                    loudness = SingleEffectStatus(EffectAvailability.CONFIG_FAILED, false),
                    requestedLoudnessMb = 0,
                    configuredLoudnessMb = null,
                )
            }
            return
        }

        val le = loudness ?: try {
            LoudnessEnhancer(boundSessionId).also { loudness = it }
        } catch (_: UnsupportedOperationException) {
            _status.value = _status.value.copy(
                loudness = SingleEffectStatus(EffectAvailability.UNSUPPORTED, false),
                requestedLoudnessMb = requestedMb,
                configuredLoudnessMb = null,
            )
            return
        } catch (_: RuntimeException) {
            _status.value = _status.value.copy(
                loudness = SingleEffectStatus(EffectAvailability.TEMPORARILY_UNAVAILABLE, false),
                requestedLoudnessMb = requestedMb,
                configuredLoudnessMb = null,
            )
            return
        }

        try {
            if (!le.hasControl()) {
                _status.value = _status.value.copy(
                    loudness = SingleEffectStatus(EffectAvailability.LOST_CONTROL, false),
                    requestedLoudnessMb = requestedMb,
                    configuredLoudnessMb = null,
                )
                return
            }
            if (lastAppliedLoudnessMb != requestedMb) {
                // Maps 0..100% -> 0..1000 mB requested target gain; actual loudness and dynamic
                // limiting behavior depend on the platform LoudnessEnhancer implementation.
                le.setTargetGain(requestedMb)
                lastAppliedLoudnessMb = requestedMb
            }
            if (lastAppliedLoudnessEnabled != true || !le.enabled) {
                val rc = le.setEnabled(true)
                if (rc != AudioEffect.SUCCESS) {
                    val avail = if (!le.hasControl()) EffectAvailability.LOST_CONTROL else EffectAvailability.CONFIG_FAILED
                    _status.value = _status.value.copy(
                        loudness = SingleEffectStatus(avail, false),
                        requestedLoudnessMb = requestedMb,
                        configuredLoudnessMb = null,
                    )
                    return
                }
                lastAppliedLoudnessEnabled = true
            }
            val configuredMb = runCatching { le.targetGain.toInt() }.getOrNull()
            _status.value = _status.value.copy(
                loudness = SingleEffectStatus(EffectAvailability.SUPPORTED, le.enabled),
                requestedLoudnessMb = requestedMb,
                configuredLoudnessMb = configuredMb,
            )
        } catch (_: UnsupportedOperationException) {
            runCatching { le.release() }
            loudness = null
            lastAppliedLoudnessMb = null
            lastAppliedLoudnessEnabled = null
            _status.value = _status.value.copy(
                loudness = SingleEffectStatus(EffectAvailability.UNSUPPORTED, false),
                requestedLoudnessMb = requestedMb,
                configuredLoudnessMb = null,
            )
        } catch (_: RuntimeException) {
            val avail = if (runCatching { !le.hasControl() }.getOrDefault(false)) {
                EffectAvailability.LOST_CONTROL
            } else {
                EffectAvailability.CONFIG_FAILED
            }
            _status.value = _status.value.copy(
                loudness = SingleEffectStatus(avail, false),
                requestedLoudnessMb = requestedMb,
                configuredLoudnessMb = null,
            )
        }
    }

    /**
     * Logarithmic (octave-space) interpolation across our 5 anchor frequencies in Hz.
     * Endpoint-clamped and guarded against non-positive frequencies.
     */
    private fun interpolateDbLog(freqHz: Double, bands: List<Int>): Double {
        if (bands.size != anchorFreqHz.size || !freqHz.isFinite() || freqHz <= 0.0) return 0.0
        if (freqHz <= anchorFreqHz.first()) return bands.first().toDouble()
        if (freqHz >= anchorFreqHz.last()) return bands.last().toDouble()

        val logF = ln(freqHz)
        for (i in 0 until anchorFreqHz.lastIndex) {
            val f0 = anchorFreqHz[i]
            val f1 = anchorFreqHz[i + 1]
            if (freqHz in f0..f1) {
                val denom = ln(f1) - ln(f0)
                if (denom <= 0.0) return bands[i].toDouble()
                val t = ((logF - ln(f0)) / denom).coerceIn(0.0, 1.0)
                return bands[i] + (bands[i + 1] - bands[i]) * t
            }
        }
        return 0.0
    }

    private fun releaseHandlesOnOwner() {
        runCatching { equalizer?.release() }
        runCatching { bassBoost?.release() }
        runCatching { loudness?.release() }
        equalizer = null
        bassBoost = null
        loudness = null
        lastAppliedBandLevelsMb = null
        lastAppliedEqEnabled = null
        lastAppliedBassStrength = null
        lastAppliedBassEnabled = null
        lastAppliedLoudnessMb = null
        lastAppliedLoudnessEnabled = null
    }
}
