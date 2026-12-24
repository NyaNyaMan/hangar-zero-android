package com.hangarzero.android.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlExtractorTest {
    @Test
    fun extractsBilibiliShareTextAndShortLinks() {
        assertEquals(
            "https://b23.tv/AbCdEf1",
            UrlExtractor.extractUrl("【超实用效率工具】 https://b23.tv/AbCdEf1"),
        )
        assertEquals(
            "https://b23.tv/xyz123",
            UrlExtractor.extractUrl("快看https://b23.tv/xyz123。真不错"),
        )
        assertEquals(
            "https://b23.tv/xyz123",
            UrlExtractor.extractUrl("【https://b23.tv/xyz123】"),
        )
        assertEquals(
            "https://www.bilibili.com/video/BV1xx411c7mD?p=1",
            UrlExtractor.extractUrl("https://www.bilibili.com/video/BV1xx411c7mD?p=1"),
        )
    }

    @Test
    fun stripsTrailingAsciiPunctuationAndRejectsInvalid() {
        assertEquals(
            "https://x.com/user/status/1234567890",
            UrlExtractor.extractUrl("(https://x.com/user/status/1234567890)."),
        )
        assertNull(UrlExtractor.extractUrl("纯文字没有链接"))
        assertNull(UrlExtractor.extractUrl("https://"))
    }

    @Test
    fun detectsPlatformsAccurately() {
        assertEquals(MediaPlatform.TWITTER_X, UrlExtractor.detectPlatform("https://x.com/a/status/1"))
        assertEquals(MediaPlatform.TWITTER_X, UrlExtractor.detectPlatform("https://twitter.com/a/status/1"))
        assertEquals(MediaPlatform.BILIBILI, UrlExtractor.detectPlatform("https://b23.tv/abc"))
        assertEquals(MediaPlatform.BILIBILI, UrlExtractor.detectPlatform("https://www.bilibili.com/video/BV1"))
        assertEquals(MediaPlatform.GENERIC, UrlExtractor.detectPlatform("https://www.youtube.com/watch?v=123"))
    }

    @Test
    fun identifiesDomesticPlatformsAccurately() {
        assertTrue(UrlExtractor.isDomesticPlatform("https://b23.tv/abc"))
        assertTrue(UrlExtractor.isDomesticPlatform("https://www.bilibili.com/video/BV1xx"))
        assertTrue(UrlExtractor.isDomesticPlatform("https://v.douyin.com/xyz"))
        assertTrue(UrlExtractor.isDomesticPlatform("https://www.xiaohongshu.com/explore/123"))
        assertTrue(UrlExtractor.isDomesticPlatform("https://m.weibo.cn/status/123"))
        assertFalse(UrlExtractor.isDomesticPlatform("https://x.com/user/status/123"))
        assertFalse(UrlExtractor.isDomesticPlatform("https://www.youtube.com/watch?v=123"))
    }
}
