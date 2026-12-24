package com.hangarzero.android.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.GZIPOutputStream

class YtdlpPluginManagerTest {
    private fun buildTgz(entries: List<Pair<String, String>>): ByteArray {
        val tarOut = ByteArrayOutputStream()
        for ((name, content) in entries) {
            val data = content.toByteArray(Charsets.UTF_8)
            val header = ByteArray(512)
            val nameBytes = name.toByteArray(Charsets.UTF_8)
            System.arraycopy(nameBytes, 0, header, 0, nameBytes.size)
            val sizeOctal = data.size.toString(8).padStart(11, '0').toByteArray(Charsets.US_ASCII)
            System.arraycopy(sizeOctal, 0, header, 124, sizeOctal.size)
            header[156] = '0'.code.toByte()
            tarOut.write(header)
            tarOut.write(data)
            val pad = (512 - (data.size % 512)) % 512
            if (pad > 0) tarOut.write(ByteArray(pad))
        }
        tarOut.write(ByteArray(1024))

        val gzOut = ByteArrayOutputStream()
        GZIPOutputStream(gzOut).use { it.write(tarOut.toByteArray()) }
        return gzOut.toByteArray()
    }

    @Test
    fun parsesRegistryYtdlpPluginsField() {
        val sha = "d".repeat(64)
        val regJson = """
            {
              "github_mirror_prefixes": ["https://gh-proxy.com/"],
              "ytdlp_plugins": {
                "package": "@nyanyaman/hz-ytdlp-plugins",
                "version": "0.1.0",
                "mirrors": [
                  "https://registry.npmmirror.com/@nyanyaman/hz-ytdlp-plugins/-/hz-ytdlp-plugins-0.1.0.tgz",
                  "https://github.com/NyaNyaMan/hangar-zero-modules/releases/download/ytdlp-plugins-v0.1.0/hz-ytdlp-plugins-0.1.0.tgz"
                ],
                "sha256": "$sha"
              }
            }
        """.trimIndent()
        val (pkg, prefixes) = YtdlpPluginManager.parseRegistryYtdlpPlugins(regJson)
        assertEquals("0.1.0", pkg.version)
        assertEquals(sha, pkg.sha256)
        assertEquals(2, pkg.mirrors.size)
        assertTrue(prefixes.contains("https://gh-proxy.com/"))

        val candidates = YtdlpPluginManager.buildPluginCandidates(pkg.mirrors, prefixes)
        assertTrue(candidates.first().contains("registry.npmmirror.com"))
        assertTrue(candidates.last().startsWith("https://github.com/"))
    }

    @Test
    fun extractsTgzStrippingPackagePrefixAndRejectsTraversal() {
        val dir = Files.createTempDirectory("hz-plug-test").toFile()
        try {
            val valid = buildTgz(
                listOf(
                    "package/platform_rules.json" to """{"cn_direct_domains":["b23.tv"],"platforms":[],"error_hints":[]}""",
                    "package/hz_cn_fixes/yt_dlp_plugins/extractor/douyin_fix.py" to "# fix",
                ),
            )
            YtdlpPluginManager.extractTgzStrippingPackagePrefix(valid, dir)
            assertTrue(File(dir, "platform_rules.json").isFile)
            assertTrue(File(dir, "hz_cn_fixes/yt_dlp_plugins/extractor/douyin_fix.py").isFile)
            assertFalse(File(dir, "package").exists())

            val evil = buildTgz(listOf("package/../../evil.py" to "bad"))
            val failed = runCatching {
                YtdlpPluginManager.extractTgzStrippingPackagePrefix(evil, dir)
            }.isFailure
            assertTrue(failed)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun defaultRulesCoverAllExpectedPlatformsAndScopeHints() {
        val rules = YtdlpPluginManager.DEFAULT_RULES
        val cases = listOf(
            "https://b23.tv/abc" to "bilibili",
            "https://v.douyin.com/xyz" to "douyin",
            "https://xhslink.com/123" to "xiaohongshu",
            "https://m.weibo.cn/status/1" to "weibo",
            "https://v.kuaishou.com/1" to "kuaishou",
            "https://www.acfun.cn/v/ac1" to "acfun",
            "https://www.ixigua.com/123" to "ixigua",
            "https://youtu.be/abc" to "youtube",
            "https://x.com/user/status/1" to "twitter",
            "https://vm.tiktok.com/abc" to "tiktok",
            "https://www.instagram.com/reel/abc" to "instagram",
            "https://clips.twitch.tv/abc" to "twitch",
            "https://www.nicovideo.jp/watch/sm9" to "niconico",
        )
        for ((url, expectedId) in cases) {
            assertEquals("URL $url", expectedId, rules.matchPlatform(url)?.id)
        }
        assertTrue(rules.isDomestic("https://v.douyin.com/xyz"))
        assertFalse(rules.isDomestic("https://youtu.be/abc"))
        assertTrue(rules.isBilibili("https://b23.tv/abc"))
        assertFalse(rules.isBilibili("https://v.douyin.com/xyz"))
    }
}
