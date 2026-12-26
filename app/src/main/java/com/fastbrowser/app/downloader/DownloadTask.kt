package com.fastbrowser.app.downloader

enum class DownloadStatus {
    QUEUED,
    DOWNLOADING,
    MERGING,
    PAUSED,
    COMPLETED,
    FAILED
}

data class DownloadHeaders(
    val cookie: String = "",
    val userAgent: String = "",
    val referer: String = ""
)

data class ChunkProgress(
    val index: Int,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val isMerged: Boolean = false
) {
    val fraction: Float
        get() = if (totalBytes > 0L) {
            (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
}

data class DownloadTask(
    val id: String,
    val url: String,
    val fileName: String,
    val totalBytes: Long = 0L,
    val downloadedBytes: Long = 0L,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val headers: DownloadHeaders = DownloadHeaders(),
    val chunks: List<ChunkProgress> = emptyList(),
    val mergedChunksCount: Int = 0,
    val mergeProgressBytes: Long = 0L
)
