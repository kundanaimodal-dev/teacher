package com.fastbrowser.app.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.fastbrowser.app.downloader.DownloadService
import com.fastbrowser.app.downloader.DownloadStatus
import com.fastbrowser.app.downloader.DownloadTask
import kotlinx.coroutines.delay
import java.util.Locale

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
        DownloadService.restoreIfEmpty(context)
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
                modifier = Modifier.weight(1f).padding(end = 8.dp)
            )
            val modeLabel = if (task.activeSegments > 1) "${task.activeSegments}x Parallel" else "1x"
            Text(
                text = "$modeLabel • ${task.status.name}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )
        }

        Spacer(modifier = Modifier.height(6.dp))
        if (task.status == DownloadStatus.MERGING ||
            (task.status == DownloadStatus.DOWNLOADING && task.totalBytes <= 0L)
        ) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        } else {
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

        if (task.status == DownloadStatus.MERGING) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Merging ${task.activeSegments} chunks into Downloads...",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )
        } else if (task.chunkProgress.size > 1 &&
            (task.status == DownloadStatus.DOWNLOADING || task.status == DownloadStatus.PAUSED)
        ) {
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                task.chunkProgress.forEach { fraction ->
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(5.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                                .background(MaterialTheme.colorScheme.primary)
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            val totalLabel = if (task.totalBytes > 0L) formatBytes(task.totalBytes) else "Unknown"
            val sizeText = "${formatBytes(task.downloadedBytes)} / $totalLabel"
            val speedText = if (task.status == DownloadStatus.DOWNLOADING) {
                " • ${formatBytes(speedBytesPerSec)}/s"
            } else {
                ""
            }
            Text(
                text = sizeText + speedText,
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
