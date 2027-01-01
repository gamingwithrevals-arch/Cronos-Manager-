package com.cronosmanager.app.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.File

data class AudioTrackMeta(
    val path: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val bitrateKbps: Int,
    val artwork: ImageBitmap?,
    val artworkBitmap: Bitmap?,
)

/**
 * Bounded 16 MB LRU cache with inSampleSize downsampling (max 512px) to prevent
 * OOM / GC spikes when browsing or skipping through high-res embedded album covers.
 */
object ArtworkCache {
    private const val MAX_ART_PX = 512
    private const val CACHE_BYTES = 16 * 1024 * 1024

    private val bitmapCache = object : LruCache<String, Bitmap>(CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount.coerceAtLeast(1)
    }

    private val metaCache = LruCache<String, AudioTrackMeta>(200)

    fun peekMeta(path: String): AudioTrackMeta? = metaCache.get(path)

    fun invalidate(path: String) {
        metaCache.remove(path)
        bitmapCache.remove(path)
    }

    fun loadMeta(file: File): AudioTrackMeta {
        val key = file.absolutePath
        metaCache.get(key)?.let { return it }

        val mmr = MediaMetadataRetriever()
        val result = try {
            mmr.setDataSource(key)
            val title = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                ?.takeIf { it.isNotBlank() } ?: file.nameWithoutExtension
            val artist = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST).orEmpty()
            val album = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM).orEmpty()
            val durationMs = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val bitrateKbps = (mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull() ?: 0) / 1000
            val bmp = bitmapCache.get(key) ?: mmr.embeddedPicture?.let { decodeDownsampled(it) }?.also {
                bitmapCache.put(key, it)
            }
            AudioTrackMeta(
                path = key,
                title = title,
                artist = artist,
                album = album,
                durationMs = durationMs,
                bitrateKbps = bitrateKbps,
                artwork = bmp?.asImageBitmap(),
                artworkBitmap = bmp,
            )
        } catch (_: Throwable) {
            AudioTrackMeta(
                path = key,
                title = file.nameWithoutExtension,
                artist = "",
                album = "",
                durationMs = 0L,
                bitrateKbps = 0,
                artwork = null,
                artworkBitmap = null,
            )
        } finally {
            runCatching { mmr.release() }
        }
        metaCache.put(key, result)
        return result
    }

    private fun decodeDownsampled(bytes: ByteArray): Bitmap? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (bounds.outWidth / sample > MAX_ART_PX || bounds.outHeight / sample > MAX_ART_PX) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        }.getOrNull()
    }
}
