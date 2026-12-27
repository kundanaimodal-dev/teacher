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
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.fastbrowser.app.browser.AdBlockFilter
import com.fastbrowser.app.browser.FastWebView
import com.fastbrowser.app.browser.RequestSniffer
import com.fastbrowser.app.downloader.DownloadService
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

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
    val initialTabState = remember { TabStore.load(context) }
    val tabs = remember { mutableStateListOf<BrowserTab>().apply { addAll(initialTabState.first) } }
    var activeTabIndex by remember {
        mutableIntStateOf(initialTabState.second.coerceIn(0, (tabs.size - 1).coerceAtLeast(0)))
    }
    val activeTab = tabs.getOrElse(activeTabIndex) { tabs.first() }

    var inputText by remember(activeTab.id) { mutableStateOf(activeTab.url) }
    var progress by remember { mutableIntStateOf(100) }
    val tabWebViews = remember { mutableStateMapOf<String, WebView>() }
    val activeWebView = tabWebViews[activeTab.id]
    var showSheet by remember { mutableStateOf(false) }
    var showTabsSheet by remember { mutableStateOf(false) }
    var showHistorySheet by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var historyItems by remember { mutableStateOf(HistoryStore.load(context)) }

    val requestSniffer = remember { RequestSniffer() }
    val detectedItems by requestSniffer.detectedItems.collectAsState()
    val focusManager = LocalFocusManager.current
    val lifecycleOwner = LocalLifecycleOwner.current

    LaunchedEffect(activeTab.id, activeTab.url) {
        inputText = activeTab.url
        activeWebView?.let { onWebViewCreated(it) }
    }

    LaunchedEffect(tabs.toList(), activeTabIndex) {
        TabStore.save(context, tabs.toList(), activeTabIndex)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                TabStore.save(context, tabs.toList(), activeTabIndex)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            TabStore.save(context, tabs.toList(), activeTabIndex)
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    fun navigateToUrl(targetUrl: String) {
        if (targetUrl == activeTab.url) {
            activeWebView?.loadUrl(targetUrl)
        } else {
            tabs[activeTabIndex] = activeTab.copy(url = targetUrl)
            TabStore.save(context, tabs.toList(), activeTabIndex)
        }
        inputText = targetUrl
        focusManager.clearFocus()
    }

    fun closeTabAt(index: Int) {
        if (tabs.size <= 1 || index !in tabs.indices) return
        val closingTab = tabs[index]
        val parentIdx = closingTab.parentTabId?.let { pid -> tabs.indexOfFirst { it.id == pid } } ?: -1
        tabWebViews.remove(closingTab.id)
        tabs.removeAt(index)
        activeTabIndex = when {
            parentIdx != -1 -> {
                if (parentIdx > index) parentIdx - 1 else parentIdx
            }
            activeTabIndex >= tabs.size -> tabs.lastIndex
            index < activeTabIndex -> activeTabIndex - 1
            else -> activeTabIndex
        }.coerceIn(0, tabs.lastIndex)
        TabStore.save(context, tabs.toList(), activeTabIndex)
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
        navigateToUrl(resolvedUrl)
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
                    keyboardActions = KeyboardActions(
                        onGo = { navigateToInput() },
                        onSearch = { navigateToInput() },
                        onDone = { navigateToInput() }
                    )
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
                Box {
                    IconButton(onClick = { showMenu = true }) {
                        Icon(imageVector = Icons.Default.MoreVert, contentDescription = "Menu")
                    }
                    DropdownMenu(
                        expanded = showMenu,
                        onDismissRequest = { showMenu = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Reload") },
                            leadingIcon = { Icon(Icons.Default.Refresh, contentDescription = null) },
                            onClick = {
                                showMenu = false
                                activeWebView?.reload()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Forward") },
                            leadingIcon = {
                                Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null)
                            },
                            onClick = {
                                showMenu = false
                                if (activeWebView?.canGoForward() == true) {
                                    activeWebView.goForward()
                                }
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("New Tab") },
                            leadingIcon = { Icon(Icons.Default.Add, contentDescription = null) },
                            onClick = {
                                showMenu = false
                                tabs.add(BrowserTab())
                                activeTabIndex = tabs.lastIndex
                                TabStore.save(context, tabs.toList(), activeTabIndex)
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("History") },
                            leadingIcon = { Icon(Icons.Default.History, contentDescription = null) },
                            onClick = {
                                showMenu = false
                                historyItems = HistoryStore.load(context)
                                showHistorySheet = true
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Settings") },
                            leadingIcon = { Icon(Icons.Default.Settings, contentDescription = null) },
                            onClick = {
                                showMenu = false
                                onOpenSettings()
                            }
                        )
                    }
                }
            }

            if (progress in 1..99) {
                LinearProgressIndicator(
                    progress = { progress / 100f },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                tabs.forEachIndexed { index, tab ->
                    val isCurrentTab = index == activeTabIndex
                    key(tab.id) {
                        var hasActivated by remember { mutableStateOf(isCurrentTab) }
                        if (isCurrentTab) hasActivated = true

                        if (hasActivated) {
                            val tabId = tab.id
                            FastWebView(
                                url = tab.url,
                                initialReferer = tab.initialReferer,
                                modifier = Modifier.fillMaxSize(),
                                isActive = isActive && isCurrentTab,
                                isCurrentTab = isCurrentTab,
                                canCloseTabOnBack = tab.parentTabId != null && tabs.size > 1,
                                javaScriptEnabled = browserSettings.javaScriptEnabled,
                                popupBlockEnabled = browserSettings.popupBlockEnabled,
                                desktopMode = browserSettings.desktopMode,
                                requestSniffer = requestSniffer,
                                adBlockFilter = adBlockFilter,
                                onUrlChange = { newUrl ->
                                    val idx = tabs.indexOfFirst { it.id == tabId }
                                    if (idx != -1) {
                                        tabs[idx] = tabs[idx].copy(url = newUrl)
                                        TabStore.save(context, tabs.toList(), activeTabIndex)
                                        if (idx == activeTabIndex) {
                                            inputText = newUrl
                                        }
                                    }
                                },
                                onPageVisited = { visitedUrl, pageTitle ->
                                    val idx = tabs.indexOfFirst { it.id == tabId }
                                    if (idx != -1) {
                                        tabs[idx] = tabs[idx].copy(
                                            url = visitedUrl,
                                            title = pageTitle
                                        )
                                        TabStore.save(context, tabs.toList(), activeTabIndex)
                                    }
                                    historyItems = HistoryStore.recordVisit(context, pageTitle, visitedUrl)
                                },
                                onOpenNewTab = { newTabUrl, referer ->
                                    tabs.add(
                                        BrowserTab(
                                            url = newTabUrl,
                                            parentTabId = tabId,
                                            initialReferer = referer
                                        )
                                    )
                                    activeTabIndex = tabs.lastIndex
                                    TabStore.save(context, tabs.toList(), activeTabIndex)
                                },
                                onCloseTabOnBack = {
                                    val idx = tabs.indexOfFirst { it.id == tabId }
                                    if (idx != -1) {
                                        closeTabAt(idx)
                                    }
                                },
                                onDownloadDetected = { showSheet = true },
                                onProgressChange = { p ->
                                    if (isCurrentTab) progress = p
                                },
                                onWebViewCreated = { created ->
                                    tabWebViews[tabId] = created
                                    if (isCurrentTab) {
                                        onWebViewCreated(created)
                                    }
                                }
                            )
                        }
                    }
                }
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
                                    val intent = Intent(context, DownloadService::class.java).apply {
                                        action = DownloadService.ACTION_START
                                        putExtra(DownloadService.EXTRA_TASK_ID, UUID.randomUUID().toString())
                                        putExtra(DownloadService.EXTRA_URL, item.url)
                                        putExtra(DownloadService.EXTRA_FILE_NAME, item.fileName ?: "download.bin")
                                        putExtra(DownloadService.EXTRA_COOKIE, item.cookie)
                                        putExtra(DownloadService.EXTRA_USER_AGENT, item.userAgent)
                                        putExtra(DownloadService.EXTRA_REFERER, item.referer)
                                    }
                                    ContextCompat.startForegroundService(context, intent)
                                    Toast.makeText(context, "Download started", Toast.LENGTH_SHORT).show()
                                    showSheet = false
                                    onOpenDownloads()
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
                        TabStore.save(context, tabs.toList(), activeTabIndex)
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
                                    TabStore.save(context, tabs.toList(), activeTabIndex)
                                    showTabsSheet = false
                                }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 8.dp)
                            ) {
                                Text(
                                    text = tab.title.ifBlank { tab.url },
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
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = tab.url,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (tabs.size > 1) {
                                IconButton(onClick = { closeTabAt(index) }) {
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

    if (showHistorySheet) {
        val dateFormatter = remember { SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()) }
        ModalBottomSheet(onDismissRequest = { showHistorySheet = false }) {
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
                        text = "History (${historyItems.size})",
                        style = MaterialTheme.typography.titleMedium
                    )
                    if (historyItems.isNotEmpty()) {
                        TextButton(onClick = {
                            HistoryStore.clear(context)
                            historyItems = emptyList()
                        }) {
                            Text("Clear")
                        }
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))

                if (historyItems.isEmpty()) {
                    Text(
                        text = "No browsing history yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(bottom = 24.dp)
                    )
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(bottom = 24.dp)
                    ) {
                        items(historyItems, key = { "${it.url}_${it.timestamp}" }) { item ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        navigateToUrl(item.url)
                                        showHistorySheet = false
                                    }
                                    .padding(vertical = 6.dp)
                            ) {
                                Text(
                                    text = item.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = item.url,
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(end = 8.dp)
                                    )
                                    if (item.timestamp > 0L) {
                                        Text(
                                            text = dateFormatter.format(Date(item.timestamp)),
                                            style = MaterialTheme.typography.labelSmall
                                        )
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
}
