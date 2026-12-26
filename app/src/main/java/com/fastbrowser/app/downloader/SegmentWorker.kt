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
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.Socket
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicIntegerArray
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicLongArray
import javax.net.SocketFactory

class SegmentWorker(
    private val context: Context,
    private val client: OkHttpClient = buildFastClient(context)
) {
    private val segmentCount = 16
    private val minSegmentedBytes = 64 * 1024L
    private val progressThrottleMs = 500L
    private val ioBufferSize = 64 * 1024
    private val diskBufferSize = 256 * 1024
    private val baseReconnectIntervalMs = 13_000L
    private val reconnectStaggerStepMs = 250L
    private val maxSegmentRetries = 3

    private class RangeNotSupportedException : Exception()

    suspend fun download(
        task: DownloadTask,
        isPaused: () -> Boolean,
        onProgress: (downloadedBytes: Long, totalBytes: Long, chunks: List<ChunkProgress>) -> Unit,
        onMergeProgress: (
            mergedChunks: Int,
            totalChunks: Int,
            mergedBytes: Long,
            totalBytes: Long,
            chunks: List<ChunkProgress>
        ) -> Unit
    ): DownloadStatus = withContext(Dispatchers.IO) {
        try {
            val (supportsRanges, contentLength) = probeServer(task)

            if (supportsRanges && contentLength >= minSegmentedBytes) {
                try {
                    downloadSegmented(
                        task = task,
                        totalBytes = contentLength,
                        isPaused = isPaused,
                        onProgress = onProgress,
                        onMergeProgress = onMergeProgress
                    )
                } catch (_: RangeNotSupportedException) {
                    File(context.cacheDir, "dl_${task.id}").deleteRecursively()
                    downloadSingleStream(
                        task = task,
                        totalBytes = contentLength,
                        isPaused = isPaused,
                        onProgress = onProgress,
                        onMergeProgress = onMergeProgress
                    )
                }
            } else {
                downloadSingleStream(
                    task = task,
                    totalBytes = contentLength,
                    isPaused = isPaused,
                    onProgress = onProgress,
                    onMergeProgress = onMergeProgress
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
        onProgress: (Long, Long, List<ChunkProgress>) -> Unit,
        onMergeProgress: (Int, Int, Long, Long, List<ChunkProgress>) -> Unit
    ): DownloadStatus = coroutineScope {
        val partDir = File(context.cacheDir, "dl_${task.id}").apply { mkdirs() }
        val segmentSize = totalBytes / segmentCount
        val totalDownloaded = AtomicLong(0L)

        val chunkExpected = LongArray(segmentCount)
        val chunkDownloaded = AtomicLongArray(segmentCount)
        val chunkMerged = AtomicIntegerArray(segmentCount)

        var existingBytes = 0L
        for (index in 0 until segmentCount) {
            val startByte = index * segmentSize
            val endByte = if (index == segmentCount - 1) totalBytes - 1 else (startByte + segmentSize - 1)
            val expectedLength = (endByte - startByte) + 1
            chunkExpected[index] = expectedLength
            val partFile = File(partDir, "part_$index")
            val existing = if (partFile.exists()) partFile.length().coerceAtMost(expectedLength) else 0L
            chunkDownloaded.set(index, existing)
            existingBytes += existing
        }
        totalDownloaded.set(existingBytes)
        onProgress(existingBytes, totalBytes, snapshotChunks(chunkDownloaded, chunkExpected, chunkMerged))

        // Single 500ms UI progress ticker: keeps all 16 worker loops lock-free and allocation-free
        val progressTicker = launch {
            while (isActive && !isPaused()) {
                delay(progressThrottleMs)
                onProgress(
                    totalDownloaded.get(),
                    totalBytes,
                    snapshotChunks(chunkDownloaded, chunkExpected, chunkMerged)
                )
            }
        }

        val jobs = (0 until segmentCount).map { index ->
            async {
                val startByte = index * segmentSize
                val endByte = if (index == segmentCount - 1) totalBytes - 1 else (startByte + segmentSize - 1)
                val partFile = File(partDir, "part_$index")
                var alreadyDownloaded = chunkDownloaded.get(index)
                var retryCount = 0
                // Stagger reconnect window per chunk (13.0s to 16.75s) to prevent simultaneous TLS choke
                val chunkReconnectMs = baseReconnectIntervalMs + (index * reconnectStaggerStepMs)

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
                                BufferedOutputStream(
                                    FileOutputStream(partFile, appendMode),
                                    diskBufferSize
                                ).use { output ->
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
                                        chunkDownloaded.set(index, alreadyDownloaded)
                                        totalDownloaded.addAndGet(read.toLong())
                                        retryCount = 0

                                        if (System.currentTimeMillis() - connStartMs >= chunkReconnectMs &&
                                            startByte + alreadyDownloaded <= endByte
                                        ) {
                                            shouldReconnect = true
                                            output.flush()
                                            call.cancel()
                                            break
                                        }
                                    }
                                    output.flush()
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

        try {
            jobs.awaitAll()
        } finally {
            progressTicker.cancel()
        }

        if (isPaused()) {
            onProgress(
                totalDownloaded.get(),
                totalBytes,
                snapshotChunks(chunkDownloaded, chunkExpected, chunkMerged)
            )
            return@coroutineScope DownloadStatus.PAUSED
        }

        val partFiles = (0 until segmentCount).map { File(partDir, "part_$it") }
        val mergedBytes = AtomicLong(0L)
        val lastMergeEmitMs = AtomicLong(0L)
        var mergedCount = 0

        onMergeProgress(
            0,
            segmentCount,
            0L,
            totalBytes,
            snapshotChunks(chunkDownloaded, chunkExpected, chunkMerged)
        )

        writeToPublicDownloads(
            rawFileName = task.fileName,
            sourceFiles = partFiles,
            onBytesCopied = { bytes ->
                val currentMerged = mergedBytes.addAndGet(bytes)
                val now = System.currentTimeMillis()
                val prev = lastMergeEmitMs.get()
                if (now - prev >= progressThrottleMs && lastMergeEmitMs.compareAndSet(prev, now)) {
                    onMergeProgress(
                        mergedCount,
                        segmentCount,
                        currentMerged,
                        totalBytes,
                        snapshotChunks(chunkDownloaded, chunkExpected, chunkMerged)
                    )
                }
            },
            onPartMerged = { partIndex ->
                chunkMerged.set(partIndex, 1)
                mergedCount++
                onMergeProgress(
                    mergedCount,
                    segmentCount,
                    mergedBytes.get(),
                    totalBytes,
                    snapshotChunks(chunkDownloaded, chunkExpected, chunkMerged)
                )
            }
        )

        partDir.deleteRecursively()
        onProgress(totalBytes, totalBytes, snapshotChunks(chunkDownloaded, chunkExpected, chunkMerged))
        DownloadStatus.COMPLETED
    }

    private fun downloadSingleStream(
        task: DownloadTask,
        totalBytes: Long,
        isPaused: () -> Boolean,
        onProgress: (Long, Long, List<ChunkProgress>) -> Unit,
        onMergeProgress: (Int, Int, Long, Long, List<ChunkProgress>) -> Unit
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

            onProgress(0L, resolvedTotal, listOf(ChunkProgress(0, 0L, resolvedTotal, false)))

            body.byteStream().use { input ->
                BufferedOutputStream(FileOutputStream(tempFile, false), diskBufferSize).use { output ->
                    val buffer = ByteArray(ioBufferSize)
                    var read: Int
                    while (input.read(buffer).also { read = it } != -1) {
                        if (isPaused()) {
                            output.flush()
                            onProgress(
                                downloaded,
                                resolvedTotal,
                                listOf(ChunkProgress(0, downloaded, resolvedTotal, false))
                            )
                            return DownloadStatus.PAUSED
                        }
                        output.write(buffer, 0, read)
                        downloaded += read
                        emitThrottledProgress(downloaded, resolvedTotal, lastEmitMs) { d, t ->
                            onProgress(d, t, listOf(ChunkProgress(0, d, t, false)))
                        }
                    }
                    output.flush()
                }
            }
        }

        val finalTotal = if (resolvedTotal > 0L) resolvedTotal else downloaded
        val mergedBytes = AtomicLong(0L)
        val lastMergeEmitMs = AtomicLong(0L)

        onMergeProgress(
            0,
            1,
            0L,
            finalTotal,
            listOf(ChunkProgress(0, downloaded, finalTotal, false))
        )

        writeToPublicDownloads(
            rawFileName = task.fileName,
            sourceFiles = listOf(tempFile),
            onBytesCopied = { bytes ->
                val currentMerged = mergedBytes.addAndGet(bytes)
                val now = System.currentTimeMillis()
                val prev = lastMergeEmitMs.get()
                if (now - prev >= progressThrottleMs && lastMergeEmitMs.compareAndSet(prev, now)) {
                    onMergeProgress(
                        0,
                        1,
                        currentMerged,
                        finalTotal,
                        listOf(ChunkProgress(0, downloaded, finalTotal, false))
                    )
                }
            },
            onPartMerged = {
                onMergeProgress(
                    1,
                    1,
                    mergedBytes.get(),
                    finalTotal,
                    listOf(ChunkProgress(0, downloaded, finalTotal, true))
                )
            }
        )

        tempFile.delete()
        onProgress(downloaded, finalTotal, listOf(ChunkProgress(0, downloaded, finalTotal, true)))
        return DownloadStatus.COMPLETED
    }

    private fun snapshotChunks(
        downloaded: AtomicLongArray,
        expected: LongArray,
        merged: AtomicIntegerArray
    ): List<ChunkProgress> {
        return List(expected.size) { index ->
            ChunkProgress(
                index = index,
                downloadedBytes = downloaded.get(index),
                totalBytes = expected[index],
                isMerged = merged.get(index) == 1
            )
        }
    }

    private inline fun emitThrottledProgress(
        downloaded: Long,
        total: Long,
        lastEmitMs: AtomicLong,
        emit: (Long, Long) -> Unit
    ) {
        val now = System.currentTimeMillis()
        val prev = lastEmitMs.get()
        if (now - prev >= progressThrottleMs && lastEmitMs.compareAndSet(prev, now)) {
            emit(downloaded, total)
        }
    }

    private fun writeToPublicDownloads(
        rawFileName: String,
        sourceFiles: List<File>,
        onBytesCopied: (Long) -> Unit,
        onPartMerged: (Int) -> Unit
    ) {
        val safeName = sanitizeFileName(rawFileName)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            writeViaMediaStore(safeName, sourceFiles, onBytesCopied, onPartMerged)
        } else {
            writeLegacyDownloads(safeName, sourceFiles, onBytesCopied, onPartMerged)
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun writeViaMediaStore(
        fileName: String,
        sourceFiles: List<File>,
        onBytesCopied: (Long) -> Unit,
        onPartMerged: (Int) -> Unit
    ) {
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
                copyFilesToStream(sourceFiles, output, onBytesCopied, onPartMerged)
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
    private fun writeLegacyDownloads(
        fileName: String,
        sourceFiles: List<File>,
        onBytesCopied: (Long) -> Unit,
        onPartMerged: (Int) -> Unit
    ) {
        val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        downloadsDir.mkdirs()
        val finalFile = uniqueFile(downloadsDir, fileName)
        FileOutputStream(finalFile).use { output ->
            copyFilesToStream(sourceFiles, output, onBytesCopied, onPartMerged)
        }
    }

    private fun copyFilesToStream(
        sourceFiles: List<File>,
        output: OutputStream,
        onBytesCopied: (Long) -> Unit,
        onPartMerged: (Int) -> Unit
    ) {
        val buffer = ByteArray(diskBufferSize)
        sourceFiles.forEachIndexed { index, file ->
            if (file.exists()) {
                FileInputStream(file).use { input ->
                    var read: Int
                    while (input.read(buffer).also { read = it } != -1) {
                        output.write(buffer, 0, read)
                        onBytesCopied(read.toLong())
                    }
                }
            }
            onPartMerged(index)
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

    private fun resolveRequestUrl(originalUrl: String): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val useRelay = prefs.getBoolean(KEY_USE_CLOUD_RELAY, true)
        val relayBase = prefs.getString(KEY_CLOUD_RELAY_URL, DEFAULT_CLOUD_RELAY_URL)
            ?.trim()
            .orEmpty()

        if (!useRelay || relayBase.isBlank()) {
            return originalUrl
        }

        val cleanBase = relayBase.trimEnd('/')
        if (originalUrl.startsWith(cleanBase)) {
            return originalUrl
        }

        val encodedUrl = URLEncoder.encode(originalUrl, "UTF-8")
        return "$cleanBase/?url=$encodedUrl"
    }

    private fun buildRequest(url: String, headers: DownloadHeaders): Request.Builder {
        val finalUrl = resolveRequestUrl(url)
        return Request.Builder()
            .url(finalUrl)
            .apply {
                if (headers.cookie.isNotBlank()) addHeader("Cookie", headers.cookie)
                if (headers.userAgent.isNotBlank()) addHeader("User-Agent", headers.userAgent)
                if (headers.referer.isNotBlank()) addHeader("Referer", headers.referer)
            }
    }

    private class FastSocketFactory(
        private val receiveBufferBytes: Int = 256 * 1024
    ) : SocketFactory() {
        private val delegate = getDefault()

        private fun configure(socket: Socket): Socket {
            runCatching {
                socket.receiveBufferSize = receiveBufferBytes
                socket.tcpNoDelay = true
            }
            return socket
        }

        override fun createSocket(): Socket = configure(delegate.createSocket())

        override fun createSocket(host: String, port: Int): Socket =
            configure(delegate.createSocket(host, port))

        override fun createSocket(
            host: String,
            port: Int,
            localHost: InetAddress,
            localPort: Int
        ): Socket = configure(delegate.createSocket(host, port, localHost, localPort))

        override fun createSocket(host: InetAddress, port: Int): Socket =
            configure(delegate.createSocket(host, port))

        override fun createSocket(
            address: InetAddress,
            port: Int,
            localAddress: InetAddress,
            localPort: Int
        ): Socket = configure(delegate.createSocket(address, port, localAddress, localPort))
    }

    companion object {
        private const val PREFS_NAME = "fastbrowser_prefs"
        private const val KEY_USE_CLOUD_RELAY = "use_cloud_relay"
        private const val KEY_CLOUD_RELAY_URL = "cloud_relay_url"
        private const val DEFAULT_CLOUD_RELAY_URL = "https://small-fog-40bc.kundanaimodal.workers.dev"

        private fun buildFastClient(context: Context): OkHttpClient {
            val dispatcher = Dispatcher().apply {
                maxRequests = 64
                maxRequestsPerHost = 16
            }
            return OkHttpClient.Builder()
                .dispatcher(dispatcher)
                .socketFactory(FastSocketFactory(256 * 1024))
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
