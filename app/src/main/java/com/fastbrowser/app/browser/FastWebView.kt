package com.fastbrowser.app.browser

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Message
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.URLUtil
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
    onProgressChange: (Int) -> Unit = {},
    onWebViewCreated: (WebView) -> Unit = {},
    onDownloadRequest: (
        url: String,
        fileName: String,
        cookie: String,
        userAgent: String,
        referer: String
    ) -> Unit = { _, _, _, _, _ -> }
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
                    setSupportMultipleWindows(popupBlockEnabled)
                }

                val webViewInstance = this
                CookieManager.getInstance().apply {
                    setAcceptCookie(true)
                    setAcceptThirdPartyCookies(webViewInstance, true)
                }

                setDownloadListener { downloadUrl, userAgent, contentDisposition, mimetype, _ ->
                    if (!downloadUrl.isNullOrBlank()) {
                        val resolvedUserAgent = userAgent?.ifBlank { pageState.activeUserAgent }
                            ?: pageState.activeUserAgent
                        val referer = pageState.currentPageUrl
                        val cookie = CookieManager.getInstance().getCookie(downloadUrl).orEmpty()
                        val guessedName = URLUtil.guessFileName(
                            downloadUrl,
                            contentDisposition,
                            mimetype
                        ).ifBlank { "download.bin" }

                        requestSniffer.onDownloadDetected(
                            url = downloadUrl,
                            userAgent = resolvedUserAgent,
                            contentDisposition = contentDisposition,
                            mimetype = mimetype,
                            referer = referer
                        )

                        onDownloadRequest(
                            downloadUrl,
                            guessedName,
                            cookie,
                            resolvedUserAgent,
                            referer
                        )
                    }
                }

                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): Boolean {
                        val reqUrl = request?.url?.toString().orEmpty()
                        if (!reqUrl.startsWith("http://") && !reqUrl.startsWith("https://")) {
                            return true
                        }
                        if (adBlockFilter.shouldBlock(reqUrl)) {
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
                    }

                    override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                        super.onPageFinished(view, finishedUrl)
                        canGoBack = view?.canGoBack() == true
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
                        if (!isUserGesture) return false
                        val mainWebView = view ?: return false
                        val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false

                        val tempWebView = WebView(mainWebView.context)
                        tempWebView.webViewClient = object : WebViewClient() {
                            private var handled = false

                            private fun handleTargetUrl(targetUrl: String?) {
                                if (handled) return
                                handled = true
                                if (!targetUrl.isNullOrBlank() &&
                                    (targetUrl.startsWith("http://") || targetUrl.startsWith("https://")) &&
                                    !adBlockFilter.shouldBlock(targetUrl)
                                ) {
                                    mainWebView.loadUrl(targetUrl)
                                }
                                tempWebView.stopLoading()
                                tempWebView.destroy()
                            }

                            override fun shouldOverrideUrlLoading(
                                tempView: WebView?,
                                request: WebResourceRequest?
                            ): Boolean {
                                handleTargetUrl(request?.url?.toString())
                                return true
                            }

                            override fun onPageStarted(
                                tempView: WebView?,
                                targetUrl: String?,
                                favicon: Bitmap?
                            ) {
                                handleTargetUrl(targetUrl)
                            }
                        }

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
            webView.settings.setSupportMultipleWindows(popupBlockEnabled)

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
