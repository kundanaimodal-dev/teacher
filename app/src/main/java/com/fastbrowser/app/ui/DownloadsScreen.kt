package com.fastbrowser.app.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.fastbrowser.app.downloader.ChunkProgress
import com.fastbrowser.app.downloader.DownloadService
import com.fastbrowser.app.downloader.DownloadStatus
import com.fastbrowser.app.downloader.DownloadTask
import kotlinx.coroutines.delay
import java.util.Locale

private val MergedGreen = Color(0xFF2E7D32)
private val ReadyBlue = Color(0xFF1565C0)
private val MergingAmber = Color(0xFFEF6C00)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsScreen(onBack: () -> Unit) {
    BackHandler { onBack() }
    val context = LocalContext.current
    val tasks by DownloadService.tasks.collectAsState()
    val currentTasks by rememberUpdatedState(tasks)
    val speeds = remember { mutableStateMapOf<String, Long>() }
    val lastBytes = remember { mutableStateMapOf<String, Long>() }

    LaunchedEffect(Unit) {
        while (true) {
            currentTasks.forEach { task ->
                if (task.status == DownloadStatus.DOWNLOADING) {
                    val prev = lastBytes[task.id] ?: task.downloadedBytes
                    speeds[task.id] = (task.downloadedBytes - prev).coerceAtLeast(0L)
                    lastBytes[task.id] = task.downloadedBytes
                } else {
                    speeds[task.id] = 0L
                }
            }
            delay(1000L)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Downloads") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        if (tasks.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("No downloads yet.", style = MaterialTheme.typography.bodyLarge)
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(tasks, key = { it.id }) { task ->
                    DownloadItemRow(
                        task = task,
                        speedBytesPerSec = speeds[task.id] ?: 0L,
                        onPause = {
                            val intent = Intent(context, DownloadService::class.java).apply {
                                action = DownloadService.ACTION_PAUSE
                                putExtra(DownloadService.EXTRA_TASK_ID, task.id)
                            }
                            ContextCompat.startForegroundService(context, intent)
                        },
                        onResume = {
                            val intent = Intent(context, DownloadService::class.java).apply {
                                action = DownloadService.ACTION_RESUME
                                putExtra(DownloadService.EXTRA_TASK_ID, task.id)
                            }
                            ContextCompat.startForegroundService(context, intent)
                        },
                        onCancel = {
                            val intent = Intent(context, DownloadService::class.java).apply {
                                action = DownloadService.ACTION_CANCEL
                                putExtra(DownloadService.EXTRA_TASK_ID, task.id)
                            }
                            ContextCompat.startForegroundService(context, intent)
                        }
                    )
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
private fun DownloadItemRow(
    task: DownloadTask,
    speedBytesPerSec: Long,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit
) {
    var showChunkGrid by remember(task.id) { mutableStateOf(true) }

    val statusColor = when (task.status) {
        DownloadStatus.MERGING -> MergingAmber
        DownloadStatus.COMPLETED -> MergedGreen
        DownloadStatus.FAILED -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.primary
    }

    val statusText = when (task.status) {
        DownloadStatus.MERGING -> {
            val totalChunks = task.chunks.size.coerceAtLeast(1)
            "MERGING (${task.mergedChunksCount}/$totalChunks)"
        }
        else -> task.status.name
    }

    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = task.fileName,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp)
            )
            Text(
                text = statusText,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = statusColor
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        when {
            task.status == DownloadStatus.MERGING -> {
                val mergeProgress = if (task.totalBytes > 0L) {
                    (task.mergeProgressBytes.toFloat() / task.totalBytes.toFloat()).coerceIn(0f, 1f)
                } else {
                    0f
                }
                LinearProgressIndicator(
                    progress = { mergeProgress },
                    modifier = Modifier.fillMaxWidth(),
                    color = MergedGreen
                )
            }
            task.status == DownloadStatus.DOWNLOADING && task.totalBytes <= 0L -> {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            else -> {
                val progress = if (task.totalBytes > 0L) {
                    (task.downloadedBytes.toFloat() / task.totalBytes.toFloat()).coerceIn(0f, 1f)
                } else {
                    0f
                }
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        if (task.chunks.isNotEmpty()) {
            Spacer(modifier = Modifier.height(8.dp))
            ChunkVisualizationSection(
                chunks = task.chunks,
                status = task.status,
                mergedChunksCount = task.mergedChunksCount,
                expanded = showChunkGrid,
                onToggleExpand = { showChunkGrid = !showChunkGrid }
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            val totalLabel = if (task.totalBytes > 0L) formatBytes(task.totalBytes) else "Unknown"
            val infoText = if (task.status == DownloadStatus.MERGING) {
                "Merging: ${formatBytes(task.mergeProgressBytes)} / $totalLabel"
            } else {
                val sizeText = "${formatBytes(task.downloadedBytes)} / $totalLabel"
                val speedText = if (task.status == DownloadStatus.DOWNLOADING) {
                    " • ${formatBytes(speedBytesPerSec)}/s"
                } else {
                    ""
                }
                sizeText + speedText
            }
            Text(
                text = infoText,
                style = MaterialTheme.typography.bodySmall
            )

            Row {
                if (task.status == DownloadStatus.DOWNLOADING) {
                    IconButton(onClick = onPause) {
                        Icon(imageVector = Icons.Default.Pause, contentDescription = "Pause")
                    }
                } else if (task.status == DownloadStatus.PAUSED || task.status == DownloadStatus.FAILED) {
                    IconButton(onClick = onResume) {
                        Icon(imageVector = Icons.Default.PlayArrow, contentDescription = "Resume")
                    }
                }
                if (task.status != DownloadStatus.COMPLETED && task.status != DownloadStatus.MERGING) {
                    IconButton(onClick = onCancel) {
                        Icon(imageVector = Icons.Default.Close, contentDescription = "Cancel")
                    }
                }
            }
        }
    }
}

@Composable
private fun ChunkVisualizationSection(
    chunks: List<ChunkProgress>,
    status: DownloadStatus,
    mergedChunksCount: Int,
    expanded: Boolean,
    onToggleExpand: () -> Unit
) {
    val completedChunks = chunks.count { it.fraction >= 0.999f }
    val headerLabel = when (status) {
        DownloadStatus.MERGING -> "Joining ${chunks.size} chunks: $mergedChunksCount/${chunks.size} merged"
        DownloadStatus.COMPLETED -> "All ${chunks.size} chunks merged"
        else -> "${chunks.size} Parallel Chunks ($completedChunks/${chunks.size} done)"
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onToggleExpand() }
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = headerLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Icon(
                imageVector = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                contentDescription = if (expanded) "Hide chunks" else "Show chunks",
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Spacer(modifier = Modifier.height(4.dp))

        // Unified segmented strip (IDM-style): shows parallel download & live green merge sweep
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(10.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            chunks.forEach { chunk ->
                val fillColor = when {
                    chunk.isMerged -> MergedGreen
                    chunk.fraction >= 0.999f -> ReadyBlue
                    else -> MaterialTheme.colorScheme.primary
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(2.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    if (chunk.fraction > 0f || chunk.isMerged) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(if (chunk.isMerged) 1f else chunk.fraction)
                                .background(fillColor)
                        )
                    }
                }
            }
        }

        // Compact 4x4 detailed chunk grid showing each chunk's live percentage
        if (expanded && chunks.size > 1) {
            Spacer(modifier = Modifier.height(8.dp))
            val rows = chunks.chunked(4)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                rows.forEach { rowChunks ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        rowChunks.forEach { chunk ->
                            ChunkMiniCell(
                                chunk = chunk,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        repeat(4 - rowChunks.size) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChunkMiniCell(
    chunk: ChunkProgress,
    modifier: Modifier = Modifier
) {
    val pct = (chunk.fraction * 100f).toInt().coerceIn(0, 100)
    val barColor = when {
        chunk.isMerged -> MergedGreen
        pct >= 100 -> ReadyBlue
        else -> MaterialTheme.colorScheme.primary
    }
    val labelText = when {
        chunk.isMerged -> "#${chunk.index + 1} OK"
        else -> "#${chunk.index + 1} $pct%"
    }

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(4.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            .padding(horizontal = 5.dp, vertical = 3.dp)
    ) {
        Text(
            text = labelText,
            fontSize = 10.sp,
            lineHeight = 12.sp,
            fontWeight = if (chunk.isMerged) FontWeight.Bold else FontWeight.Normal,
            color = if (chunk.isMerged) MergedGreen else MaterialTheme.colorScheme.onSurface,
            maxLines = 1
        )
        Spacer(modifier = Modifier.height(2.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
        ) {
            if (chunk.fraction > 0f || chunk.isMerged) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(if (chunk.isMerged) 1f else chunk.fraction)
                        .background(barColor)
                )
            }
        }
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = 1024.0
    val mb = kb * 1024.0
    val gb = mb * 1024.0
    return when {
        bytes >= gb -> String.format(Locale.US, "%.2f GB", bytes / gb)
        bytes >= mb -> String.format(Locale.US, "%.1f MB", bytes / mb)
        bytes >= kb -> String.format(Locale.US, "%.0f KB", bytes / kb)
        else -> "$bytes B"
    }
}
