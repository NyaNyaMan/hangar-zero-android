package com.hangarzero.android.engine

import android.content.Context
import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.io.InputStreamReader
import java.util.concurrent.ConcurrentHashMap
import java.util.regex.Pattern

object FfmpegRunner {
    private val activeProcesses = ConcurrentHashMap<String, Process>()
    private val durationPattern = Pattern.compile("Duration:\\s*(\\d+):(\\d+):(\\d+(?:\\.\\d+)?)")

    fun resolveFfmpegBinary(context: Context): File {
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

    fun buildLdLibraryPath(context: Context): String {
        val base = File(context.noBackupFilesDir, "youtubedl-android/packages")
        val dirs = listOf(
            File(base, "ffmpeg/usr/lib").absolutePath,
            File(base, "python/usr/lib").absolutePath,
            context.applicationInfo.nativeLibraryDir,
        )
        return dirs.joinToString(":")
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

    fun listEncodersOutput(context: Context): String {
        val ffmpeg = resolveFfmpegBinary(context)
        val pb = ProcessBuilder(ffmpeg.absolutePath, "-hide_banner", "-encoders")
        pb.environment()["LD_LIBRARY_PATH"] = buildLdLibraryPath(context)
        val process = pb.start()
        val stdout = process.inputStream.bufferedReader().use { it.readText() }
        runCatching { process.errorStream.bufferedReader().use { it.readText() } }
        process.waitFor()
        return stdout
    }

    fun runProcess(
        context: Context,
        taskId: String,
        args: List<String>,
        onStdoutLine: (String) -> Unit,
        onLog: (String, String) -> Unit,
    ): String {
        val pb = ProcessBuilder(args)
        pb.environment()["LD_LIBRARY_PATH"] = buildLdLibraryPath(context)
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

        val stderrText = stderrBuf.toString().trim()
        if (exitCode != 0) {
            val detail = stderrText.takeLast(500)
            throw IOException(
                if (detail.isNotEmpty()) "FFmpeg 执行失败 (exit $exitCode): $detail"
                else "FFmpeg 执行失败 (exit $exitCode)",
            )
        }
        return stderrText
    }
}
