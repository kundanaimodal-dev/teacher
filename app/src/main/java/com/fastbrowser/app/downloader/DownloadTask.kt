package com.fastbrowser.app.downloader

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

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

object DownloadStore {
    private const val PREFS_NAME = "fastbrowser_downloads_store"
    private const val KEY_TASKS_JSON = "tasks_json"

    fun load(context: Context): List<DownloadTask> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_TASKS_JSON, null)
            ?: return emptyList()

        return runCatching {
            val arr = JSONArray(raw)
            val result = mutableListOf<DownloadTask>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id")
                val url = obj.optString("url")
                if (id.isBlank() || url.isBlank()) continue
                val statusName = obj.optString("status", DownloadStatus.PAUSED.name)
                val status = DownloadStatus.entries.firstOrNull { it.name == statusName }
                    ?: DownloadStatus.PAUSED
                val headersObj = obj.optJSONObject("headers")
                val headers = DownloadHeaders(
                    cookie = headersObj?.optString("cookie").orEmpty(),
                    userAgent = headersObj?.optString("userAgent").orEmpty(),
                    referer = headersObj?.optString("referer").orEmpty()
                )
                result.add(
                    DownloadTask(
                        id = id,
                        url = url,
                        fileName = obj.optString("fileName").ifBlank { "download.bin" },
                        totalBytes = obj.optLong("totalBytes", 0L),
                        downloadedBytes = obj.optLong("downloadedBytes", 0L),
                        status = status,
                        activeSegments = obj.optInt("activeSegments", 1),
                        headers = headers
                    )
                )
            }
            result
        }.getOrDefault(emptyList())
    }

    fun save(context: Context, tasks: List<DownloadTask>) {
        runCatching {
            val arr = JSONArray()
            tasks.forEach { task ->
                val headersObj = JSONObject().apply {
                    put("cookie", task.headers.cookie)
                    put("userAgent", task.headers.userAgent)
                    put("referer", task.headers.referer)
                }
                arr.put(
                    JSONObject().apply {
                        put("id", task.id)
                        put("url", task.url)
                        put("fileName", task.fileName)
                        put("totalBytes", task.totalBytes)
                        put("downloadedBytes", task.downloadedBytes)
                        put("status", task.status.name)
                        put("activeSegments", task.activeSegments)
                        put("headers", headersObj)
                    }
                )
            }
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_TASKS_JSON, arr.toString())
                .commit()
        }
    }
}
