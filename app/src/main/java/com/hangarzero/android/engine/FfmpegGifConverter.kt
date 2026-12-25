package com.hangarzero.android.engine

import android.content.Context
import java.io.File

object FfmpegGifConverter {
    fun buildPaletteGenArgs(
        ffmpegBinary: String,
        inputPath: String,
        palettePath: String,
        fps: Int,
        maxWidth: Int,
    ): List<String> {
        val safeFps = fps.coerceIn(1, 60)
        val safeWidth = maxWidth.coerceIn(160, 1920)
        val vf = "fps=$safeFps,scale='min($safeWidth,iw)':-1:flags=lanczos,palettegen=stats_mode=diff"
        return listOf(
            ffmpegBinary,
            "-y",
            "-v",
            "warning",
            "-i",
            inputPath,
            "-vf",
            vf,
            palettePath,
        )
    }

    fun buildPaletteUseArgs(
        ffmpegBinary: String,
        inputPath: String,
        palettePath: String,
        outputGifPath: String,
        fps: Int,
        maxWidth: Int,
    ): List<String> {
        val safeFps = fps.coerceIn(1, 60)
        val safeWidth = maxWidth.coerceIn(160, 1920)
        val vf = "fps=$safeFps,scale='min($safeWidth,iw)':-1:flags=lanczos"
        val lavfi = "$vf [x]; [x][1:v] paletteuse=dither=bayer:bayer_scale=5:diff_mode=rectangle"
        return listOf(
            ffmpegBinary,
            "-y",
            "-v",
            "warning",
            "-progress",
            "pipe:1",
            "-nostats",
            "-i",
            inputPath,
            "-i",
            palettePath,
            "-lavfi",
            lavfi,
            "-loop",
            "0",
            outputGifPath,
        )
    }

    fun parseDurationSeconds(stderrText: String): Double? = FfmpegRunner.parseDurationSeconds(stderrText)

    fun parseProgressUs(line: String): Double? = FfmpegRunner.parseProgressUs(line)

    fun cancelProcess(taskId: String): Boolean = FfmpegRunner.cancelProcess(taskId)

    fun probeDurationSeconds(context: Context, inputFile: File): Double? =
        FfmpegRunner.probeDurationSeconds(context, inputFile)

    fun convertToGif(
        context: Context,
        taskId: String,
        inputFile: File,
        outputGifFile: File,
        tempDir: File,
        fps: Int,
        maxWidth: Int,
        durationHintSecs: Double?,
        onProgress: (Float, String) -> Unit,
        onLog: (String, String) -> Unit,
    ) {
        val ffmpeg = FfmpegRunner.resolveFfmpegBinary(context)
        val paletteFile = File(tempDir, "palette_${System.nanoTime()}.png")
        val duration = durationHintSecs ?: FfmpegRunner.probeDurationSeconds(context, inputFile)

        try {
            onLog("info", "FFmpeg Pass 1/2: 生成调色板 (fps=$fps, maxWidth=$maxWidth)")
            onProgress(10f, "生成调色板")
            val p1Args = buildPaletteGenArgs(
                ffmpegBinary = ffmpeg.absolutePath,
                inputPath = inputFile.absolutePath,
                palettePath = paletteFile.absolutePath,
                fps = fps,
                maxWidth = maxWidth,
            )
            FfmpegRunner.runProcess(
                context = context,
                taskId = taskId,
                args = p1Args,
                onStdoutLine = {},
                onLog = onLog,
            )

            onLog("info", "FFmpeg Pass 2/2: 合成高清 GIF")
            onProgress(40f, "合成高清 GIF")
            val p2Args = buildPaletteUseArgs(
                ffmpegBinary = ffmpeg.absolutePath,
                inputPath = inputFile.absolutePath,
                palettePath = paletteFile.absolutePath,
                outputGifPath = outputGifFile.absolutePath,
                fps = fps,
                maxWidth = maxWidth,
            )
            FfmpegRunner.runProcess(
                context = context,
                taskId = taskId,
                args = p2Args,
                onStdoutLine = { line ->
                    val sec = FfmpegRunner.parseProgressUs(line)
                    if (sec != null && duration != null && duration > 0.05) {
                        val ratio = (sec / duration).coerceIn(0.0, 1.0).toFloat()
                        onProgress(40f + ratio * 56f, "合成高清 GIF")
                    } else if (line.trim() == "progress=end") {
                        onProgress(96f, "完成 GIF 编码")
                    }
                },
                onLog = onLog,
            )
        } finally {
            FfmpegRunner.cancelProcess(taskId)
            if (paletteFile.exists()) paletteFile.delete()
        }
    }
}
