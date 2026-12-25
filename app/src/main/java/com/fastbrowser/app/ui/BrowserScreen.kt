package com.fastbrowser.app.ui

import android.content.Intent
import android.util.Patterns
import android.webkit.WebView
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.fastbrowser.app.browser.AdBlockFilter
import com.fastbrowser.app.browser.FastWebView
import com.fastbrowser.app.browser.RequestSniffer
import com.fastbrowser.app.downloader.DownloadService
import java.net.URLEncoder
import java.util.UUID

private data class BrowserTab(
    val id: String = UUID.randomUUID().toString(),
    val url: String = "https://www.google.com"
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserScreen(
    isActive: Boolean = true,
    browserSettings: BrowserSettings = BrowserSettings(),
    adBlockFilter: AdBlockFilter = remember { AdBlockFilter(browserSettings.adBlockEnabled) },
    onWebViewCreated: (WebView) -> Unit = {},
    onOpenDownloads: () -> Unit = {},
    onOpenSettings: () -> Unit = {}
) {
    val context = LocalContext.current
    val tabs = remember { mutableStateListOf(BrowserTab()) }
    var activeTabIndex by remember { mutableIntStateOf(0) }
    val activeTab = tabs.getOrElse(activeTabIndex) { tabs.first() }

    var inputText by remember(activeTab.id) { mutableStateOf(activeTab.url) }
    var progress by remember { mutableIntStateOf(100) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var showSheet by remember { mutableStateOf(false) }
    var showTabsSheet by remember { mutableStateOf(false) }

    val requestSniffer = remember { RequestSniffer() }
    val detectedItems by requestSniffer.detectedItems.collectAsState()
    val focusManager = LocalFocusManager.current

    fun startDownload(
        url: String,
        fileName: String,
        cookie: String,
        userAgent: String,
        referer: String
    ) {
        val intent = Intent(context, DownloadService::class.java).apply {
            action = DownloadService.ACTION_START
            putExtra(DownloadService.EXTRA_TASK_ID, UUID.randomUUID().toString())
            putExtra(DownloadService.EXTRA_URL, url)
            putExtra(DownloadService.EXTRA_FILE_NAME, fileName)
            putExtra(DownloadService.EXTRA_COOKIE, cookie)
            putExtra(DownloadService.EXTRA_USER_AGENT, userAgent)
            putExtra(DownloadService.EXTRA_REFERER, referer)
        }
        ContextCompat.startForegroundService(context, intent)
        Toast.makeText(context, "Download started: $fileName", Toast.LENGTH_SHORT).show()
        onOpenDownloads()
    }

    fun navigateToInput() {
        val raw = inputText.trim()
        if (raw.isEmpty()) return

        val resolvedUrl = if (Patterns.WEB_URL.matcher(raw).matches()) {
            if (raw.startsWith("http://") || raw.startsWith("https://")) raw else "https://$raw"
        } else {
            val query = URLEncoder.encode(raw, "UTF-8")
            browserSettings.searchEngine.searchUrlPrefix + query
        }

        if (resolvedUrl == activeTab.url) {
            webView?.loadUrl(resolvedUrl)
        } else {
            tabs[activeTabIndex] = activeTab.copy(url = resolvedUrl)
        }
        focusManager.clearFocus()
    }

    Scaffold(
        floatingActionButton = {
            FloatingActionButton(onClick = { showSheet = true }) {
                BadgedBox(
                    badge = {
                        if (detectedItems.isNotEmpty()) {
                            Badge { Text(detectedItems.size.toString()) }
                        }
                    }
                ) {
                    Icon(imageVector = Icons.Default.Download, contentDescription = "Detected Media")
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("Search or enter URL") },
                    singleLine = true,
                    trailingIcon = {
                        IconButton(onClick = { navigateToInput() }) {
                            Icon(imageVector = Icons.Default.Search, contentDescription = "Go")
                        }
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { navigateToInput() })
                )
                IconButton(onClick = { showTabsSheet = true }) {
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.onSurface),
                        modifier = Modifier.size(22.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = tabs.size.toString(),
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                }
                IconButton(onClick = onOpenDownloads) {
                    Icon(imageVector = Icons.Default.Folder, contentDescription = "Downloads")
                }
                IconButton(onClick = onOpenSettings) {
                    Icon(imageVector = Icons.Default.Settings, contentDescription = "Settings")
                }
            }

            if (progress in 1..99) {
                LinearProgressIndicator(
                    progress = { progress / 100f },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            key(activeTab.id) {
                FastWebView(
                    url = activeTab.url,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    isActive = isActive,
                    javaScriptEnabled = browserSettings.javaScriptEnabled,
                    popupBlockEnabled = browserSettings.popupBlockEnabled,
                    desktopMode = browserSettings.desktopMode,
                    requestSniffer = requestSniffer,
                    adBlockFilter = adBlockFilter,
                    onUrlChange = { newUrl ->
                        tabs[activeTabIndex] = tabs[activeTabIndex].copy(url = newUrl)
                        inputText = newUrl
                    },
                    onProgressChange = { progress = it },
                    onWebViewCreated = {
                        webView = it
                        onWebViewCreated(it)
                    },
                    onDownloadRequest = { downloadUrl, fileName, cookie, userAgent, referer ->
                        startDownload(
                            url = downloadUrl,
                            fileName = fileName,
                            cookie = cookie,
                            userAgent = userAgent,
                            referer = referer
                        )
                    }
                )
            }
        }
    }

    if (showSheet) {
        ModalBottomSheet(onDismissRequest = { showSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Text(
                    text = "Detected Media (${detectedItems.size})",
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(modifier = Modifier.height(12.dp))

                if (detectedItems.isEmpty()) {
                    Text(
                        text = "No downloadable media detected yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(bottom = 24.dp)
                    )
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(bottom = 24.dp)
                    ) {
                        items(detectedItems, key = { it.url }) { item ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(end = 8.dp)
                                ) {
                                    Text(
                                        text = item.fileName ?: "Media File",
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = item.url,
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Button(onClick = {
                                    showSheet = false
                                    startDownload(
                                        url = item.url,
                                        fileName = item.fileName ?: "download.bin",
                                        cookie = item.cookie,
                                        userAgent = item.userAgent,
                                        referer = item.referer
                                    )
                                }) {
                                    Text("Download")
                                }
                            }
                            HorizontalDivider(modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                }
            }
        }
    }

    if (showTabsSheet) {
        ModalBottomSheet(onDismissRequest = { showTabsSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Tabs (${tabs.size})",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Button(onClick = {
                        tabs.add(BrowserTab())
                        activeTabIndex = tabs.lastIndex
                        showTabsSheet = false
                    }) {
                        Icon(imageVector = Icons.Default.Add, contentDescription = null)
                        Text(" New Tab")
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(bottom = 24.dp)
                ) {
                    itemsIndexed(tabs, key = { _, tab -> tab.id }) { index, tab ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    activeTabIndex = index
                                    showTabsSheet = false
                                }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = tab.url,
                                style = if (index == activeTabIndex) {
                                    MaterialTheme.typography.titleSmall
                                } else {
                                    MaterialTheme.typography.bodyMedium
                                },
                                color = if (index == activeTabIndex) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 8.dp)
                            )
                            if (tabs.size > 1) {
                                IconButton(onClick = {
                                    tabs.removeAt(index)
                                    if (activeTabIndex >= tabs.size) {
                                        activeTabIndex = tabs.lastIndex
                                    } else if (index < activeTabIndex) {
                                        activeTabIndex -= 1
                                    }
                                }) {
                                    Icon(imageVector = Icons.Default.Close, contentDescription = "Close Tab")
                                }
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}
