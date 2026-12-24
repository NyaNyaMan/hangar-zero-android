package com.hangarzero.android.core

enum class MediaPlatform(val displayLabel: String) {
    TWITTER_X("X / Twitter"),
    BILIBILI("Bilibili"),
    GENERIC("通用视频"),
}

object UrlExtractor {
    private val TRAILING_PUNCTUATION = charArrayOf(
        '。', '，', '、', '！', '？', '】', '》', '）', '”', '’',
        '.', ',', ';', '!', '?', ')', ']', '}', '>', '"', '\'',
    )

    /**
     * Extracts the first `http://` or `https://` URL from arbitrary share text
     * (e.g. Bilibili share title + `b23.tv` link), stopping at whitespace,
     * control chars, or non-ASCII/CJK characters and trimming trailing punctuation.
     */
    fun extractUrl(raw: String): String? {
        if (raw.isBlank()) return null
        val lower = raw.lowercase()
        val httpIdx = lower.indexOf("http://").takeIf { it >= 0 }
        val httpsIdx = lower.indexOf("https://").takeIf { it >= 0 }
        val start = when {
            httpIdx != null && httpsIdx != null -> minOf(httpIdx, httpsIdx)
            httpIdx != null -> httpIdx
            httpsIdx != null -> httpsIdx
            else -> return null
        }

        val sb = StringBuilder()
        for (i in start until raw.length) {
            val ch = raw[i]
            val code = ch.code
            if (code >= 128 || ch.isWhitespace() || code < 32 || code == 127) {
                break
            }
            sb.append(ch)
        }

        val cleaned = sb.toString().trimEnd { it in TRAILING_PUNCTUATION }
        val schemeEnd = cleaned.indexOf("://")
        if (schemeEnd < 0) return null
        val afterScheme = cleaned.substring(schemeEnd + 3)
        val host = afterScheme.split('/', '?', '#').firstOrNull().orEmpty()
        if (host.isBlank() || !host.contains('.') && host != "localhost") return null
        return cleaned
    }

    fun detectPlatform(url: String): MediaPlatform {
        val host = extractHost(url).lowercase()
        return when {
            host == "x.com" || host.endsWith(".x.com") ||
                host == "twitter.com" || host.endsWith(".twitter.com") ||
                host == "vxtwitter.com" || host.endsWith(".vxtwitter.com") ||
                host == "fxtwitter.com" || host.endsWith(".fxtwitter.com") ||
                host == "t.co" -> MediaPlatform.TWITTER_X

            host == "bilibili.com" || host.endsWith(".bilibili.com") ||
                host == "b23.tv" || host.endsWith(".b23.tv") -> MediaPlatform.BILIBILI

            else -> MediaPlatform.GENERIC
        }
    }

    private val DOMESTIC_DOMAINS = setOf(
        "bilibili.com",
        "b23.tv",
        "bilivideo.com",
        "acgvideo.com",
        "douyin.com",
        "iesdouyin.com",
        "xiaohongshu.com",
        "xhslink.com",
        "weibo.com",
        "weibo.cn",
        "kuaishou.com",
        "iqiyi.com",
        "youku.com",
        "qq.com",
        "ixigua.com",
        "mgtv.com",
        "acfun.cn",
    )

    fun isDomesticPlatform(url: String): Boolean {
        val host = extractHost(url).lowercase()
        if (host.isEmpty()) return false
        return DOMESTIC_DOMAINS.any { domain -> host == domain || host.endsWith(".$domain") }
    }

    private fun extractHost(url: String): String {
        val schemeEnd = url.indexOf("://")
        if (schemeEnd < 0) return ""
        return url.substring(schemeEnd + 3)
            .split('/', '?', '#', ':')
            .firstOrNull()
            .orEmpty()
    }
}
