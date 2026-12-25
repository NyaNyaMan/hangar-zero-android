package com.hangarzero.android.engine

import com.hangarzero.android.core.AppSettings
import com.hangarzero.android.core.ProxyMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkOptionsTest {
    @Test
    fun bypassesCustomProxyOnlyWhenCustomProxyIsActive() {
        val customSettings = AppSettings(
            proxyMode = ProxyMode.CUSTOM,
            proxyUrl = "http://127.0.0.1:7890",
            bypassProxyForDomestic = true,
        )
        val biliOpts = EngineManager.resolveNetworkOptions("https://b23.tv/AbCd12", customSettings)
        assertEquals("", biliOpts.proxyOption)

        val xOpts = EngineManager.resolveNetworkOptions("https://x.com/user/status/123", customSettings)
        assertEquals("http://127.0.0.1:7890", xOpts.proxyOption)

        val directSettings = AppSettings(
            proxyMode = ProxyMode.DIRECT,
            proxyUrl = "",
            bypassProxyForDomestic = true,
        )
        val directOpts = EngineManager.resolveNetworkOptions("https://b23.tv/AbCd12", directSettings)
        assertNull(directOpts.proxyOption)
    }

    @Test
    fun respectsDisabledDomesticBypass() {
        val settings = AppSettings(
            proxyMode = ProxyMode.CUSTOM,
            proxyUrl = "socks5://127.0.0.1:7891",
            bypassProxyForDomestic = false,
        )
        val douyinOpts = EngineManager.resolveNetworkOptions("https://www.douyin.com/video/1", settings)
        assertEquals("socks5://127.0.0.1:7891", douyinOpts.proxyOption)
    }

    @Test
    fun scopesBilibiliOverseasRiskHintStrictlyToBilibili() {
        val biliMsg = EngineManager.friendlyRiskControlMessage(
            "ERROR: [BiliBili] HTTP Error 412: Precondition Failed",
            isBilibili = true,
        )
        assertNotNull(biliMsg)
        assertTrue(biliMsg!!.contains("b23.tv / bilibili.com"))

        val douyinMsg = EngineManager.friendlyRiskControlMessage(
            "ERROR: [Douyin] HTTP Error 403: Forbidden",
            isBilibili = false,
        )
        assertNotNull(douyinMsg)
        assertFalse(douyinMsg!!.contains("b23.tv"))
        assertTrue(douyinMsg.contains("HTTP 403"))

        assertNull(EngineManager.friendlyRiskControlMessage("ERROR: Video unavailable", isBilibili = true).takeIf { it?.contains("b23.tv") == true })
    }

    @Test
    fun attachesCookiesWhenEnabledAndSleepsRequestsForYouTubeOnly() {
        val enabledSettings = AppSettings(
            proxyMode = ProxyMode.CUSTOM,
            proxyUrl = "http://127.0.0.1:7890",
            cookiesEnabled = true,
            cookiesFileName = "cookies.txt",
        )
        val ytOpts = EngineManager.resolveNetworkOptions(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
            enabledSettings,
            cookiesFilePath = "/data/user/0/com.hangarzero.android/files/cookies/cookies.txt",
        )
        assertEquals("/data/user/0/com.hangarzero.android/files/cookies/cookies.txt", ytOpts.cookiesPath)
        assertEquals(1, ytOpts.sleepRequestsSecs)
        assertTrue(ytOpts.description.contains("Cookies"))
        assertTrue(ytOpts.description.contains("--sleep-requests 1"))

        val youtuBeOpts = EngineManager.resolveNetworkOptions(
            "https://youtu.be/dQw4w9WgXcQ",
            enabledSettings,
            cookiesFilePath = "/path/cookies.txt",
        )
        assertEquals(1, youtuBeOpts.sleepRequestsSecs)

        val disabledSettings = enabledSettings.copy(cookiesEnabled = false)
        val biliOpts = EngineManager.resolveNetworkOptions(
            "https://b23.tv/AbCd12",
            disabledSettings,
            cookiesFilePath = "/path/cookies.txt",
        )
        assertNull(biliOpts.cookiesPath)
        assertNull(biliOpts.sleepRequestsSecs)
    }
}
