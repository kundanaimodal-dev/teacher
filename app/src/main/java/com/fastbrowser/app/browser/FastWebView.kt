package com.fastbrowser.app.browser

import android.annotation.SuppressLint
import android.graphics.Bitmap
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

private class WebViewPageState(@Volatile var currentPageUrl: String)

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun FastWebView(
    url: String,
    modifier: Modifier = Modifier,
    requestSniffer: RequestSniffer = remember { RequestSniffer() },
    adBlockFilter: AdBlockFilter = remember { AdBlockFilter() },
    onUrlChange: (String) -> Unit = {},
    onProgressChange: (Int) -> Unit = {},
    onWebViewCreated: (WebView) -> Unit = {}
) {
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var canGoBack by remember { mutableStateOf(false) }
    var lastHandledUrl by remember { mutableStateOf(url) }
    val pageState = remember { WebViewPageState(url) }

    BackHandler(enabled = canGoBack) {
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

                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    loadWithOverviewMode = true
                    useWideViewPort = true
                    builtInZoomControls = true
                    displayZoomControls = false
                }

                val cachedUserAgent = settings.userAgentString.orEmpty()

                val cookieManager = CookieManager.getInstance()
                cookieManager.setAcceptCookie(true)
                cookieManager.setAcceptThirdPartyCookies(this, true)

                setDownloadListener { downloadUrl, userAgent, contentDisposition, mimetype, _ ->
                    if (!downloadUrl.isNullOrBlank()) {
                        requestSniffer.onDownloadDetected(
                            url = downloadUrl,
                            userAgent = userAgent?.ifBlank { cachedUserAgent } ?: cachedUserAgent,
                            contentDisposition = contentDisposition,
                            mimetype = mimetype,
                            referer = pageState.currentPageUrl
                        )
                    }
                }

                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): Boolean = false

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
                            fallbackUserAgent = cachedUserAgent,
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
                    }
                }

                webChromeClient = object : WebChromeClient() {
                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                        super.onProgressChanged(view, newProgress)
                        onProgressChange(newProgress)
                    }
                }

                webViewRef = this
                onWebViewCreated(this)
                lastHandledUrl = url
                loadUrl(url)
            }
        },
        update = { webView ->
            if (url.isNotBlank() && url != lastHandledUrl) {
                lastHandledUrl = url
                if (webView.url != url) {
                    webView.loadUrl(url)
                }
            }
        }
    )
}
