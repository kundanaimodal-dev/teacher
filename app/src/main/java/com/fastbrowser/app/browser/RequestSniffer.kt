package com.fastbrowser.app.browser

import android.net.Uri
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebResourceRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class SniffedMedia(
    val url: String,
    val cookie: String,
    val userAgent: String,
    val referer: String,
    val fileName: String? = null
)

class RequestSniffer {

    private val targetExtensions = setOf("mp4", "mkv", "m3u8", "zip", "apk", "pdf")

    private val _detectedItems = MutableStateFlow<List<SniffedMedia>>(emptyList())
    val detectedItems: StateFlow<List<SniffedMedia>> = _detectedItems.asStateFlow()

    fun inspectRequest(
        request: WebResourceRequest,
        fallbackUserAgent: String,
        fallbackReferer: String
    ) {
        val uri = request.url ?: return
        val url = uri.toString()
        if (!url.startsWith("http://") && !url.startsWith("https://")) return

        val path = uri.lastPathSegment?.lowercase().orEmpty()
        val extension = path.substringAfterLast('.', "")

        if (extension in targetExtensions || hasMediaExtensionInUrl(url)) {
            val cookie = safeGetCookie(url)
            val headers = request.requestHeaders.orEmpty()
            val referer = headers.entries
                .firstOrNull { it.key.equals("Referer", ignoreCase = true) }
                ?.value
                ?.takeIf { it.isNotBlank() }
                ?: fallbackReferer
            val userAgent = headers.entries
                .firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }
                ?.value
                ?.takeIf { it.isNotBlank() }
                ?: fallbackUserAgent

            val fileName = uri.lastPathSegment?.takeIf { it.isNotBlank() }
                ?: URLUtil.guessFileName(url, null, null).ifBlank { "media.bin" }

            addItem(
                SniffedMedia(
                    url = url,
                    cookie = cookie,
                    userAgent = userAgent,
                    referer = referer,
                    fileName = fileName
                )
            )
        }
    }

    fun onDownloadDetected(
        url: String,
        userAgent: String,
        contentDisposition: String?,
        mimetype: String?,
        referer: String
    ) {
        if (url.isBlank()) return
        val cookie = safeGetCookie(url)
        val guessedName = URLUtil.guessFileName(url, contentDisposition, mimetype)
            .ifBlank { "download.bin" }
        addItem(
            SniffedMedia(
                url = url,
                cookie = cookie,
                userAgent = userAgent,
                referer = referer,
                fileName = guessedName
            )
        )
    }

    private fun safeGetCookie(url: String): String {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return ""
        return runCatching { CookieManager.getInstance().getCookie(url).orEmpty() }
            .getOrDefault("")
    }

    private fun hasMediaExtensionInUrl(url: String): Boolean {
        val lower = url.lowercase().substringBefore('?').substringBefore('#')
        return targetExtensions.any { ext -> lower.endsWith(".$ext") }
    }

    private fun addItem(item: SniffedMedia) {
        _detectedItems.update { current ->
            if (current.any { it.url == item.url }) current else current + item
        }
    }
}
