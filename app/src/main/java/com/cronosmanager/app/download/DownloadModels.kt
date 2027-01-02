package com.cronosmanager.app.download

import kotlinx.serialization.Serializable

@Serializable
enum class DownloadStatus {
    QUEUED,
    PROBING,
    RUNNING,
    PAUSED,
    FINALIZING,
    COMPLETED,
    FAILED,
    CANCELLED,
}

@Serializable
enum class DownloadErrorCode {
    NETWORK_ERROR,
    TIMEOUT,
    HTTP_ERROR,
    LINK_EXPIRED,
    OFFLINE,
    RANGE_UNSATISFIABLE,
    INSUFFICIENT_STORAGE,
    PERMISSION_DENIED,
    FILE_IO_ERROR,
    CHECKSUM_MISMATCH,
    FINALIZATION_FAILED,
    INVALID_URL,
    UNKNOWN,
}

@Serializable
data class SegmentState(
    val id: Int,
    val start: Long,
    val end: Long,
    val committedOffset: Long,
) {
    val totalBytes: Long get() = if (end >= start) (end - start + 1L) else 0L
    val downloadedBytes: Long get() = (committedOffset - start).coerceAtLeast(0L)
    val isComplete: Boolean get() = end >= start && committedOffset > end
    val remainingBytes: Long get() = if (end >= start) (end + 1L - committedOffset).coerceAtLeast(0L) else 0L
}

@Serializable
data class DownloadItem(
    val id: String,
    val url: String,
    val finalUrl: String = url,
    val fileName: String,
    val destinationDir: String,
    val isSafDestination: Boolean = false,
    val outputPath: String? = null,
    val stagingPath: String? = null,
    val pendingSafUri: String? = null,
    val mimeType: String? = null,
    val totalBytes: Long = -1L,
    val downloadedBytes: Long = 0L,
    val supportsRange: Boolean = false,
    val strongValidator: String? = null,
    val maxConnections: Int = 4,
    val priority: Int = 0,
    val wifiOnly: Boolean = false,
    val expectedSha256: String? = null,
    val requestHeaders: Map<String, String> = emptyMap(),
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val segments: List<SegmentState> = emptyList(),
    val errorCode: DownloadErrorCode? = null,
    val errorMessage: String? = null,
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis(),
    val completedAtMs: Long? = null,
) {
    val fraction: Float
        get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f

    val isActive: Boolean
        get() = status == DownloadStatus.PROBING ||
            status == DownloadStatus.RUNNING ||
            status == DownloadStatus.FINALIZING
}

data class DownloadProgressSnapshot(
    val id: String,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val speedBps: Long,
    val etaSeconds: Long?,
    val activeConnections: Int,
)

data class DownloadSummaryState(
    val activeCount: Int = 0,
    val queuedCount: Int = 0,
    val pausedCount: Int = 0,
    val failedCount: Int = 0,
    val completedCount: Int = 0,
    val totalSpeedBps: Long = 0L,
) {
    val hasActiveWork: Boolean get() = activeCount > 0
}

@Serializable
data class DownloadStorePayload(
    val version: Int = 1,
    val items: List<DownloadItem> = emptyList(),
)

data class DownloadRequestSpec(
    val url: String,
    val suggestedFileName: String? = null,
    val destinationDir: String? = null,
    val mimeType: String? = null,
    val maxConnections: Int = 4,
    val wifiOnly: Boolean = false,
    val expectedSha256: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val startImmediately: Boolean = true,
)
