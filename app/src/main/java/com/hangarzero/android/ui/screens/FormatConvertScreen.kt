package com.hangarzero.android.ui.screens

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hangarzero.android.core.MediaStoreSaver
import com.hangarzero.android.engine.AudioExtractFormat
import com.hangarzero.android.engine.FormatConvertMode
import com.hangarzero.android.engine.ImageOutputFormat
import com.hangarzero.android.engine.RemuxAudioMode
import com.hangarzero.android.engine.VideoContainerFormat
import com.hangarzero.android.service.TaskForegroundService
import com.hangarzero.android.service.TaskSpec
import com.hangarzero.android.ui.components.HzCard
import com.hangarzero.android.ui.components.HzOutlineButton
import com.hangarzero.android.ui.components.HzPrimaryButton
import com.hangarzero.android.ui.components.HzSegmentedControl
import com.hangarzero.android.ui.theme.LocalHangarColors
import com.hangarzero.android.ui.theme.MonoTabularStyle

private data class SelectedMediaItem(
    val uri: Uri,
    val displayName: String,
    val sizeBytes: Long,
)

@Composable
fun FormatConvertScreen(
    onBack: () -> Unit,
    onTaskSubmitted: () -> Unit,
) {
    val c = LocalHangarColors.current
    val context = LocalContext.current

    var mode by remember { mutableStateOf(FormatConvertMode.VIDEO_REMUX) }
    var selectedFiles by remember { mutableStateOf<List<SelectedMediaItem>>(emptyList()) }
    var videoFormat by remember { mutableStateOf(VideoContainerFormat.MP4) }
    var audioFormat by remember { mutableStateOf(AudioExtractFormat.M4A) }
    var imageFormat by remember { mutableStateOf(ImageOutputFormat.PNG) }
    var remuxAudioMode by remember { mutableStateOf(RemuxAudioMode.COPY_ONLY) }
    var webpLossless by remember { mutableStateOf(false) }
    var imageQuality by remember { mutableIntStateOf(85) }
    var advancedExpanded by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            val existing = selectedFiles.map { it.uri.toString() }.toMutableSet()
            val added = uris.mapNotNull { uri ->
                if (uri.toString() in existing) return@mapNotNull null
                existing.add(uri.toString())
                SelectedMediaItem(
                    uri = uri,
                    displayName = queryFormatFileName(context, uri) ?: uri.lastPathSegment ?: "media",
                    sizeBytes = queryFormatFileSize(context, uri),
                )
            }
            selectedFiles = selectedFiles + added
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                IconButton(onClick = onBack, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "返回",
                        tint = c.textPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Column {
                    Text(
                        text = "格式转换",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = c.textPrimary,
                    )
                    Text(
                        text = "音视频无损转封装 (-c copy) / 音频提取 / 原生图片互转",
                        fontSize = 11.sp,
                        color = c.textSecondary,
                    )
                }
            }
        }

        item {
            HzCard {
                HzSegmentedControl(
                    options = FormatConvertMode.entries.map { it to it.label },
                    selected = mode,
                    onSelect = {
                        if (it != mode) {
                            mode = it
                            selectedFiles = emptyList()
                        }
                    },
                )
                Spacer(modifier = Modifier.height(10.dp))
                HzPrimaryButton(
                    text = when (mode) {
                        FormatConvertMode.VIDEO_REMUX -> "选择视频文件（可多选）"
                        FormatConvertMode.AUDIO_EXTRACT -> "选择音视频文件（可多选）"
                        FormatConvertMode.IMAGE_CONVERT -> "选择图片（支持 HEIC / AVIF / 动图）"
                    },
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        val mimes = when (mode) {
                            FormatConvertMode.VIDEO_REMUX -> arrayOf("video/*")
                            FormatConvertMode.AUDIO_EXTRACT -> arrayOf("video/*", "audio/*")
                            FormatConvertMode.IMAGE_CONVERT -> arrayOf("image/*")
                        }
                        picker.launch(mimes)
                    },
                )
            }
        }

        item {
            HzCard {
                Text(
                    text = "目标格式",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = c.textPrimary,
                )
                Spacer(modifier = Modifier.height(8.dp))

                when (mode) {
                    FormatConvertMode.VIDEO_REMUX -> {
                        HzSegmentedControl(
                            options = listOf(
                                VideoContainerFormat.MP4 to "MP4",
                                VideoContainerFormat.MKV to "MKV",
                                VideoContainerFormat.MOV to "MOV",
                            ),
                            selected = videoFormat,
                            onSelect = { videoFormat = it },
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        HzSegmentedControl(
                            options = listOf(
                                VideoContainerFormat.WEBM to "WebM",
                                VideoContainerFormat.TS to "TS",
                                VideoContainerFormat.FLV to "FLV",
                            ),
                            selected = videoFormat,
                            onSelect = { videoFormat = it },
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = if (videoFormat == VideoContainerFormat.MP4 || videoFormat == VideoContainerFormat.MOV) {
                                "默认无损复制 (-c copy) 并自动附带 -movflags +faststart"
                            } else {
                                "默认无损复制 (-c copy)，零画质损耗"
                            },
                            fontSize = 11.sp,
                            color = c.textMuted,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { advancedExpanded = !advancedExpanded }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "高级选项（音轨兼容策略）",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = c.textSecondary,
                            )
                            Icon(
                                imageVector = if (advancedExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                                contentDescription = null,
                                tint = c.textMuted,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        if (advancedExpanded) {
                            Spacer(modifier = Modifier.height(6.dp))
                            HzSegmentedControl(
                                options = RemuxAudioMode.entries.map { it to it.label },
                                selected = remuxAudioMode,
                                onSelect = { remuxAudioMode = it },
                            )
                        }
                    }

                    FormatConvertMode.AUDIO_EXTRACT -> {
                        HzSegmentedControl(
                            options = listOf(
                                AudioExtractFormat.M4A to "M4A",
                                AudioExtractFormat.MP3 to "MP3",
                            ),
                            selected = audioFormat,
                            onSelect = { audioFormat = it },
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        HzSegmentedControl(
                            options = listOf(
                                AudioExtractFormat.FLAC to "FLAC",
                                AudioExtractFormat.WAV to "WAV",
                            ),
                            selected = audioFormat,
                            onSelect = { audioFormat = it },
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "输出将自动写入 Music/HangarZero",
                            fontSize = 11.sp,
                            color = c.textMuted,
                        )
                    }

                    FormatConvertMode.IMAGE_CONVERT -> {
                        HzSegmentedControl(
                            options = ImageOutputFormat.entries.map { it to it.label },
                            selected = imageFormat,
                            onSelect = { imageFormat = it },
                        )
                        if (imageFormat == ImageOutputFormat.WEBP) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "WebP 无损模式",
                                    fontSize = 12.sp,
                                    color = c.textPrimary,
                                )
                                Switch(
                                    checked = webpLossless,
                                    onCheckedChange = { webpLossless = it },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = c.accentOn,
                                        checkedTrackColor = c.accent,
                                        uncheckedThumbColor = c.textMuted,
                                        uncheckedTrackColor = c.bgSubtle,
                                        uncheckedBorderColor = c.borderSubtle,
                                    ),
                                )
                            }
                        }
                        if (imageFormat == ImageOutputFormat.JPG || (imageFormat == ImageOutputFormat.WEBP && !webpLossless)) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(text = "输出质量", fontSize = 12.sp, color = c.textSecondary)
                                Text(text = "$imageQuality%", style = MonoTabularStyle, color = c.textPrimary)
                            }
                            Slider(
                                value = imageQuality.toFloat(),
                                onValueChange = { imageQuality = it.toInt() },
                                valueRange = 10f..100f,
                                colors = SliderDefaults.colors(
                                    thumbColor = c.accent,
                                    activeTrackColor = c.accent,
                                    inactiveTrackColor = c.bgSubtle,
                                ),
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "静态图走系统原生解码，动态 GIF/WebP 自动转交 FFmpeg；输出写入 Pictures/HangarZero",
                            fontSize = 11.sp,
                            color = c.textMuted,
                        )
                    }
                }
            }
        }

        if (selectedFiles.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "已选文件（${selectedFiles.size}）",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = c.textSecondary,
                    )
                    HzOutlineButton(text = "清空", onClick = { selectedFiles = emptyList() })
                }
            }

            itemsIndexed(selectedFiles, key = { _, item -> item.uri.toString() }) { idx, item ->
                HzCard(contentPadding = PaddingValues(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.displayName,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = c.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = MediaStoreSaver.formatBytes(item.sizeBytes),
                                style = MonoTabularStyle,
                                color = c.textMuted,
                            )
                        }
                        Spacer(modifier = Modifier.width(4.dp))
                        IconButton(
                            onClick = { selectedFiles = selectedFiles.filterIndexed { i, _ -> i != idx } },
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = "移除",
                                tint = c.textMuted,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
        }

        item {
            HzPrimaryButton(
                text = "开始转换（${selectedFiles.size} 个文件）",
                enabled = selectedFiles.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    val title = when (mode) {
                        FormatConvertMode.VIDEO_REMUX -> "转封装 → ${videoFormat.label}"
                        FormatConvertMode.AUDIO_EXTRACT -> "提取音频 → ${audioFormat.label}"
                        FormatConvertMode.IMAGE_CONVERT -> "图片转换 → ${imageFormat.label}"
                    }
                    TaskForegroundService.enqueueTask(
                        context,
                        TaskSpec.BatchFormatConvert(
                            mode = mode,
                            fileUris = selectedFiles.map { it.uri.toString() },
                            videoFormat = videoFormat,
                            audioFormat = audioFormat,
                            imageFormat = imageFormat,
                            remuxAudioMode = remuxAudioMode,
                            webpLossless = webpLossless,
                            imageQuality = imageQuality,
                            title = title,
                        ),
                    )
                    onTaskSubmitted()
                },
            )
        }
    }
}

private fun queryFormatFileName(context: Context, uri: Uri): String? {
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

private fun queryFormatFileSize(context: Context, uri: Uri): Long {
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
