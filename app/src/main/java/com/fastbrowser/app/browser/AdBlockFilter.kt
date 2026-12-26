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
        "ouo.io",
        "ouo.press",
        "sh.st",
        "shorte.st",
        "linkshrink.net",
        "adf.ly",
        "bc.vc",
        "adkeeper.com",
        "adskeeper.com",
        "adskeeper.co.uk",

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
        "adserver",
        "adkeeper",
        "adskeeper"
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
        "/pop.js",
        "/invoke.js",
        "/show_ads.js",
        "zoneid=",
        "atoptions"
    )

    private val suspiciousThirdPartyScriptPatterns = listOf(
        "/ads.js",
        "/ad.js",
        "/advert",
        "/pop.js",
        "/popup",
        "/popunder",
        "/native.js",
        "/banner",
        "/tracker",
        "/analytics.js",
        "/gtag/js",
        "/gtm.js",
        "/fbevents.js"
    )

    private val suspiciousAdTlds = setOf(
        "xyz", "top", "click", "icu", "buzz", "cfd", "sbs",
        "cyou", "monster", "rest", "fun", "online", "site", "shop"
    )

    fun initAndSyncCache(context: Context) {
        if (!cacheInitialized.compareAndSet(false, true)) return
        val cacheFile = File(context.applicationContext.filesDir, HOSTS_CACHE_FILE)

        if (cacheFile.exists()) {
            loadHostsFromFile(cacheFile)
        }

        val ageMs = System.currentTimeMillis() - cacheFile.lastModified()
        if (!cacheFile.exists() || ageMs > TimeUnit.HOURS.toMillis(24)) {
            scope.launch {
                val collected = HashSet<String>(8192)
                REMOTE_HOSTS_URLS.forEach { sourceUrl ->
                    runCatching {
                        val conn = (URL(sourceUrl).openConnection() as HttpURLConnection).apply {
                            connectTimeout = 8000
                            readTimeout = 8000
                        }
                        conn.inputStream.bufferedReader().use { reader ->
                            reader.forEachLine { line ->
                                val trimmed = line.trim()
                                if (trimmed.isNotEmpty() && !trimmed.startsWith("#")) {
                                    val parts = trimmed.split(Regex("\\s+"))
                                    val host = parts.lastOrNull()?.lowercase()
                                    if (!host.isNullOrBlank() && host != "localhost" &&
                                        host != "0.0.0.0" && !isSafeHost(host)
                                    ) {
                                        collected.add(host)
                                    }
                                }
                            }
                        }
                        conn.disconnect()
                    }
                }
                if (collected.isNotEmpty()) {
                    runCatching { cacheFile.writeText(collected.joinToString("\n")) }
                    remoteHosts.addAll(collected)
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

    fun isThirdPartyAdResource(url: String, currentPageUrl: String): Boolean {
        if (!enabled || url.isBlank()) return false
        if (shouldBlock(url)) return true

        val lowerUrl = url.lowercase()
        val host = Uri.parse(lowerUrl).host ?: return false
        if (isSafeHost(host)) return false

        val currentHost = Uri.parse(currentPageUrl.lowercase()).host
        val isCrossDomain = !currentHost.isNullOrBlank() &&
            host != currentHost &&
            !host.endsWith(".$currentHost") &&
            !currentHost.endsWith(".$host")

        if (!isCrossDomain) return false

        val matchesAdResource = suspiciousThirdPartyScriptPatterns.any { pattern ->
            lowerUrl.contains(pattern)
        }
        if (matchesAdResource) {
            _blockedCount.update { it + 1 }
            return true
        }
        return false
    }

    fun isBlockedOrSuspiciousPopup(
        targetUrl: String,
        currentPageUrl: String,
        isFromAnchorTap: Boolean
    ): Boolean {
        if (!enabled) return false
        if (shouldBlock(targetUrl)) return true

        val targetUri = Uri.parse(targetUrl.lowercase())
        val targetHost = targetUri.host ?: return false
        if (isSafeHost(targetHost)) return false

        // Direct media files should not be blocked as popups
        val cleanPath = targetUri.path.orEmpty().lowercase()
        if (cleanPath.endsWith(".mp4") || cleanPath.endsWith(".mkv") ||
            cleanPath.endsWith(".apk") || cleanPath.endsWith(".zip") ||
            cleanPath.endsWith(".pdf") || cleanPath.endsWith(".m3u8")
        ) {
            return false
        }

        val currentHost = Uri.parse(currentPageUrl.lowercase()).host
        val isCrossDomain = !currentHost.isNullOrBlank() &&
            targetHost != currentHost &&
            !targetHost.endsWith(".$currentHost") &&
            !currentHost.endsWith(".$targetHost")

        if (!isCrossDomain) return false

        // If user did NOT tap a real <a> link (click-hijack on body/div/script), block cross-domain popups
        if (!isFromAnchorTap) {
            _blockedCount.update { it + 1 }
            return true
        }

        val query = targetUri.query.orEmpty()
        val tld = targetHost.substringAfterLast('.', "")
        val hasTrackerQuery = query.contains("zoneid=") || query.contains("clickid=") ||
            query.contains("subid=") || query.contains("pop=") ||
            query.contains("aff_id=") || query.contains("bannerid=")
        val hasAdRedirectPath = cleanPath.contains("/afu") || cleanPath.contains("/pop") ||
            cleanPath.contains("/clk") || cleanPath.contains("/jump")

        if (hasTrackerQuery || hasAdRedirectPath || (tld in suspiciousAdTlds && query.length > 25)) {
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

    fun isSafeHost(host: String): Boolean {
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
        if (!blockPopups) return ""
        return """
            (function() {
                if (window.__fastBrowserPopupGuard) return;
                window.__fastBrowserPopupGuard = true;
                var origOpen = window.open;
                var safeHosts = ['hubcloud', 'hubdrive', 'gdflix', 'filepress', 'pixeldrain',
                    'buzzheavier', 'gofile', 'mediafire', 'mega.nz', 'google.com', 'indown'];
                window.open = function(url, target, features) {
                    var u = (url || '').toString().trim();
                    var lower = u.toLowerCase();
                    if (!lower || lower === 'about:blank' || lower.indexOf('javascript:') === 0) {
                        return null;
                    }
                    try {
                        var parsed = new URL(u, window.location.href);
                        var isSameHost = parsed.hostname === window.location.hostname;
                        var isSafe = safeHosts.some(function(k) {
                            return parsed.hostname.indexOf(k) !== -1;
                        });
                        var isMedia = /\.(mp4|mkv|m3u8|zip|apk|pdf)(\?|$)/i.test(parsed.pathname);
                        if (!isSameHost && !isSafe && !isMedia) {
                            return null;
                        }
                    } catch (e) {
                        return null;
                    }
                    return origOpen ? origOpen.call(window, url, target, features) : null;
                };
            })();
        """.trimIndent()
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
                        iframe[src*="highperformanceformat"],
                        iframe[src*="effectivegatecpm"],
                        iframe[src*="profitablegatecpm"],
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

                function cleanAdOverlays() {
                    var vw = window.innerWidth || document.documentElement.clientWidth;
                    var vh = window.innerHeight || document.documentElement.clientHeight;
                    var nodes = document.querySelectorAll('div, a, section, aside, iframe');
                    for (var i = 0; i < nodes.length; i++) {
                        var el = nodes[i];
                        if (el.tagName === 'IFRAME') {
                            var src = (el.getAttribute('src') || '').toLowerCase();
                            if (!src || src === 'about:blank' || src.indexOf('pop') !== -1 ||
                                src.indexOf('adsterra') !== -1 || src.indexOf('exoclick') !== -1) {
                                var r = el.getBoundingClientRect();
                                if (r.width <= 2 || r.height <= 2 || r.width >= vw * 0.75) {
                                    el.style.display = 'none';
                                    el.style.pointerEvents = 'none';
                                }
                            }
                            continue;
                        }
                        var cs = window.getComputedStyle(el);
                        if (cs.position !== 'fixed' && cs.position !== 'absolute') continue;
                        var z = parseInt(cs.zIndex, 10);
                        if (isNaN(z) || z < 100) continue;
                        var rect = el.getBoundingClientRect();
                        if (rect.width < vw * 0.65 || rect.height < vh * 0.65) continue;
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
                }

                cleanAdOverlays();
                if (!window.__fastBrowserAdObserver && window.MutationObserver && document.body) {
                    window.__fastBrowserAdObserver = new MutationObserver(function() {
                        cleanAdOverlays();
                    });
                    window.__fastBrowserAdObserver.observe(document.body, {
                        childList: true,
                        subtree: true
                    });
                }
            })();
        """.trimIndent()
    }

    companion object {
        private const val HOSTS_CACHE_FILE = "adblock_hosts.txt"
        private val REMOTE_HOSTS_URLS = listOf(
            "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=hosts&showintro=0&mimetype=plaintext",
            "https://adaway.org/hosts.txt"
        )
    }
}
