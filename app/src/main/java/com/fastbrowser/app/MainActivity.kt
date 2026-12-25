package com.fastbrowser.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.fastbrowser.app.ui.BrowserScreen
import com.fastbrowser.app.ui.DownloadsScreen
import com.fastbrowser.app.ui.FastBrowserTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            FastBrowserTheme {
                var showDownloads by remember { mutableStateOf(false) }
                if (showDownloads) {
                    DownloadsScreen(onBack = { showDownloads = false })
                } else {
                    BrowserScreen(onOpenDownloads = { showDownloads = true })
                }
            }
        }
    }
}
