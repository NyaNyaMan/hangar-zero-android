package com.hangarzero.android.engine

import android.content.Context
import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.io.InputStreamReader
import java.util.concurrent.ConcurrentHashMap
import java.util.regex.Pattern

object FfmpegGifConverter {
    private val activeProcesses = ConcurrentHashMap<String, Process>()
    private val durationPattern = Pattern.compile("Duration:\\s*(\\d+):(\\d+):(\\d+(?:\\.\\d+)?)")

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

    fun parseDurationSeconds(stderrText: String): Double? {
        val matcher = durationPattern.matcher(stderrText)
        if (!matcher.find()) return null
        val h = matcher.group(1)?.toDoubleOrNull() ?: return null
        val m = matcher.group(2)?.toDoubleOrNull() ?: return null
        val s = matcher.group(3)?.toDoubleOrNull() ?: return null
        val total = h * 3600.0 + m * 60.0 + s
        return total.takeIf { it.isFinite() && it > 0.05 }
    }

    fun parseProgressUs(line: String): Double? {
        val trimmed = line.trim()
        val usStr = when {
            trimmed.startsWith("out_time_us=") -> trimmed.removePrefix("out_time_us=")
            trimmed.startsWith("out_time_ms=") -> trimmed.removePrefix("out_time_ms=")
            else -> return null
        }
        val us = usStr.trim().toDoubleOrNull() ?: return null
        return if (us >= 0.0) us / 1_000_000.0 else null
    }

    fun cancelProcess(taskId: String): Boolean {
        val process = activeProcesses.remove(taskId) ?: return false
        return try {
            process.destroyForcibly()
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun resolveFfmpegBinary(context: Context): File {
        val nativeLibDir = context.applicationInfo.nativeLibraryDir
        val libFfmpeg = File(nativeLibDir, "libffmpeg.so")
        if (libFfmpeg.isFile) return libFfmpeg

        val bundled = File(
            context.noBackupFilesDir,
            "youtubedl-android/packages/ffmpeg/usr/bin/ffmpeg",
        )
        if (bundled.isFile) return bundled
        throw IOException("未找到 FFmpeg 二进制（${libFfmpeg.absolutePath}），请确认打包包含 ffmpeg 依赖")
    }

    private fun buildLdLibraryPath(context: Context): String {
        val base = File(context.noBackupFilesDir, "youtubedl-android/packages")
        val dirs = listOf(
            File(base, "ffmpeg/usr/lib").absolutePath,
            File(base, "python/usr/lib").absolutePath,
            context.applicationInfo.nativeLibraryDir,
        )
        return dirs.joinToString(":")
    }

    fun probeDurationSeconds(context: Context, inputFile: File): Double? {
        return try {
            val ffmpeg = resolveFfmpegBinary(context)
            val pb = ProcessBuilder(ffmpeg.absolutePath, "-hide_banner", "-i", inputFile.absolutePath)
            pb.environment()["LD_LIBRARY_PATH"] = buildLdLibraryPath(context)
            val process = pb.start()
            val stderr = process.errorStream.bufferedReader().use { it.readText() }
            process.waitFor()
            parseDurationSeconds(stderr)
        } catch (_: Exception) {
            null
        }
    }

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
        val ffmpeg = resolveFfmpegBinary(context)
        val ldPath = buildLdLibraryPath(context)
        val paletteFile = File(tempDir, "palette_${System.nanoTime()}.png")
        val duration = durationHintSecs ?: probeDurationSeconds(context, inputFile)

        try {
            // Pass 1: palettegen
            onLog("info", "FFmpeg Pass 1/2: 生成调色板 (fps=$fps, maxWidth=$maxWidth)")
            onProgress(10f, "生成调色板")
            val p1Args = buildPaletteGenArgs(
                ffmpegBinary = ffmpeg.absolutePath,
                inputPath = inputFile.absolutePath,
                palettePath = paletteFile.absolutePath,
                fps = fps,
                maxWidth = maxWidth,
            )
            runProcess(
                taskId = taskId,
                args = p1Args,
                ldLibraryPath = ldPath,
                onStdoutLine = {},
                onLog = onLog,
            )

            // Pass 2: paletteuse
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
            runProcess(
                taskId = taskId,
                args = p2Args,
                ldLibraryPath = ldPath,
                onStdoutLine = { line ->
                    val sec = parseProgressUs(line)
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
            activeProcesses.remove(taskId)
            if (paletteFile.exists()) paletteFile.delete()
        }
    }

    private fun runProcess(
        taskId: String,
        args: List<String>,
        ldLibraryPath: String,
        onStdoutLine: (String) -> Unit,
        onLog: (String, String) -> Unit,
    ) {
        val pb = ProcessBuilder(args)
        pb.environment()["LD_LIBRARY_PATH"] = ldLibraryPath
        val process = pb.start()
        activeProcesses[taskId] = process

        val stderrBuf = StringBuilder()
        val stderrThread = Thread {
            try {
                BufferedReader(InputStreamReader(process.errorStream)).use { br ->
                    var line: String?
                    while (br.readLine().also { line = it } != null) {
                        val l = line!!.trim()
                        if (l.isNotEmpty()) {
                            stderrBuf.appendLine(l)
                            onLog("warn", "[ffmpeg] $l")
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }
        stderrThread.start()

        try {
            BufferedReader(InputStreamReader(process.inputStream)).use { br ->
                var line: String?
                while (br.readLine().also { line = it } != null) {
                    onStdoutLine(line!!)
                }
            }
        } catch (_: Exception) {
        }

        val exitCode = process.waitFor()
        stderrThread.join(1500)
        activeProcesses.remove(taskId)

        if (exitCode != 0) {
            val detail = stderrBuf.toString().trim().takeLast(400)
            throw IOException(
                if (detail.isNotEmpty()) "FFmpeg 执行失败 (exit $exitCode): $detail"
                else "FFmpeg 执行失败 (exit $exitCode)",
            )
        }
    }
}
