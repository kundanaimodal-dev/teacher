package com.fastbrowser.app.downloader

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

class SegmentWorker(
    private val context: Context,
    private val client: OkHttpClient = buildFastClient(context)
) {
    private val segmentCount = 16
    private val minSegmentedBytes = 64 * 1024L
    private val progressThrottleMs = 250L
    private val ioBufferSize = 64 * 1024
    private val reconnectIntervalMs = 15_000L
    private val maxSegmentRetries = 3

    private class RangeNotSupportedException : Exception()

    suspend fun download(
        task: DownloadTask,
        isPaused: () -> Boolean,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ): DownloadStatus = withContext(Dispatchers.IO) {
        try {
            val (supportsRanges, contentLength) = probeServer(task)

            if (supportsRanges && contentLength >= minSegmentedBytes) {
                try {
                    downloadSegmented(
                        task = task,
                        totalBytes = contentLength,
                        isPaused = isPaused,
                        onProgress = onProgress
                    )
                } catch (_: RangeNotSupportedException) {
                    File(context.cacheDir, "dl_${task.id}").deleteRecursively()
                    downloadSingleStream(
                        task = task,
                        totalBytes = contentLength,
                        isPaused = isPaused,
                        onProgress = onProgress
                    )
                }
            } else {
                downloadSingleStream(
                    task = task,
                    totalBytes = contentLength,
                    isPaused = isPaused,
                    onProgress = onProgress
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isPaused()) DownloadStatus.PAUSED else DownloadStatus.FAILED
        }
    }

    fun cleanup(taskId: String) {
        File(context.cacheDir, "dl_$taskId").deleteRecursively()
        File(context.cacheDir, "single_$taskId.part").delete()
    }

    private fun probeServer(task: DownloadTask): Pair<Boolean, Long> {
        return runCatching {
            val rangeProbe = buildRequest(task.url, task.headers)
                .get()
                .addHeader("Range", "bytes=0-0")
                .addHeader("Connection", "close")
                .build()

            client.newCall(rangeProbe).execute().use { response ->
                if (response.code == 206) {
                    val total = response.header("Content-Range")
                        ?.substringAfter("/")
                        ?.toLongOrNull() ?: -1L
                    if (total > 0L) {
                        return@runCatching true to total
                    }
                }
                if (!response.isSuccessful) {
                    return@runCatching false to -1L
                }
                val length = response.header("Content-Length")?.toLongOrNull() ?: -1L
                false to length
            }
        }.getOrDefault(false to -1L)
    }

    private suspend fun downloadSegmented(
        task: DownloadTask,
        totalBytes: Long,
        isPaused: () -> Boolean,
        onProgress: (Long, Long) -> Unit
    ): DownloadStatus = coroutineScope {
        val partDir = File(context.cacheDir, "dl_${task.id}").apply { mkdirs() }
        val segmentSize = totalBytes / segmentCount
        val totalDownloaded = AtomicLong(0L)
        val lastEmitMs = AtomicLong(0L)

        val existingBytes = (0 until segmentCount).sumOf { index ->
            val partFile = File(partDir, "part_$index")
            if (partFile.exists()) partFile.length() else 0L
        }
        totalDownloaded.set(existingBytes)
        onProgress(existingBytes, totalBytes)

        val jobs = (0 until segmentCount).map { index ->
            async {
                val startByte = index * segmentSize
                val endByte = if (index == segmentCount - 1) totalBytes - 1 else (startByte + segmentSize - 1)
                val expectedLength = (endByte - startByte) + 1
                val partFile = File(partDir, "part_$index")
                var alreadyDownloaded = if (partFile.exists()) {
                    partFile.length().coerceAtMost(expectedLength)
                } else {
                    0L
                }
                var retryCount = 0

                while (startByte + alreadyDownloaded <= endByte && !isPaused()) {
                    val resumeStart = startByte + alreadyDownloaded
                    val request = buildRequest(task.url, task.headers)
                        .addHeader("Range", "bytes=$resumeStart-$endByte")
                        .addHeader("Connection", "close")
                        .build()

                    val connStartMs = System.currentTimeMillis()
                    var shouldReconnect = false
                    val call = client.newCall(request)

                    try {
                        call.execute().use { response ->
                            if (response.code == 200) {
                                throw RangeNotSupportedException()
                            }
                            if (response.code != 206) {
                                throw IllegalStateException("Segment $index failed: ${response.code}")
                            }
                            val body = response.body
                                ?: throw IllegalStateException("Empty body for segment $index")
                            val appendMode = alreadyDownloaded > 0L

                            body.byteStream().use { input ->
                                FileOutputStream(partFile, appendMode).use { output ->
                                    val buffer = ByteArray(ioBufferSize)
                                    var read: Int
                                    while (input.read(buffer).also { read = it } != -1) {
                                        if (isPaused()) {
                                            output.flush()
                                            call.cancel()
                                            return@async
                                        }
                                        output.write(buffer, 0, read)
                                        alreadyDownloaded += read.toLong()
                                        retryCount = 0
                                        val current = totalDownloaded.addAndGet(read.toLong())
                                        emitThrottledProgress(current, totalBytes, lastEmitMs, onProgress)

                                        if (System.currentTimeMillis() - connStartMs >= reconnectIntervalMs &&
                                            startByte + alreadyDownloaded <= endByte
                                        ) {
                                            shouldReconnect = true
                                            output.flush()
                                            call.cancel()
                                            break
                                        }
                                    }
                                }
                            }
                        }
                    } catch (e: IOException) {
                        if (isPaused()) return@async
                        if (shouldReconnect) {
                            continue
                        }
                        retryCount++
                        if (retryCount > maxSegmentRetries) {
                            throw e
                        }
                    }
                }
            }
        }

        jobs.awaitAll()

        if (isPaused()) {
            onProgress(totalDownloaded.get(), totalBytes)
            return@coroutineScope DownloadStatus.PAUSED
        }

        val partFiles = (0 until segmentCount).map { File(partDir, "part_$it") }
        writeToPublicDownloads(task.fileName, partFiles)
        partDir.deleteRecursively()
        onProgress(totalBytes, totalBytes)
        DownloadStatus.COMPLETED
    }

    private fun downloadSingleStream(
        task: DownloadTask,
        totalBytes: Long,
        isPaused: () -> Boolean,
        onProgress: (Long, Long) -> Unit
    ): DownloadStatus {
        val tempFile = File(context.cacheDir, "single_${task.id}.part")
        val lastEmitMs = AtomicLong(0L)

        val request = buildRequest(task.url, task.headers).build()
        var resolvedTotal = totalBytes
        var downloaded = 0L

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return DownloadStatus.FAILED
            val body = response.body ?: return DownloadStatus.FAILED
            if (resolvedTotal <= 0L) {
                resolvedTotal = body.contentLength()
            }

            onProgress(0L, resolvedTotal)

            body.byteStream().use { input ->
                FileOutputStream(tempFile, false).use { output ->
                    val buffer = ByteArray(ioBufferSize)
                    var read: Int
                    while (input.read(buffer).also { read = it } != -1) {
                        if (isPaused()) {
                            onProgress(downloaded, resolvedTotal)
                            return DownloadStatus.PAUSED
                        }
                        output.write(buffer, 0, read)
                        downloaded += read
                        emitThrottledProgress(downloaded, resolvedTotal, lastEmitMs, onProgress)
                    }
                }
            }
        }

        writeToPublicDownloads(task.fileName, listOf(tempFile))
        tempFile.delete()
        val finalTotal = if (resolvedTotal > 0L) resolvedTotal else downloaded
        onProgress(downloaded, finalTotal)
        return DownloadStatus.COMPLETED
    }

    private fun emitThrottledProgress(
        downloaded: Long,
        total: Long,
        lastEmitMs: AtomicLong,
        onProgress: (Long, Long) -> Unit
    ) {
        val now = System.currentTimeMillis()
        val prev = lastEmitMs.get()
        if (now - prev >= progressThrottleMs && lastEmitMs.compareAndSet(prev, now)) {
            onProgress(downloaded, total)
        }
    }

    private fun writeToPublicDownloads(rawFileName: String, sourceFiles: List<File>) {
        val safeName = sanitizeFileName(rawFileName)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            writeViaMediaStore(safeName, sourceFiles)
        } else {
            writeLegacyDownloads(safeName, sourceFiles)
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun writeViaMediaStore(fileName: String, sourceFiles: List<File>) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }

        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Failed to create MediaStore entry for $fileName")

        try {
            resolver.openOutputStream(uri)?.use { output ->
                copyFilesToStream(sourceFiles, output)
            } ?: throw IllegalStateException("Failed to open output stream for $uri")

            val completedValues = ContentValues().apply {
                put(MediaStore.Downloads.IS_PENDING, 0)
            }
            resolver.update(uri, completedValues, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    @Suppress("DEPRECATION")
    private fun writeLegacyDownloads(fileName: String, sourceFiles: List<File>) {
        val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        downloadsDir.mkdirs()
        val finalFile = uniqueFile(downloadsDir, fileName)
        FileOutputStream(finalFile).use { output ->
            copyFilesToStream(sourceFiles, output)
        }
    }

    private fun copyFilesToStream(sourceFiles: List<File>, output: OutputStream) {
        val buffer = ByteArray(ioBufferSize)
        for (file in sourceFiles) {
            if (!file.exists()) continue
            FileInputStream(file).use { input ->
                var read: Int
                while (input.read(buffer).also { read = it } != -1) {
                    output.write(buffer, 0, read)
                }
            }
        }
        output.flush()
    }

    private fun uniqueFile(dir: File, fileName: String): File {
        var candidate = File(dir, fileName)
        if (!candidate.exists()) return candidate
        val base = fileName.substringBeforeLast('.', fileName)
        val ext = fileName.substringAfterLast('.', "")
        var count = 1
        while (candidate.exists()) {
            val numbered = if (ext.isNotEmpty()) "${base}_$count.$ext" else "${base}_$count"
            candidate = File(dir, numbered)
            count++
        }
        return candidate
    }

    private fun sanitizeFileName(rawName: String): String {
        val cleaned = rawName.trim().replace(Regex("[\\\\/:*?\"<>|]"), "_")
        return cleaned.ifBlank { "download.bin" }
    }

    private fun buildRequest(url: String, headers: DownloadHeaders): Request.Builder {
        return Request.Builder()
            .url(url)
            .apply {
                if (headers.cookie.isNotBlank()) addHeader("Cookie", headers.cookie)
                if (headers.userAgent.isNotBlank()) addHeader("User-Agent", headers.userAgent)
                if (headers.referer.isNotBlank()) addHeader("Referer", headers.referer)
            }
    }

    companion object {
        private fun buildFastClient(context: Context): OkHttpClient {
            val dispatcher = Dispatcher().apply {
                maxRequests = 64
                maxRequestsPerHost = 16
            }
            return OkHttpClient.Builder()
                .dispatcher(dispatcher)
                .protocols(listOf(Protocol.HTTP_1_1))
                .connectionPool(ConnectionPool(16, 5, TimeUnit.MINUTES))
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .build()
        }
    }
}
