package com.fastbrowser.app.browser

import android.net.Uri
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream

class AdBlockFilter {

    private val blockedDomains = setOf(
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "adservice.google.com",
        "pagead2.googlesyndication.com",
        "analytics.google.com",
        "google-analytics.com",
        "adnxs.com",
        "ads.yahoo.com",
        "taboola.com",
        "outbrain.com",
        "pubmatic.com",
        "rubiconproject.com",
        "criteo.com",
        "scorecardresearch.com",
        "moatads.com",
        "adsafeprotected.com"
    )

    fun shouldBlock(url: String): Boolean {
        val host = Uri.parse(url).host?.lowercase() ?: return false
        return blockedDomains.any { domain ->
            host == domain || host.endsWith(".$domain")
        }
    }

    fun emptyResponse(): WebResourceResponse {
        return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
    }
}
