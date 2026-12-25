package com.hangarzero.android.engine

import org.json.JSONObject
import java.io.Serializable
import java.util.Locale

enum class SniffedMediaPriority(val rank: Int, val label: String) {
    MANIFEST_HLS_DASH(1, "HLS/DASH 流"),
    DIRECT_VIDEO(2, "直链视频"),
}

data class SniffedStream(
    val streamUrl: String,
    val priority: SniffedMediaPriority,
    val referer: String? = null,
    val userAgent: String? = null,
    val origin: String? = null,
    val cookie: String? = null,
    val pageTitle: String? = null,
) : Serializable

object MediaSniffMatcher {
    private val UNSUPPORTED_TRIGGERS = listOf(
        "unsupported url",
        "no video formats found",
        "unable to extract video",
        "no video could be found",
        "unable to find video",
    )

    private val NON_TRIGGER_PATTERNS = listOf(
        "http error 412",
        "412 precondition",
        "http error 403",
        "403 forbidden",
        "sign in to confirm",
        "private video",
        "video unavailable",
        "fresh cookies",
        "name or service not known",
        "failed to resolve",
        "timed out",
        "connection reset",
        "network is unreachable",
        "ssl:",
    )

    private val BLOCKED_EXTENSIONS = setOf(
        "ts", "m4s", "cmfv", "cmfa", "aac", "mp3", "ogg", "wav",
        "jpg", "jpeg", "png", "gif", "webp", "bmp", "svg", "ico", "avif",
        "css", "js", "mjs", "json", "xml", "txt", "html", "htm",
        "woff", "woff2", "ttf", "otf", "eot", "vtt", "srt", "ass",
    )

    private val MANIFEST_EXTENSIONS = setOf("m3u8", "mpd")
    private val DIRECT_VIDEO_EXTENSIONS = setOf("mp4", "flv", "m4v", "webm", "mov")

    private val MANIFEST_MIME_MARKERS = listOf(
        "application/vnd.apple.mpegurl",
        "application/x-mpegurl",
        "audio/mpegurl",
        "audio/x-mpegurl",
        "application/dash+xml",
    )

    private val AD_TRACKER_MARKERS = listOf(
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "google-analytics.com",
        "googletagmanager.com",
        "facebook.com/tr",
        "connect.facebook.net",
        "analytics.",
        "telemetry.",
        "pixel.",
        "beacon.",
        "pagead",
        "/adserver",
        "/ads/",
        "/advert",
        "umeng.com",
        "cnzz.com",
        "byteoversea.com/service/2/app_log",
        "sentry.io",
        "hm.baidu.com",
    )

    const val AUTO_PLAY_AND_MUTE_JS: String = """
        (function() {
          try {
            var videos = Array.prototype.slice.call(document.querySelectorAll('video'));
            var directSrc = '';
            for (var i = 0; i < videos.length; i++) {
              var v = videos[i];
              try {
                v.muted = true;
                v.playsInline = true;
                var p = v.play();
                if (p && typeof p.catch === 'function') { p.catch(function(){}); }
              } catch (e) {}
              var src = v.currentSrc || v.getAttribute('src') || '';
              if (src && /^https?:\/\//i.test(src)) {
                if (!directSrc) directSrc = src;
              } else {
                var sources = v.querySelectorAll('source');
                for (var j = 0; j < sources.length; j++) {
                  var s = sources[j].getAttribute('src') || '';
                  if (s && /^https?:\/\//i.test(s)) {
                    directSrc = s;
                    break;
                  }
                }
              }
            }
            if (videos.length === 0) {
              var selectors = [
                '.play-btn', '.play-icon', '.vjs-big-play-button',
                '.dplayer-play-icon', '.xgplayer-start', '.btn-play',
                '[aria-label*="play" i]', '[aria-label*="播放"]'
              ];
              for (var k = 0; k < selectors.length; k++) {
                var btn = document.querySelector(selectors[k]);
                if (btn && typeof btn.click === 'function') {
                  try { btn.click(); break; } catch (e) {}
                }
              }
            }
            return directSrc || '';
          } catch (e) {
            return '';
          }
        })();
    """

    /**
     * Triggers sniffing ONLY for unsupported / generic extractor failures.
     * Normal risk-control, login, private, or network errors stay on the fast error path.
     */
    fun shouldTriggerSniffFallback(rawError: String): Boolean {
        val lower = rawError.lowercase(Locale.US)
        if (lower.isBlank()) return false
        if (NON_TRIGGER_PATTERNS.any { lower.contains(it) }) {
            // Even if a generic error line also appears, avoid hijacking explicit login/403/412 errors.
            return false
        }
        if (UNSUPPORTED_TRIGGERS.any { lower.contains(it) }) {
            return true
        }
        // Generic extractor failure from yt-dlp: "[generic] ...: Unable to extract ..." or generic extractor errors.
        if (lower.contains("[generic]") && (
                lower.contains("error:") ||
                    lower.contains("unable to") ||
                    lower.contains("unsupported") ||
                    lower.contains("no video") ||
                    lower.contains("failed to parse")
                )
        ) {
            return true
        }
        return false
    }

    /**
     * Classifies a candidate request URL + optional MIME Content-Type into a sniffing priority.
     * Returns null for non-media, blob/data URLs, `.ts`/`.m4s` segments, images, and ad/tracker requests.
     */
    fun classifyCandidateUrl(url: String, contentType: String? = null): SniffedMediaPriority? {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return null
        val lower = trimmed.lowercase(Locale.US)
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            // Rejects blob:, data:, javascript:, intent:, etc.
            return null
        }

        if (AD_TRACKER_MARKERS.any { lower.contains(it) }) {
            return null
        }

        val mime = contentType?.substringBefore(';')?.trim()?.lowercase(Locale.US).orEmpty()
        if (mime.isNotEmpty()) {
            if (mime == "video/mp2t" || mime == "video/iso.segment") return null
            if (mime.startsWith("image/") ||
                mime.startsWith("text/") ||
                mime.startsWith("font/") ||
                mime == "application/javascript" ||
                mime == "application/json"
            ) {
                return null
            }
        }

        val pathPart = lower
            .substringBefore('#')
            .substringBefore('?')
        val ext = pathPart
            .substringAfterLast('/', "")
            .substringAfterLast('.', "")

        if (ext in BLOCKED_EXTENSIONS) {
            return null
        }

        // Priority 1: HLS / DASH manifests
        if (ext in MANIFEST_EXTENSIONS) return SniffedMediaPriority.MANIFEST_HLS_DASH
        if (MANIFEST_MIME_MARKERS.any { mime == it || mime.contains(it) }) {
            return SniffedMediaPriority.MANIFEST_HLS_DASH
        }
        // Handle query-parameter encoded manifests (e.g. ?format=m3u8 or .m3u8&token=...)
        if (lower.contains(".m3u8") || lower.contains(".mpd") || lower.contains("format=m3u8") || lower.contains("format=mpd")) {
            if (!lower.contains(".ts?") && !lower.endsWith(".ts")) {
                return SniffedMediaPriority.MANIFEST_HLS_DASH
            }
        }

        // Priority 2: Direct video files / MIME types
        if (ext in DIRECT_VIDEO_EXTENSIONS) return SniffedMediaPriority.DIRECT_VIDEO
        if (mime.startsWith("video/")) return SniffedMediaPriority.DIRECT_VIDEO
        // Query-hinted MP4/FLV streams
        if (lower.contains("mime=video") || lower.contains("content_type=video")) {
            return SniffedMediaPriority.DIRECT_VIDEO
        }

        return null
    }

    /**
     * Merges multiple Cookie header / CookieManager strings deduplicating by cookie name
     * (later non-empty values override earlier ones).
     */
    fun mergeCookies(vararg cookieStrings: String?): String? {
        val map = LinkedHashMap<String, String>()
        for (raw in cookieStrings) {
            if (raw.isNullOrBlank()) continue
            for (part in raw.split(';')) {
                val trimmed = part.trim()
                val eq = trimmed.indexOf('=')
                if (eq <= 0) continue
                val key = trimmed.substring(0, eq).trim()
                val value = trimmed.substring(eq + 1).trim()
                if (key.isNotEmpty()) {
                    map[key] = value
                }
            }
        }
        if (map.isEmpty()) return null
        return map.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    /**
     * Strips the WebView marker "; wv" from the default Chromium UA so CDNs treat it as regular Chrome mobile.
     */
    fun sanitizeUserAgent(defaultUa: String): String {
        return defaultUa
            .replace("; wv)", ")")
            .replace("; wv;", ";")
            .replace("; wv", "")
            .replace(Regex("\\s{2,}"), " ")
            .trim()
    }

    /**
     * Unescapes a JSON-quoted string returned by WebView.evaluateJavascript.
     */
    fun unquoteJsString(rawJsResult: String?): String? {
        val trimmed = rawJsResult?.trim() ?: return null
        if (trimmed.isEmpty() || trimmed == "null" || trimmed == "\"\"") return null
        return runCatching {
            JSONObject("{\"v\":$trimmed}").optString("v").trim().takeIf { it.isNotEmpty() }
        }.getOrElse {
            trimmed.trim('"').takeIf { it.isNotEmpty() }
        }
    }
}
