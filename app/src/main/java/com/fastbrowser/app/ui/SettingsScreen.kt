package com.fastbrowser.app.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

enum class SearchEngine(val label: String, val searchUrlPrefix: String) {
    GOOGLE("Google", "https://www.google.com/search?q="),
    DUCKDUCKGO("DuckDuckGo", "https://duckduckgo.com/?q="),
    BING("Bing", "https://www.bing.com/search?q=")
}

data class BrowserSettings(
    val adBlockEnabled: Boolean = true,
    val popupBlockEnabled: Boolean = true,
    val javaScriptEnabled: Boolean = true,
    val desktopMode: Boolean = false,
    val searchEngine: SearchEngine = SearchEngine.GOOGLE,
    val useCloudRelay: Boolean = true,
    val cloudRelayUrl: String = SettingsStore.DEFAULT_CLOUD_RELAY_URL
)

object SettingsStore {
    const val DEFAULT_CLOUD_RELAY_URL = "https://small-fog-40bc.kundanaimodal.workers.dev"

    private const val PREFS_NAME = "fastbrowser_prefs"
    private const val KEY_AD_BLOCK = "ad_block"
    private const val KEY_POPUP_BLOCK = "popup_block"
    private const val KEY_JAVASCRIPT = "javascript"
    private const val KEY_DESKTOP_MODE = "desktop_mode"
    private const val KEY_SEARCH_ENGINE = "search_engine"
    private const val KEY_USE_CLOUD_RELAY = "use_cloud_relay"
    private const val KEY_CLOUD_RELAY_URL = "cloud_relay_url"

    fun load(context: Context): BrowserSettings {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val engineName = prefs.getString(KEY_SEARCH_ENGINE, SearchEngine.GOOGLE.name)
        val engine = SearchEngine.entries.firstOrNull { it.name == engineName } ?: SearchEngine.GOOGLE
        val savedRelayUrl = prefs.getString(KEY_CLOUD_RELAY_URL, DEFAULT_CLOUD_RELAY_URL)
            ?: DEFAULT_CLOUD_RELAY_URL
        return BrowserSettings(
            adBlockEnabled = prefs.getBoolean(KEY_AD_BLOCK, true),
            popupBlockEnabled = prefs.getBoolean(KEY_POPUP_BLOCK, true),
            javaScriptEnabled = prefs.getBoolean(KEY_JAVASCRIPT, true),
            desktopMode = prefs.getBoolean(KEY_DESKTOP_MODE, false),
            searchEngine = engine,
            useCloudRelay = prefs.getBoolean(KEY_USE_CLOUD_RELAY, true),
            cloudRelayUrl = savedRelayUrl
        )
    }

    fun save(context: Context, settings: BrowserSettings) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_AD_BLOCK, settings.adBlockEnabled)
            .putBoolean(KEY_POPUP_BLOCK, settings.popupBlockEnabled)
            .putBoolean(KEY_JAVASCRIPT, settings.javaScriptEnabled)
            .putBoolean(KEY_DESKTOP_MODE, settings.desktopMode)
            .putString(KEY_SEARCH_ENGINE, settings.searchEngine.name)
            .putBoolean(KEY_USE_CLOUD_RELAY, settings.useCloudRelay)
            .putString(KEY_CLOUD_RELAY_URL, settings.cloudRelayUrl)
            .apply()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: BrowserSettings,
    blockedAdsCount: Int,
    onSettingsChange: (BrowserSettings) -> Unit,
    onResetBlockedCount: () -> Unit,
    onClearBrowsingData: () -> Unit,
    onBack: () -> Unit
) {
    BackHandler { onBack() }
    var dataCleared by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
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
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Privacy & AdBlock", style = MaterialTheme.typography.titleMedium)

            SettingSwitchRow(
                title = "AdBlocker",
                subtitle = "Block ads & trackers ($blockedAdsCount blocked)",
                checked = settings.adBlockEnabled,
                onCheckedChange = { onSettingsChange(settings.copy(adBlockEnabled = it)) }
            )

            SettingSwitchRow(
                title = "Block Popups & Ad Redirects",
                subtitle = "Stop automatic popups and ad tabs",
                checked = settings.popupBlockEnabled,
                onCheckedChange = { onSettingsChange(settings.copy(popupBlockEnabled = it)) }
            )

            if (blockedAdsCount > 0) {
                OutlinedButton(
                    onClick = onResetBlockedCount,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Reset Blocked Counter")
                }
            }

            HorizontalDivider()
            Text("Browser", style = MaterialTheme.typography.titleMedium)

            SettingSwitchRow(
                title = "JavaScript",
                subtitle = "Allow websites to run scripts",
                checked = settings.javaScriptEnabled,
                onCheckedChange = { onSettingsChange(settings.copy(javaScriptEnabled = it)) }
            )

            SettingSwitchRow(
                title = "Desktop Site",
                subtitle = "Request desktop version of websites",
                checked = settings.desktopMode,
                onCheckedChange = { onSettingsChange(settings.copy(desktopMode = it)) }
            )

            Spacer(modifier = Modifier.height(4.dp))
            Text("Default Search Engine", style = MaterialTheme.typography.titleSmall)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SearchEngine.entries.forEach { engine ->
                    FilterChip(
                        selected = settings.searchEngine == engine,
                        onClick = { onSettingsChange(settings.copy(searchEngine = engine)) },
                        label = { Text(engine.label) }
                    )
                }
            }

            HorizontalDivider()
            Text("Cloud Relay (Speed Boost)", style = MaterialTheme.typography.titleMedium)

            SettingSwitchRow(
                title = "Use Cloud Relay",
                subtitle = "Route downloads via Cloudflare Worker to bypass IP throttling",
                checked = settings.useCloudRelay,
                onCheckedChange = { onSettingsChange(settings.copy(useCloudRelay = it)) }
            )

            OutlinedTextField(
                value = settings.cloudRelayUrl,
                onValueChange = { onSettingsChange(settings.copy(cloudRelayUrl = it)) },
                label = { Text("Cloudflare Worker URL") },
                placeholder = { Text(SettingsStore.DEFAULT_CLOUD_RELAY_URL) },
                singleLine = true,
                enabled = settings.useCloudRelay,
                modifier = Modifier.fillMaxWidth()
            )

            HorizontalDivider()
            Text("Storage", style = MaterialTheme.typography.titleMedium)

            Button(
                onClick = {
                    onClearBrowsingData()
                    dataCleared = true
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (dataCleared) "Cache, Cookies & History Cleared" else "Clear Browsing Data")
            }
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        ) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
