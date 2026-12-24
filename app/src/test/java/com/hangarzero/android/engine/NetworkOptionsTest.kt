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
}
