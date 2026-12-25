package com.fastbrowser.app.browser

import android.net.Uri
import android.webkit.WebResourceResponse
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.ByteArrayInputStream

class AdBlockFilter(initialEnabled: Boolean = true) {

    @Volatile
    var enabled: Boolean = initialEnabled

    private val _blockedCount = MutableStateFlow(0)
    val blockedCount: StateFlow<Int> = _blockedCount.asStateFlow()

    private val blockedDomains = setOf(
        // Google Ads & Analytics
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "adservice.google.com",
        "pagead2.googlesyndication.com",
        "tpc.googlesyndication.com",
        "partner.googleadservices.com",
        "ade.googlesyndication.com",
        "admob.com",
        "2mdn.net",
        "google-analytics.com",
        "analytics.google.com",
        "googletagmanager.com",
        "googletagservices.com",

        // Popups, Redirects & Streaming Ads
        "popads.net",
        "popcash.net",
        "propellerads.com",
        "propu.sh",
        "adsterra.com",
        "highperformanceformat.com",
        "effectivegatecpm.com",
        "profitablegatecpm.com",
        "exoclick.com",
        "juicyads.com",
        "trafficjunky.com",
        "clickadu.com",
        "hilltopads.net",
        "admaven.com",
        "ad-maven.com",
        "onclkds.com",
        "acscdn.com",
        "pushame.com",
        "realsrv.com",
        "tsyndicate.com",
        "syndication.realsrv.com",
        "monetag.com",
        "alwingulla.com",

        // Native & Programmatic Ad Networks
        "mgid.com",
        "revcontent.com",
        "taboola.com",
        "outbrain.com",
        "adnxs.com",
        "pubmatic.com",
        "rubiconproject.com",
        "criteo.com",
        "criteo.net",
        "openx.net",
        "casalemedia.com",
        "indexww.com",
        "sharethrough.com",
        "triplelift.com",
        "bidswitch.net",
        "smartadserver.com",
        "33across.com",
        "sovrn.com",
        "lijit.com",
        "yieldmo.com",
        "kargo.com",
        "gumgum.com",
        "teads.tv",
        "sonobi.com",
        "undertone.com",
        "mediavine.com",
        "adthrive.com",
        "ezoic.net",
        "ezojs.com",
        "monumetric.com",
        "setupad.com",
        "snigelweb.com",
        "amazon-adsystem.com",
        "aax.amazon-adsystem.com",
        "ads.yahoo.com",
        "advertising.com",
        "adform.net",
        "adroll.com",
        "mathtag.com",
        "quantserve.com",
        "scorecardresearch.com",
        "moatads.com",
        "adsafeprotected.com",
        "doubleverify.com",
        "flashtalking.com",
        "sizmek.com",
        "serving-sys.com",
        "inmobi.com",
        "applovin.com",
        "unityads.unity3d.com",
        "vungle.com",
        "chartboost.com",
        "adcolony.com",
        "ironsrc.com",

        // Social & Third-party Trackers
        "connect.facebook.net",
        "pixel.facebook.com",
        "ads.twitter.com",
        "analytics.twitter.com",
        "ads.linkedin.com",
        "px.ads.linkedin.com",
        "ads.tiktok.com",
        "analytics.tiktok.com",
        "mc.yandex.ru",
        "yandexadexchange.net",
        "hotjar.com",
        "clarity.ms",
        "fullstory.com",
        "mouseflow.com",
        "crazyegg.com",
        "chartbeat.com",
        "nr-data.net",
        "onesignal.com",
        "branch.io",
        "adjust.com",
        "appsflyer.com",
        "mixpanel.com",
        "amplitude.com",
        "segment.io",
        "segment.com"
    )

    private val blockedUrlPatterns = listOf(
        "/pagead/",
        "/adserver/",
        "/adservice/",
        "/doubleclick/",
        "adsbygoogle",
        "popunder",
        "prebid.js",
        "/vast.xml",
        "/adsystem/"
    )

    fun shouldBlock(url: String): Boolean {
        if (!enabled || url.isBlank()) return false
        val lowerUrl = url.lowercase()
        val host = Uri.parse(lowerUrl).host ?: return false

        val domainMatched = blockedDomains.any { domain ->
            host == domain || host.endsWith(".$domain")
        }
        val patternMatched = !domainMatched && blockedUrlPatterns.any { pattern ->
            lowerUrl.contains(pattern)
        }

        if (domainMatched || patternMatched) {
            _blockedCount.update { it + 1 }
            return true
        }
        return false
    }

    fun resetCount() {
        _blockedCount.value = 0
    }

    fun emptyResponse(): WebResourceResponse {
        return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
    }

    fun cosmeticBlockScript(): String {
        return """
            (function() {
                if (window.__fastBrowserAdCssApplied) return;
                window.__fastBrowserAdCssApplied = true;
                var style = document.createElement('style');
                style.textContent = `
                    ins.adsbygoogle,
                    [id^="google_ads_iframe"],
                    [id^="div-gpt-ad"],
                    iframe[src*="doubleclick"],
                    iframe[src*="googlesyndication"],
                    iframe[src*="adsterra"],
                    iframe[src*="exoclick"],
                    .adsbygoogle,
                    .ad-banner,
                    .ad-container,
                    .adsbox {
                        display: none !important;
                        visibility: hidden !important;
                        height: 0 !important;
                    }
                `;
                (document.head || document.documentElement).appendChild(style);
            })();
        """.trimIndent()
    }
}
