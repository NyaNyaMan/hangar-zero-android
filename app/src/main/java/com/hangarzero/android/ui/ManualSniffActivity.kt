package com.hangarzero.android.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hangarzero.android.HangarZeroApp
import com.hangarzero.android.core.AppSettings
import com.hangarzero.android.engine.MediaSniffMatcher
import com.hangarzero.android.engine.SniffedMediaPriority
import com.hangarzero.android.engine.SniffedStream
import com.hangarzero.android.engine.WebViewMediaSniffer
import com.hangarzero.android.service.DownloadQuality
import com.hangarzero.android.service.TaskForegroundService
import com.hangarzero.android.service.TaskSpec
import com.hangarzero.android.ui.components.HzOutlineButton
import com.hangarzero.android.ui.theme.HangarZeroTheme
import com.hangarzero.android.ui.theme.LocalHangarColors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Minimal full-screen WebView container used only when silent sniffing timed out.
 * Deliberately has NO address bar, tabs, bookmarks, or bottom bar: only a compact
 * top prompt bar + close button. Closes automatically once a valid stream is captured.
 */
class ManualSniffActivity : ComponentActivity() {
    private val captured = AtomicBoolean(false)
    private val webViewRef = AtomicReference<WebView?>(null)
    private val pageTitleRef = AtomicReference<String?>(null)

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val targetUrl = intent?.getStringExtra(EXTRA_URL)?.trim().orEmpty()
        val taskTitle = intent?.getStringExtra(EXTRA_TITLE)?.trim().orEmpty()
            .ifBlank { "嗅探媒体任务" }
        val quality = DownloadQuality.fromKey(intent?.getStringExtra(EXTRA_QUALITY))

        if (targetUrl.isEmpty()) {
            finish()
            return
        }

        val hzApp = application as HangarZeroApp

        setContent {
            val settings by hzApp.settingsRepository.settingsFlow.collectAsStateWithLifecycle(
                initialValue = AppSettings(),
            )
            var loadProgress by remember { mutableIntStateOf(0) }
            var currentTitle by remember { mutableStateOf(taskTitle) }

            HangarZeroTheme(themeMode = settings.themeMode) {
                val c = LocalHangarColors.current

                DisposableEffect(Unit) {
                    onDispose {
                        releaseWebView()
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(c.bgCanvas),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .background(c.bgSurface)
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "点击页面视频播放即可自动捕获",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = c.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        HzOutlineButton(
                            text = "关闭",
                            onClick = { finish() },
                        )
                    }

                    if (loadProgress in 1..99) {
                        LinearProgressIndicator(
                            progress = { loadProgress / 100f },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.dp),
                            color = c.accent,
                            trackColor = c.bgSubtle,
                        )
                    } else {
                        HorizontalDivider(thickness = 1.dp, color = c.borderSubtle)
                    }

                    AndroidView(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        factory = { ctx ->
                            WebView(ctx).also { wv ->
                                webViewRef.set(wv)
                                val cleanUa = MediaSniffMatcher.sanitizeUserAgent(
                                    wv.settings.userAgentString,
                                )
                                WebViewMediaSniffer.configureWebViewForSniffing(
                                    webView = wv,
                                    userAgent = cleanUa,
                                    blockImages = false,
                                )

                                wv.webChromeClient = object : WebChromeClient() {
                                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                        loadProgress = newProgress
                                    }

                                    override fun onReceivedTitle(view: WebView?, title: String?) {
                                        val trimmed = title?.trim()?.takeIf { it.isNotEmpty() }
                                        if (trimmed != null) {
                                            pageTitleRef.set(trimmed)
                                            currentTitle = trimmed
                                        }
                                    }
                                }

                                wv.webViewClient = object : WebViewClient() {
                                    override fun shouldInterceptRequest(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                    ): WebResourceResponse? {
                                        if (request != null && !captured.get()) {
                                            val reqUrl = request.url?.toString().orEmpty()
                                            val headers = request.requestHeaders.orEmpty()
                                            val acceptHeader = WebViewMediaSniffer.headerValueIgnoreCase(
                                                headers,
                                                "Accept",
                                            )
                                            val priority = MediaSniffMatcher.classifyCandidateUrl(
                                                reqUrl,
                                                null,
                                            ) ?: if (acceptHeader != null &&
                                                (acceptHeader.contains("mpegurl", ignoreCase = true) ||
                                                    acceptHeader.contains("dash+xml", ignoreCase = true))
                                            ) {
                                                SniffedMediaPriority.MANIFEST_HLS_DASH
                                            } else {
                                                null
                                            }

                                            if (priority != null) {
                                                val stream = WebViewMediaSniffer.buildSniffedStream(
                                                    streamUrl = reqUrl,
                                                    priority = priority,
                                                    pageUrl = targetUrl,
                                                    requestHeaders = headers,
                                                    fallbackUa = cleanUa,
                                                    pageTitle = pageTitleRef.get() ?: currentTitle,
                                                )
                                                handleCaptured(
                                                    originalUrl = targetUrl,
                                                    fallbackTitle = taskTitle,
                                                    quality = quality,
                                                    stream = stream,
                                                )
                                            }
                                        }
                                        return super.shouldInterceptRequest(view, request)
                                    }
                                }

                                wv.loadUrl(targetUrl)
                            }
                        },
                    )
                }
            }
        }
    }

    private fun handleCaptured(
        originalUrl: String,
        fallbackTitle: String,
        quality: DownloadQuality,
        stream: SniffedStream,
    ) {
        if (!captured.compareAndSet(false, true)) return
        runOnUiThread {
            val resolvedTitle = stream.pageTitle?.takeIf { it.isNotBlank() } ?: fallbackTitle
            TaskForegroundService.enqueueTask(
                this,
                TaskSpec.DownloadSniffedStream(
                    originalUrl = originalUrl,
                    title = resolvedTitle,
                    stream = stream,
                    quality = quality,
                ),
            )
            Toast.makeText(
                this,
                "已捕获 ${stream.priority.label}，正在转入后台下载",
                Toast.LENGTH_SHORT,
            ).show()
            releaseWebView()
            finish()
        }
    }

    private fun releaseWebView() {
        WebViewMediaSniffer.destroyWebViewSafely(webViewRef.getAndSet(null))
    }

    override fun onDestroy() {
        releaseWebView()
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_URL = "extra_url"
        private const val EXTRA_TITLE = "extra_title"
        private const val EXTRA_QUALITY = "extra_quality"

        fun start(context: Context, spec: TaskSpec.DownloadUrl) {
            val intent = Intent(context, ManualSniffActivity::class.java).apply {
                putExtra(EXTRA_URL, spec.url)
                putExtra(EXTRA_TITLE, spec.title)
                putExtra(EXTRA_QUALITY, spec.quality.key)
            }
            context.startActivity(intent)
        }
    }
}
