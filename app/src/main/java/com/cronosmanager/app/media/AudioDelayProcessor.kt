package com.cronosmanager.app.media

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer

/**
 * Custom Media3 PCM ring-buffer processor supporting real positive audio delay (0..2000ms)
 * for syncing Bluetooth headphones or out-of-sync video containers without dropping frames.
 */
@OptIn(UnstableApi::class)
class AudioDelayProcessor : BaseAudioProcessor() {
    @Volatile
    private var delayMs: Long = 0L

    private var ringBuffer: ByteArray = ByteArray(0)
    private var writePos: Int = 0
    private var readPos: Int = 0
    private var bufferedBytes: Int = 0
    private var targetDelayBytes: Int = 0
    private var bytesPerFrame: Int = 4

    fun setDelayMs(ms: Long) {
        val clamped = ms.coerceIn(0L, 2000L)
        if (clamped == delayMs) return
        delayMs = clamped
        recomputeTargetDelay()
    }

    fun getDelayMs(): Long = delayMs

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        bytesPerFrame = (inputAudioFormat.channelCount * 2).coerceAtLeast(2)
        val maxDelayBytes = ((inputAudioFormat.sampleRate * 2.1).toInt() * bytesPerFrame)
        ringBuffer = ByteArray(maxDelayBytes)
        recomputeTargetDelay()
        return inputAudioFormat
    }

    private fun recomputeTargetDelay() {
        val fmt = inputAudioFormat
        if (fmt == AudioProcessor.AudioFormat.NOT_SET || fmt.sampleRate <= 0) {
            targetDelayBytes = 0
            return
        }
        val frames = ((fmt.sampleRate.toLong() * delayMs) / 1000L).toInt()
        targetDelayBytes = (frames * bytesPerFrame).coerceIn(0, ringBuffer.size)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        val currentTarget = targetDelayBytes
        if (currentTarget == 0 || ringBuffer.isEmpty()) {
            val out = replaceOutputBuffer(remaining)
            out.put(inputBuffer)
            out.flip()
            return
        }

        val out = replaceOutputBuffer(remaining)
        val cap = ringBuffer.size
        var written = 0
        while (written < remaining) {
            val b = inputBuffer.get()
            ringBuffer[writePos] = b
            writePos = (writePos + 1) % cap
            if (bufferedBytes < currentTarget) {
                bufferedBytes++
                out.put(0.toByte())
            } else {
                out.put(ringBuffer[readPos])
                readPos = (readPos + 1) % cap
            }
            written++
        }
        out.flip()
    }

    override fun onFlush() {
        writePos = 0
        readPos = 0
        bufferedBytes = 0
    }

    override fun onReset() {
        onFlush()
        ringBuffer = ByteArray(0)
        targetDelayBytes = 0
    }
}
