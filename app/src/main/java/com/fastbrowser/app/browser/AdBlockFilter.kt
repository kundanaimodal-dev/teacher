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
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class AdBlockFilter(initialEnabled: Boolean = true) {

    @Volatile
    var enabled: Boolean = initialEnabled

    private val _blockedCount = MutableStateFlow(0)
    val blockedCount: StateFlow<Int> = _blockedCount.asStateFlow()

    @Volatile
    private var remoteHosts: Set<String> = emptySet()
    private val cacheInitialized = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val safeHostKeywords = listOf(
        "google.com",
        "gstatic.com",
        "googleapis.com",
        "googleusercontent.com",
        "youtube.com",
        "youtu.be",
        "ytimg.com",
        "googlevideo.com",
        "github.com",
        "githubusercontent.com",
        "wikipedia.org",
        "cloudflare.com",
        "hcaptcha.com",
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
        "r2.dev",
        "jsdelivr.net",
        "cdnjs.cloudflare.com",
        "unpkg.com",
        "jquery.com"
    )

    private val allowedIframeKeywords = listOf(
        "cloudflare", "recaptcha", "hcaptcha", "youtube", "youtu.be", "vimeo",
        "dailymotion", "streamtape", "dood", "filemoon", "mixdrop", "mp4upload",
        "vidhide", "hubcloud", "hubdrive", "gdflix", "filepress", "google.com"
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
        "/fbevents.js",
        "tag.min.js",
        "sw.js"
    )

    private val rotatingHexScriptRegex = Regex("/[a-f0-9]{24,40}\\.js(\\?|$)")

    fun initAndSyncCache(context: Context) {
        if (!cacheInitialized.compareAndSet(false, true)) return
        val filesDir = context.applicationContext.filesDir
        runCatching { File(filesDir, "adblock_hosts.txt").delete() }
        runCatching { File(filesDir, "adblock_hosts_v2.txt").delete() }
        val cacheFile = File(filesDir, HOSTS_CACHE_FILE)

        if (cacheFile.exists()) {
            loadHostsFromFile(cacheFile)
        }

        val ageMs = System.currentTimeMillis() - cacheFile.lastModified()
        if (!cacheFile.exists() || ageMs > TimeUnit.HOURS.toMillis(24)) {
            scope.launch {
                val collected = HashSet<String>(65536)
                REMOTE_HOSTS_URLS.forEach { sourceUrl ->
                    runCatching {
                        val conn = (URL(sourceUrl).openConnection() as HttpURLConnection).apply {
                            connectTimeout = 10000
                            readTimeout = 15000
                        }
                        conn.inputStream.bufferedReader().use { reader ->
                            reader.forEachLine { line ->
                                val raw = line.trim()
                                if (raw.isEmpty() || raw.startsWith("#") ||
                                    raw.startsWith("!") || raw.startsWith("[") || raw.startsWith("@@")
                                ) {
                                    return@forEachLine
                                }
                                val cleanLine = raw.substringBefore('#').trim()
                                if (cleanLine.isNotEmpty()) {
                                    val parts = cleanLine.split(Regex("\\s+"))
                                    var host = (if (parts.size >= 2) parts[1] else parts[0])
                                        .lowercase()
                                        .removePrefix("*.")
                                        .removePrefix("||")
                                        .substringBefore('^')
                                    if (host.contains('.') && !host.startsWith(".") &&
                                        host != "localhost" && host != "0.0.0.0" &&
                                        !host.endsWith(".local") && !isSafeHost(host)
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
                    remoteHosts = collected
                }
            }
        }
    }

    private fun loadHostsFromFile(file: File) {
        runCatching {
            val loaded = HashSet<String>(65536)
            file.bufferedReader().use { reader ->
                reader.forEachLine { line ->
                    val host = line.substringBefore('#').trim().lowercase()
                    if (host.contains('.') && !host.startsWith(".") && !isSafeHost(host)) {
                        loaded.add(host)
                    }
                }
            }
            if (loaded.isNotEmpty()) {
                remoteHosts = loaded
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

    fun isThirdPartyAdResource(
        url: String,
        currentPageUrl: String,
        requestHeaders: Map<String, String> = emptyMap()
    ): Boolean {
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
        } || rotatingHexScriptRegex.containsMatchIn(lowerUrl)
        if (matchesAdResource) {
            _blockedCount.update { it + 1 }
            return true
        }

        // Block cross-domain ad iframes from unknown third-party domains
        val secFetchDest = requestHeaders.entries
            .firstOrNull { it.key.equals("Sec-Fetch-Dest", ignoreCase = true) }
            ?.value
            ?.lowercase()
            .orEmpty()
        val acceptHeader = requestHeaders.entries
            .firstOrNull { it.key.equals("Accept", ignoreCase = true) }
            ?.value
            ?.lowercase()
            .orEmpty()

        val isIframeSubDoc = secFetchDest == "iframe" ||
            (secFetchDest.isEmpty() && acceptHeader.contains("text/html"))

        if (isIframeSubDoc && allowedIframeKeywords.none { host.contains(it) }) {
            _blockedCount.update { it + 1 }
            return true
        }
        return false
    }

    fun isObviousAdRedirect(targetUrl: String): Boolean {
        if (!enabled || targetUrl.isBlank()) return false
        if (shouldBlock(targetUrl)) return true

        val targetUri = Uri.parse(targetUrl.lowercase())
        val targetHost = targetUri.host ?: return false
        if (isSafeHost(targetHost)) return false

        val cleanPath = targetUri.path.orEmpty().lowercase()
        if (cleanPath.endsWith(".mp4") || cleanPath.endsWith(".mkv") ||
            cleanPath.endsWith(".apk") || cleanPath.endsWith(".zip") ||
            cleanPath.endsWith(".pdf") || cleanPath.endsWith(".m3u8")
        ) {
            return false
        }

        val query = targetUri.query.orEmpty()
        val hasTrackerQuery = query.contains("zoneid=") || query.contains("clickid=") ||
            query.contains("subid=") || query.contains("pop=") ||
            query.contains("aff_id=") || query.contains("bannerid=")
        val hasAdRedirectPath = cleanPath.contains("/afu.php") || cleanPath.contains("/popunder") ||
            cleanPath.contains("/pop.php")

        if (hasTrackerQuery || hasAdRedirectPath) {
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
                if (window.__fastBrowserPopupGuardUrl === location.href) return;
                window.__fastBrowserPopupGuardUrl = location.href;
                var origOpen = window.open;
                var lastButtonTapAt = 0;
                var markTap = function(e) {
                    var t = e && e.target;
                    if (t && t.closest && t.closest('a[href], button, [role="button"], input[type="submit"], input[type="button"]')) {
                        lastButtonTapAt = Date.now();
                    }
                };
                document.addEventListener('pointerdown', markTap, true);
                document.addEventListener('touchstart', markTap, true);
                document.addEventListener('click', markTap, true);

                var adMarkers = ['popads', 'popcash', 'popunder', 'adsterra', 'propeller',
                    'exoclick', 'onclk', 'onclick', 'doubleclick', 'realsrv', 'magsrv',
                    'tsyndicate', 'monetag', 'highperformanceformat', 'effectivegatecpm',
                    'profitablegatecpm', 'zoneid=', 'clickid=', '1xbet', 'melbet', 'mostbet'];

                window.open = function(url, target, features) {
                    var u = (url || '').toString().trim();
                    var lower = u.toLowerCase();
                    if (!lower || lower === 'about:blank' || lower.indexOf('javascript:') === 0) {
                        return null;
                    }
                    for (var i = 0; i < adMarkers.length; i++) {
                        if (lower.indexOf(adMarkers[i]) !== -1) {
                            return null;
                        }
                    }
                    // Allow real button/link taps (like "Get Link"), block body-click popunders & auto-popups
                    if (Date.now() - lastButtonTapAt > 2000) {
                        return null;
                    }
                    return origOpen ? origOpen.call(window, url, target, features) : null;
                };

                // Block detached hidden <a target="_blank">.click() popunder traps
                if (!window.__fastBrowserAnchorGuard && HTMLAnchorElement && HTMLAnchorElement.prototype) {
                    window.__fastBrowserAnchorGuard = true;
                    var origAnchorClick = HTMLAnchorElement.prototype.click;
                    HTMLAnchorElement.prototype.click = function() {
                        var href = (this.getAttribute('href') || '').toLowerCase();
                        var inDom = document.body && document.body.contains(this);
                        var isBlobOrDl = href.indexOf('blob:') === 0 ||
                            href.indexOf('data:') === 0 || this.hasAttribute('download');
                        if (!inDom && !isBlobOrDl && href.indexOf('http') === 0 && this.target === '_blank') {
                            try {
                                var u = new URL(href, window.location.href);
                                if (u.hostname !== window.location.hostname) {
                                    return;
                                }
                            } catch (e) {}
                        }
                        return origAnchorClick.apply(this, arguments);
                    };
                }
            })();
        """.trimIndent()
    }

    fun cosmeticBlockScript(): String {
        return """
            (function() {
                if (!document.getElementById('__fastbrowser_ad_css')) {
                    var style = document.createElement('style');
                    style.id = '__fastbrowser_ad_css';
                    style.textContent = `
                        ins.adsbygoogle,
                        [id^="google_ads_iframe"],
                        [id^="div-gpt-ad"],
                        [id*="mgid"],
                        [class*="mgid"],
                        [id*="taboola"],
                        [id*="outbrain"],
                        [data-zone],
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
                        a[href*="1xbet"],
                        a[href*="melbet"],
                        a[href*="mostbet"],
                        a[href*="parimatch"],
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
                                src.indexOf('adsterra') !== -1 || src.indexOf('exoclick') !== -1 ||
                                src.indexOf('zone') !== -1) {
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

                        // 1) Transparent full-screen click-hijack overlay
                        if (rect.width >= vw * 0.65 && rect.height >= vh * 0.65) {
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

                        // 2) Sticky floating top/bottom ad banner containing ad iframe or external banner img
                        if (cs.position === 'fixed' && rect.height <= 160 && rect.width >= vw * 0.5 &&
                            (rect.top <= 10 || rect.bottom >= vh - 10)) {
                            var hasAdChild = el.querySelector('iframe, a[target="_blank"] > img');
                            var hasRealNav = el.querySelector('nav, input, form');
                            if (hasAdChild && !hasRealNav && (el.innerText || '').trim().length < 25) {
                                el.style.display = 'none';
                                el.style.pointerEvents = 'none';
                            }
                        }
                    }

                    // 3) Standard IAB ad banner images linking off-site (preserve real download buttons)
                    var safeBtnRe = /(download|get\s*link|verify|instant|server|drive|cloud|1080p|720p|480p|fast)/i;
                    var safeHostRe = /(hubcloud|hubdrive|gdflix|filepress|pixeldrain|gofile|mediafire|mega\.nz|google\.com|indown|youtube)/i;
                    var adLinks = document.querySelectorAll('a[href^="http"] > img');
                    for (var j = 0; j < adLinks.length; j++) {
                        var img = adLinks[j];
                        var link = img.parentElement;
                        var href = link.getAttribute('href') || '';
                        try {
                            var parsed = new URL(href, window.location.href);
                            if (parsed.hostname === window.location.hostname || safeHostRe.test(parsed.hostname)) continue;
                            var ir = img.getBoundingClientRect();
                            var txt = (link.innerText || '') + ' ' + (img.alt || '') + ' ' + (link.title || '');
                            if (safeBtnRe.test(txt)) continue;
                            var isIabSize = (ir.width >= 280 && ir.height >= 45 && ir.height <= 260) ||
                                (ir.width >= 150 && ir.height >= 240);
                            if (isIabSize) {
                                link.style.display = 'none';
                                link.style.pointerEvents = 'none';
                            }
                        } catch (e) {}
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
        private const val HOSTS_CACHE_FILE = "adblock_hosts_v3.txt"
        private val REMOTE_HOSTS_URLS = listOf(
            "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/wildcard/light-onlydomains.txt",
            "https://small.oisd.nl/domainswild2",
            "https://raw.githubusercontent.com/r-a-y/mobile-hosts/master/AdguardDNS.txt",
            "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=hosts&showintro=0&mimetype=plaintext"
        )
    }
}
