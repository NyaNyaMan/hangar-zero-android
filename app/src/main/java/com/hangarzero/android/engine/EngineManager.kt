package com.hangarzero.android.engine

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.hangarzero.android.core.AppSettings
import com.hangarzero.android.core.MediaPlatform
import com.hangarzero.android.core.MediaStoreSaver
import com.hangarzero.android.core.SavedMediaResult
import com.hangarzero.android.core.SettingsRepository
import com.hangarzero.android.core.UrlExtractor
import com.hangarzero.android.service.DownloadQuality
import com.hangarzero.android.service.TaskSpec
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

data class EffectiveNetworkOptions(
    val proxyOption: String?,
    val cookiesPath: String?,
    val sleepRequestsSecs: Int?,
    val description: String,
)

class ManualSniffRequiredException(
    val originalSpec: TaskSpec.DownloadUrl,
    message: String,
) : IOException(message)

class EngineManager(
    private val context: Context,
    private val pluginManager: YtdlpPluginManager,
) {
    private val initMutex = Mutex()
    @Volatile
    private var initialized = false

    val cacheRoot: File
        get() = File(context.cacheDir, "hz_work")

    suspend fun ensureInitialized(onLog: ((String, String) -> Unit)? = null) {
        if (initialized) return
        initMutex.withLock {
            if (initialized) return
            withContext(Dispatchers.IO) {
                onLog?.invoke("sys", "正在初始化 yt-dlp 与 FFmpeg 运行时...")
                YoutubeDL.getInstance().init(context)
                FFmpeg.getInstance().init(context)
                initialized = true
                onLog?.invoke("sys", "运行时初始化完成")
            }
        }
    }

    suspend fun getYtDlpVersion(): String = withContext(Dispatchers.IO) {
        try {
            ensureInitialized()
            YoutubeDL.getInstance().version(context) ?: "未知"
        } catch (e: Exception) {
            "未就绪 (${e.message ?: "init failed"})"
        }
    }

    fun installedPluginVersion(): String? = pluginManager.installedVersion()

    suspend fun updateYtDlp(): String = withContext(Dispatchers.IO) {
        ensureInitialized()
        var ytdlpMsg: String? = null
        var ytdlpErr: String? = null
        try {
            ytdlpMsg = when (YoutubeDL.getInstance().updateYoutubeDL(context, YoutubeDL.UpdateChannel.STABLE)) {
                YoutubeDL.UpdateStatus.DONE -> "yt-dlp 已更新 (${YoutubeDL.getInstance().version(context) ?: ""})"
                YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE -> "yt-dlp 已最新 (${YoutubeDL.getInstance().version(context) ?: ""})"
                null -> "yt-dlp 更新完成"
            }
        } catch (e: Exception) {
            ytdlpErr = "yt-dlp 本体更新失败 (${e.message ?: "请检查网络或代理"})"
        }

        var pluginMsg: String? = null
        var pluginErr: String? = null
        try {
            pluginMsg = pluginManager.syncPlugins()
        } catch (e: Exception) {
            pluginErr = "插件同步失败 (${e.message ?: "network error"})"
        }

        if (ytdlpMsg == null && pluginMsg == null) {
            throw IOException(listOfNotNull(ytdlpErr, pluginErr).joinToString("；"))
        }
        listOfNotNull(ytdlpMsg ?: ytdlpErr, pluginMsg ?: pluginErr).joinToString("；")
    }

    fun getTempCacheSizeBytes(): Long {
        if (!cacheRoot.exists()) return 0L
        return cacheRoot.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    fun clearTempCache(): Long {
        val before = getTempCacheSizeBytes()
        if (cacheRoot.exists()) {
            cacheRoot.deleteRecursively()
        }
        return before
    }

    fun cancelActiveTask(taskId: String) {
        runCatching { YoutubeDL.getInstance().destroyProcessById(taskId) }
        runCatching { YoutubeDL.getInstance().destroyProcessById("${taskId}_probe") }
        FfmpegRunner.cancelProcess(taskId)
        VideoCompressor.cancelTask(taskId)
    }

    suspend fun executeDownloadTask(
        taskId: String,
        spec: TaskSpec.DownloadUrl,
        settings: AppSettings,
        onProgress: (Float, String, String) -> Unit,
        onLog: (String, String) -> Unit,
    ): List<SavedMediaResult> = withContext(Dispatchers.IO) {
        ensureInitialized(onLog)

        val cleanUrl = UrlExtractor.extractUrl(spec.url)
            ?: throw IllegalArgumentException("未能从输入内容中提取有效链接: ${spec.url}")
        if (cleanUrl != spec.url.trim()) {
            onLog("info", "已从分享文本自动提取链接: $cleanUrl")
        }

        val rules = pluginManager.currentRules()
        val matchedPlatform = rules.matchPlatform(cleanUrl)
        val platformLabel = matchedPlatform?.name ?: UrlExtractor.detectPlatform(cleanUrl).displayLabel
        val isTwitter = matchedPlatform?.id == "twitter" ||
            UrlExtractor.detectPlatform(cleanUrl) == MediaPlatform.TWITTER_X
        val cookiesPath = File(context.filesDir, SettingsRepository.COOKIES_RELATIVE_PATH)
            .takeIf { it.isFile && it.length() > 0L }
            ?.absolutePath
        val netOpts = resolveNetworkOptions(cleanUrl, settings, cookiesPath, rules)
        val hasPlugins = pluginManager.hasInstalledPlugins()

        onLog(
            "info",
            "识别平台: $platformLabel | ${netOpts.description}${if (hasPlugins) " | 已加载插件" else ""}",
        )

        val workDir = File(cacheRoot, taskId).apply { mkdirs() }
        try {
            if (isTwitter) {
                executeTwitterFlow(taskId, cleanUrl, spec, netOpts, workDir, onProgress, onLog)
            } else {
                executeGenericFlow(taskId, cleanUrl, spec, netOpts, workDir, onProgress, onLog)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: YoutubeDL.CanceledException) {
            throw e
        } catch (e: Exception) {
            val rawMsg = e.message.orEmpty()
            if (settings.enableWebSniffFallback &&
                MediaSniffMatcher.shouldTriggerSniffFallback(rawMsg)
            ) {
                onLog("info", "yt-dlp 无法直接解析该页面，正在切换系统 WebView 媒体嗅探兜底...")
                onProgress(8f, "媒体嗅探", "正在静默检测页面视频流")
                val captured = WebViewMediaSniffer.sniffSilent(
                    context = context,
                    pageUrl = cleanUrl,
                    onLog = onLog,
                )
                if (captured != null) {
                    return@withContext executeSniffedStreamFlow(
                        taskId = taskId,
                        originalUrl = cleanUrl,
                        fallbackTitle = spec.title,
                        stream = captured,
                        quality = spec.quality,
                        netOpts = netOpts,
                        workDir = workDir,
                        onProgress = onProgress,
                        onLog = onLog,
                    )
                }
                val fallbackMsg = "静默嗅探超时未捕获到媒体流，可点击「打开页面手动触发播放」继续"
                onLog("warn", fallbackMsg)
                throw ManualSniffRequiredException(
                    originalSpec = spec.copy(url = cleanUrl),
                    message = fallbackMsg,
                )
            }
            val hint = rules.matchErrorHint(rawMsg, isBilibili = rules.isBilibili(cleanUrl))
            if (hint != null) {
                onLog("err", "[yt-dlp 原始错误] $rawMsg")
                throw IOException(hint, e)
            }
            throw e
        } finally {
            workDir.deleteRecursively()
        }
    }

    suspend fun executeSniffedStreamTask(
        taskId: String,
        spec: TaskSpec.DownloadSniffedStream,
        settings: AppSettings,
        onProgress: (Float, String, String) -> Unit,
        onLog: (String, String) -> Unit,
    ): List<SavedMediaResult> = withContext(Dispatchers.IO) {
        ensureInitialized(onLog)
        val rules = pluginManager.currentRules()
        val cookiesPath = File(context.filesDir, SettingsRepository.COOKIES_RELATIVE_PATH)
            .takeIf { it.isFile && it.length() > 0L }
            ?.absolutePath
        val netOpts = resolveNetworkOptions(spec.originalUrl, settings, cookiesPath, rules)
        val workDir = File(cacheRoot, taskId).apply { mkdirs() }
        try {
            executeSniffedStreamFlow(
                taskId = taskId,
                originalUrl = spec.originalUrl,
                fallbackTitle = spec.title,
                stream = spec.stream,
                quality = spec.quality,
                netOpts = netOpts,
                workDir = workDir,
                onProgress = onProgress,
                onLog = onLog,
            )
        } finally {
            workDir.deleteRecursively()
        }
    }

    private fun executeSniffedStreamFlow(
        taskId: String,
        originalUrl: String,
        fallbackTitle: String,
        stream: SniffedStream,
        quality: DownloadQuality,
        netOpts: EffectiveNetworkOptions,
        workDir: File,
        onProgress: (Float, String, String) -> Unit,
        onLog: (String, String) -> Unit,
    ): List<SavedMediaResult> {
        onLog("info", "已通过媒体嗅探捕获直链（${stream.priority.label}）")
        if (!stream.referer.isNullOrBlank()) {
            onLog("info", "已透传 Referer / User-Agent${if (!stream.cookie.isNullOrBlank()) " / Cookie" else ""}")
        }
        onProgress(12f, "嗅探直链下载", "正在交由 yt-dlp 与 FFmpeg 下载合并")

        workDir.listFiles()?.forEach { it.deleteRecursively() }
        workDir.mkdirs()

        val baseName = sanitizeFileStem(
            stream.pageTitle?.takeIf { it.isNotBlank() } ?: fallbackTitle,
        )
        val req = YoutubeDLRequest(stream.streamUrl).apply {
            addOption("--newline")
            addOption("--no-mtime")
            addOption("--no-playlist")
            addOption("--encoding", "utf-8")
            if (netOpts.proxyOption != null) {
                addOption("--proxy", netOpts.proxyOption)
            }
            if (stream.cookie.isNullOrBlank() && netOpts.cookiesPath != null) {
                addOption("--cookies", netOpts.cookiesPath)
            }
            if (!stream.referer.isNullOrBlank()) {
                addOption("--add-header", "Referer:${stream.referer}")
            }
            if (!stream.userAgent.isNullOrBlank()) {
                addOption("--add-header", "User-Agent:${stream.userAgent}")
            }
            if (!stream.origin.isNullOrBlank()) {
                addOption("--add-header", "Origin:${stream.origin}")
            }
            if (!stream.cookie.isNullOrBlank()) {
                addOption("--add-header", "Cookie:${stream.cookie}")
            }
            if (pluginManager.hasInstalledPlugins()) {
                addOption("--plugin-dirs", pluginManager.pluginsDir.absolutePath)
            }

            when (quality) {
                DownloadQuality.BEST -> {
                    addOption("-f", "bv*+ba/b")
                    addOption("--merge-output-format", "mp4")
                }

                DownloadQuality.P1080 -> {
                    addOption("-f", "bv*[height<=1080]+ba/b[height<=1080]/bv*+ba/b")
                    addOption("--merge-output-format", "mp4")
                }

                DownloadQuality.P720 -> {
                    addOption("-f", "bv*[height<=720]+ba/b[height<=720]/bv*+ba/b")
                    addOption("--merge-output-format", "mp4")
                }

                DownloadQuality.AUDIO_MP3 -> {
                    addOption("-f", "ba/b")
                    addOption("-x")
                    addOption("--audio-format", "mp3")
                    addOption("--audio-quality", "0")
                }

                DownloadQuality.AUDIO_M4A -> {
                    addOption("-f", "ba/b")
                    addOption("-x")
                    addOption("--audio-format", "m4a")
                    addOption("--audio-quality", "0")
                }
            }

            addOption("-o", File(workDir, "$baseName.%(ext)s").absolutePath)
        }

        try {
            YoutubeDL.getInstance().execute(req, taskId) { progress, eta, line ->
                if (progress >= 0f) {
                    val mapped = 12f + (progress * 0.80f).coerceIn(0f, 80f)
                    val msg = if (eta > 0) "剩余 ${eta}s" else "下载合并中"
                    onProgress(mapped, "下载中", msg)
                }
                if (line.isNotBlank() && !line.startsWith("[download]")) {
                    onLog("info", line)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: YoutubeDL.CanceledException) {
            throw e
        } catch (e: Exception) {
            val rules = pluginManager.currentRules()
            val rawMsg = e.message.orEmpty()
            val hint = rules.matchErrorHint(rawMsg, isBilibili = rules.isBilibili(originalUrl))
            if (hint != null) {
                onLog("err", "[yt-dlp 原始错误] $rawMsg")
                throw IOException(hint, e)
            }
            throw e
        }

        val files = workDir.listFiles()
            ?.filter { it.isFile && !isTempFragment(it) }
            ?.sortedBy { it.name }
            .orEmpty()
        if (files.isEmpty()) {
            throw IOException("嗅探直链下载结束，但未找到生成的媒体文件")
        }

        onProgress(95f, "写入相册", "正在保存到系统媒体库")
        val savedList = mutableListOf<SavedMediaResult>()
        for (file in files) {
            val saved = MediaStoreSaver.saveToGallery(context, file, file.name)
            onLog("info", "已存入媒体库: ${saved.displayName} (${MediaStoreSaver.formatBytes(saved.sizeBytes)})")
            savedList.add(saved)
        }
        return savedList
    }

    private fun sanitizeFileStem(raw: String): String {
        val cleaned = raw
            .replace(Regex("[\\\\/:*?\"<>|\\r\\n\\t]+"), "_")
            .trim(' ', '.', '_')
            .take(64)
        return cleaned.ifBlank { "sniffed_media_${System.currentTimeMillis() / 1000}" }
    }

    private fun executeTwitterFlow(
        taskId: String,
        url: String,
        spec: TaskSpec.DownloadUrl,
        netOpts: EffectiveNetworkOptions,
        workDir: File,
        onProgress: (Float, String, String) -> Unit,
        onLog: (String, String) -> Unit,
    ): List<SavedMediaResult> {
        onProgress(5f, "探测媒体", "正在获取 X / Twitter 元数据")
        val probeReq = YoutubeDLRequest(url).apply {
            addOption("-J")
            addOption("--no-download")
            addOption("--encoding", "utf-8")
            applyNetworkOptions(this, netOpts)
        }
        val probeResp = YoutubeDL.getInstance().execute(probeReq, "${taskId}_probe") { _, _, _ -> }
        val entries = TwitterDetector.parseMetadataJson(probeResp.out)
        onLog("info", "共探测到 ${entries.size} 个媒体条目")

        val results = mutableListOf<SavedMediaResult>()
        val total = entries.size

        for ((idx, entry) in entries.withIndex()) {
            val action = TwitterDetector.decideAction(entry.kind, spec.twitterMode)
            onLog(
                "info",
                "条目 #${entry.index} 识别为 ${entry.kind.label}（${entry.reason}），将${action.label}",
            )

            val slotStart = 8f + (idx.toFloat() / total.toFloat()) * 88f
            val slotSpan = 88f / total.toFloat()
            val entryDir = File(workDir, "entry_${entry.index}").apply { mkdirs() }

            val dlReq = YoutubeDLRequest(url).apply {
                addOption("--newline")
                addOption("--no-mtime")
                addOption("--encoding", "utf-8")
                applyNetworkOptions(this, netOpts)
                if (total > 1) addOption("--playlist-items", entry.index.toString())
                addOption("-f", "bv*[ext=mp4]+ba[ext=m4a]/b[ext=mp4]/bv*+ba/b")
                addOption("--merge-output-format", "mp4")
                addOption("-o", File(entryDir, "media.%(ext)s").absolutePath)
            }

            YoutubeDL.getInstance().execute(dlReq, taskId) { progress, eta, line ->
                if (progress >= 0f) {
                    val weight = if (action == TwitterAction.CONVERT_TO_GIF) 0.45f else 0.90f
                    val msg = if (eta > 0) "下载条目 #${entry.index}/$total · 剩余 ${eta}s" else "下载条目 #${entry.index}/$total"
                    onProgress(slotStart + (progress / 100f) * slotSpan * weight, "下载中", msg)
                }
                if (line.isNotBlank() && !line.startsWith("[download]")) {
                    onLog("info", line)
                }
            }

            val downloaded = entryDir.listFiles()?.firstOrNull { it.isFile && !isTempFragment(it) }
                ?: throw IOException("条目 #${entry.index} 下载完成但未找到输出文件")

            val stem = if (total > 1) "${entry.id}_${entry.index}" else entry.id
            val saved = if (action == TwitterAction.CONVERT_TO_GIF) {
                val outGif = File(entryDir, "$stem.gif")
                FfmpegGifConverter.convertToGif(
                    context = context,
                    taskId = taskId,
                    inputFile = downloaded,
                    outputGifFile = outGif,
                    tempDir = entryDir,
                    fps = spec.gifFps,
                    maxWidth = spec.gifMaxWidth,
                    durationHintSecs = entry.durationSecs,
                    onProgress = { gifPct, stage ->
                        onProgress(
                            slotStart + slotSpan * (0.45f + (gifPct / 100f) * 0.50f),
                            stage,
                            "条目 #${entry.index}/$total 调色板转 GIF",
                        )
                    },
                    onLog = onLog,
                )
                MediaStoreSaver.saveToGallery(context, outGif, "$stem.gif")
            } else {
                val outName = "$stem.${downloaded.extension.ifEmpty { "mp4" }}"
                MediaStoreSaver.saveToGallery(context, downloaded, outName)
            }

            onLog("info", "已存入相册: ${saved.displayName} (${MediaStoreSaver.formatBytes(saved.sizeBytes)})")
            results.add(saved)
        }

        return results
    }

    private fun executeGenericFlow(
        taskId: String,
        url: String,
        spec: TaskSpec.DownloadUrl,
        netOpts: EffectiveNetworkOptions,
        workDir: File,
        onProgress: (Float, String, String) -> Unit,
        onLog: (String, String) -> Unit,
    ): List<SavedMediaResult> {
        onProgress(3f, "准备下载", "正在解析视频信息")
        val req = YoutubeDLRequest(url).apply {
            addOption("--newline")
            addOption("--no-mtime")
            addOption("--no-playlist")
            addOption("--encoding", "utf-8")
            applyNetworkOptions(this, netOpts)

            when (spec.quality) {
                DownloadQuality.BEST -> {
                    addOption("-f", "bv*+ba/b")
                    addOption("--merge-output-format", "mp4")
                }

                DownloadQuality.P1080 -> {
                    addOption("-f", "bv*[height<=1080]+ba/b[height<=1080]/bv*+ba/b")
                    addOption("--merge-output-format", "mp4")
                }

                DownloadQuality.P720 -> {
                    addOption("-f", "bv*[height<=720]+ba/b[height<=720]/bv*+ba/b")
                    addOption("--merge-output-format", "mp4")
                }

                DownloadQuality.AUDIO_MP3 -> {
                    addOption("-f", "ba/b")
                    addOption("-x")
                    addOption("--audio-format", "mp3")
                    addOption("--audio-quality", "0")
                }

                DownloadQuality.AUDIO_M4A -> {
                    addOption("-f", "ba/b")
                    addOption("-x")
                    addOption("--audio-format", "m4a")
                    addOption("--audio-quality", "0")
                }
            }

            if (spec.downloadSubtitles && !spec.quality.isAudioOnly) {
                addOption("--write-subs")
                addOption("--write-auto-subs")
                addOption("--sub-langs", "all,-danmaku")
                addOption("--convert-subs", "srt")
                addOption("--embed-subs")
            }

            addOption("-o", File(workDir, "%(title).80B [%(id)s].%(ext)s").absolutePath)
        }

        YoutubeDL.getInstance().execute(req, taskId) { progress, eta, line ->
            if (progress >= 0f) {
                val msg = if (eta > 0) "剩余 ${eta}s" else "下载中"
                onProgress((progress * 0.92f).coerceIn(0f, 92f), "下载中", msg)
            }
            if (line.isNotBlank() && !line.startsWith("[download]")) {
                onLog("info", line)
            }
        }

        val files = workDir.listFiles()
            ?.filter { it.isFile && !isTempFragment(it) }
            ?.sortedBy { it.name }
            .orEmpty()
        if (files.isEmpty()) {
            throw IOException("yt-dlp 执行结束，但未找到生成的媒体文件")
        }

        onProgress(95f, "写入相册", "正在保存到系统媒体库")
        val savedList = mutableListOf<SavedMediaResult>()
        for (file in files) {
            val saved = MediaStoreSaver.saveToGallery(context, file, file.name)
            onLog("info", "已存入媒体库: ${saved.displayName} (${MediaStoreSaver.formatBytes(saved.sizeBytes)})")
            savedList.add(saved)
        }
        return savedList
    }

    suspend fun executeLocalGifTask(
        taskId: String,
        spec: TaskSpec.LocalVideoToGif,
        onProgress: (Float, String, String) -> Unit,
        onLog: (String, String) -> Unit,
    ): List<SavedMediaResult> = withContext(Dispatchers.IO) {
        ensureInitialized(onLog)

        val workDir = File(cacheRoot, taskId).apply { mkdirs() }
        try {
            onProgress(4f, "读取文件", "正在拷贝本地视频至缓存区")
            val sourceUri = Uri.parse(spec.videoUri)
            val displayName = queryDisplayName(sourceUri) ?: "local_video.mp4"
            val ext = displayName.substringAfterLast('.', "mp4").lowercase()
            val stem = displayName.substringBeforeLast('.').ifBlank { "local_video" }
            val inputFile = File(workDir, "input.$ext")

            context.contentResolver.openInputStream(sourceUri)?.use { input ->
                FileOutputStream(inputFile).use { output ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                }
            } ?: throw IOException("无法读取所选视频: $sourceUri")

            onLog("info", "已读取: $displayName (${MediaStoreSaver.formatBytes(inputFile.length())})")
            val outGif = File(workDir, "$stem.gif")
            FfmpegGifConverter.convertToGif(
                context = context,
                taskId = taskId,
                inputFile = inputFile,
                outputGifFile = outGif,
                tempDir = workDir,
                fps = spec.gifFps,
                maxWidth = spec.gifMaxWidth,
                durationHintSecs = null,
                onProgress = { pct, stage ->
                    onProgress(pct, stage, "两遍调色板 GIF 转换")
                },
                onLog = onLog,
            )

            onProgress(97f, "写入相册", "正在保存 GIF 到 Pictures/HangarZero")
            val saved = MediaStoreSaver.saveToGallery(context, outGif, "$stem.gif")
            onLog("info", "已存入相册: ${saved.displayName} (${MediaStoreSaver.formatBytes(saved.sizeBytes)})")
            listOf(saved)
        } finally {
            workDir.deleteRecursively()
        }
    }

    suspend fun executeTextConvertTask(
        taskId: String,
        spec: TaskSpec.BatchTextConvert,
        onProgress: (Float, String, String) -> Unit,
        onLog: (String, String) -> Unit,
    ): List<SavedMediaResult> = withContext(Dispatchers.IO) {
        if (spec.files.isEmpty()) {
            throw IllegalArgumentException("未选择任何待转码文件")
        }
        val workDir = File(cacheRoot, taskId).apply { mkdirs() }
        val outputTreeUri = spec.outputTreeUri?.takeIf { it.isNotBlank() }?.let(Uri::parse)
        val outputs = mutableListOf<SavedMediaResult>()
        val total = spec.files.size

        try {
            for ((idx, item) in spec.files.withIndex()) {
                val pct = ((idx.toFloat() / total.toFloat()) * 95f).coerceIn(0f, 95f)
                onProgress(pct, "文本转码", "${idx + 1}/$total · ${item.displayName}")

                val srcUri = Uri.parse(item.uri)
                val rawBytes = context.contentResolver.openInputStream(srcUri)?.use { it.readBytes() }
                    ?: throw IOException("无法读取文件: ${item.displayName}")
                val converted = TextEncodingDetector.convertBytes(
                    input = rawBytes,
                    source = item.sourceEncoding,
                    target = spec.targetEncoding,
                    lineEnding = spec.lineEnding,
                )

                val tmpOut = File(workDir, "txt_${idx}_${System.nanoTime()}.tmp")
                try {
                    FileOutputStream(tmpOut).use { it.write(converted) }
                    val mime = MediaStoreSaver.guessMimeType(item.displayName)
                    val saved = if (outputTreeUri != null) {
                        MediaStoreSaver.saveFileToSafTree(
                            context = context,
                            treeUri = outputTreeUri,
                            sourceFile = tmpOut,
                            displayName = item.displayName,
                            mimeType = mime,
                        )
                    } else {
                        MediaStoreSaver.saveTextToDownloads(
                            context = context,
                            sourceFile = tmpOut,
                            desiredName = item.displayName,
                        )
                    }
                    onLog(
                        "info",
                        "${item.displayName}: ${item.sourceEncoding.label} → ${spec.targetEncoding.label} (${MediaStoreSaver.formatBytes(saved.sizeBytes)})",
                    )
                    outputs.add(saved)
                } finally {
                    if (tmpOut.exists()) tmpOut.delete()
                }
            }
            outputs
        } finally {
            workDir.deleteRecursively()
        }
    }

    suspend fun executeFormatConvertTask(
        taskId: String,
        spec: TaskSpec.BatchFormatConvert,
        onProgress: (Float, String, String) -> Unit,
        onLog: (String, String) -> Unit,
    ): List<SavedMediaResult> = withContext(Dispatchers.IO) {
        if (spec.mode != FormatConvertMode.IMAGE_CONVERT) {
            ensureInitialized(onLog)
        }
        val workDir = File(cacheRoot, taskId).apply { mkdirs() }
        try {
            FormatConverter.convertBatch(
                context = context,
                taskId = taskId,
                spec = spec,
                workDir = workDir,
                onProgress = onProgress,
                onLog = onLog,
            )
        } finally {
            workDir.deleteRecursively()
        }
    }

    suspend fun executeVideoCompressTask(
        taskId: String,
        spec: TaskSpec.VideoCompress,
        onProgress: (Float, String, String) -> Unit,
        onLog: (String, String) -> Unit,
    ): List<SavedMediaResult> = withContext(Dispatchers.IO) {
        // Ensure bundled ffmpeg is unpacked if software encoding or fallback is needed.
        runCatching { ensureInitialized(onLog) }
        val workDir = File(cacheRoot, taskId).apply { mkdirs() }
        try {
            val saved = VideoCompressor.compressVideo(
                context = context,
                taskId = taskId,
                spec = spec,
                workDir = workDir,
                onProgress = onProgress,
                onLog = onLog,
            )
            listOf(saved)
        } finally {
            workDir.deleteRecursively()
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
    }

    private fun applyNetworkOptions(req: YoutubeDLRequest, opts: EffectiveNetworkOptions) {
        if (opts.proxyOption != null) {
            req.addOption("--proxy", opts.proxyOption)
        }
        if (opts.cookiesPath != null) {
            req.addOption("--cookies", opts.cookiesPath)
        }
        if (opts.sleepRequestsSecs != null) {
            req.addOption("--sleep-requests", opts.sleepRequestsSecs)
        }
        if (pluginManager.hasInstalledPlugins()) {
            req.addOption("--plugin-dirs", pluginManager.pluginsDir.absolutePath)
        }
    }

    private fun isTempFragment(file: File): Boolean {
        val lower = file.name.lowercase()
        return lower.endsWith(".part") || lower.contains(".part-") || lower.endsWith(".ytdl")
    }

    companion object {
        fun resolveNetworkOptions(
            url: String,
            settings: AppSettings,
            cookiesFilePath: String? = null,
            rules: PlatformRules = YtdlpPluginManager.DEFAULT_RULES,
        ): EffectiveNetworkOptions {
            val isDomestic = rules.isDomestic(url)
            val customProxy = settings.activeProxyUrl
            val (proxyOption, proxyDesc) = when {
                isDomestic && settings.bypassProxyForDomestic && customProxy != null ->
                    "" to "国内平台直连（已绕过自定义代理 --proxy \"\"）"

                isDomestic && settings.bypassProxyForDomestic ->
                    null to "国内平台直连"

                else -> customProxy to "代理: ${customProxy ?: "直连"}"
            }

            val activeCookies = cookiesFilePath
                ?.takeIf { settings.cookiesEnabled && it.isNotBlank() }
            val sleepSecs = if (rules.isYouTube(url)) 1 else null

            val descParts = mutableListOf(proxyDesc)
            if (activeCookies != null) descParts.add("Cookies 已启用")
            if (sleepSecs != null) descParts.add("--sleep-requests $sleepSecs")

            return EffectiveNetworkOptions(
                proxyOption = proxyOption,
                cookiesPath = activeCookies,
                sleepRequestsSecs = sleepSecs,
                description = descParts.joinToString(" | "),
            )
        }

        fun friendlyRiskControlMessage(
            rawError: String,
            isBilibili: Boolean = true,
            rules: PlatformRules = YtdlpPluginManager.DEFAULT_RULES,
        ): String? = rules.matchErrorHint(rawError, isBilibili = isBilibili)
    }
}
