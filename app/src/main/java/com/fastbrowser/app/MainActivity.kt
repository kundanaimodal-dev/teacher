package com.fastbrowser.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.core.content.ContextCompat
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.fastbrowser.app.browser.AdBlockFilter
import com.fastbrowser.app.ui.BrowserScreen
import com.fastbrowser.app.ui.DownloadsScreen
import com.fastbrowser.app.ui.FastBrowserTheme
import com.fastbrowser.app.ui.HistoryStore
import com.fastbrowser.app.ui.SettingsScreen
import com.fastbrowser.app.ui.SettingsStore

private enum class ActiveScreen {
    BROWSER,
    DOWNLOADS,
    SETTINGS
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            FastBrowserTheme {
                val permissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestMultiplePermissions()
                ) {}

                LaunchedEffect(Unit) {
                    val needed = mutableListOf<String>()
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        ContextCompat.checkSelfPermission(
                            this@MainActivity,
                            Manifest.permission.POST_NOTIFICATIONS
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        needed.add(Manifest.permission.POST_NOTIFICATIONS)
                    }
                    if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
                        ContextCompat.checkSelfPermission(
                            this@MainActivity,
                            Manifest.permission.WRITE_EXTERNAL_STORAGE
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        needed.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    }
                    if (needed.isNotEmpty()) {
                        permissionLauncher.launch(needed.toTypedArray())
                    }
                }

                var activeScreen by remember { mutableStateOf(ActiveScreen.BROWSER) }
                var browserSettings by remember { mutableStateOf(SettingsStore.load(this)) }
                val adBlockFilter = remember { AdBlockFilter(browserSettings.adBlockEnabled) }
                val blockedCount by adBlockFilter.blockedCount.collectAsState()
                var webViewRef by remember { mutableStateOf<WebView?>(null) }

                Box(modifier = Modifier.fillMaxSize()) {
                    BrowserScreen(
                        isActive = activeScreen == ActiveScreen.BROWSER,
                        browserSettings = browserSettings,
                        adBlockFilter = adBlockFilter,
                        onWebViewCreated = { webViewRef = it },
                        onOpenDownloads = { activeScreen = ActiveScreen.DOWNLOADS },
                        onOpenSettings = { activeScreen = ActiveScreen.SETTINGS }
                    )

                    when (activeScreen) {
                        ActiveScreen.DOWNLOADS -> {
                            DownloadsScreen(onBack = { activeScreen = ActiveScreen.BROWSER })
                        }
                        ActiveScreen.SETTINGS -> {
                            SettingsScreen(
                                settings = browserSettings,
                                blockedAdsCount = blockedCount,
                                onSettingsChange = { updated ->
                                    val adBlockChanged = updated.adBlockEnabled != browserSettings.adBlockEnabled
                                    browserSettings = updated
                                    adBlockFilter.enabled = updated.adBlockEnabled
                                    SettingsStore.save(this@MainActivity, updated)
                                    if (adBlockChanged) {
                                        webViewRef?.reload()
                                    }
                                },
                                onResetBlockedCount = { adBlockFilter.resetCount() },
                                onClearBrowsingData = {
                                    webViewRef?.apply {
                                        clearCache(true)
                                        clearHistory()
                                        clearFormData()
                                    }
                                    CookieManager.getInstance().apply {
                                        removeAllCookies(null)
                                        flush()
                                    }
                                    WebStorage.getInstance().deleteAllData()
                                    HistoryStore.clear(this@MainActivity)
                                },
                                onBack = { activeScreen = ActiveScreen.BROWSER }
                            )
                        }
                        ActiveScreen.BROWSER -> Unit
                    }
                }
            }
        }
    }
}
