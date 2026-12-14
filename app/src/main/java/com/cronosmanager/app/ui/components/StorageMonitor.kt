package com.cronosmanager.app.ui.components

import android.os.StatFs

/** Free and total space of the storage volume that holds a path. */
data class VolumeSpace(val total: Long, val free: Long) {
    val used: Long get() = (total - free).coerceAtLeast(0L)
    val usedFraction: Float
        get() = if (total <= 0L) 0f else (used.toFloat() / total.toFloat()).coerceIn(0f, 1f)
}

/** Reads the volume's space, or null when the path is not on a readable volume. */
fun volumeSpace(path: String): VolumeSpace? = runCatching {
    val stat = StatFs(path)
    VolumeSpace(total = stat.totalBytes, free = stat.availableBytes)
}.getOrNull()
