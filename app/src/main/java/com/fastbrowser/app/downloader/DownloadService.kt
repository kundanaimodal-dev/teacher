package com.fastbrowser.app.downloader

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

class DownloadService : Service() {

    companion object {
        const val CHANNEL_ID = "fastbrowser_downloads"
        const val NOTIFICATION_ID = 1001

        const val ACTION_START = "com.fastbrowser.app.ACTION_START_DOWNLOAD"
        const val ACTION_PAUSE = "com.fastbrowser.app.ACTION_PAUSE_DOWNLOAD"
        const val ACTION_RESUME = "com.fastbrowser.app.ACTION_RESUME_DOWNLOAD"
        const val ACTION_CANCEL = "com.fastbrowser.app.ACTION_CANCEL_DOWNLOAD"

        const val EXTRA_TASK_ID = "task_id"
        const val EXTRA_URL = "url"
        const val EXTRA_FILE_NAME = "file_name"
        const val EXTRA_COOKIE = "cookie"
        const val EXTRA_USER_AGENT = "user_agent"
        const val EXTRA_REFERER = "referer"

        private val _tasks = MutableStateFlow<List<DownloadTask>>(emptyList())
        val tasks: StateFlow<List<DownloadTask>> = _tasks.asStateFlow()
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val pausedFlags = ConcurrentHashMap<String, Boolean>()
    private val lastNotificationMs = AtomicLong(0L)
    private lateinit var segmentWorker: SegmentWorker

    override fun onCreate() {
        super.onCreate()
        segmentWorker = SegmentWorker(applicationContext)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundWithNotification("Preparing download...", 0)

        when (intent?.action) {
            ACTION_START -> {
                val id = intent.getStringExtra(EXTRA_TASK_ID)
                val url = intent.getStringExtra(EXTRA_URL)
                if (id.isNullOrBlank() || url.isNullOrBlank()) {
                    stopForegroundIfIdle()
                    return START_NOT_STICKY
                }
                val fileName = intent.getStringExtra(EXTRA_FILE_NAME)
                    ?.takeIf { it.isNotBlank() }
                    ?: "download.bin"
                val headers = DownloadHeaders(
                    cookie = intent.getStringExtra(EXTRA_COOKIE).orEmpty(),
                    userAgent = intent.getStringExtra(EXTRA_USER_AGENT).orEmpty(),
                    referer = intent.getStringExtra(EXTRA_REFERER).orEmpty()
                )
                val task = DownloadTask(
                    id = id,
                    url = url,
                    fileName = fileName,
                    status = DownloadStatus.QUEUED,
                    headers = headers
                )
                enqueueTask(task)
            }
            ACTION_PAUSE -> {
                val id = intent.getStringExtra(EXTRA_TASK_ID)
                if (!id.isNullOrBlank()) {
                    pausedFlags[id] = true
                    updateTaskStatus(id, DownloadStatus.PAUSED)
                }
                stopForegroundIfIdle()
            }
            ACTION_RESUME -> {
                val id = intent.getStringExtra(EXTRA_TASK_ID)
                val existing = id?.let { targetId -> _tasks.value.find { it.id == targetId } }
                if (existing == null) {
                    stopForegroundIfIdle()
                    return START_NOT_STICKY
                }
                pausedFlags[existing.id] = false
                startDownloadJob(existing)
            }
            ACTION_CANCEL -> {
                val id = intent.getStringExtra(EXTRA_TASK_ID)
                if (!id.isNullOrBlank()) {
                    pausedFlags[id] = true
                    activeJobs.remove(id)?.cancel()
                    _tasks.update { list -> list.filterNot { it.id == id } }
                    serviceScope.launch { segmentWorker.cleanup(id) }
                }
                stopForegroundIfIdle()
            }
            else -> {
                stopForegroundIfIdle()
            }
        }

        return START_NOT_STICKY
    }

    private fun enqueueTask(task: DownloadTask) {
        _tasks.update { current ->
            if (current.any { it.id == task.id }) current else current + task
        }
        pausedFlags[task.id] = false
        startDownloadJob(task)
    }

    private fun startDownloadJob(task: DownloadTask) {
        activeJobs.remove(task.id)?.cancel()
        updateTaskStatus(task.id, DownloadStatus.DOWNLOADING)

        lateinit var launchedJob: Job
        launchedJob = serviceScope.launch {
            val resultStatus = segmentWorker.download(
                task = task,
                isPaused = { pausedFlags[task.id] == true },
                onModeDetected = { segments ->
                    updateTaskSegments(task.id, segments)
                },
                onStatusChange = { status ->
                    updateTaskStatus(task.id, status)
                    if (status == DownloadStatus.MERGING) {
                        updateNotificationThrottled("Merging chunks: ${task.fileName}", 100)
                    }
                },
                onProgress = { downloaded, total, chunkProgress ->
                    updateTaskProgress(task.id, downloaded, total, chunkProgress)
                    val percent = if (total > 0L) ((downloaded * 100L) / total).toInt().coerceIn(0, 100) else 0
                    updateNotificationThrottled("Downloading ${task.fileName}", percent)
                }
            )
            if (activeJobs[task.id] == launchedJob) {
                activeJobs.remove(task.id)
                updateTaskStatus(task.id, resultStatus)
                stopForegroundIfIdle()
            }
        }
        activeJobs[task.id] = launchedJob
    }

    private fun stopForegroundIfIdle() {
        val hasRunning = _tasks.value.any {
            it.status == DownloadStatus.DOWNLOADING ||
                it.status == DownloadStatus.MERGING ||
                it.status == DownloadStatus.QUEUED
        }
        if (!hasRunning && activeJobs.isEmpty()) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun updateTaskSegments(id: String, segments: Int) {
        _tasks.update { list ->
            list.map {
                if (it.id == id) it.copy(activeSegments = segments) else it
            }
        }
    }

    private fun updateTaskProgress(
        id: String,
        downloaded: Long,
        total: Long,
        chunkProgress: List<Float>
    ) {
        _tasks.update { list ->
            list.map {
                if (it.id == id) {
                    it.copy(
                        downloadedBytes = downloaded,
                        totalBytes = total,
                        chunkProgress = chunkProgress
                    )
                } else {
                    it
                }
            }
        }
    }

    private fun updateTaskStatus(id: String, status: DownloadStatus) {
        _tasks.update { list ->
            list.map { if (it.id == id) it.copy(status = status) else it }
        }
    }

    private fun startForegroundWithNotification(text: String, progress: Int) {
        val notification = buildNotification(text, progress)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotificationThrottled(text: String, progress: Int) {
        val now = System.currentTimeMillis()
        val prev = lastNotificationMs.get()
        if (now - prev >= 500L && lastNotificationMs.compareAndSet(prev, now)) {
            val manager = getSystemService(NotificationManager::class.java)
            manager.notify(NOTIFICATION_ID, buildNotification(text, progress))
        }
    }

    private fun buildNotification(text: String, progress: Int): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("FastBrowser")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOngoing(true)
            .setSilent(true)
            .setProgress(100, progress, progress == 0)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Downloads",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                setSound(null, null)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
    }
}
