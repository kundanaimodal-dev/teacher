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

data class DownloadTask(
    val id: String,
    val url: String,
    val fileName: String,
    val totalBytes: Long = 0L,
    val downloadedBytes: Long = 0L,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val activeSegments: Int = 1,
    val chunkProgress: List<Float> = emptyList(),
    val headers: DownloadHeaders = DownloadHeaders()
)
