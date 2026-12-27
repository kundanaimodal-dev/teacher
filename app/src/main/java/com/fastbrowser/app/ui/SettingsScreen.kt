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
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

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
    val searchEngine: SearchEngine = SearchEngine.GOOGLE
)

data class BrowserTab(
    val id: String = UUID.randomUUID().toString(),
    val url: String = "https://www.google.com",
    val title: String = "New Tab",
    val parentTabId: String? = null,
    val initialReferer: String = ""
)

data class HistoryItem(
    val title: String,
    val url: String,
    val timestamp: Long
)

object SettingsStore {
    private const val PREFS_NAME = "fastbrowser_prefs"
    private const val KEY_AD_BLOCK = "ad_block"
    private const val KEY_POPUP_BLOCK = "popup_block"
    private const val KEY_JAVASCRIPT = "javascript"
    private const val KEY_DESKTOP_MODE = "desktop_mode"
    private const val KEY_SEARCH_ENGINE = "search_engine"

    fun load(context: Context): BrowserSettings {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val engineName = prefs.getString(KEY_SEARCH_ENGINE, SearchEngine.GOOGLE.name)
        val engine = SearchEngine.entries.firstOrNull { it.name == engineName } ?: SearchEngine.GOOGLE
        return BrowserSettings(
            adBlockEnabled = prefs.getBoolean(KEY_AD_BLOCK, true),
            popupBlockEnabled = prefs.getBoolean(KEY_POPUP_BLOCK, true),
            javaScriptEnabled = prefs.getBoolean(KEY_JAVASCRIPT, true),
            desktopMode = prefs.getBoolean(KEY_DESKTOP_MODE, false),
            searchEngine = engine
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
            .apply()
    }
}

object TabStore {
    private const val PREFS_NAME = "fastbrowser_tabs"
    private const val KEY_TABS_JSON = "tabs_state"

    fun load(context: Context): Pair<List<BrowserTab>, Int> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_TABS_JSON, null)
            ?: return listOf(BrowserTab()) to 0

        return runCatching {
            val root = JSONObject(raw)
            val arr = root.optJSONArray("tabs") ?: JSONArray()
            val loaded = mutableListOf<BrowserTab>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id").ifBlank { UUID.randomUUID().toString() }
                val url = obj.optString("url").ifBlank { "https://www.google.com" }
                val title = obj.optString("title").ifBlank { url }
                loaded.add(BrowserTab(id = id, url = url, title = title))
            }
            if (loaded.isEmpty()) {
                listOf(BrowserTab()) to 0
            } else {
                val activeIdx = root.optInt("activeIndex", 0).coerceIn(0, loaded.lastIndex)
                loaded to activeIdx
            }
        }.getOrDefault(listOf(BrowserTab()) to 0)
    }

    fun save(context: Context, tabs: List<BrowserTab>, activeIndex: Int) {
        if (tabs.isEmpty()) return
        runCatching {
            val arr = JSONArray()
            tabs.forEach { tab ->
                arr.put(
                    JSONObject().apply {
                        put("id", tab.id)
                        put("url", tab.url)
                        put("title", tab.title)
                    }
                )
            }
            val root = JSONObject().apply {
                put("activeIndex", activeIndex.coerceIn(0, tabs.lastIndex))
                put("tabs", arr)
            }
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_TABS_JSON, root.toString())
                .commit()
        }
    }
}

object HistoryStore {
    private const val PREFS_NAME = "fastbrowser_history"
    private const val KEY_HISTORY_JSON = "history_items"
    private const val MAX_ITEMS = 200

    fun load(context: Context): List<HistoryItem> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_HISTORY_JSON, null)
            ?: return emptyList()

        return runCatching {
            val arr = JSONArray(raw)
            val result = mutableListOf<HistoryItem>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val url = obj.optString("url")
                if (url.isBlank()) continue
                val title = obj.optString("title").ifBlank { url }
                val ts = obj.optLong("timestamp", 0L)
                result.add(HistoryItem(title = title, url = url, timestamp = ts))
            }
            result
        }.getOrDefault(emptyList())
    }

    fun recordVisit(context: Context, title: String, url: String): List<HistoryItem> {
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            return load(context)
        }
        val cleanTitle = title.trim().ifBlank { url }
        val updated = (listOf(HistoryItem(cleanTitle, url, System.currentTimeMillis())) +
            load(context).filterNot { it.url == url })
            .take(MAX_ITEMS)
        saveAll(context, updated)
        return updated
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_HISTORY_JSON)
            .commit()
    }

    private fun saveAll(context: Context, items: List<HistoryItem>) {
        runCatching {
            val arr = JSONArray()
            items.forEach { item ->
                arr.put(
                    JSONObject().apply {
                        put("title", item.title)
                        put("url", item.url)
                        put("timestamp", item.timestamp)
                    }
                )
            }
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_HISTORY_JSON, arr.toString())
                .commit()
        }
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
