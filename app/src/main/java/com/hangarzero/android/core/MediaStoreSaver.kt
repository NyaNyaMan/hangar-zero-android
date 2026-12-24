package com.hangarzero.android.core

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException

data class SavedMediaResult(
    val uri: String,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
) {
    val parsedUri: Uri
        get() = Uri.parse(uri)
}

object MediaStoreSaver {
    private const val FOLDER_NAME = "HangarZero"

    fun guessMimeType(fileName: String): String {
        return when (fileName.substringAfterLast('.', "").lowercase()) {
            "gif" -> "image/gif"
            "mp4" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "mov" -> "video/quicktime"
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "flac" -> "audio/flac"
            "wav" -> "audio/wav"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            else -> "application/octet-stream"
        }
    }

    fun sanitizeDisplayName(rawName: String, fallbackExt: String): String {
        val cleaned = rawName.map { ch ->
            if (ch.code < 32 || ch in "<>:\"/\\|?*") '_' else ch
        }.joinToString("").trim().trimEnd('.')
        if (cleaned.isNotEmpty()) return cleaned
        val ext = fallbackExt.trim().trimStart('.').ifEmpty { "mp4" }
        return "hangar_${System.currentTimeMillis()}.$ext"
    }

    fun saveToGallery(
        context: Context,
        sourceFile: File,
        desiredName: String = sourceFile.name,
    ): SavedMediaResult {
        if (!sourceFile.isFile) {
            throw IOException("源文件不存在: ${sourceFile.absolutePath}")
        }

        val ext = sourceFile.extension.lowercase().ifEmpty {
            desiredName.substringAfterLast('.', "mp4").lowercase()
        }
        val baseName = sanitizeDisplayName(desiredName, ext)
        val displayName = if (baseName.contains('.')) baseName else "$baseName.$ext"
        val mimeType = guessMimeType(displayName)
        val sizeBytes = sourceFile.length()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            saveApi29Plus(context, sourceFile, displayName, mimeType, sizeBytes)
        } else {
            saveLegacy(context, sourceFile, displayName, mimeType, sizeBytes)
        }
    }

    private fun saveApi29Plus(
        context: Context,
        sourceFile: File,
        displayName: String,
        mimeType: String,
        sizeBytes: Long,
    ): SavedMediaResult {
        val (collection, relativeDir) = when {
            mimeType == "image/gif" || mimeType.startsWith("image/") -> {
                MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) to
                    "${Environment.DIRECTORY_PICTURES}/$FOLDER_NAME"
            }

            mimeType.startsWith("audio/") -> {
                MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) to
                    "${Environment.DIRECTORY_MUSIC}/$FOLDER_NAME"
            }

            else -> {
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) to
                    "${Environment.DIRECTORY_MOVIES}/$FOLDER_NAME"
            }
        }

        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativeDir)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }

        val uri = resolver.insert(collection, values)
            ?: throw IOException("无法在 MediaStore 创建记录: $displayName")

        try {
            resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(sourceFile).use { input ->
                    input.copyTo(out, bufferSize = 64 * 1024)
                }
            } ?: throw IOException("无法打开 MediaStore 输出流: $uri")

            val publish = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            resolver.update(uri, publish, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }

        return SavedMediaResult(
            uri = uri.toString(),
            displayName = displayName,
            mimeType = mimeType,
            sizeBytes = sizeBytes,
        )
    }

    @Suppress("DEPRECATION")
    private fun saveLegacy(
        context: Context,
        sourceFile: File,
        displayName: String,
        mimeType: String,
        sizeBytes: Long,
    ): SavedMediaResult {
        val publicType = when {
            mimeType == "image/gif" || mimeType.startsWith("image/") -> Environment.DIRECTORY_PICTURES
            mimeType.startsWith("audio/") -> Environment.DIRECTORY_MUSIC
            else -> Environment.DIRECTORY_MOVIES
        }
        val targetDir = File(Environment.getExternalStoragePublicDirectory(publicType), FOLDER_NAME)
        if (!targetDir.exists()) targetDir.mkdirs()

        val dest = uniqueFile(targetDir, displayName)
        FileInputStream(sourceFile).use { input ->
            FileOutputStream(dest).use { out ->
                input.copyTo(out, bufferSize = 64 * 1024)
            }
        }
        MediaScannerConnection.scanFile(
            context,
            arrayOf(dest.absolutePath),
            arrayOf(mimeType),
            null,
        )
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            dest,
        )
        return SavedMediaResult(
            uri = uri.toString(),
            displayName = dest.name,
            mimeType = mimeType,
            sizeBytes = sizeBytes,
        )
    }

    private fun uniqueFile(dir: File, fileName: String): File {
        val candidate = File(dir, fileName)
        if (!candidate.exists()) return candidate
        val stem = fileName.substringBeforeLast('.')
        val ext = fileName.substringAfterLast('.', "")
        var idx = 1
        while (idx < 10_000) {
            val next = if (ext.isNotEmpty()) File(dir, "${stem}_$idx.$ext") else File(dir, "${stem}_$idx")
            if (!next.exists()) return next
            idx++
        }
        return File(dir, "${System.currentTimeMillis()}_$fileName")
    }

    fun formatBytes(bytes: Long): String {
        val b = bytes.toDouble()
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            b >= gb -> String.format("%.2f GB", b / gb)
            b >= mb -> String.format("%.2f MB", b / mb)
            b >= kb -> String.format("%.1f KB", b / kb)
            else -> "$bytes B"
        }
    }
}
