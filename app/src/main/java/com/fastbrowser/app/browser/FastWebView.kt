package com.fastbrowser.app.browser

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Message
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView

private const val DESKTOP_USER_AGENT =
    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36"

private class WebViewPageState(
    @Volatile var currentPageUrl: String,
    @Volatile var blockPopups: Boolean,
    @Volatile var activeUserAgent: String,
    var defaultMobileUserAgent: String = "",
    var lastDesktopMode: Boolean = false,
    var lastJsEnabled: Boolean = true
)

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun FastWebView(
    url: String,
    modifier: Modifier = Modifier,
    isActive: Boolean = true,
    javaScriptEnabled: Boolean = true,
    popupBlockEnabled: Boolean = true,
    desktopMode: Boolean = false,
    requestSniffer: RequestSniffer = remember { RequestSniffer() },
    adBlockFilter: AdBlockFilter = remember { AdBlockFilter() },
    onUrlChange: (String) -> Unit = {},
    onPageVisited: (url: String, title: String) -> Unit = { _, _ -> },
    onDownloadDetected: () -> Unit = {},
    onProgressChange: (Int) -> Unit = {},
    onWebViewCreated: (WebView) -> Unit = {}
) {
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var canGoBack by remember { mutableStateOf(false) }
    var lastHandledUrl by remember { mutableStateOf(url) }
    val pageState = remember {
        WebViewPageState(
            currentPageUrl = url,
            blockPopups = popupBlockEnabled,
            activeUserAgent = "",
            lastDesktopMode = desktopMode,
            lastJsEnabled = javaScriptEnabled
        )
    }

    BackHandler(enabled = isActive && canGoBack) {
        webViewRef?.goBack()
    }

    AndroidView(
        modifier = modifier,
        factory = { context ->
            adBlockFilter.initAndSyncCache(context)
            WebView(context).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )

                val defaultUa = settings.userAgentString.orEmpty()
                pageState.defaultMobileUserAgent = defaultUa
                val resolvedUa = if (desktopMode) DESKTOP_USER_AGENT else defaultUa
                pageState.activeUserAgent = resolvedUa

                settings.apply {
                    this.javaScriptEnabled = javaScriptEnabled
                    domStorageEnabled = true
                    loadWithOverviewMode = true
                    useWideViewPort = true
                    builtInZoomControls = true
                    displayZoomControls = false
                    userAgentString = resolvedUa
                    javaScriptCanOpenWindowsAutomatically = !popupBlockEnabled
                    setSupportMultipleWindows(true)
                }

                val webViewInstance = this
                CookieManager.getInstance().apply {
                    setAcceptCookie(true)
                    setAcceptThirdPartyCookies(webViewInstance, true)
                }

                setDownloadListener { downloadUrl, userAgent, contentDisposition, mimetype, _ ->
                    if (!downloadUrl.isNullOrBlank()) {
                        requestSniffer.onDownloadDetected(
                            url = downloadUrl,
                            userAgent = userAgent?.ifBlank { pageState.activeUserAgent }
                                ?: pageState.activeUserAgent,
                            contentDisposition = contentDisposition,
                            mimetype = mimetype,
                            referer = pageState.currentPageUrl
                        )
                        onDownloadDetected()
                    }
                }

                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): Boolean {
                        val req = request ?: return false
                        val reqUrl = req.url?.toString().orEmpty()
                        if (!reqUrl.startsWith("http://") && !reqUrl.startsWith("https://")) {
                            return true
                        }
                        if (adBlockFilter.shouldBlock(reqUrl)) {
                            return true
                        }
                        if (pageState.blockPopups && !req.hasGesture() &&
                            adBlockFilter.isBlockedOrSuspiciousPopup(
                                targetUrl = reqUrl,
                                currentPageUrl = pageState.currentPageUrl,
                                isFromAnchorTap = false
                            )
                        ) {
                            return true
                        }
                        return false
                    }

                    override fun shouldInterceptRequest(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): WebResourceResponse? {
                        val req = request ?: return super.shouldInterceptRequest(view, request)
                        val reqUrl = req.url?.toString().orEmpty()
                        if (adBlockFilter.shouldBlock(reqUrl)) {
                            return adBlockFilter.emptyResponse()
                        }
                        if (!req.isForMainFrame &&
                            adBlockFilter.isThirdPartyAdResource(reqUrl, pageState.currentPageUrl)
                        ) {
                            return adBlockFilter.emptyResponse()
                        }
                        requestSniffer.inspectRequest(
                            request = req,
                            fallbackUserAgent = pageState.activeUserAgent,
                            fallbackReferer = pageState.currentPageUrl
                        )
                        return super.shouldInterceptRequest(view, request)
                    }

                    override fun onPageStarted(view: WebView?, newUrl: String?, favicon: Bitmap?) {
                        super.onPageStarted(view, newUrl, favicon)
                        newUrl?.let {
                            pageState.currentPageUrl = it
                            lastHandledUrl = it
                            onUrlChange(it)
                        }
                        canGoBack = view?.canGoBack() == true
                        if (adBlockFilter.enabled && pageState.lastJsEnabled) {
                            val earlyScript = adBlockFilter.antiAdEarlyScript(pageState.blockPopups)
                            if (earlyScript.isNotEmpty()) {
                                view?.evaluateJavascript(earlyScript, null)
                            }
                        }
                    }

                    override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                        super.onPageFinished(view, finishedUrl)
                        canGoBack = view?.canGoBack() == true
                        if (!finishedUrl.isNullOrBlank() &&
                            (finishedUrl.startsWith("http://") || finishedUrl.startsWith("https://"))
                        ) {
                            val pageTitle = view?.title?.takeIf { it.isNotBlank() } ?: finishedUrl
                            onPageVisited(finishedUrl, pageTitle)
                        }
                        if (adBlockFilter.enabled && pageState.lastJsEnabled) {
                            view?.evaluateJavascript(adBlockFilter.cosmeticBlockScript(), null)
                        }
                    }
                }

                webChromeClient = object : WebChromeClient() {
                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                        super.onProgressChanged(view, newProgress)
                        onProgressChange(newProgress)
                    }

                    override fun onCreateWindow(
                        view: WebView?,
                        isDialog: Boolean,
                        isUserGesture: Boolean,
                        resultMsg: Message?
                    ): Boolean {
                        if (pageState.blockPopups && !isUserGesture) {
                            return false
                        }
                        val mainWebView = view ?: return false
                        val hitType = mainWebView.hitTestResult?.type ?: WebView.HitTestResult.UNKNOWN_TYPE
                        val isFromAnchorTap = hitType == WebView.HitTestResult.SRC_ANCHOR_TYPE ||
                            hitType == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE

                        // If user tapped a non-link element (e.g. click-hijack listener on div/body),
                        // only allow if we verify it's a legitimate same-site or download target.
                        val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false

                        val tempWebView = WebView(mainWebView.context)
                        var handled = false

                        fun cleanupTemp() {
                            mainWebView.post {
                                runCatching {
                                    tempWebView.stopLoading()
                                    tempWebView.destroy()
                                }
                            }
                        }

                        fun handleTargetUrl(rawUrl: String?, isDirectDownload: Boolean = false) {
                            if (handled) return
                            val targetUrl = rawUrl?.trim().orEmpty()
                            if (targetUrl.isBlank() || targetUrl == "about:blank") return
                            handled = true
                            cleanupTemp()

                            if (!targetUrl.startsWith("http://") && !targetUrl.startsWith("https://")) {
                                return
                            }
                            if (pageState.blockPopups &&
                                adBlockFilter.isBlockedOrSuspiciousPopup(
                                    targetUrl = targetUrl,
                                    currentPageUrl = pageState.currentPageUrl,
                                    isFromAnchorTap = isFromAnchorTap
                                )
                            ) {
                                return
                            }
                            if (!isDirectDownload) {
                                mainWebView.post {
                                    mainWebView.loadUrl(targetUrl)
                                }
                            }
                        }

                        tempWebView.settings.javaScriptEnabled = pageState.lastJsEnabled
                        tempWebView.webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                w: WebView?,
                                request: WebResourceRequest?
                            ): Boolean {
                                handleTargetUrl(request?.url?.toString())
                                return true
                            }

                            override fun onPageStarted(w: WebView?, url: String?, favicon: Bitmap?) {
                                handleTargetUrl(url)
                            }
                        }
                        tempWebView.setDownloadListener { downloadUrl, userAgent, contentDisposition, mimetype, _ ->
                            if (!downloadUrl.isNullOrBlank()) {
                                requestSniffer.onDownloadDetected(
                                    url = downloadUrl,
                                    userAgent = userAgent?.ifBlank { pageState.activeUserAgent }
                                        ?: pageState.activeUserAgent,
                                    contentDisposition = contentDisposition,
                                    mimetype = mimetype,
                                    referer = pageState.currentPageUrl
                                )
                                mainWebView.post { onDownloadDetected() }
                            }
                            handleTargetUrl(downloadUrl, isDirectDownload = true)
                        }

                        mainWebView.postDelayed({
                            if (!handled) {
                                handled = true
                                cleanupTemp()
                            }
                        }, 5000L)

                        transport.webView = tempWebView
                        resultMsg.sendToTarget()
                        return true
                    }
                }

                webViewRef = this
                onWebViewCreated(this)
                lastHandledUrl = url
                loadUrl(url)
            }
        },
        update = { webView ->
            pageState.blockPopups = popupBlockEnabled
            webView.settings.javaScriptCanOpenWindowsAutomatically = !popupBlockEnabled
            webView.settings.setSupportMultipleWindows(true)

            var needsReload = false

            if (pageState.lastJsEnabled != javaScriptEnabled) {
                pageState.lastJsEnabled = javaScriptEnabled
                webView.settings.javaScriptEnabled = javaScriptEnabled
                needsReload = true
            }

            if (pageState.lastDesktopMode != desktopMode) {
                pageState.lastDesktopMode = desktopMode
                val newUa = if (desktopMode) DESKTOP_USER_AGENT else pageState.defaultMobileUserAgent
                pageState.activeUserAgent = newUa
                webView.settings.userAgentString = newUa
                needsReload = true
            }

            if (url.isNotBlank() && url != lastHandledUrl) {
                lastHandledUrl = url
                if (webView.url != url) {
                    webView.loadUrl(url)
                    needsReload = false
                }
            }

            if (needsReload) {
                webView.reload()
            }
        }
    )
}
