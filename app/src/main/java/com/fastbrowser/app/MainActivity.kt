package com.fastbrowser.app

import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.fastbrowser.app.browser.AdBlockFilter
import com.fastbrowser.app.ui.BrowserScreen
import com.fastbrowser.app.ui.DownloadsScreen
import com.fastbrowser.app.ui.FastBrowserTheme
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
