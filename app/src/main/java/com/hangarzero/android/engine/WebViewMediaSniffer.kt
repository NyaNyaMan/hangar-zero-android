package com.hangarzero.android.engine

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

object WebViewMediaSniffer {
    const val DEFAULT_SILENT_TIMEOUT_MS = 9_000L
    private const val DIRECT_VIDEO_GRACE_MS = 900L

    /**
     * Silently loads [pageUrl] in a muted, off-screen native Android WebView and captures
     * the highest-priority playable media stream (HLS/DASH > direct video).
     * Always destroys the WebView cleanly in a NonCancellable finally block.
     */
    @SuppressLint("SetJavaScriptEnabled")
    suspend fun sniffSilent(
        context: Context,
        pageUrl: String,
        timeoutMs: Long = DEFAULT_SILENT_TIMEOUT_MS,
        onLog: (String, String) -> Unit,
    ): SniffedStream? {
        val resultDeferred = CompletableDeferred<SniffedStream?>()
        val bestDirect = AtomicReference<SniffedStream?>(null)
        val completed = AtomicBoolean(false)
        val webViewRef = AtomicReference<WebView?>(null)
        val uaRef = AtomicReference<String>("")
        val titleRef = AtomicReference<String?>(null)
        val mainHandler = Handler(Looper.getMainLooper())
        val directGracePosted = AtomicBoolean(false)
        val directGraceRunnable = Runnable {
            val candidate = bestDirect.get()
            if (candidate != null && completed.compareAndSet(false, true)) {
                resultDeferred.complete(candidate)
            }
        }

        fun submitCandidate(candidate: SniffedStream) {
            if (completed.get()) return
            if (candidate.priority == SniffedMediaPriority.MANIFEST_HLS_DASH) {
                if (completed.compareAndSet(false, true)) {
                    mainHandler.removeCallbacks(directGraceRunnable)
                    resultDeferred.complete(candidate)
                }
            } else {
                bestDirect.compareAndSet(null, candidate)
                if (directGracePosted.compareAndSet(false, true)) {
                    mainHandler.postDelayed(directGraceRunnable, DIRECT_VIDEO_GRACE_MS)
                }
            }
        }

        withContext(Dispatchers.Main.immediate) {
            val wv = WebView(context.applicationContext)
            webViewRef.set(wv)
            val cleanUa = MediaSniffMatcher.sanitizeUserAgent(wv.settings.userAgentString)
            uaRef.set(cleanUa)

            configureWebViewForSniffing(
                webView = wv,
                userAgent = cleanUa,
                blockImages = true,
            )

            wv.webChromeClient = object : WebChromeClient() {
                override fun onReceivedTitle(view: WebView?, title: String?) {
                    titleRef.set(title?.trim()?.takeIf { it.isNotEmpty() })
                }
            }

            wv.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?,
                ): WebResourceResponse? {
                    if (request != null && !completed.get()) {
                        val reqUrl = request.url?.toString().orEmpty()
                        val headers = request.requestHeaders.orEmpty()
                        val acceptHeader = headerValueIgnoreCase(headers, "Accept")
                        val priority = MediaSniffMatcher.classifyCandidateUrl(reqUrl, null)
                            ?: if (acceptHeader != null &&
                                (acceptHeader.contains("mpegurl", ignoreCase = true) ||
                                    acceptHeader.contains("dash+xml", ignoreCase = true))
                            ) {
                                SniffedMediaPriority.MANIFEST_HLS_DASH
                            } else {
                                null
                            }

                        if (priority != null) {
                            val stream = buildSniffedStream(
                                streamUrl = reqUrl,
                                priority = priority,
                                pageUrl = pageUrl,
                                requestHeaders = headers,
                                fallbackUa = uaRef.get(),
                                pageTitle = titleRef.get(),
                            )
                            submitCandidate(stream)
                        }
                    }
                    return super.shouldInterceptRequest(view, request)
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    if (view == null || completed.get()) return
                    view.evaluateJavascript(MediaSniffMatcher.AUTO_PLAY_AND_MUTE_JS) { raw ->
                        if (completed.get()) return@evaluateJavascript
                        val jsSrc = MediaSniffMatcher.unquoteJsString(raw) ?: return@evaluateJavascript
                        val priority = MediaSniffMatcher.classifyCandidateUrl(jsSrc, null)
                            ?: return@evaluateJavascript
                        val stream = buildSniffedStream(
                            streamUrl = jsSrc,
                            priority = priority,
                            pageUrl = url ?: pageUrl,
                            requestHeaders = emptyMap(),
                            fallbackUa = uaRef.get(),
                            pageTitle = titleRef.get(),
                        )
                        submitCandidate(stream)
                    }
                }
            }

            onLog("info", "已启动静默媒体嗅探（超时 ${timeoutMs / 1000}s）")
            wv.loadUrl(pageUrl)
        }

        return try {
            val captured = withTimeoutOrNull(timeoutMs) {
                resultDeferred.await()
            }
            captured ?: bestDirect.get()
        } finally {
            mainHandler.removeCallbacks(directGraceRunnable)
            withContext(NonCancellable + Dispatchers.Main) {
                destroyWebViewSafely(webViewRef.getAndSet(null))
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun configureWebViewForSniffing(
        webView: WebView,
        userAgent: String,
        blockImages: Boolean,
    ) {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            useWideViewPort = true
            loadWithOverviewMode = true
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            cacheMode = WebSettings.LOAD_DEFAULT
            userAgentString = userAgent
            blockNetworkImage = blockImages
            loadsImagesAutomatically = !blockImages
            setSupportMultipleWindows(false)
        }
        runCatching {
            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(true)
            cm.setAcceptThirdPartyCookies(webView, true)
        }
    }

    fun buildSniffedStream(
        streamUrl: String,
        priority: SniffedMediaPriority,
        pageUrl: String,
        requestHeaders: Map<String, String>,
        fallbackUa: String,
        pageTitle: String?,
    ): SniffedStream {
        val referer = headerValueIgnoreCase(requestHeaders, "Referer") ?: pageUrl
        val userAgent = headerValueIgnoreCase(requestHeaders, "User-Agent") ?: fallbackUa.takeIf { it.isNotBlank() }
        val origin = headerValueIgnoreCase(requestHeaders, "Origin") ?: deriveOrigin(pageUrl)
        val reqCookie = headerValueIgnoreCase(requestHeaders, "Cookie")
        val cmPageCookie = runCatching { CookieManager.getInstance().getCookie(pageUrl) }.getOrNull()
        val cmStreamCookie = runCatching { CookieManager.getInstance().getCookie(streamUrl) }.getOrNull()
        val mergedCookie = MediaSniffMatcher.mergeCookies(cmPageCookie, cmStreamCookie, reqCookie)

        return SniffedStream(
            streamUrl = streamUrl,
            priority = priority,
            referer = referer,
            userAgent = userAgent,
            origin = origin,
            cookie = mergedCookie,
            pageTitle = pageTitle,
        )
    }

    /**
     * Strictly tears down a WebView instance without calling global pauseTimers(),
     * preventing background audio leaks or memory retention.
     */
    fun destroyWebViewSafely(webView: WebView?) {
        if (webView == null) return
        runCatching { webView.stopLoading() }
        runCatching { webView.loadUrl("about:blank") }
        runCatching { webView.onPause() }
        runCatching { webView.clearHistory() }
        runCatching { webView.removeAllViews() }
        runCatching { webView.destroy() }
    }

    fun headerValueIgnoreCase(headers: Map<String, String>, name: String): String? {
        return headers.entries
            .firstOrNull { it.key.equals(name, ignoreCase = true) }
            ?.value
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    }

    private fun deriveOrigin(url: String): String? {
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return null
        val scheme = uri.scheme ?: return null
        val host = uri.host ?: return null
        val port = uri.port
        return if (port > 0) "$scheme://$host:$port" else "$scheme://$host"
    }
}
