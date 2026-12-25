package com.hangarzero.android.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaSniffMatcherTest {

    @Test
    fun shouldTriggerSniffFallback_matchesUnsupportedAndGenericFailures() {
        assertTrue(
            MediaSniffMatcher.shouldTriggerSniffFallback(
                "ERROR: Unsupported URL: https://api.xiaoheihe.cn/v3/bbs/app/link/tree?link_id=123",
            ),
        )
        assertTrue(
            MediaSniffMatcher.shouldTriggerSniffFallback(
                "ERROR: [generic] 12345: No video formats found!",
            ),
        )
        assertTrue(
            MediaSniffMatcher.shouldTriggerSniffFallback(
                "ERROR: [generic] page: Unable to extract video; please report this issue",
            ),
        )
        assertTrue(
            MediaSniffMatcher.shouldTriggerSniffFallback(
                "ERROR: [generic] https://example.com/post: Failed to parse HTML",
            ),
        )
    }

    @Test
    fun shouldTriggerSniffFallback_skipsNormalRiskLoginAndNetworkErrors() {
        assertFalse(
            MediaSniffMatcher.shouldTriggerSniffFallback(
                "ERROR: [BiliBili] BV1xx: HTTP Error 412: Precondition Failed",
            ),
        )
        assertFalse(
            MediaSniffMatcher.shouldTriggerSniffFallback(
                "ERROR: [youtube] abc: Sign in to confirm you're not a bot",
            ),
        )
        assertFalse(
            MediaSniffMatcher.shouldTriggerSniffFallback(
                "ERROR: [Douyin] 123: Fresh cookies are needed",
            ),
        )
        assertFalse(
            MediaSniffMatcher.shouldTriggerSniffFallback(
                "ERROR: [generic] foo: HTTP Error 403: Forbidden",
            ),
        )
        assertFalse(
            MediaSniffMatcher.shouldTriggerSniffFallback(
                "ERROR: Unable to download webpage: timed out",
            ),
        )
        assertFalse(
            MediaSniffMatcher.shouldTriggerSniffFallback(
                "ERROR: [youtube] xyz: Private video",
            ),
        )
        assertFalse(MediaSniffMatcher.shouldTriggerSniffFallback(""))
    }

    @Test
    fun classifyCandidateUrl_prioritizesManifestsOverDirectVideo() {
        assertEquals(
            SniffedMediaPriority.MANIFEST_HLS_DASH,
            MediaSniffMatcher.classifyCandidateUrl("https://cdn.example.com/live/master.m3u8?token=abc"),
        )
        assertEquals(
            SniffedMediaPriority.MANIFEST_HLS_DASH,
            MediaSniffMatcher.classifyCandidateUrl("https://cdn.example.com/dash/video.mpd"),
        )
        assertEquals(
            SniffedMediaPriority.MANIFEST_HLS_DASH,
            MediaSniffMatcher.classifyCandidateUrl(
                "https://cdn.example.com/playlist?id=99",
                "application/vnd.apple.mpegurl; charset=utf-8",
            ),
        )
        assertEquals(
            SniffedMediaPriority.MANIFEST_HLS_DASH,
            MediaSniffMatcher.classifyCandidateUrl(
                "https://cdn.example.com/stream?id=42",
                "application/dash+xml",
            ),
        )
        assertEquals(
            SniffedMediaPriority.DIRECT_VIDEO,
            MediaSniffMatcher.classifyCandidateUrl("https://cdn.example.com/v/clip.mp4?expires=100"),
        )
        assertEquals(
            SniffedMediaPriority.DIRECT_VIDEO,
            MediaSniffMatcher.classifyCandidateUrl("https://cdn.example.com/v/clip.flv"),
        )
        assertEquals(
            SniffedMediaPriority.DIRECT_VIDEO,
            MediaSniffMatcher.classifyCandidateUrl(
                "https://cdn.example.com/get_media?id=7",
                "video/mp4",
            ),
        )
    }

    @Test
    fun classifyCandidateUrl_filtersOutBlobsSegmentsImagesAndAds() {
        assertNull(MediaSniffMatcher.classifyCandidateUrl("blob:https://example.com/uuid-1234"))
        assertNull(MediaSniffMatcher.classifyCandidateUrl("data:video/mp4;base64,AAAA"))
        assertNull(MediaSniffMatcher.classifyCandidateUrl("https://cdn.example.com/hls/seg_001.ts?t=1"))
        assertNull(MediaSniffMatcher.classifyCandidateUrl("https://cdn.example.com/hls/chunk_01.m4s"))
        assertNull(
            MediaSniffMatcher.classifyCandidateUrl(
                "https://cdn.example.com/stream/seg",
                "video/mp2t",
            ),
        )
        assertNull(MediaSniffMatcher.classifyCandidateUrl("https://cdn.example.com/thumb/cover.jpg"))
        assertNull(MediaSniffMatcher.classifyCandidateUrl("https://cdn.example.com/ads/promo.mp4"))
        assertNull(MediaSniffMatcher.classifyCandidateUrl("https://www.google-analytics.com/collect?v=1"))
        assertNull(MediaSniffMatcher.classifyCandidateUrl("https://cdn.example.com/video.html"))
        assertNull(
            MediaSniffMatcher.classifyCandidateUrl(
                "https://cdn.example.com/cover?format=m3u8",
                "image/webp",
            ),
        )
    }

    @Test
    fun mergeCookies_deduplicatesAndPreservesLaterValues() {
        assertEquals(
            "a=1; b=3; c=4",
            MediaSniffMatcher.mergeCookies("a=1; b=2", null, "b=3; c=4"),
        )
        assertNull(MediaSniffMatcher.mergeCookies(null, "   ", ""))
    }

    @Test
    fun sanitizeUserAgent_removesWebViewMarker() {
        val raw = "Mozilla/5.0 (Linux; Android 14; Pixel 8; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/131.0.0.0 Mobile Safari/537.36"
        val cleaned = MediaSniffMatcher.sanitizeUserAgent(raw)
        assertFalse(cleaned.contains("; wv"))
        assertTrue(cleaned.contains("(Linux; Android 14; Pixel 8)"))
    }

    @Test
    fun unquoteJsString_handlesJsonEscapesAndEmptyValues() {
        assertNull(MediaSniffMatcher.unquoteJsString(null))
        assertNull(MediaSniffMatcher.unquoteJsString("null"))
        assertNull(MediaSniffMatcher.unquoteJsString("\"\""))
        assertEquals(
            "https://cdn.example.com/v.mp4?a=1&b=2",
            MediaSniffMatcher.unquoteJsString("\"https:\\/\\/cdn.example.com\\/v.mp4?a=1&b=2\""),
        )
    }
}
