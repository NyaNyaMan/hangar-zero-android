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
    fun bypassesCustomProxyAndForcesIpv4ForDomesticPlatformsByDefault() {
        val settings = AppSettings(
            proxyMode = ProxyMode.CUSTOM,
            proxyUrl = "http://127.0.0.1:7890",
            bypassProxyForDomestic = true,
        )
        val biliOpts = EngineManager.resolveNetworkOptions("https://b23.tv/AbCd12", settings)
        assertEquals("", biliOpts.proxyOption)
        assertTrue(biliOpts.forceIpv4)

        val xOpts = EngineManager.resolveNetworkOptions("https://x.com/user/status/123", settings)
        assertEquals("http://127.0.0.1:7890", xOpts.proxyOption)
        assertFalse(xOpts.forceIpv4)
    }

    @Test
    fun respectsDisabledDomesticBypassWhileKeepingIpv4() {
        val settings = AppSettings(
            proxyMode = ProxyMode.CUSTOM,
            proxyUrl = "socks5://127.0.0.1:7891",
            bypassProxyForDomestic = false,
        )
        val douyinOpts = EngineManager.resolveNetworkOptions("https://www.douyin.com/video/1", settings)
        assertEquals("socks5://127.0.0.1:7891", douyinOpts.proxyOption)
        assertTrue(douyinOpts.forceIpv4)
    }

    @Test
    fun mapsHttp412And403ToFriendlyRiskControlMessage() {
        val msg412 = EngineManager.friendlyRiskControlMessage("ERROR: [BiliBili] HTTP Error 412: Precondition Failed")
        assertNotNull(msg412)
        assertTrue(msg412!!.contains("触发平台风控"))

        val msg403 = EngineManager.friendlyRiskControlMessage("Unable to download webpage: HTTP Error 403: Forbidden")
        assertNotNull(msg403)
        assertTrue(msg403!!.contains("b23.tv / bilibili.com"))

        assertNull(EngineManager.friendlyRiskControlMessage("ERROR: Video unavailable"))
    }
}
