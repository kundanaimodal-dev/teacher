package com.fastbrowser.app.browser

import android.content.Context
import android.net.Uri
import android.webkit.WebResourceResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class AdBlockFilter(initialEnabled: Boolean = true) {

    @Volatile
    var enabled: Boolean = initialEnabled

    private val _blockedCount = MutableStateFlow(0)
    val blockedCount: StateFlow<Int> = _blockedCount.asStateFlow()

    private val remoteHosts = ConcurrentHashMap.newKeySet<String>()
    private val cacheInitialized = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val safeHostKeywords = listOf(
        "google.com",
        "gstatic.com",
        "googleapis.com",
        "googleusercontent.com",
        "youtube.com",
        "ytimg.com",
        "googlevideo.com",
        "github.com",
        "githubusercontent.com",
        "wikipedia.org",
        "hubcloud",
        "hubdrive",
        "gdflix",
        "filepress",
        "pixeldrain",
        "buzzheavier",
        "gofile",
        "mediafire",
        "mega.nz",
        "indown",
        "cdninstagram",
        "fbcdn.net",
        "duckduckgo.com",
        "bing.com",
        "workers.dev",
        "r2.dev"
    )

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

        // Popups, Popunders, Redirects & Download-Site Ad Networks
        "popads.net",
        "popcash.net",
        "popmyads.com",
        "popunder.net",
        "popundertotal.com",
        "propellerads.com",
        "propu.sh",
        "propush.me",
        "adsterra.com",
        "adsterratools.com",
        "highperformanceformat.com",
        "effectivegatecpm.com",
        "profitablegatecpm.com",
        "profitabledisplaynetwork.com",
        "topcreativeformat.com",
        "exoclick.com",
        "exosrv.com",
        "syndication.exoclick.com",
        "juicyads.com",
        "jads.co",
        "trafficjunky.com",
        "trafficstars.com",
        "trafficfactory.biz",
        "clickadu.com",
        "clkrev.com",
        "hilltopads.net",
        "admaven.com",
        "ad-maven.com",
        "onclkds.com",
        "onclickalgo.com",
        "onclickmax.com",
        "onclickperformance.com",
        "go.onclasrv.com",
        "go.padsdel.com",
        "go.rdrtrk.com",
        "acscdn.com",
        "pushame.com",
        "pushwelcome.com",
        "wpushsdk.com",
        "richpush.co",
        "realsrv.com",
        "magsrv.com",
        "tsyndicate.com",
        "syndication.realsrv.com",
        "monetag.com",
        "alwingulla.com",
        "adsco.re",
        "adspyglass.com",
        "adtng.com",
        "a-ads.com",
        "adcash.com",
        "bidgear.com",
        "bnmla.com",
        "dolohen.com",
        "doublepimp.com",
        "ero-advertising.com",
        "fly-ads.com",
        "kadam.net",
        "los-pollos.com",
        "mondiad.com",
        "opoxv.com",
        "plugrush.com",
        "pussl.com",
        "zeroredirect.com",
        "ebocornac.com",
        "dtscout.com",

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
        "vidoomy.com",
        "spotx.tv",
        "getadmiral.com",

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
        "segment.com",
        "histats.com",
        "whos.amung.us",
        "amung.us"
    )

    private val suspiciousHostKeywords = listOf(
        "popads",
        "popcash",
        "popunder",
        "adsterra",
        "propeller",
        "exoclick",
        "exosrv",
        "realsrv",
        "magsrv",
        "tsyndicate",
        "onclk",
        "onclick",
        "clickadu",
        "admaven",
        "hilltopads",
        "acscdn",
        "alwingulla",
        "highperformanceformat",
        "effectivegatecpm",
        "profitablegatecpm",
        "topcreativeformat",
        "pushwelcome",
        "propush",
        "wpushsdk",
        "monetag",
        "bidgear",
        "dolohen",
        "opoxv",
        "trafficstars",
        "trafficjunky",
        "juicyads",
        "plugrush",
        "adspyglass",
        "adtng",
        "adcash",
        "adserver"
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
        "/adsystem/",
        "/bannerads/",
        "/pop.js"
    )

    fun initAndSyncCache(context: Context) {
        if (!cacheInitialized.compareAndSet(false, true)) return
        val cacheFile = File(context.applicationContext.filesDir, HOSTS_CACHE_FILE)

        // Load cached hosts quickly if present
        if (cacheFile.exists()) {
            loadHostsFromFile(cacheFile)
        }

        // Refresh in background once every 24h; fails silently when offline
        val ageMs = System.currentTimeMillis() - cacheFile.lastModified()
        if (!cacheFile.exists() || ageMs > TimeUnit.HOURS.toMillis(24)) {
            scope.launch {
                runCatching {
                    val conn = (URL(REMOTE_HOSTS_URL).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 8000
                        readTimeout = 8000
                    }
                    conn.inputStream.bufferedReader().use { reader ->
                        val parsed = HashSet<String>(4096)
                        reader.forEachLine { line ->
                            val trimmed = line.trim()
                            if (trimmed.isNotEmpty() && !trimmed.startsWith("#")) {
                                val parts = trimmed.split(Regex("\\s+"))
                                val host = parts.lastOrNull()?.lowercase()
                                if (!host.isNullOrBlank() && host != "localhost" && !isSafeHost(host)) {
                                    parsed.add(host)
                                }
                            }
                        }
                        if (parsed.isNotEmpty()) {
                            cacheFile.writeText(parsed.joinToString("\n"))
                            remoteHosts.addAll(parsed)
                        }
                    }
                    conn.disconnect()
                }
            }
        }
    }

    private fun loadHostsFromFile(file: File) {
        runCatching {
            file.bufferedReader().use { reader ->
                reader.forEachLine { line ->
                    val host = line.trim().lowercase()
                    if (host.isNotEmpty() && !isSafeHost(host)) {
                        remoteHosts.add(host)
                    }
                }
            }
        }
    }

    fun shouldBlock(url: String): Boolean {
        if (!enabled || url.isBlank()) return false
        val lowerUrl = url.lowercase()
        val host = Uri.parse(lowerUrl).host ?: return false

        val domainMatched = blockedDomains.any { domain ->
            host == domain || host.endsWith(".$domain")
        }
        if (domainMatched) {
            _blockedCount.update { it + 1 }
            return true
        }

        if (isSafeHost(host)) return false

        val remoteMatched = remoteHosts.contains(host) || hasParentMatchInRemote(host)
        val keywordMatched = !remoteMatched && suspiciousHostKeywords.any { kw ->
            host.contains(kw)
        }
        val patternMatched = !remoteMatched && !keywordMatched &&
            blockedUrlPatterns.any { pattern -> lowerUrl.contains(pattern) }

        if (remoteMatched || keywordMatched || patternMatched) {
            _blockedCount.update { it + 1 }
            return true
        }
        return false
    }

    fun isBlockedOrSuspiciousRedirect(targetUrl: String, currentPageUrl: String): Boolean {
        if (!enabled) return false
        if (shouldBlock(targetUrl)) return true

        val targetUri = Uri.parse(targetUrl.lowercase())
        val targetHost = targetUri.host ?: return false
        if (isSafeHost(targetHost)) return false

        val currentHost = Uri.parse(currentPageUrl.lowercase()).host
        val isCrossDomain = !currentHost.isNullOrBlank() &&
            targetHost != currentHost &&
            !targetHost.endsWith(".$currentHost") &&
            !currentHost.endsWith(".$targetHost")

        if (!isCrossDomain) return false

        // Catch obvious rotating popunder tracker URLs carrying zone/click tracker params
        val query = targetUri.query.orEmpty()
        val hasAdTrackerParams = (query.contains("zoneid=") || query.contains("clickid=") ||
            query.contains("subid=") || query.contains("pop=")) &&
            (targetHost.endsWith(".xyz") || targetHost.endsWith(".top") ||
                targetHost.endsWith(".click") || targetHost.endsWith(".icu") ||
                targetHost.endsWith(".buzz"))

        if (hasAdTrackerParams) {
            _blockedCount.update { it + 1 }
            return true
        }
        return false
    }

    private fun hasParentMatchInRemote(host: String): Boolean {
        var idx = host.indexOf('.')
        while (idx != -1) {
            val parent = host.substring(idx + 1)
            if (remoteHosts.contains(parent)) return true
            idx = host.indexOf('.', idx + 1)
        }
        return false
    }

    private fun isSafeHost(host: String): Boolean {
        return safeHostKeywords.any { safe ->
            host == safe || host.endsWith(".$safe") || host.contains(safe)
        }
    }

    fun resetCount() {
        _blockedCount.value = 0
    }

    fun emptyResponse(): WebResourceResponse {
        return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
    }

    fun antiAdEarlyScript(blockPopups: Boolean): String {
        val blockWindowOpen = if (blockPopups) {
            """
            (function() {
                if (window.__fastBrowserPopupGuard) return;
                window.__fastBrowserPopupGuard = true;
                var origOpen = window.open;
                var lastOpenAt = 0;
                window.open = function(url, target, features) {
                    var now = Date.now();
                    var u = (url || '').toString().toLowerCase();
                    if (!u || u === 'about:blank' || u.indexOf('javascript:') === 0) {
                        return null;
                    }
                    if (u.indexOf('pop') !== -1 || u.indexOf('adsterra') !== -1 ||
                        u.indexOf('propeller') !== -1 || u.indexOf('exoclick') !== -1 ||
                        u.indexOf('onclk') !== -1 || u.indexOf('doubleclick') !== -1) {
                        return null;
                    }
                    if (now - lastOpenAt < 800) {
                        return null;
                    }
                    lastOpenAt = now;
                    return origOpen ? origOpen.call(window, url, target, features) : null;
                };
            })();
            """.trimIndent()
        } else {
            ""
        }
        return blockWindowOpen
    }

    fun cosmeticBlockScript(): String {
        return """
            (function() {
                if (!window.__fastBrowserAdCssApplied) {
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
                        iframe[src*="popads"],
                        iframe[src*="propeller"],
                        iframe[src*="realsrv"],
                        iframe[src*="tsyndicate"],
                        .adsbygoogle,
                        .ad-banner,
                        .ad-container,
                        .adsbox {
                            display: none !important;
                            visibility: hidden !important;
                            height: 0 !important;
                            pointer-events: none !important;
                        }
                    `;
                    (document.head || document.documentElement).appendChild(style);
                }

                // Disable invisible full-screen click-hijack overlays without touching real buttons
                var vw = window.innerWidth || document.documentElement.clientWidth;
                var vh = window.innerHeight || document.documentElement.clientHeight;
                var nodes = document.querySelectorAll('div, a, section, aside');
                for (var i = 0; i < nodes.length; i++) {
                    var el = nodes[i];
                    var cs = window.getComputedStyle(el);
                    if (cs.position !== 'fixed' && cs.position !== 'absolute') continue;
                    var z = parseInt(cs.zIndex, 10);
                    if (isNaN(z) || z < 500) continue;
                    var rect = el.getBoundingClientRect();
                    if (rect.width < vw * 0.75 || rect.height < vh * 0.75) continue;
                    var hasInteractive = el.querySelector('button, input, video, a[href], form');
                    var textLen = (el.innerText || '').trim().length;
                    var isTransparent = cs.opacity === '0' ||
                        cs.backgroundColor === 'transparent' ||
                        cs.backgroundColor === 'rgba(0, 0, 0, 0)';
                    if (isTransparent && !hasInteractive && textLen === 0) {
                        el.style.pointerEvents = 'none';
                        el.style.display = 'none';
                    }
                }
            })();
        """.trimIndent()
    }

    companion object {
        private const val HOSTS_CACHE_FILE = "adblock_hosts.txt"
        private const val REMOTE_HOSTS_URL =
            "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=hosts&showintro=0&mimetype=plaintext"
    }
}
