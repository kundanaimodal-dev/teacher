package com.fastbrowser.app.downloader

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.annotation.RequiresApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.dnsoverhttps.DnsOverHttps
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.InetAddress
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicLongArray

class SegmentWorker(
    private val context: Context,
    private val client: OkHttpClient = buildFastClient()
) {
    private val segmentCount = 16
    private val bufferSize = 256 * 1024 // 256 KB network I/O buffer
    private val mergeBufferSize = 1024 * 1024 // 1 MB merge buffer
    private val minSegmentedBytes = 64 * 1024L
    private val progressThrottleMs = 500L

    // Hardcoded 10-second connection refresh (cut & resume) + 5-second stall watchdog
    private val baseRefreshIntervalMs = 10_000L
    private val refreshStaggerMs = 400L
    private val stallTimeoutMs = 5_000L
    private val maxConsecutiveErrors = 20
    private val maxRateLimitRetries = 60

    private class RangeNotSupportedException : Exception()
    private class RateLimitedException(code: Int) : IOException("Rate limited: HTTP $code")

    suspend fun download(
        task: DownloadTask,
        isPaused: () -> Boolean,
        onModeDetected: (segmentCount: Int) -> Unit = {},
        onStatusChange: (DownloadStatus) -> Unit = {},
        onProgress: (downloadedBytes: Long, totalBytes: Long, chunkProgress: List<Float>) -> Unit
    ): DownloadStatus = withContext(Dispatchers.IO) {
        try {
            // Single GET Range=0-0 probe: resolves final CDN URL, checks 206 support, and reuses 200 stream directly
            val probeCall = client.newCall(
                buildRequest(task.url, task.headers)
                    .addHeader("Range", "bytes=0-0")
                    .build()
            )
            val probeResponse = probeCall.execute()

            if (probeResponse.code == 206) {
                val resolvedUrl = probeResponse.request.url.toString()
                val contentRange = probeResponse.header("Content-Range").orEmpty()
                val totalBytes = contentRange.substringAfterLast('/', "").toLongOrNull() ?: -1L
                probeResponse.close()

                if (totalBytes >= minSegmentedBytes) {
                    onModeDetected(segmentCount)
                    return@withContext try {
                        downloadSegmented(
                            task = task.copy(url = resolvedUrl),
                            totalBytes = totalBytes,
                            isPaused = isPaused,
                            onStatusChange = onStatusChange,
                            onProgress = onProgress
                        )
                    } catch (_: RangeNotSupportedException) {
                        File(context.cacheDir, "dl_${task.id}").deleteRecursively()
                        onModeDetected(1)
                        downloadSingleStream(
                            task = task,
                            totalBytes = totalBytes,
                            isPaused = isPaused,
                            onProgress = onProgress
                        )
                    }
                } else {
                    onModeDetected(1)
                    return@withContext downloadSingleStream(
                        task = task.copy(url = resolvedUrl),
                        totalBytes = totalBytes,
                        isPaused = isPaused,
                        onProgress = onProgress
                    )
                }
            } else if (probeResponse.isSuccessful) {
                onModeDetected(1)
                // Server returned 200 OK instead of 206 — stream this exact response directly without reopening
                return@withContext streamSingleResponse(
                    task = task,
                    response = probeResponse,
                    knownTotalBytes = probeResponse.header("Content-Length")?.toLongOrNull() ?: -1L,
                    isPaused = isPaused,
                    onProgress = onProgress
                )
            } else {
                probeResponse.close()
                onModeDetected(1)
                // Fallback clean GET (without Range header) in case server rejected Range probe
                return@withContext downloadSingleStream(
                    task = task,
                    totalBytes = -1L,
                    isPaused = isPaused,
                    onProgress = onProgress
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("FastBrowser", "Download failed for ${task.fileName}", e)
            if (isPaused()) DownloadStatus.PAUSED else DownloadStatus.FAILED
        }
    }

    fun cleanup(taskId: String) {
        File(context.cacheDir, "dl_$taskId").deleteRecursively()
        File(context.cacheDir, "single_$taskId.part").delete()
    }

    private suspend fun downloadSegmented(
        task: DownloadTask,
        totalBytes: Long,
        isPaused: () -> Boolean,
        onStatusChange: (DownloadStatus) -> Unit,
        onProgress: (Long, Long, List<Float>) -> Unit
    ): DownloadStatus = coroutineScope {
        val partDir = File(context.cacheDir, "dl_${task.id}").apply { mkdirs() }
        val segmentSize = totalBytes / segmentCount
        val totalDownloaded = AtomicLong(0L)
        val lastEmitMs = AtomicLong(0L)
        val chunkWrittenBytes = AtomicLongArray(segmentCount)
        val chunkExpectedBytes = LongArray(segmentCount)

        var existingSum = 0L
        for (index in 0 until segmentCount) {
            val startByte = index * segmentSize
            val endByte = if (index == segmentCount - 1) totalBytes - 1 else (startByte + segmentSize - 1)
            val expectedLen = (endByte - startByte) + 1
            chunkExpectedBytes[index] = expectedLen
            val partFile = File(partDir, "part_$index")
            val existing = if (partFile.exists()) partFile.length().coerceAtMost(expectedLen) else 0L
            chunkWrittenBytes.set(index, existing)
            existingSum += existing
        }
        totalDownloaded.set(existingSum)
        onProgress(existingSum, totalBytes, snapshotChunks(chunkWrittenBytes, chunkExpectedBytes))

        val jobs = (0 until segmentCount).map { index ->
            async(Dispatchers.IO) {
                downloadChunkWithRefresh(
                    index = index,
                    task = task,
                    partDir = partDir,
                    segmentSize = segmentSize,
                    totalBytes = totalBytes,
                    totalDownloaded = totalDownloaded,
                    chunkWrittenBytes = chunkWrittenBytes,
                    chunkExpectedBytes = chunkExpectedBytes,
                    lastEmitMs = lastEmitMs,
                    isPaused = isPaused,
                    onProgress = onProgress
                )
            }
        }

        jobs.awaitAll()

        if (isPaused()) {
            onProgress(totalDownloaded.get(), totalBytes, snapshotChunks(chunkWrittenBytes, chunkExpectedBytes))
            return@coroutineScope DownloadStatus.PAUSED
        }

        onProgress(totalBytes, totalBytes, List(segmentCount) { 1f })
        onStatusChange(DownloadStatus.MERGING)
        val partFiles = (0 until segmentCount).map { File(partDir, "part_$it") }
        writeToPublicDownloads(task.fileName, partFiles)
        partDir.deleteRecursively()
        DownloadStatus.COMPLETED
    }

    private suspend fun downloadChunkWithRefresh(
        index: Int,
        task: DownloadTask,
        partDir: File,
        segmentSize: Long,
        totalBytes: Long,
        totalDownloaded: AtomicLong,
        chunkWrittenBytes: AtomicLongArray,
        chunkExpectedBytes: LongArray,
        lastEmitMs: AtomicLong,
        isPaused: () -> Boolean,
        onProgress: (Long, Long, List<Float>) -> Unit
    ) = coroutineScope {
        val chunkStartByte = index * segmentSize
        val chunkEndByte = if (index == segmentCount - 1) totalBytes - 1 else (chunkStartByte + segmentSize - 1)
        val expectedLength = (chunkEndByte - chunkStartByte) + 1
        val partFile = File(partDir, "part_$index")

        var localWritten = if (partFile.exists()) {
            val rawLen = partFile.length()
            if (rawLen > expectedLength) {
                RandomAccessFile(partFile, "rw").use { it.setLength(expectedLength) }
                expectedLength
            } else {
                rawLen
            }
        } else {
            0L
        }

        var currentWrittenByte = chunkStartByte + localWritten
        val refreshIntervalMs = baseRefreshIntervalMs + (index * refreshStaggerMs)
        var consecutiveErrors = 0
        var rateLimitRetries = 0
        var activeUrl = task.url
        val buffer = ByteArray(bufferSize)

        // Slight initial stagger (50ms per chunk) prevents 16 simultaneous TLS handshakes from flooding mobile NAT/CDN
        if (index > 0) {
            delay(index * 50L)
        }

        RandomAccessFile(partFile, "rw").use { raf ->
            val channel = raf.channel
            channel.position(localWritten)

            while (currentWrittenByte <= chunkEndByte && !isPaused()) {
                val request = buildRequest(activeUrl, task.headers)
                    .addHeader("Range", "bytes=$currentWrittenByte-$chunkEndByte")
                    .build()

                val activeCall = client.newCall(request)
                val streamStarted = AtomicBoolean(false)
                val streamStartMs = AtomicLong(0L)
                val lastByteTimeMs = AtomicLong(System.currentTimeMillis())
                val refreshTriggered = AtomicBoolean(false)
                val stallTriggered = AtomicBoolean(false)
                var bytesThisAttempt = 0L

                val watcher = launch(Dispatchers.IO) {
                    while (isActive) {
                        delay(250L)
                        if (isPaused()) {
                            activeCall.cancel()
                            break
                        }
                        if (!streamStarted.get()) {
                            continue
                        }
                        val now = System.currentTimeMillis()
                        if (now - streamStartMs.get() >= refreshIntervalMs) {
                            refreshTriggered.set(true)
                            activeCall.cancel()
                            break
                        }
                        if (now - lastByteTimeMs.get() >= stallTimeoutMs) {
                            stallTriggered.set(true)
                            activeCall.cancel()
                            break
                        }
                    }
                }

                try {
                    activeCall.execute().use { response ->
                        if (response.code == 200) {
                            throw RangeNotSupportedException()
                        }
                        if (response.code == 416) {
                            if (currentWrittenByte > chunkEndByte) {
                                return@coroutineScope
                            }
                            throw IOException("HTTP 416 at byte $currentWrittenByte for chunk $index")
                        }
                        if ((response.code == 401 || response.code == 403) && activeUrl != task.url) {
                            activeUrl = task.url
                            throw IOException("Chunk $index HTTP ${response.code}, retrying original URL")
                        }
                        if (response.code == 429 || response.code == 503) {
                            throw RateLimitedException(response.code)
                        }
                        if (response.code != 206) {
                            throw IOException("Chunk $index HTTP ${response.code}")
                        }
                        val body = response.body ?: throw IOException("Empty body for chunk $index")

                        val nowStart = System.currentTimeMillis()
                        streamStartMs.set(nowStart)
                        lastByteTimeMs.set(nowStart)
                        streamStarted.set(true)

                        body.byteStream().use { input ->
                            while (!isPaused()) {
                                val remaining = (chunkEndByte - currentWrittenByte) + 1
                                val maxToRead = minOf(buffer.size.toLong(), remaining).toInt()
                                if (maxToRead <= 0) break

                                val read = input.read(buffer, 0, maxToRead)
                                if (read == -1) break

                                val byteBuffer = ByteBuffer.wrap(buffer, 0, read)
                                while (byteBuffer.hasRemaining()) {
                                    channel.write(byteBuffer)
                                }

                                localWritten += read
                                currentWrittenByte += read
                                bytesThisAttempt += read
                                chunkWrittenBytes.set(index, localWritten)
                                lastByteTimeMs.set(System.currentTimeMillis())

                                val currentTotal = totalDownloaded.addAndGet(read.toLong())
                                emitThrottledProgress(lastEmitMs) {
                                    onProgress(
                                        currentTotal,
                                        totalBytes,
                                        snapshotChunks(chunkWrittenBytes, chunkExpectedBytes)
                                    )
                                }

                                if (System.currentTimeMillis() - streamStartMs.get() >= refreshIntervalMs) {
                                    refreshTriggered.set(true)
                                    break
                                }
                            }
                        }
                    }

                    if (bytesThisAttempt > 0L) {
                        consecutiveErrors = 0
                    } else if (!refreshTriggered.get() && !isPaused() && currentWrittenByte <= chunkEndByte) {
                        consecutiveErrors++
                        if (consecutiveErrors > maxConsecutiveErrors) {
                            throw IOException("Chunk $index EOF with 0 bytes too many times")
                        }
                        delay(minOf(consecutiveErrors * 400L, 2500L))
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: RangeNotSupportedException) {
                    throw e
                } catch (e: RateLimitedException) {
                    if (isPaused()) break
                    rateLimitRetries++
                    if (rateLimitRetries > maxRateLimitRetries) throw e
                    delay(1500L)
                } catch (e: IOException) {
                    if (isPaused()) break

                    if (refreshTriggered.get()) {
                        if (bytesThisAttempt > 0L) {
                            consecutiveErrors = 0
                            rateLimitRetries = 0
                        }
                    } else if (stallTriggered.get()) {
                        if (bytesThisAttempt > 0L) {
                            consecutiveErrors = 0
                            rateLimitRetries = 0
                        } else {
                            consecutiveErrors++
                        }
                        if (consecutiveErrors > maxConsecutiveErrors) throw e
                        delay(minOf(consecutiveErrors * 300L, 2000L))
                    } else {
                        if (bytesThisAttempt > 0L) {
                            consecutiveErrors = 0
                            rateLimitRetries = 0
                        } else {
                            consecutiveErrors++
                        }
                        if (consecutiveErrors > maxConsecutiveErrors) throw e
                        delay(minOf(consecutiveErrors * 500L, 3000L))
                    }
                } finally {
                    watcher.cancel()
                }
            }
        }
    }

    private suspend fun downloadSingleStream(
        task: DownloadTask,
        totalBytes: Long,
        isPaused: () -> Boolean,
        onProgress: (Long, Long, List<Float>) -> Unit
    ): DownloadStatus = coroutineScope {
        val request = buildRequest(task.url, task.headers).build()
        val activeCall = client.newCall(request)

        val watcher = launch(Dispatchers.IO) {
            while (isActive) {
                delay(250L)
                if (isPaused()) {
                    activeCall.cancel()
                    break
                }
            }
        }

        try {
            val response = activeCall.execute()
            streamSingleResponse(task, response, totalBytes, isPaused, onProgress)
        } catch (e: IOException) {
            if (isPaused()) DownloadStatus.PAUSED else throw e
        } finally {
            watcher.cancel()
        }
    }

    private suspend fun streamSingleResponse(
        task: DownloadTask,
        response: Response,
        knownTotalBytes: Long,
        isPaused: () -> Boolean,
        onProgress: (Long, Long, List<Float>) -> Unit
    ): DownloadStatus = coroutineScope {
        val tempFile = File(context.cacheDir, "single_${task.id}.part")
        val lastEmitMs = AtomicLong(0L)
        var resolvedTotal = knownTotalBytes
        var downloaded = 0L

        val watcher = launch(Dispatchers.IO) {
            while (isActive) {
                delay(250L)
                if (isPaused()) {
                    runCatching { response.close() }
                    break
                }
            }
        }

        try {
            response.use { res ->
                if (!res.isSuccessful) return@coroutineScope DownloadStatus.FAILED
                val body = res.body ?: return@coroutineScope DownloadStatus.FAILED
                if (resolvedTotal <= 0L) {
                    resolvedTotal = body.contentLength()
                }

                onProgress(0L, resolvedTotal, emptyList())

                body.byteStream().use { input ->
                    FileOutputStream(tempFile, false).use { output ->
                        val buffer = ByteArray(bufferSize)
                        var read: Int
                        while (input.read(buffer).also { read = it } != -1) {
                            if (isPaused()) {
                                onProgress(downloaded, resolvedTotal, emptyList())
                                return@coroutineScope DownloadStatus.PAUSED
                            }
                            output.write(buffer, 0, read)
                            downloaded += read
                            emitThrottledProgress(lastEmitMs) {
                                onProgress(downloaded, resolvedTotal, emptyList())
                            }
                        }
                    }
                }
            }
        } catch (e: IOException) {
            if (isPaused()) {
                onProgress(downloaded, resolvedTotal, emptyList())
                return@coroutineScope DownloadStatus.PAUSED
            }
            throw e
        } finally {
            watcher.cancel()
        }

        if (isPaused()) {
            onProgress(downloaded, resolvedTotal, emptyList())
            return@coroutineScope DownloadStatus.PAUSED
        }

        writeToPublicDownloads(task.fileName, listOf(tempFile))
        tempFile.delete()
        val finalTotal = if (resolvedTotal > 0L) resolvedTotal else downloaded
        onProgress(downloaded, finalTotal, emptyList())
        DownloadStatus.COMPLETED
    }

    private fun snapshotChunks(written: AtomicLongArray, expected: LongArray): List<Float> {
        return List(expected.size) { i ->
            val exp = expected[i]
            if (exp <= 0L) 1f else (written.get(i).toFloat() / exp.toFloat()).coerceIn(0f, 1f)
        }
    }

    private fun emitThrottledProgress(
        lastEmitMs: AtomicLong,
        emit: () -> Unit
    ) {
        val now = System.currentTimeMillis()
        val prev = lastEmitMs.get()
        if (now - prev >= progressThrottleMs && lastEmitMs.compareAndSet(prev, now)) {
            emit()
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
        val buffer = ByteArray(mergeBufferSize)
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
            .addHeader("Accept-Encoding", "identity")
            .apply {
                if (headers.cookie.isNotBlank()) addHeader("Cookie", headers.cookie)
                if (headers.userAgent.isNotBlank()) addHeader("User-Agent", headers.userAgent)
                if (headers.referer.isNotBlank()) addHeader("Referer", headers.referer)
            }
    }

    companion object {
        private fun buildFastClient(): OkHttpClient {
            val dispatcher = Dispatcher().apply {
                maxRequests = 128
                maxRequestsPerHost = 64
            }
            val baseBuilder = OkHttpClient.Builder()
                // Force HTTP/1.1 so 16 chunks open 16 independent TCP sockets instead of multiplexing onto 1 HTTP/2 pipe
                .protocols(listOf(Protocol.HTTP_1_1))
                .dispatcher(dispatcher)
                .connectionPool(ConnectionPool(32, 2, TimeUnit.MINUTES))
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .writeTimeout(15, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .retryOnConnectionFailure(true)

            val bootstrapClient = baseBuilder.build()
            val dohClient = runCatching {
                DnsOverHttps.Builder()
                    .client(bootstrapClient)
                    .url("https://cloudflare-dns.com/dns-query".toHttpUrl())
                    .bootstrapDnsHosts(
                        InetAddress.getByName("1.1.1.1"),
                        InetAddress.getByName("1.0.0.1")
                    )
                    .build()
            }.getOrNull()

            if (dohClient != null) {
                // Use system DNS first for nearest local CDN edge IP, with Cloudflare DoH fallback
                val hybridDns = object : Dns {
                    override fun lookup(hostname: String): List<InetAddress> {
                        return try {
                            Dns.SYSTEM.lookup(hostname)
                        } catch (_: Exception) {
                            dohClient.lookup(hostname)
                        }
                    }
                }
                return baseBuilder.dns(hybridDns).build()
            }

            return bootstrapClient
        }
    }
}
