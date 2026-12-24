package com.hangarzero.android.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.hangarzero.android.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

data class UpdateManifest(
    val versionName: String,
    val versionCode: Int,
    val changelog: String,
    val sha256: String,
    val apkUrl: String,
)

sealed interface UpdateUiState {
    data object Idle : UpdateUiState
    data object Checking : UpdateUiState
    data class UpToDate(val currentVersion: String) : UpdateUiState
    data class Available(
        val manifest: UpdateManifest,
        val prefixes: List<String>,
        val dismissedDialog: Boolean = false,
    ) : UpdateUiState

    data class Downloading(
        val manifest: UpdateManifest,
        val progress: Float,
        val downloadedBytes: Long,
        val totalBytes: Long,
        val activeSource: String,
        val dismissedDialog: Boolean = false,
    ) : UpdateUiState

    data class ReadyToInstall(
        val manifest: UpdateManifest,
        val apkFilePath: String,
        val needsInstallPermission: Boolean = false,
        val dismissedDialog: Boolean = false,
    ) : UpdateUiState

    data class Error(val message: String) : UpdateUiState
}

enum class InstallLaunchResult {
    LAUNCHED,
    NEEDS_PERMISSION,
    FAILED,
}

class AppUpdater(private val context: Context) {
    private val _state = MutableStateFlow<UpdateUiState>(UpdateUiState.Idle)
    val state: StateFlow<UpdateUiState> = _state.asStateFlow()

    @Volatile
    private var lastPrefixes: List<String> = DEFAULT_GITHUB_MIRROR_PREFIXES

    fun dismissDialog() {
        val current = _state.value
        _state.value = when (current) {
            is UpdateUiState.Available -> current.copy(dismissedDialog = true)
            is UpdateUiState.Downloading -> current.copy(dismissedDialog = true)
            is UpdateUiState.ReadyToInstall -> current.copy(dismissedDialog = true)
            else -> current
        }
    }

    suspend fun fetchMirrorPrefixes(): List<String> = withContext(Dispatchers.IO) {
        try {
            val metaJson = fetchText(NPMMIRROR_REGISTRY_LATEST_URL, connectMs = 6_000, readMs = 10_000)
            val tarballUrl = JSONObject(metaJson)
                .optJSONObject("dist")
                ?.optString("tarball")
                ?.trim()
                .orEmpty()
            if (tarballUrl.isEmpty()) return@withContext DEFAULT_GITHUB_MIRROR_PREFIXES

            val tgzBytes = fetchBytes(tarballUrl, maxBytes = 10 * 1024 * 1024, connectMs = 6_000, readMs = 10_000)
            val registryJson = extractRegistryJsonFromTgz(tgzBytes)
                ?: return@withContext DEFAULT_GITHUB_MIRROR_PREFIXES
            parseMirrorPrefixesFromRegistryJson(registryJson)
        } catch (_: Exception) {
            DEFAULT_GITHUB_MIRROR_PREFIXES
        }
    }

    suspend fun checkForUpdates(silent: Boolean) = withContext(Dispatchers.IO) {
        if (!silent) {
            _state.value = UpdateUiState.Checking
        }

        val prefixes = fetchMirrorPrefixes()
        lastPrefixes = prefixes

        val candidates = buildLatestJsonCandidates(prefixes)
        val errors = mutableListOf<String>()
        var parsedManifest: UpdateManifest? = null

        for (candidate in candidates) {
            try {
                val body = fetchText(candidate, connectMs = 8_000, readMs = 15_000)
                parsedManifest = parseManifestJson(body)
                break
            } catch (e: Exception) {
                errors.add("${shortHost(candidate)}: ${e.message ?: "error"}")
            }
        }

        val manifest = parsedManifest
        if (manifest == null) {
            if (!silent) {
                val tail = errors.take(2).joinToString(" | ")
                _state.value = UpdateUiState.Error("检查更新失败（所有镜像源均暂不可用）：$tail")
            }
            return@withContext
        }

        if (isUpdateAvailable(manifest, BuildConfig.VERSION_CODE)) {
            _state.value = UpdateUiState.Available(
                manifest = manifest,
                prefixes = prefixes,
                dismissedDialog = false,
            )
        } else if (!silent) {
            _state.value = UpdateUiState.UpToDate(BuildConfig.VERSION_NAME)
        }
    }

    suspend fun downloadUpdate(
        manifest: UpdateManifest,
        prefixes: List<String> = lastPrefixes,
    ) = withContext(Dispatchers.IO) {
        val updateDir = File(context.cacheDir, "updates").apply { mkdirs() }
        val finalApk = File(updateDir, "hangar-zero-${manifest.versionName}.apk")
        val tmpApk = File(updateDir, "hangar-zero-${manifest.versionName}.apk.tmp")
        val expectedHash = manifest.sha256.trim().lowercase()

        val candidates = buildApkDownloadCandidates(manifest.apkUrl, prefixes)
        val errors = mutableListOf<String>()

        for (url in candidates) {
            val host = shortHost(url)
            if (tmpApk.exists()) tmpApk.delete()

            _state.value = UpdateUiState.Downloading(
                manifest = manifest,
                progress = 0f,
                downloadedBytes = 0L,
                totalBytes = -1L,
                activeSource = host,
            )

            var conn: HttpURLConnection? = null
            try {
                conn = openConnection(url, connectMs = 10_000, readMs = 25_000)
                val code = conn.responseCode
                if (code !in 200..299) {
                    throw IOException("HTTP $code")
                }
                val contentType = conn.contentType?.lowercase().orEmpty()
                if (contentType.contains("text/html")) {
                    throw IOException("返回 HTML 拦截页 ($contentType)")
                }

                val totalBytes = conn.contentLengthLong
                val digest = MessageDigest.getInstance("SHA-256")
                var downloaded = 0L
                var lastReportMs = 0L

                conn.inputStream.use { input ->
                    FileOutputStream(tmpApk).use { out ->
                        val buf = ByteArray(32 * 1024)
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            out.write(buf, 0, read)
                            digest.update(buf, 0, read)
                            downloaded += read

                            val now = System.currentTimeMillis()
                            if (now - lastReportMs >= 200L || (totalBytes > 0 && downloaded >= totalBytes)) {
                                lastReportMs = now
                                val pct = if (totalBytes > 0) {
                                    ((downloaded.toDouble() / totalBytes.toDouble()) * 100.0).toFloat()
                                        .coerceIn(0f, 100f)
                                } else {
                                    0f
                                }
                                _state.value = UpdateUiState.Downloading(
                                    manifest = manifest,
                                    progress = pct,
                                    downloadedBytes = downloaded,
                                    totalBytes = totalBytes,
                                    activeSource = host,
                                )
                            }
                        }
                        out.flush()
                    }
                }

                val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
                if (actualHash != expectedHash) {
                    tmpApk.delete()
                    throw IOException("SHA-256 校验失败（期望 ${expectedHash.take(12)}，实际 ${actualHash.take(12)}）")
                }

                if (finalApk.exists()) finalApk.delete()
                if (!tmpApk.renameTo(finalApk)) {
                    tmpApk.copyTo(finalApk, overwrite = true)
                    tmpApk.delete()
                }

                _state.value = UpdateUiState.ReadyToInstall(
                    manifest = manifest,
                    apkFilePath = finalApk.absolutePath,
                    needsInstallPermission = false,
                )
                return@withContext
            } catch (e: Exception) {
                tmpApk.delete()
                errors.add("$host: ${e.message ?: "error"}")
            } finally {
                conn?.disconnect()
            }
        }

        _state.value = UpdateUiState.Error(
            "所有更新源下载或校验失败：${errors.joinToString(" | ")}",
        )
    }

    fun launchApkInstall(context: Context, apkFilePath: String): InstallLaunchResult {
        val apkFile = File(apkFilePath)
        if (!apkFile.isFile) {
            _state.value = UpdateUiState.Error("安装包文件不存在，请重新下载")
            return InstallLaunchResult.FAILED
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            val current = _state.value
            if (current is UpdateUiState.ReadyToInstall) {
                _state.value = current.copy(needsInstallPermission = true, dismissedDialog = false)
            }
            return runCatching {
                val permIntent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}"),
                ).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(permIntent)
                InstallLaunchResult.NEEDS_PERMISSION
            }.getOrDefault(InstallLaunchResult.FAILED)
        }

        return runCatching {
            val apkUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile,
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(installIntent)
            InstallLaunchResult.LAUNCHED
        }.getOrElse { err ->
            _state.value = UpdateUiState.Error("拉起系统安装器失败: ${err.message ?: "unknown"}")
            InstallLaunchResult.FAILED
        }
    }

    private fun openConnection(url: String, connectMs: Int, readMs: Int): HttpURLConnection {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            instanceFollowRedirects = true
            connectTimeout = connectMs
            readTimeout = readMs
            setRequestProperty("User-Agent", "HangarZero-Android/${BuildConfig.VERSION_NAME}")
        }
        return conn
    }

    private fun fetchText(url: String, connectMs: Int, readMs: Int): String {
        val bytes = fetchBytes(url, maxBytes = 2 * 1024 * 1024, connectMs = connectMs, readMs = readMs)
        return String(bytes, Charsets.UTF_8)
    }

    private fun fetchBytes(url: String, maxBytes: Int, connectMs: Int, readMs: Int): ByteArray {
        val conn = openConnection(url, connectMs, readMs)
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IOException("HTTP $code")
            }
            val ct = conn.contentType?.lowercase().orEmpty()
            if (ct.contains("text/html")) {
                throw IOException("unexpected HTML response ($ct)")
            }
            conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > maxBytes) {
                        throw IOException("response exceeds $maxBytes bytes")
                    }
                    out.write(buf, 0, n)
                }
                return out.toByteArray()
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun shortHost(url: String): String {
        return runCatching { URI(url).host ?: url }.getOrDefault(url)
    }

    companion object {
        const val OFFICIAL_GITHUB_REPO = "NyaNyaMan/hangar-zero-android"
        const val OFFICIAL_GITHUB_BRANCH = "main"
        const val NPMMIRROR_REGISTRY_LATEST_URL =
            "https://registry.npmmirror.com/@nyanyaman/hz-registry/latest"

        val DEFAULT_GITHUB_MIRROR_PREFIXES: List<String> = listOf(
            "https://gh-proxy.com/",
            "https://hk.gh-proxy.com/",
            "https://ghproxy.net/",
            "https://cdn.gh-proxy.com/",
        )

        private fun normalizePrefix(raw: String): String? {
            val clean = raw.trim()
            if (clean.isEmpty()) return null
            val lower = clean.lowercase()
            if (!lower.startsWith("http://") && !lower.startsWith("https://")) return null
            return if (clean.endsWith("/")) clean else "$clean/"
        }

        private fun isRawGitHubUrl(url: String): Boolean {
            val lower = url.lowercase()
            return lower.startsWith("https://github.com/") ||
                lower.startsWith("https://raw.githubusercontent.com/") ||
                lower.startsWith("https://objects.githubusercontent.com/")
        }

        fun parseMirrorPrefixesFromRegistryJson(rawJson: String): List<String> {
            val result = mutableListOf<String>()
            val pushUnique = { raw: String ->
                val norm = normalizePrefix(raw)
                if (norm != null && result.none { it.equals(norm, ignoreCase = true) }) {
                    result.add(norm)
                }
            }

            runCatching {
                val arr = JSONObject(rawJson).optJSONArray("github_mirror_prefixes")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        pushUnique(arr.optString(i))
                    }
                }
            }
            for (fallback in DEFAULT_GITHUB_MIRROR_PREFIXES) {
                pushUnique(fallback)
            }
            return result
        }

        fun extractRegistryJsonFromTgz(tgzBytes: ByteArray): String? {
            GZIPInputStream(ByteArrayInputStream(tgzBytes)).use { gz ->
                val header = ByteArray(512)
                while (readFully(gz, header) == 512) {
                    if (header.all { it == 0.toByte() }) return null
                    val nameEnd = header.indexOfFirst { it == 0.toByte() }.let { if (it in 0..100) it else 100 }
                    val rawName = String(header, 0, nameEnd, Charsets.UTF_8)
                        .replace('\\', '/')
                        .removePrefix("./")
                    val sizeStr = String(header, 124, 12, Charsets.US_ASCII)
                        .trim('\u0000', ' ')
                    val fileSize = sizeStr.toLongOrNull(8) ?: return null

                    if (rawName.equals("package/registry.json", ignoreCase = true) ||
                        rawName.equals("registry.json", ignoreCase = true)
                    ) {
                        val content = ByteArray(fileSize.toInt())
                        if (readFully(gz, content) != content.size) return null
                        return String(content, Charsets.UTF_8)
                    }

                    val pad = ((512 - (fileSize % 512)) % 512)
                    skipFully(gz, fileSize + pad)
                }
            }
            return null
        }

        private fun readFully(stream: InputStream, target: ByteArray): Int {
            var offset = 0
            while (offset < target.size) {
                val n = stream.read(target, offset, target.size - offset)
                if (n < 0) break
                offset += n
            }
            return offset
        }

        private fun skipFully(stream: InputStream, count: Long) {
            var remaining = count
            val discard = ByteArray(4096)
            while (remaining > 0) {
                val toRead = minOf(remaining, discard.size.toLong()).toInt()
                val n = stream.read(discard, 0, toRead)
                if (n <= 0) break
                remaining -= n
            }
        }

        fun parseManifestJson(raw: String): UpdateManifest {
            val obj = JSONObject(raw.trim())
            val versionName = obj.getString("version_name").trim()
            val versionCode = obj.getInt("version_code")
            val changelog = obj.optString("changelog", "").trim()
            val sha256 = obj.getString("sha256").trim().lowercase()
            val apkUrl = obj.getString("apk_url").trim()

            require(versionName.isNotEmpty()) { "latest.json 缺少 version_name" }
            require(versionCode > 0) { "latest.json version_code 必须大于 0" }
            require(sha256.length == 64 && sha256.all { it in '0'..'9' || it in 'a'..'f' }) {
                "latest.json sha256 格式无效"
            }
            require(apkUrl.startsWith("https://") || apkUrl.startsWith("http://")) {
                "latest.json apk_url 无效"
            }

            return UpdateManifest(
                versionName = versionName,
                versionCode = versionCode,
                changelog = changelog,
                sha256 = sha256,
                apkUrl = apkUrl,
            )
        }

        fun isUpdateAvailable(manifest: UpdateManifest, currentVersionCode: Int): Boolean {
            return manifest.versionCode > currentVersionCode
        }

        fun buildLatestJsonCandidates(
            prefixes: List<String>,
            repo: String = OFFICIAL_GITHUB_REPO,
            branch: String = OFFICIAL_GITHUB_BRANCH,
        ): List<String> {
            val normalizedPrefixes = prefixes.mapNotNull(::normalizePrefix).distinct()
            val rawUrl = "https://raw.githubusercontent.com/$repo/$branch/release/latest.json"
            val releaseUrl = "https://github.com/$repo/releases/latest/download/latest.json"
            val jsDelivrUrl = "https://cdn.jsdelivr.net/gh/$repo@$branch/release/latest.json"

            val out = mutableListOf<String>()
            val push = { u: String -> if (u !in out) out.add(u) }

            push(jsDelivrUrl)
            normalizedPrefixes.forEach { push("$it$rawUrl") }
            normalizedPrefixes.forEach { push("$it$releaseUrl") }
            push(rawUrl)
            push(releaseUrl)
            return out
        }

        fun buildApkDownloadCandidates(apkUrl: String, prefixes: List<String>): List<String> {
            val clean = apkUrl.trim()
            if (clean.isEmpty()) return emptyList()
            val normalizedPrefixes = prefixes.mapNotNull(::normalizePrefix).distinct()
            val out = mutableListOf<String>()
            val push = { u: String -> if (u !in out) out.add(u) }

            if (isRawGitHubUrl(clean)) {
                normalizedPrefixes.forEach { pref ->
                    if (!clean.lowercase().startsWith(pref.lowercase())) {
                        push("$pref$clean")
                    }
                }
            }
            push(clean)
            return out
        }
    }
}
