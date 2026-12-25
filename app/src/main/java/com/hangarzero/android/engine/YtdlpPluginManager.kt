package com.hangarzero.android.engine

import android.content.Context
import com.hangarzero.android.core.AppUpdater
import kotlinx.coroutines.Dispatchers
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

data class YtdlpPluginPackage(
    val pkgName: String,
    val version: String,
    val mirrors: List<String>,
    val sha256: String,
)

data class PlatformRule(
    val id: String,
    val name: String,
    val scope: String,
    val domains: List<String>,
)

data class ErrorHintRule(
    val pattern: String,
    val message: String,
)

data class PlatformRules(
    val cnDirectDomains: List<String>,
    val platforms: List<PlatformRule>,
    val errorHints: List<ErrorHintRule>,
) {
    fun matchPlatform(url: String): PlatformRule? {
        val host = extractHost(url)
        if (host.isEmpty()) return null

        // Direct match against configured rules
        platforms.firstOrNull { rule ->
            rule.domains.any { domain -> hostMatches(host, domain) }
        }?.let { return it }

        // Extra Twitter/X frontend aliases
        if (hostMatches(host, "vxtwitter.com") || hostMatches(host, "fxtwitter.com")) {
            return platforms.firstOrNull { it.id == "twitter" }
        }
        return null
    }

    fun isDomestic(url: String): Boolean {
        val host = extractHost(url)
        if (host.isEmpty()) return false
        if (cnDirectDomains.any { hostMatches(host, it) }) return true
        return platforms.any { rule ->
            rule.scope.equals("cn", ignoreCase = true) &&
                rule.domains.any { hostMatches(host, it) }
        }
    }

    fun isBilibili(url: String): Boolean {
        val host = extractHost(url)
        if (host.isEmpty()) return false
        return hostMatches(host, "bilibili.com") ||
            hostMatches(host, "b23.tv") ||
            hostMatches(host, "bilivideo.com") ||
            hostMatches(host, "acgvideo.com")
    }

    fun isYouTube(url: String): Boolean {
        val host = extractHost(url)
        if (host.isEmpty()) return false
        return hostMatches(host, "youtube.com") ||
            hostMatches(host, "youtu.be") ||
            hostMatches(host, "music.youtube.com")
    }

    fun matchErrorHint(rawError: String, isBilibili: Boolean): String? {
        val lower = rawError.lowercase()
        if (isBilibili && (
                lower.contains("http error 412") ||
                    lower.contains("412 precondition") ||
                    lower.contains("http error 403") ||
                    lower.contains("403 forbidden")
                )
        ) {
            return BILIBILI_RISK_CONTROL_MESSAGE
        }

        for (rule in errorHints) {
            if (rule.pattern.isNotBlank() && lower.contains(rule.pattern.lowercase())) {
                return rule.message
            }
        }
        return null
    }

    companion object {
        const val BILIBILI_RISK_CONTROL_MESSAGE =
            "触发平台风控（常见于代理把 b23.tv / bilibili.com 路由到了海外节点），请检查代理规则直连设置或稍后重试"

        private fun extractHost(url: String): String {
            val trimmed = url.trim()
            val schemeEnd = trimmed.indexOf("://")
            val rest = if (schemeEnd >= 0) trimmed.substring(schemeEnd + 3) else trimmed
            return rest.split('/', '?', '#', ':').firstOrNull()?.lowercase().orEmpty()
        }

        private fun hostMatches(host: String, domain: String): Boolean {
            val d = domain.trim().lowercase().trimStart('.')
            if (d.isEmpty()) return false
            return host == d || host.endsWith(".$d")
        }
    }
}

class YtdlpPluginManager(private val context: Context) {
    val pluginsDir: File
        get() = File(context.filesDir, "ytdlp-plugins")

    @Volatile
    private var cachedRules: PlatformRules? = null

    fun hasInstalledPlugins(): Boolean {
        if (!pluginsDir.isDirectory) return false
        val extractorDir = File(pluginsDir, "hz_cn_fixes/yt_dlp_plugins/extractor")
        if (extractorDir.isDirectory && extractorDir.listFiles()?.any { it.extension == "py" } == true) {
            return true
        }
        return pluginsDir.walkTopDown().any { it.isFile && it.extension == "py" }
    }

    fun installedVersion(): String? {
        val pkgFile = File(pluginsDir, "package.json")
        if (!pkgFile.isFile) return null
        return runCatching {
            JSONObject(pkgFile.readText(Charsets.UTF_8))
                .optString("version")
                .trim()
                .takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    fun currentRules(): PlatformRules {
        cachedRules?.let { return it }
        val diskFile = File(pluginsDir, "platform_rules.json")
        val loaded = if (diskFile.isFile) {
            runCatching { parsePlatformRules(diskFile.readText(Charsets.UTF_8)) }.getOrNull()
        } else {
            null
        }
        val resolved = loaded ?: DEFAULT_RULES
        cachedRules = resolved
        return resolved
    }

    suspend fun syncPlugins(): String = withContext(Dispatchers.IO) {
        val metaJson = fetchText(AppUpdater.NPMMIRROR_REGISTRY_LATEST_URL, connectMs = 6_000, readMs = 10_000)
        val regTarball = JSONObject(metaJson)
            .optJSONObject("dist")
            ?.optString("tarball")
            ?.trim()
            .orEmpty()
        if (regTarball.isEmpty()) {
            throw IOException("npmmirror 索引元数据缺少 dist.tarball")
        }

        val regTgzBytes = fetchBytes(regTarball, maxBytes = 10 * 1024 * 1024, connectMs = 6_000, readMs = 12_000)
        val registryJson = AppUpdater.extractRegistryJsonFromTgz(regTgzBytes)
            ?: throw IOException("索引包内未找到 package/registry.json")

        val (pkg, mirrorPrefixes) = parseRegistryYtdlpPlugins(registryJson)
        val candidates = buildPluginCandidates(pkg.mirrors, mirrorPrefixes)
        val expectedHash = pkg.sha256.trim().lowercase()

        val errors = mutableListOf<String>()
        var verifiedBytes: ByteArray? = null

        for (url in candidates) {
            val host = runCatching { URI(url).host ?: url }.getOrDefault(url)
            try {
                val bytes = fetchBytes(url, maxBytes = 10 * 1024 * 1024, connectMs = 8_000, readMs = 20_000)
                val actualHash = sha256Hex(bytes)
                if (actualHash != expectedHash) {
                    throw IOException("SHA-256 校验失败（期望 ${expectedHash.take(12)}，实际 ${actualHash.take(12)}）")
                }
                verifiedBytes = bytes
                break
            } catch (e: Exception) {
                errors.add("$host: ${e.message ?: "error"}")
            }
        }

        val tgzBytes = verifiedBytes
            ?: throw IOException("下载 yt-dlp 插件失败：${errors.joinToString(" | ")}")

        val stagingDir = File(context.filesDir, "ytdlp-plugins.staging")
        val backupDir = File(context.filesDir, "ytdlp-plugins.backup")
        if (stagingDir.exists()) stagingDir.deleteRecursively()
        if (backupDir.exists()) backupDir.deleteRecursively()
        stagingDir.mkdirs()

        try {
            extractTgzStrippingPackagePrefix(tgzBytes, stagingDir)
            if (pluginsDir.exists()) {
                pluginsDir.renameTo(backupDir)
            }
            if (!stagingDir.renameTo(pluginsDir)) {
                stagingDir.copyRecursively(pluginsDir, overwrite = true)
                stagingDir.deleteRecursively()
            }
            if (backupDir.exists()) backupDir.deleteRecursively()
        } catch (e: Exception) {
            stagingDir.deleteRecursively()
            if (backupDir.exists() && !pluginsDir.exists()) {
                backupDir.renameTo(pluginsDir)
            }
            throw e
        }

        // Refresh cached rules from the newly installed package.
        cachedRules = null
        currentRules()
        "插件已更新至 v${pkg.version}"
    }

    private fun fetchText(url: String, connectMs: Int, readMs: Int): String {
        val bytes = fetchBytes(url, maxBytes = 2 * 1024 * 1024, connectMs = connectMs, readMs = readMs)
        return String(bytes, Charsets.UTF_8)
    }

    private fun fetchBytes(url: String, maxBytes: Int, connectMs: Int, readMs: Int): ByteArray {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            instanceFollowRedirects = true
            connectTimeout = connectMs
            readTimeout = readMs
            setRequestProperty("User-Agent", "HangarZero-Android/PluginSync")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IOException("HTTP $code")
            }
            val ct = conn.contentType?.lowercase().orEmpty()
            if (ct.contains("text/html")) {
                throw IOException("返回 HTML 拦截页 ($ct)")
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
                        throw IOException("超过安全大小限制 ($maxBytes bytes)")
                    }
                    out.write(buf, 0, n)
                }
                return out.toByteArray()
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun sha256Hex(bytes: ByteArray): String {
        return MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }
    }

    companion object {
        val DEFAULT_RULES: PlatformRules = PlatformRules(
            cnDirectDomains = listOf(
                "bilibili.com",
                "b23.tv",
                "douyin.com",
                "v.douyin.com",
                "iesdouyin.com",
                "xiaohongshu.com",
                "xhslink.com",
                "weibo.com",
                "weibo.cn",
                "kuaishou.com",
                "v.kuaishou.com",
                "acfun.cn",
                "ixigua.com",
            ),
            platforms = listOf(
                PlatformRule("bilibili", "Bilibili / B 站", "cn", listOf("bilibili.com", "b23.tv")),
                PlatformRule("douyin", "抖音", "cn", listOf("douyin.com", "v.douyin.com", "iesdouyin.com")),
                PlatformRule("xiaohongshu", "小红书", "cn", listOf("xiaohongshu.com", "xhslink.com")),
                PlatformRule("weibo", "微博", "cn", listOf("weibo.com", "weibo.cn")),
                PlatformRule("kuaishou", "快手", "cn", listOf("kuaishou.com", "v.kuaishou.com")),
                PlatformRule("acfun", "AcFun", "cn", listOf("acfun.cn")),
                PlatformRule("ixigua", "西瓜视频", "cn", listOf("ixigua.com")),
                PlatformRule("youtube", "YouTube", "global", listOf("youtube.com", "youtu.be", "music.youtube.com")),
                PlatformRule("twitter", "X / Twitter", "global", listOf("x.com", "twitter.com", "t.co")),
                PlatformRule("tiktok", "TikTok", "global", listOf("tiktok.com", "vm.tiktok.com", "vt.tiktok.com")),
                PlatformRule("instagram", "Instagram", "global", listOf("instagram.com", "instagr.am")),
                PlatformRule("twitch", "Twitch", "global", listOf("twitch.tv", "clips.twitch.tv")),
                PlatformRule("niconico", "Niconico", "global", listOf("nicovideo.jp", "nico.ms")),
            ),
            errorHints = listOf(
                ErrorHintRule("unsupported url", "当前链接所属平台暂不受支持，或该页面无公开直链"),
                ErrorHintRule("fresh cookies", "目标平台触发风控，需要提供有效的 Cookies 文件（cookies.txt）后重试"),
                ErrorHintRule("sign in to confirm", "目标平台要求登录校验，请在表单中填入 Netscape 格式 cookies.txt 后重试"),
                ErrorHintRule("http error 412", "请求被平台风控拦截（HTTP 412），建议稍后重试或提供 cookies.txt"),
                ErrorHintRule("http error 403", "访问被拒绝（HTTP 403），可能是防盗链、地区限制或需要更新插件/Cookies"),
                ErrorHintRule("video unavailable", "该视频已下架、设为私密或受地区限制"),
                ErrorHintRule("private video", "该视频为私密内容，需提供有权限账号的 cookies.txt"),
                ErrorHintRule("requested format is not available", "所选清晰度或格式不可用，请切换为「最高画质」后重试"),
            ),
        )

        fun parseRegistryYtdlpPlugins(registryJson: String): Pair<YtdlpPluginPackage, List<String>> {
            val root = JSONObject(registryJson.trim())
            val obj = root.optJSONObject("ytdlp_plugins")
                ?: throw IOException("registry.json 中未包含 ytdlp_plugins 字段")

            val pkgName = obj.optString("package", "@nyanyaman/hz-ytdlp-plugins").trim()
            val version = obj.getString("version").trim()
            val sha256 = obj.getString("sha256").trim().lowercase()
            if (sha256.length != 64 || !sha256.all { it in '0'..'9' || it in 'a'..'f' }) {
                throw IOException("ytdlp_plugins.sha256 格式无效: $sha256")
            }

            val mirrorsArr = obj.getJSONArray("mirrors")
            val mirrors = (0 until mirrorsArr.length())
                .mapNotNull { mirrorsArr.optString(it).trim().takeIf(String::isNotEmpty) }
            if (mirrors.isEmpty()) {
                throw IOException("ytdlp_plugins.mirrors 列表为空")
            }

            val prefixes = AppUpdater.parseMirrorPrefixesFromRegistryJson(registryJson)
            return YtdlpPluginPackage(
                pkgName = pkgName,
                version = version,
                mirrors = mirrors,
                sha256 = sha256,
            ) to prefixes
        }

        fun buildPluginCandidates(mirrors: List<String>, prefixes: List<String>): List<String> {
            val direct = mutableListOf<String>()
            val github = mutableListOf<String>()
            for (raw in mirrors) {
                val u = raw.trim()
                if (u.isEmpty()) continue
                val lower = u.lowercase()
                val isGh = lower.startsWith("https://github.com/") ||
                    lower.startsWith("https://objects.githubusercontent.com/")
                if (isGh) {
                    if (u !in github) github.add(u)
                } else {
                    if (u !in direct) direct.add(u)
                }
            }

            val out = mutableListOf<String>()
            val push = { u: String -> if (u !in out) out.add(u) }
            direct.forEach(push)
            for (pref in prefixes) {
                val norm = if (pref.endsWith("/")) pref else "$pref/"
                github.forEach { gh -> push("$norm$gh") }
            }
            github.forEach(push)
            return out
        }

        fun parsePlatformRules(rawJson: String): PlatformRules {
            val root = JSONObject(rawJson.trim())
            val cnDomains = mutableListOf<String>()
            root.optJSONArray("cn_direct_domains")?.let { arr ->
                for (i in 0 until arr.length()) {
                    arr.optString(i).trim().takeIf(String::isNotEmpty)?.let(cnDomains::add)
                }
            }

            val platforms = mutableListOf<PlatformRule>()
            root.optJSONArray("platforms")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").trim()
                    val name = obj.optString("name").trim()
                    val scope = obj.optString("scope", "global").trim()
                    val domains = mutableListOf<String>()
                    obj.optJSONArray("domains")?.let { dArr ->
                        for (j in 0 until dArr.length()) {
                            dArr.optString(j).trim().takeIf(String::isNotEmpty)?.let(domains::add)
                        }
                    }
                    if (id.isNotEmpty() && name.isNotEmpty() && domains.isNotEmpty()) {
                        platforms.add(PlatformRule(id, name, scope, domains))
                    }
                }
            }

            val hints = mutableListOf<ErrorHintRule>()
            root.optJSONArray("error_hints")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val pattern = obj.optString("pattern").trim()
                    val message = obj.optString("message").trim()
                    if (pattern.isNotEmpty() && message.isNotEmpty()) {
                        hints.add(ErrorHintRule(pattern, message))
                    }
                }
            }

            if (platforms.isEmpty()) {
                return DEFAULT_RULES
            }
            return PlatformRules(
                cnDirectDomains = if (cnDomains.isNotEmpty()) cnDomains else DEFAULT_RULES.cnDirectDomains,
                platforms = platforms,
                errorHints = if (hints.isNotEmpty()) hints else DEFAULT_RULES.errorHints,
            )
        }

        fun extractTgzStrippingPackagePrefix(tgzBytes: ByteArray, destDir: File) {
            if (!destDir.exists()) destDir.mkdirs()

            GZIPInputStream(ByteArrayInputStream(tgzBytes)).use { gz ->
                val header = ByteArray(512)
                while (readFully(gz, header) == 512) {
                    if (header.all { it == 0.toByte() }) break
                    val nameEnd = header.indexOfFirst { it == 0.toByte() }.let { if (it in 0..100) it else 100 }
                    val rawName = String(header, 0, nameEnd, Charsets.UTF_8)
                    val typeFlag = header[156].toInt().toChar()
                    val sizeStr = String(header, 124, 12, Charsets.US_ASCII).trim('\u0000', ' ')
                    val fileSize = sizeStr.toLongOrNull(8)
                        ?: throw IOException("无效的 tar 文件大小字段: '$sizeStr'")

                    val sanitized = sanitizeTarPath(rawName)
                    val isDir = typeFlag == '5' || rawName.endsWith("/") || rawName.endsWith("\\")

                    if (sanitized != null) {
                        val target = File(destDir, sanitized)
                        if (isDir) {
                            target.mkdirs()
                        } else if (typeFlag == '0' || typeFlag == '\u0000') {
                            target.parentFile?.mkdirs()
                            FileOutputStream(target).use { out ->
                                copyExact(gz, out, fileSize)
                            }
                        } else {
                            skipFully(gz, fileSize)
                        }
                    } else {
                        skipFully(gz, fileSize)
                    }

                    val pad = (512 - (fileSize % 512)) % 512
                    if (pad > 0) skipFully(gz, pad)
                }
            }
        }

        private fun sanitizeTarPath(raw: String): String? {
            if (raw.contains('\u0000')) {
                throw IOException("检测到不安全的归档路径（含空字符）: $raw")
            }
            val normalized = raw.replace('\\', '/')
            if (normalized.startsWith('/')) {
                throw IOException("检测到不安全的归档路径（禁止绝对路径）: $raw")
            }

            val parts = mutableListOf<String>()
            for (seg in normalized.split('/')) {
                if (seg.isEmpty() || seg == ".") continue
                if (seg == ".." || seg.contains(':')) {
                    throw IOException("检测到不安全的归档路径（禁止路径穿越）: $raw")
                }
                parts.add(seg)
            }
            if (parts.firstOrNull() == "package") {
                parts.removeAt(0)
            }
            return if (parts.isEmpty()) null else parts.joinToString("/")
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

        private fun copyExact(stream: InputStream, out: FileOutputStream, length: Long) {
            var remaining = length
            val buf = ByteArray(16 * 1024)
            while (remaining > 0) {
                val toRead = minOf(remaining, buf.size.toLong()).toInt()
                val n = stream.read(buf, 0, toRead)
                if (n <= 0) throw IOException("tar 流提前结束（EOF）")
                out.write(buf, 0, n)
                remaining -= n
            }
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
    }
}
