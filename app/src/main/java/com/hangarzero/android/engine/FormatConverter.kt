package com.hangarzero.android.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import com.hangarzero.android.core.MediaStoreSaver
import com.hangarzero.android.core.SavedMediaResult
import com.hangarzero.android.service.TaskSpec
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.Serializable

enum class FormatConvertMode(val key: String, val label: String) : Serializable {
    VIDEO_REMUX("video_remux", "音视频转封装"),
    AUDIO_EXTRACT("audio_extract", "提取纯音频"),
    IMAGE_CONVERT("image_convert", "图片转换");

    companion object {
        fun fromKey(key: String?): FormatConvertMode =
            entries.firstOrNull { it.key == key } ?: VIDEO_REMUX
    }
}

enum class VideoContainerFormat(val ext: String, val label: String) : Serializable {
    MP4("mp4", "MP4"),
    MKV("mkv", "MKV"),
    MOV("mov", "MOV"),
    WEBM("webm", "WebM"),
    TS("ts", "TS"),
    FLV("flv", "FLV");
}

enum class AudioExtractFormat(val ext: String, val label: String) : Serializable {
    M4A("m4a", "M4A"),
    MP3("mp3", "MP3"),
    FLAC("flac", "FLAC"),
    WAV("wav", "WAV");
}

enum class ImageOutputFormat(val ext: String, val label: String) : Serializable {
    JPG("jpg", "JPG"),
    PNG("png", "PNG"),
    WEBP("webp", "WebP");
}

enum class RemuxAudioMode(val key: String, val label: String) : Serializable {
    COPY_ONLY("copy", "无损复制 (-c copy)"),
    VIDEO_COPY_AUDIO_AAC("copy_v_aac", "视频复制 + 音频转 AAC");
}

class FormatFallbackException(
    val retrySpec: TaskSpec.BatchFormatConvert,
    val actionLabel: String,
    message: String,
) : IOException(message)

object FormatConverter {
    fun buildVideoRemuxArgs(
        ffmpegBinary: String,
        inputPath: String,
        outputPath: String,
        target: VideoContainerFormat,
        audioMode: RemuxAudioMode,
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
        when (audioMode) {
            RemuxAudioMode.COPY_ONLY -> {
                args.add("-c")
                args.add("copy")
            }

            RemuxAudioMode.VIDEO_COPY_AUDIO_AAC -> {
                args.add("-c:v")
                args.add("copy")
                args.add("-c:a")
                args.add("aac")
                args.add("-b:a")
                args.add("192k")
            }
        }
        if (target == VideoContainerFormat.MP4 || target == VideoContainerFormat.MOV) {
            args.add("-movflags")
            args.add("+faststart")
        }
        args.add(outputPath)
        return args
    }

    fun buildAudioExtractArgs(
        ffmpegBinary: String,
        inputPath: String,
        outputPath: String,
        target: AudioExtractFormat,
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
            "-vn",
        )
        when (target) {
            AudioExtractFormat.M4A -> {
                args.addAll(listOf("-c:a", "aac", "-b:a", "192k"))
            }

            AudioExtractFormat.MP3 -> {
                args.addAll(listOf("-c:a", "libmp3lame", "-q:a", "2"))
            }

            AudioExtractFormat.FLAC -> {
                args.addAll(listOf("-c:a", "flac"))
            }

            AudioExtractFormat.WAV -> {
                args.addAll(listOf("-c:a", "pcm_s16le"))
            }
        }
        args.add(outputPath)
        return args
    }

    fun buildAnimatedImageArgs(
        ffmpegBinary: String,
        inputPath: String,
        outputPath: String,
        target: ImageOutputFormat,
        quality: Int,
    ): List<String> {
        val safeQ = quality.coerceIn(1, 100)
        val args = mutableListOf(
            ffmpegBinary,
            "-y",
            "-v",
            "warning",
            "-i",
            inputPath,
        )
        when (target) {
            ImageOutputFormat.JPG -> {
                // Convert first frame cleanly when targeting static JPEG.
                val qScale = ((100 - safeQ) * 29 / 100 + 2).coerceIn(2, 31)
                args.addAll(listOf("-frames:v", "1", "-q:v", qScale.toString()))
            }

            ImageOutputFormat.PNG -> {
                args.addAll(listOf("-frames:v", "1"))
            }

            ImageOutputFormat.WEBP -> {
                args.addAll(listOf("-c:v", "libwebp", "-lossless", "0", "-q:v", safeQ.toString(), "-loop", "0"))
            }
        }
        args.add(outputPath)
        return args
    }

    /**
     * Detects whether raw image bytes represent a multi-frame animated GIF or animated WebP.
     */
    fun isAnimatedImage(bytes: ByteArray, fileName: String): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        // Check GIF header + frame count (image descriptor byte 0x2C outside header/extension blocks).
        if (bytes.size >= 6 &&
            bytes[0] == 'G'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte()
        ) {
            return countGifFrames(bytes) > 1
        }
        // Check WebP RIFF/WEBP container for VP8X animation flag (bit 1) or ANIM chunk.
        if (bytes.size >= 16 &&
            bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() &&
            bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte()
        ) {
            return hasWebpAnimationChunk(bytes)
        }
        return ext == "gif" && bytes.isEmpty()
    }

    fun isContainerCodecMismatchError(stderrText: String): Boolean {
        val lower = stderrText.lowercase()
        return lower.contains("could not find tag for codec") ||
            lower.contains("codec not currently supported in container") ||
            lower.contains("only vp8 or vp9") ||
            lower.contains("opus in mp4") ||
            lower.contains("vorbis") && lower.contains("mp4") ||
            lower.contains("incompatible") ||
            lower.contains("invalid codec") ||
            lower.contains("unable to find a suitable output format") ||
            lower.contains("tag ") && lower.contains("not supported") ||
            lower.contains("av1") && lower.contains("flv")
    }

    fun convertBatch(
        context: Context,
        taskId: String,
        spec: TaskSpec.BatchFormatConvert,
        workDir: File,
        onProgress: (Float, String, String) -> Unit,
        onLog: (String, String) -> Unit,
    ): List<SavedMediaResult> {
        val uris = spec.fileUris
        if (uris.isEmpty()) {
            throw IllegalArgumentException("未选择任何待转换文件")
        }

        val outputs = mutableListOf<SavedMediaResult>()
        val total = uris.size

        for ((idx, uriStr) in uris.withIndex()) {
            val slotStart = (idx.toFloat() / total.toFloat()) * 98f
            val slotSpan = 98f / total.toFloat()
            val srcUri = Uri.parse(uriStr)
            val originalName = queryDisplayName(context, srcUri) ?: "item_${idx + 1}"
            val srcExt = originalName.substringAfterLast('.', "bin").lowercase()
            val stem = originalName.substringBeforeLast('.').ifBlank { "item_${idx + 1}" }
            val inputFile = File(workDir, "in_${idx}.$srcExt")

            onProgress(slotStart + slotSpan * 0.05f, "读取文件", "${idx + 1}/$total · $originalName")
            context.contentResolver.openInputStream(srcUri)?.use { input ->
                FileOutputStream(inputFile).use { out ->
                    input.copyTo(out, bufferSize = 64 * 1024)
                }
            } ?: throw IOException("无法读取文件: $originalName")

            val originalSize = inputFile.length()
            val outExt = when (spec.mode) {
                FormatConvertMode.VIDEO_REMUX -> spec.videoFormat.ext
                FormatConvertMode.AUDIO_EXTRACT -> spec.audioFormat.ext
                FormatConvertMode.IMAGE_CONVERT -> spec.imageFormat.ext
            }
            val outputFile = File(workDir, "out_${idx}.$outExt")
            val desiredName = "$stem.$outExt"

            try {
                when (spec.mode) {
                    FormatConvertMode.VIDEO_REMUX -> {
                        val ffmpeg = FfmpegRunner.resolveFfmpegBinary(context)
                        val duration = FfmpegRunner.probeDurationSeconds(context, inputFile)
                        val args = buildVideoRemuxArgs(
                            ffmpegBinary = ffmpeg.absolutePath,
                            inputPath = inputFile.absolutePath,
                            outputPath = outputFile.absolutePath,
                            target = spec.videoFormat,
                            audioMode = spec.remuxAudioMode,
                        )
                        onLog("info", "转封装 (${spec.remuxAudioMode.label}): $originalName → $desiredName")
                        try {
                            FfmpegRunner.runProcess(
                                context = context,
                                taskId = taskId,
                                args = args,
                                onStdoutLine = { line ->
                                    val sec = FfmpegRunner.parseProgressUs(line)
                                    if (sec != null && duration != null && duration > 0.05) {
                                        val ratio = (sec / duration).coerceIn(0.0, 1.0).toFloat()
                                        onProgress(
                                            slotStart + slotSpan * (0.10f + ratio * 0.80f),
                                            "转封装中",
                                            "${idx + 1}/$total · $desiredName",
                                        )
                                    }
                                },
                                onLog = onLog,
                            )
                        } catch (e: IOException) {
                            if (spec.remuxAudioMode == RemuxAudioMode.COPY_ONLY &&
                                isContainerCodecMismatchError(e.message.orEmpty())
                            ) {
                                throw FormatFallbackException(
                                    retrySpec = spec.copy(remuxAudioMode = RemuxAudioMode.VIDEO_COPY_AUDIO_AAC),
                                    actionLabel = "视频无损复制 + 音频转 AAC 重试",
                                    message = "当前音轨/字幕轨与 ${spec.videoFormat.label} 容器不兼容（-c copy 失败），可一键改用「视频无损复制 + 音频转 AAC」重试",
                                )
                            }
                            throw e
                        }
                    }

                    FormatConvertMode.AUDIO_EXTRACT -> {
                        val ffmpeg = FfmpegRunner.resolveFfmpegBinary(context)
                        val duration = FfmpegRunner.probeDurationSeconds(context, inputFile)
                        val args = buildAudioExtractArgs(
                            ffmpegBinary = ffmpeg.absolutePath,
                            inputPath = inputFile.absolutePath,
                            outputPath = outputFile.absolutePath,
                            target = spec.audioFormat,
                        )
                        onLog("info", "提取音频: $originalName → $desiredName")
                        FfmpegRunner.runProcess(
                            context = context,
                            taskId = taskId,
                            args = args,
                            onStdoutLine = { line ->
                                val sec = FfmpegRunner.parseProgressUs(line)
                                if (sec != null && duration != null && duration > 0.05) {
                                    val ratio = (sec / duration).coerceIn(0.0, 1.0).toFloat()
                                    onProgress(
                                        slotStart + slotSpan * (0.10f + ratio * 0.80f),
                                        "提取音频",
                                        "${idx + 1}/$total · $desiredName",
                                    )
                                }
                            },
                            onLog = onLog,
                        )
                    }

                    FormatConvertMode.IMAGE_CONVERT -> {
                        val headerBytes = readHeaderSample(inputFile)
                        val animated = isAnimatedImage(headerBytes, originalName)
                        if (animated) {
                            onLog("info", "检测到动态图片，交由 FFmpeg 处理: $originalName")
                            val ffmpeg = FfmpegRunner.resolveFfmpegBinary(context)
                            val args = buildAnimatedImageArgs(
                                ffmpegBinary = ffmpeg.absolutePath,
                                inputPath = inputFile.absolutePath,
                                outputPath = outputFile.absolutePath,
                                target = spec.imageFormat,
                                quality = spec.imageQuality,
                            )
                            onProgress(slotStart + slotSpan * 0.30f, "动图转换", "${idx + 1}/$total · $desiredName")
                            FfmpegRunner.runProcess(
                                context = context,
                                taskId = taskId,
                                args = args,
                                onStdoutLine = {},
                                onLog = onLog,
                            )
                        } else {
                            onLog("info", "原生解码转换静态图片: $originalName → $desiredName")
                            onProgress(slotStart + slotSpan * 0.35f, "图片转换", "${idx + 1}/$total · $desiredName")
                            convertStaticImage(
                                inputFile = inputFile,
                                outputFile = outputFile,
                                outputFormat = spec.imageFormat,
                                webpLossless = spec.webpLossless,
                                imageQuality = spec.imageQuality,
                            )
                        }
                    }
                }

                if (!outputFile.isFile || outputFile.length() == 0L) {
                    throw IOException("转换完成但未生成有效文件: $desiredName")
                }

                val saved = MediaStoreSaver.saveToGallery(
                    context = context,
                    sourceFile = outputFile,
                    desiredName = desiredName,
                    originalSizeBytes = originalSize,
                )
                onLog(
                    "info",
                    "已保存: ${saved.displayName} (${MediaStoreSaver.formatBytes(saved.sizeBytes)})",
                )
                outputs.add(saved)
            } finally {
                if (inputFile.exists()) inputFile.delete()
                if (outputFile.exists()) outputFile.delete()
            }
        }
        return outputs
    }

    private fun convertStaticImage(
        inputFile: File,
        outputFile: File,
        outputFormat: ImageOutputFormat,
        webpLossless: Boolean,
        imageQuality: Int,
    ) {
        val rawBitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(inputFile)
            ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.isMutableRequired = true
            }
        } else {
            BitmapFactory.decodeFile(inputFile.absolutePath)
                ?: throw IOException("无法解码图片（当前系统版本可能不支持 HEIC/AVIF）: ${inputFile.name}")
        }

        val bitmapToSave = if (outputFormat == ImageOutputFormat.JPG && rawBitmap.hasAlpha()) {
            val rgb = Bitmap.createBitmap(rawBitmap.width, rawBitmap.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(rgb)
            canvas.drawColor(Color.WHITE)
            canvas.drawBitmap(rawBitmap, 0f, 0f, null)
            rawBitmap.recycle()
            rgb
        } else {
            rawBitmap
        }

        try {
            val quality = imageQuality.coerceIn(1, 100)
            val compressFormat = when (outputFormat) {
                ImageOutputFormat.JPG -> Bitmap.CompressFormat.JPEG
                ImageOutputFormat.PNG -> Bitmap.CompressFormat.PNG
                ImageOutputFormat.WEBP -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        if (webpLossless) Bitmap.CompressFormat.WEBP_LOSSLESS
                        else Bitmap.CompressFormat.WEBP_LOSSY
                    } else {
                        @Suppress("DEPRECATION")
                        Bitmap.CompressFormat.WEBP
                    }
                }
            }
            val effectiveQuality = if (outputFormat == ImageOutputFormat.PNG || (outputFormat == ImageOutputFormat.WEBP && webpLossless)) {
                100
            } else {
                quality
            }
            FileOutputStream(outputFile).use { out ->
                val ok = bitmapToSave.compress(compressFormat, effectiveQuality, out)
                if (!ok) throw IOException("Bitmap 编码失败: ${outputFormat.label}")
            }
        } finally {
            bitmapToSave.recycle()
        }
    }

    private fun readHeaderSample(file: File): ByteArray {
        val maxRead = minOf(file.length(), 128L * 1024L).toInt()
        if (maxRead <= 0) return ByteArray(0)
        return file.inputStream().use { input ->
            val buf = ByteArray(maxRead)
            var total = 0
            while (total < maxRead) {
                val n = input.read(buf, total, maxRead - total)
                if (n <= 0) break
                total += n
            }
            if (total == maxRead) buf else buf.copyOf(total)
        }
    }

    private fun countGifFrames(bytes: ByteArray): Int {
        var i = 13 // skip header + logical screen descriptor
        if (bytes.size > 10 && (bytes[10].toInt() and 0x80) != 0) {
            val gctSize = 3 * (1 shl ((bytes[10].toInt() and 0x07) + 1))
            i += gctSize
        }
        var frames = 0
        while (i < bytes.size) {
            val marker = bytes[i].toInt() and 0xFF
            when (marker) {
                0x2C -> { // Image Descriptor
                    frames++
                    if (frames >= 2) return frames
                    if (i + 10 >= bytes.size) return frames
                    val packed = bytes[i + 9].toInt() and 0xFF
                    i += 10
                    if ((packed and 0x80) != 0) {
                        i += 3 * (1 shl ((packed and 0x07) + 1))
                    }
                    if (i >= bytes.size) return frames
                    i++ // LZW minimum code size
                    i = skipGifSubBlocks(bytes, i)
                }

                0x21 -> { // Extension
                    if (i + 2 >= bytes.size) return frames
                    i += 2
                    i = skipGifSubBlocks(bytes, i)
                }

                0x3B -> return frames // Trailer
                else -> return frames
            }
        }
        return frames
    }

    private fun skipGifSubBlocks(bytes: ByteArray, start: Int): Int {
        var i = start
        while (i < bytes.size) {
            val blockSize = bytes[i].toInt() and 0xFF
            i++
            if (blockSize == 0) return i
            i += blockSize
        }
        return bytes.size
    }

    private fun hasWebpAnimationChunk(bytes: ByteArray): Boolean {
        var i = 12
        while (i + 8 <= bytes.size) {
            val chunk = String(bytes, i, 4, Charsets.US_ASCII)
            val chunkSize = (bytes[i + 4].toInt() and 0xFF) or
                ((bytes[i + 5].toInt() and 0xFF) shl 8) or
                ((bytes[i + 6].toInt() and 0xFF) shl 16) or
                ((bytes[i + 7].toInt() and 0xFF) shl 24)
            if (chunk == "ANIM") return true
            if (chunk == "VP8X" && i + 8 < bytes.size) {
                val flags = bytes[i + 8].toInt() and 0xFF
                if ((flags and 0x02) != 0) return true
            }
            if (chunkSize < 0) return false
            val padded = chunkSize + (chunkSize and 1)
            i += 8 + padded
        }
        return false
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
}
