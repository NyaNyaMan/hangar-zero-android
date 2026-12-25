package com.hangarzero.android.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.GZIPOutputStream

class AppUpdaterTest {
    private fun buildRegistryTgz(jsonPayload: String): ByteArray {
        val data = jsonPayload.toByteArray(Charsets.UTF_8)
        val header = ByteArray(512)
        val nameBytes = "package/registry.json".toByteArray(Charsets.UTF_8)
        System.arraycopy(nameBytes, 0, header, 0, nameBytes.size)

        val sizeOctal = data.size.toString(8).padStart(11, '0').toByteArray(Charsets.US_ASCII)
        System.arraycopy(sizeOctal, 0, header, 124, sizeOctal.size)
        header[156] = '0'.code.toByte()

        val tarOut = ByteArrayOutputStream()
        tarOut.write(header)
        tarOut.write(data)
        val pad = (512 - (data.size % 512)) % 512
        if (pad > 0) tarOut.write(ByteArray(pad))
        tarOut.write(ByteArray(1024))

        val gzOut = ByteArrayOutputStream()
        GZIPOutputStream(gzOut).use { it.write(tarOut.toByteArray()) }
        return gzOut.toByteArray()
    }

    @Test
    fun extractsRegistryJsonAndMergesMirrorPrefixes() {
        val json = """{"github_mirror_prefixes":["https://fast.example.com","https://gh-proxy.com/"]}"""
        val tgz = buildRegistryTgz(json)
        val extracted = AppUpdater.extractRegistryJsonFromTgz(tgz)
        assertEquals(json, extracted)

        val prefixes = AppUpdater.parseMirrorPrefixesFromRegistryJson(extracted!!)
        assertEquals("https://fast.example.com/", prefixes.first())
        assertEquals(1, prefixes.count { it == "https://gh-proxy.com/" })
        assertTrue(prefixes.contains("https://hk.gh-proxy.com/"))
    }

    @Test
    fun buildsLatestJsonAndApkCandidateListsInPriorityOrder() {
        val prefixes = listOf("https://gh-proxy.com", "https://hk.gh-proxy.com/")
        val latest = AppUpdater.buildLatestJsonCandidates(prefixes)
        assertTrue(latest.first().startsWith("https://cdn.jsdelivr.net/gh/"))
        assertTrue(latest[1].startsWith("https://gh-proxy.com/https://raw.githubusercontent.com/"))
        assertTrue(latest.last().startsWith("https://github.com/"))

        val ghApk = "https://github.com/NyaNyaMan/hangar-zero-android/releases/download/v0.1.1/app.apk"
        val apkCandidates = AppUpdater.buildApkDownloadCandidates(ghApk, prefixes)
        assertEquals(
            listOf(
                "https://gh-proxy.com/$ghApk",
                "https://hk.gh-proxy.com/$ghApk",
                ghApk,
            ),
            apkCandidates,
        )
    }

    @Test
    fun parsesManifestAndComparesVersionCode() {
        val sha = "a".repeat(64)
        val raw = """
            {
              "version_name": "0.1.1",
              "version_code": 2,
              "changelog": "优化国内代理绕过与自动更新",
              "sha256": "$sha",
              "apk_url": "https://github.com/NyaNyaMan/hangar-zero-android/releases/download/v0.1.1/app.apk"
            }
        """.trimIndent()
        val manifest = AppUpdater.parseManifestJson(raw)
        assertEquals("0.1.1", manifest.versionName)
        assertEquals(2, manifest.versionCode)
        assertTrue(AppUpdater.isUpdateAvailable(manifest, currentVersionCode = 1))
        assertFalse(AppUpdater.isUpdateAvailable(manifest, currentVersionCode = 2))
    }

    @Test
    fun parsesContentRangeTotalCorrectly() {
        assertEquals(500L, AppUpdater.parseContentRangeTotal("bytes 100-199/500"))
        assertEquals(123456L, AppUpdater.parseContentRangeTotal("bytes */123456"))
        assertEquals(-1L, AppUpdater.parseContentRangeTotal("bytes 0-10/*"))
        assertEquals(-1L, AppUpdater.parseContentRangeTotal(null))
        assertEquals(-1L, AppUpdater.parseContentRangeTotal("invalid"))
    }

    @Test
    fun resolvesRangeResumeDecisions() {
        val append = AppUpdater.resolveRangeResponse(
            statusCode = 206,
            existingOffset = 100L,
            contentLength = 400L,
            contentRange = "bytes 100-499/500",
        )
        assertEquals(RangeResumeDecision.Append(startOffset = 100L, totalBytes = 500L), append)

        val appendNoHeader = AppUpdater.resolveRangeResponse(
            statusCode = 206,
            existingOffset = 100L,
            contentLength = 400L,
            contentRange = null,
        )
        assertEquals(RangeResumeDecision.Append(startOffset = 100L, totalBytes = 500L), appendNoHeader)

        val restart = AppUpdater.resolveRangeResponse(
            statusCode = 200,
            existingOffset = 100L,
            contentLength = 500L,
            contentRange = null,
        )
        assertEquals(RangeResumeDecision.RestartFromZero(totalBytes = 500L), restart)

        val complete = AppUpdater.resolveRangeResponse(
            statusCode = 416,
            existingOffset = 500L,
            contentLength = 0L,
            contentRange = "bytes */500",
        )
        assertEquals(RangeResumeDecision.AlreadyComplete(totalBytes = 500L), complete)

        val corrupt = AppUpdater.resolveRangeResponse(
            statusCode = 416,
            existingOffset = 600L,
            contentLength = 0L,
            contentRange = "bytes */500",
        )
        assertEquals(RangeResumeDecision.ResetAndRetry, corrupt)

        val failed = runCatching {
            AppUpdater.resolveRangeResponse(
                statusCode = 500,
                existingOffset = 0L,
                contentLength = -1L,
                contentRange = null,
            )
        }.exceptionOrNull()
        assertTrue(failed is IOException)
    }

    @Test
    fun computesFileSha256() {
        val tmp = File.createTempFile("hz-sha-test-", ".bin")
        try {
            tmp.writeBytes("hello hangar zero".toByteArray(Charsets.UTF_8))
            assertEquals(
                "d83c96d184d41adb374c9200db64e4f05a87b9ed66d47a6daaef7b90de1a4b10",
                AppUpdater.computeFileSha256(tmp),
            )
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun dialogVisibilityRemainsDecoupledFromProgressUpdates() {
        val manifest = UpdateManifest(
            versionName = "0.1.3",
            versionCode = 4,
            changelog = "test",
            sha256 = "a".repeat(64),
            apkUrl = "https://github.com/NyaNyaMan/hangar-zero-android/releases/download/v0.1.3/app.apk",
        )
        val downloading10 = UpdateUiState.Downloading(manifest, 10f, 100L, 1000L, "gh-proxy.com")
        val downloading55 = UpdateUiState.Downloading(manifest, 55f, 550L, 1000L, "gh-proxy.com")

        assertTrue(AppUpdater.shouldShowUpdateDialog(downloading10, dismissedToBackground = false))
        assertFalse(AppUpdater.shouldShowUpdateDialog(downloading10, dismissedToBackground = true))
        assertFalse(AppUpdater.shouldShowUpdateDialog(downloading55, dismissedToBackground = true))
        assertTrue(
            AppUpdater.shouldShowUpdateDialog(
                UpdateUiState.ReadyToInstall(manifest, "/tmp/app.apk"),
                dismissedToBackground = false,
            ),
        )
        assertFalse(AppUpdater.shouldShowUpdateDialog(UpdateUiState.Idle, dismissedToBackground = false))
        assertFalse(AppUpdater.shouldShowUpdateDialog(UpdateUiState.Checking, dismissedToBackground = false))
    }
}
