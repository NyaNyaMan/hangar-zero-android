package com.hangarzero.android.engine

import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.FrameDropEffect
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.hangarzero.android.core.MediaStoreSaver
import com.hangarzero.android.core.SavedMediaResult
import com.hangarzero.android.service.TaskSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.Serializable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

enum class CompressQualityPreset(
    val key: String,
    val label: String,
    val defaultCrfH264: Int,
    val defaultCrfH265: Int,
    val defaultCrfAv1: Int,
    val bppFactor: Double,
) : Serializable {
    HIGH("high", "高画质", 20, 22, 26, 0.14),
    BALANCED("balanced", "均衡", 24, 26, 30, 0.085),
    COMPACT("compact", "极小体积", 29, 31, 35, 0.045);

    fun crfFor(codec: VideoCodecType): Int = when (codec) {
        VideoCodecType.H264 -> defaultCrfH264
        VideoCodecType.H265 -> defaultCrfH265
        VideoCodecType.AV1 -> defaultCrfAv1
    }
}

enum class ResolutionCap(val key: String, val label: String, val maxShortSide: Int?) : Serializable {
    ORIGINAL("orig", "保持原分辨率", null),
    P1080("1080p", "1080p", 1080),
    P720("720p", "720p", 720),
    P480("480p", "480p", 480);
}

enum class FpsCap(val key: String, val label: String, val maxFps: Float?) : Serializable {
    ORIGINAL("orig", "保持原帧率", null),
    FPS30("30", "30fps", 30f),
    FPS60("60", "60fps", 60f);
}

enum class CompressAudioStrategy(val key: String, val label: String) : Serializable {
    COPY("copy", "无损复制"),
    AAC_128K("aac128", "AAC 128k"),
    MUTE("mute", "静音");
}

data class VideoMetadata(
    val uri: String,
    val displayName: String,
    val width: Int,
    val height: Int,
    val rotationDegrees: Int,
    val displayWidth: Int,
    val displayHeight: Int,
    val durationMs: Long,
    val fps: Float,
    val fileSizeBytes: Long,
) {
    val durationSeconds: Double
        get() = (durationMs / 1000.0).coerceAtLeast(0.0)
}

object VideoCompressor {
    private val activeTransformers = ConcurrentHashMap<String, Transformer>()
    private val activeTempFiles = ConcurrentHashMap<String, File>()
    private val cancelledTasks = ConcurrentHashMap.newKeySet<String>()

    fun cancelTask(taskId: String) {
        cancelledTasks.add(taskId)
        val transformer = activeTransformers.remove(taskId)
        if (transformer != null) {
            val mainHandler = Handler(Looper.getMainLooper())
            mainHandler.post {
                runCatching { transformer.cancel() }
            }
        }
        FfmpegRunner.cancelProcess(taskId)
        activeTempFiles.remove(taskId)?.let { tmp ->
            runCatching { if (tmp.exists()) tmp.delete() }
        }
    }

    /**
     * Scales dimensions so the short side does not exceed [maxShortSide], preserving aspect ratio,
     * keeping both width and height even, and never upscaling.
     */
    fun computeScaledDimensions(srcW: Int, srcH: Int, maxShortSide: Int?): Pair<Int, Int> {
        if (srcW <= 0 || srcH <= 0) return srcW to srcH
        val evenSrcW = (srcW / 2) * 2
        val evenSrcH = (srcH / 2) * 2
        if (maxShortSide == null || maxShortSide <= 0) {
            return maxOf(2, evenSrcW) to maxOf(2, evenSrcH)
        }
        val shortSide = minOf(srcW, srcH)
        if (shortSide <= maxShortSide) {
            return maxOf(2, evenSrcW) to maxOf(2, evenSrcH)
        }
        val scale = maxShortSide.toDouble() / shortSide.toDouble()
        val outW = maxOf(2, ((srcW * scale).roundToInt() / 2) * 2)
        val outH = maxOf(2, ((srcH * scale).roundToInt() / 2) * 2)
        return outW to outH
    }

    fun computeTargetBitrateBps(
        width: Int,
        height: Int,
        fps: Float,
        codec: VideoCodecType,
        preset: CompressQualityPreset,
        customBitrateKbps: Int?,
    ): Int {
        if (customBitrateKbps != null && customBitrateKbps > 0) {
            return customBitrateKbps * 1000
        }
        val safeW = maxOf(320, width)
        val safeH = maxOf(240, height)
        val safeFps = fps.coerceIn(15f, 60f).toDouble()
        val codecEfficiency = when (codec) {
            VideoCodecType.H264 -> 1.0
            VideoCodecType.H265 -> 0.65
            VideoCodecType.AV1 -> 0.48
        }
        val rawBps = safeW.toDouble() * safeH.toDouble() * safeFps * preset.bppFactor * codecEfficiency
        return rawBps.toInt().coerceIn(300_000, 20_000_000)
    }

    fun buildFfmpegCompressArgs(
        ffmpegBinary: String,
        inputPath: String,
        outputPath: String,
        softwareEncoder: String,
        codec: VideoCodecType,
        preset: CompressQualityPreset,
        targetWidth: Int?,
        targetHeight: Int?,
        targetFps: Float?,
        audioStrategy: CompressAudioStrategy,
        customBitrateKbps: Int?,
        customCrf: Int?,
    ): List<String> {
        val args = mutableListOf(
            ffmpegBinary,
            "-y",
            "-v",
            "warning",
            "-progress",
            "pipe:1",
            "-nostats",
            "-i",
            inputPath,
        )

        val vfParts = mutableListOf<String>()
        if (targetWidth != null && targetHeight != null && targetWidth > 0 && targetHeight > 0) {
            vfParts.add("scale=$targetWidth:$targetHeight")
        }
        if (targetFps != null && targetFps > 0f) {
            vfParts.add("fps=${targetFps.roundToInt()}")
        }
        if (vfParts.isNotEmpty()) {
            args.addAll(listOf("-vf", vfParts.joinToString(",")))
        }

        args.addAll(listOf("-c:v", softwareEncoder))
        if (customBitrateKbps != null && customBitrateKbps > 0) {
            args.addAll(listOf("-b:v", "${customBitrateKbps}k"))
        } else {
            val crf = (customCrf ?: preset.crfFor(codec)).coerceIn(10, 51)
            when (softwareEncoder.lowercase()) {
                "libx264", "libx265" -> {
                    args.addAll(listOf("-crf", crf.toString(), "-preset", "medium"))
                }

                "libsvtav1" -> {
                    args.addAll(listOf("-crf", crf.toString(), "-preset", "7"))
                }

                "libaom-av1" -> {
                    args.addAll(listOf("-crf", crf.toString(), "-b:v", "0", "-cpu-used", "6"))
                }

                else -> {
                    val estKbps = when (preset) {
                        CompressQualityPreset.HIGH -> 3500
                        CompressQualityPreset.BALANCED -> 2000
                        CompressQualityPreset.COMPACT -> 1000
                    }
                    args.addAll(listOf("-b:v", "${estKbps}k"))
                }
            }
        }
        args.addAll(listOf("-pix_fmt", "yuv420p"))

        when (audioStrategy) {
            CompressAudioStrategy.COPY -> args.addAll(listOf("-c:a", "copy"))
            CompressAudioStrategy.AAC_128K -> args.addAll(listOf("-c:a", "aac", "-b:a", "128k"))
            CompressAudioStrategy.MUTE -> args.add("-an")
        }

        args.addAll(listOf("-movflags", "+faststart", outputPath))
        return args
    }

    fun probeVideoMetadata(context: Context, uri: Uri): VideoMetadata {
        val displayName = queryDisplayName(context, uri) ?: "video.mp4"
        val sizeBytes = queryFileSize(context, uri)
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            val rawW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull() ?: 0
            val rawH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull() ?: 0
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                ?.toIntOrNull() ?: 0
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            val frameCount = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)
                ?.toDoubleOrNull()
            val fps = if (frameCount != null && durationMs > 0L) {
                (frameCount / (durationMs / 1000.0)).toFloat().coerceIn(1f, 240f)
            } else {
                30f
            }
            val swapped = rotation == 90 || rotation == 270
            val displayW = if (swapped) rawH else rawW
            val displayH = if (swapped) rawW else rawH
            return VideoMetadata(
                uri = uri.toString(),
                displayName = displayName,
                width = rawW,
                height = rawH,
                rotationDegrees = rotation,
                displayWidth = displayW,
                displayHeight = displayH,
                durationMs = durationMs,
                fps = fps,
                fileSizeBytes = sizeBytes,
            )
        } finally {
            runCatching { retriever.release() }
        }
    }

    suspend fun compressVideo(
        context: Context,
        taskId: String,
        spec: TaskSpec.VideoCompress,
        workDir: File,
        onProgress: (Float, String, String) -> Unit,
        onLog: (String, String) -> Unit,
    ): SavedMediaResult = withContext(Dispatchers.IO) {
        cancelledTasks.remove(taskId)
        val srcUri = Uri.parse(spec.videoUri)
        val meta = probeVideoMetadata(context, srcUri)
        val cap = CodecCapabilityProber.probe(context)[spec.codec]
            ?: throw IOException("无法探测 ${spec.codec.label} 编码能力")
        if (!cap.isSupported) {
            throw IOException("当前设备不支持 ${spec.codec.label} 编码")
        }

        val stem = meta.displayName.substringBeforeLast('.').ifBlank { "compressed" }
        val desiredName = "${stem}_${spec.codec.key}.mp4"
        val outFile = File(workDir, "compressed_${System.nanoTime()}.mp4")
        activeTempFiles[taskId] = outFile

        val (targetW, targetH) = computeScaledDimensions(
            meta.displayWidth,
            meta.displayHeight,
            spec.resolutionCap.maxShortSide,
        )
        val shouldScale = spec.resolutionCap.maxShortSide != null &&
            minOf(meta.displayWidth, meta.displayHeight) > spec.resolutionCap.maxShortSide
        val targetFps = spec.fpsCap.maxFps?.takeIf { meta.fps > it + 1f }
        val targetBitrate = computeTargetBitrateBps(
            width = if (shouldScale) targetW else meta.displayWidth,
            height = if (shouldScale) targetH else meta.displayHeight,
            fps = targetFps ?: meta.fps,
            codec = spec.codec,
            preset = spec.qualityPreset,
            customBitrateKbps = spec.customBitrateKbps,
        )

        onLog(
            "info",
            "源视频: ${meta.displayWidth}×${meta.displayHeight} · ${String.format("%.1f", meta.durationSeconds)}s · ${MediaStoreSaver.formatBytes(meta.fileSizeBytes)}",
        )
        onLog(
            "info",
            "编码策略: ${spec.codec.label} (${cap.backend.badgeLabel}) · 目标码率 ${targetBitrate / 1000} kbps" +
                if (spec.customCrf != null) " · CRF ${spec.customCrf}" else "",
        )

        try {
            if (cap.backend == CodecBackend.HARDWARE) {
                try {
                    runHardwareTransformer(
                        context = context,
                        taskId = taskId,
                        inputUri = srcUri,
                        outputFile = outFile,
                        codec = spec.codec,
                        targetBitrateBps = targetBitrate,
                        targetHeight = if (shouldScale) targetH else null,
                        targetFps = targetFps,
                        audioStrategy = spec.audioStrategy,
                        onProgress = onProgress,
                        onLog = onLog,
                    )
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    if (cancelledTasks.contains(taskId)) {
                        throw CancellationException("Video compression cancelled")
                    }
                    val swEnc = cap.ffmpegSoftwareEncoder
                    if (swEnc != null) {
                        onLog("warn", "硬件编码失败（${e.message}），正在回退至软编 $swEnc...")
                        if (outFile.exists()) outFile.delete()
                        runSoftwareFfmpeg(
                            context = context,
                            taskId = taskId,
                            inputUri = srcUri,
                            meta = meta,
                            outputFile = outFile,
                            workDir = workDir,
                            softwareEncoder = swEnc,
                            spec = spec,
                            targetW = if (shouldScale) targetW else null,
                            targetH = if (shouldScale) targetH else null,
                            targetFps = targetFps,
                            onProgress = onProgress,
                            onLog = onLog,
                        )
                    } else {
                        throw e
                    }
                }
            } else {
                val swEnc = cap.ffmpegSoftwareEncoder
                    ?: throw IOException("未找到可用的 ${spec.codec.label} 软件编码器")
                onLog("warn", "当前使用软件编码（$swEnc），速度较慢，请耐心等待")
                runSoftwareFfmpeg(
                    context = context,
                    taskId = taskId,
                    inputUri = srcUri,
                    meta = meta,
                    outputFile = outFile,
                    workDir = workDir,
                    softwareEncoder = swEnc,
                    spec = spec,
                    targetW = if (shouldScale) targetW else null,
                    targetH = if (shouldScale) targetH else null,
                    targetFps = targetFps,
                    onProgress = onProgress,
                    onLog = onLog,
                )
            }

            if (cancelledTasks.contains(taskId)) {
                throw CancellationException("Video compression cancelled")
            }
            if (!outFile.isFile || outFile.length() == 0L) {
                throw IOException("压制结束但未生成有效视频文件")
            }

            onProgress(97f, "写入相册", "正在保存至 Movies/HangarZero")
            val saved = MediaStoreSaver.saveToGallery(
                context = context,
                sourceFile = outFile,
                desiredName = desiredName,
                originalSizeBytes = meta.fileSizeBytes,
            )
            onLog(
                "info",
                "压制完成: ${MediaStoreSaver.formatCompressionSummary(meta.fileSizeBytes, saved.sizeBytes)}",
            )
            saved
        } finally {
            activeTransformers.remove(taskId)
            activeTempFiles.remove(taskId)
            cancelledTasks.remove(taskId)
            if (outFile.exists()) outFile.delete()
        }
    }

    @OptIn(UnstableApi::class)
    private suspend fun runHardwareTransformer(
        context: Context,
        taskId: String,
        inputUri: Uri,
        outputFile: File,
        codec: VideoCodecType,
        targetBitrateBps: Int,
        targetHeight: Int?,
        targetFps: Float?,
        audioStrategy: CompressAudioStrategy,
        onProgress: (Float, String, String) -> Unit,
        onLog: (String, String) -> Unit,
    ) {
        val done = CompletableDeferred<Unit>()
        val finished = AtomicBoolean(false)
        val transformerRef = arrayOfNulls<Transformer>(1)

        withContext(Dispatchers.Main.immediate) {
            if (cancelledTasks.contains(taskId)) {
                done.cancel()
                return@withContext
            }

            val videoEncoderSettings = VideoEncoderSettings.Builder()
                .setBitrate(targetBitrateBps)
                .setBitrateMode(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
                .build()

            val encoderFactory = DefaultEncoderFactory.Builder(context)
                .setRequestedVideoEncoderSettings(videoEncoderSettings)
                .setEnableFallback(true)
                .build()

            val videoEffects = mutableListOf<Effect>()
            if (targetHeight != null && targetHeight > 0) {
                videoEffects.add(Presentation.createForHeight(targetHeight))
            }
            if (targetFps != null && targetFps > 0f) {
                videoEffects.add(FrameDropEffect.createDefaultFrameDropEffect(targetFps))
            }

            val editedItemBuilder = EditedMediaItem.Builder(MediaItem.fromUri(inputUri))
            if (videoEffects.isNotEmpty()) {
                editedItemBuilder.setEffects(Effects(emptyList(), videoEffects))
            }
            if (audioStrategy == CompressAudioStrategy.MUTE) {
                editedItemBuilder.setRemoveAudio(true)
            }
            val composition = Composition.Builder(
                EditedMediaItemSequence(editedItemBuilder.build()),
            ).build()

            val transformerBuilder = Transformer.Builder(context)
                .setVideoMimeType(codec.mimeType)
                .setEncoderFactory(encoderFactory)

            if (audioStrategy == CompressAudioStrategy.AAC_128K) {
                transformerBuilder.setAudioMimeType("audio/mp4a-latm")
            }

            val transformer = transformerBuilder.build()
            transformer.addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    if (finished.compareAndSet(false, true)) {
                        done.complete(Unit)
                    }
                }

                override fun onError(
                    composition: Composition,
                    exportResult: ExportResult,
                    exportException: ExportException,
                ) {
                    if (finished.compareAndSet(false, true)) {
                        done.completeExceptionally(
                            IOException("硬件编码失败: ${exportException.message ?: exportException.errorCodeName}", exportException),
                        )
                    }
                }
            })

            transformerRef[0] = transformer
            activeTransformers[taskId] = transformer
            onLog("info", "启动 Media3 Transformer 硬件编码 (${codec.mimeType})")
            transformer.start(composition, outputFile.absolutePath)
        }

        coroutineScope {
            val pollJob = launch(Dispatchers.Main.immediate) {
                val holder = ProgressHolder()
                while (!finished.get() && !done.isCompleted) {
                    val tr = transformerRef[0] ?: break
                    val state = tr.getProgress(holder)
                    if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                        val pct = holder.progress.toFloat().coerceIn(0f, 95f)
                        onProgress(pct, "硬件压制", "${codec.label} · ${pct.toInt()}%")
                    }
                    delay(400L)
                }
            }

            try {
                done.await()
            } catch (ce: CancellationException) {
                withContext(NonCancellable + Dispatchers.Main) {
                    runCatching { transformerRef[0]?.cancel() }
                }
                throw ce
            } finally {
                pollJob.cancel()
                activeTransformers.remove(taskId)
            }
        }
    }

    private fun runSoftwareFfmpeg(
        context: Context,
        taskId: String,
        inputUri: Uri,
        meta: VideoMetadata,
        outputFile: File,
        workDir: File,
        softwareEncoder: String,
        spec: TaskSpec.VideoCompress,
        targetW: Int?,
        targetH: Int?,
        targetFps: Float?,
        onProgress: (Float, String, String) -> Unit,
        onLog: (String, String) -> Unit,
    ) {
        val ext = meta.displayName.substringAfterLast('.', "mp4").lowercase()
        val inputFile = File(workDir, "src_${System.nanoTime()}.$ext")
        try {
            onProgress(3f, "准备文件", "正在拷贝源视频至缓存区")
            context.contentResolver.openInputStream(inputUri)?.use { input ->
                FileOutputStream(inputFile).use { out ->
                    input.copyTo(out, bufferSize = 64 * 1024)
                }
            } ?: throw IOException("无法读取源视频: ${meta.displayName}")

            val ffmpeg = FfmpegRunner.resolveFfmpegBinary(context)
            val duration = meta.durationSeconds.takeIf { it > 0.05 }
                ?: FfmpegRunner.probeDurationSeconds(context, inputFile)
            val args = buildFfmpegCompressArgs(
                ffmpegBinary = ffmpeg.absolutePath,
                inputPath = inputFile.absolutePath,
                outputPath = outputFile.absolutePath,
                softwareEncoder = softwareEncoder,
                codec = spec.codec,
                preset = spec.qualityPreset,
                targetWidth = targetW,
                targetHeight = targetH,
                targetFps = targetFps,
                audioStrategy = spec.audioStrategy,
                customBitrateKbps = spec.customBitrateKbps,
                customCrf = spec.customCrf,
            )

            onLog("info", "FFmpeg 软编启动 ($softwareEncoder)")
            FfmpegRunner.runProcess(
                context = context,
                taskId = taskId,
                args = args,
                onStdoutLine = { line ->
                    val sec = FfmpegRunner.parseProgressUs(line)
                    if (sec != null && duration != null && duration > 0.05) {
                        val ratio = (sec / duration).coerceIn(0.0, 1.0).toFloat()
                        val pct = 5f + ratio * 90f
                        onProgress(pct, "软编压制", "${spec.codec.label} · ${pct.toInt()}%")
                    }
                },
                onLog = onLog,
            )
        } finally {
            if (inputFile.exists()) inputFile.delete()
        }
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0)?.takeIf(String::isNotBlank) else null
            }
        }.getOrNull()
    }

    private fun queryFileSize(context: Context, uri: Uri): Long {
        return runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.SIZE),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getLong(0) else 0L
            } ?: 0L
        }.getOrDefault(0L)
    }
}
