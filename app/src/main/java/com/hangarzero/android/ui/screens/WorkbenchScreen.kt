package com.hangarzero.android.ui.screens

import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesomeMotion
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.GifBox
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hangarzero.android.HangarZeroApp
import com.hangarzero.android.core.MediaPlatform
import com.hangarzero.android.core.UrlExtractor
import com.hangarzero.android.engine.TwitterOutputMode
import com.hangarzero.android.engine.YtdlpPluginManager
import com.hangarzero.android.service.DownloadQuality
import com.hangarzero.android.service.TaskForegroundService
import com.hangarzero.android.service.TaskSpec
import com.hangarzero.android.ui.components.HzBadge
import com.hangarzero.android.ui.components.HzBadgeTone
import com.hangarzero.android.ui.components.HzCard
import com.hangarzero.android.ui.components.HzOutlineButton
import com.hangarzero.android.ui.components.HzPrimaryButton
import com.hangarzero.android.ui.components.HzSegmentedControl
import com.hangarzero.android.ui.theme.LocalHangarColors
import com.hangarzero.android.ui.theme.MonoTabularStyle

private enum class WorkbenchTool {
    HOME,
    TEXT_CONVERT,
    FORMAT_CONVERT,
    VIDEO_COMPRESS,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkbenchScreen(onTaskSubmitted: () -> Unit) {
    val c = LocalHangarColors.current
    val context = LocalContext.current

    var activeTool by remember { mutableStateOf(WorkbenchTool.HOME) }
    var inputText by remember { mutableStateOf("") }
    var inputError by remember { mutableStateOf<String?>(null) }
    var clipboardUrl by remember { mutableStateOf<String?>(null) }
    var pendingUrl by remember { mutableStateOf<String?>(null) }
    var pendingVideoUri by remember { mutableStateOf<Uri?>(null) }

    BackHandler(enabled = activeTool != WorkbenchTool.HOME) {
        activeTool = WorkbenchTool.HOME
    }

    when (activeTool) {
        WorkbenchTool.TEXT_CONVERT -> {
            TextConvertScreen(
                onBack = { activeTool = WorkbenchTool.HOME },
                onTaskSubmitted = {
                    activeTool = WorkbenchTool.HOME
                    onTaskSubmitted()
                },
            )
            return
        }

        WorkbenchTool.FORMAT_CONVERT -> {
            FormatConvertScreen(
                onBack = { activeTool = WorkbenchTool.HOME },
                onTaskSubmitted = {
                    activeTool = WorkbenchTool.HOME
                    onTaskSubmitted()
                },
            )
            return
        }

        WorkbenchTool.VIDEO_COMPRESS -> {
            VideoCompressScreen(
                onBack = { activeTool = WorkbenchTool.HOME },
                onTaskSubmitted = {
                    activeTool = WorkbenchTool.HOME
                    onTaskSubmitted()
                },
            )
            return
        }

        WorkbenchTool.HOME -> Unit
    }

    LaunchedEffect(Unit) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clip = cm?.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
        clipboardUrl = UrlExtractor.extractUrl(clip)
    }

    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            pendingVideoUri = uri
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column {
                Text(
                    text = "工作台",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = c.textPrimary,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "粘贴视频/推文链接或分享文本，自动清洗标题并分流处理",
                    fontSize = 12.sp,
                    color = c.textSecondary,
                )
            }
        }

        if (clipboardUrl != null && clipboardUrl != inputText.trim()) {
            item {
                HzCard(contentPadding = PaddingValues(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ContentPaste,
                            contentDescription = null,
                            tint = c.accent,
                            modifier = Modifier.size(16.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "检测到剪贴板链接",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = c.textPrimary,
                            )
                            Text(
                                text = clipboardUrl.orEmpty(),
                                style = MonoTabularStyle,
                                color = c.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        HzOutlineButton(
                            text = "填入",
                            onClick = {
                                val u = clipboardUrl ?: return@HzOutlineButton
                                inputText = u
                                inputError = null
                                pendingUrl = u
                            },
                        )
                    }
                }
            }
        }

        item {
            HzCard {
                OutlinedTextField(
                    value = inputText,
                    onValueChange = {
                        inputText = it
                        inputError = null
                    },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = {
                        Text(
                            text = "粘贴 B 站、X / Twitter 或其他视频链接/分享文本",
                            fontSize = 12.sp,
                            color = c.textMuted,
                        )
                    },
                    minLines = 2,
                    maxLines = 4,
                    shape = RoundedCornerShape(6.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = c.accent,
                        unfocusedBorderColor = c.borderSubtle,
                        focusedContainerColor = c.bgSubtle,
                        unfocusedContainerColor = c.bgSubtle,
                        focusedTextColor = c.textPrimary,
                        unfocusedTextColor = c.textPrimary,
                    ),
                )
                if (inputError != null) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(text = inputError.orEmpty(), fontSize = 11.sp, color = c.danger)
                }
                Spacer(modifier = Modifier.height(10.dp))
                HzPrimaryButton(
                    text = "解析并选择保存方式",
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        val extracted = UrlExtractor.extractUrl(inputText)
                        if (extracted == null) {
                            inputError = "未能提取有效 http(s):// 链接，请检查输入"
                        } else {
                            pendingUrl = extracted
                        }
                    },
                )
            }
        }

        item {
            Text(
                text = "功能入口",
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = c.textSecondary,
                modifier = Modifier.padding(top = 4.dp),
            )
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ToolGridCard(
                    modifier = Modifier.weight(1f),
                    icon = Icons.Outlined.Download,
                    title = "视频 / 推特下载",
                    subtitle = "自动识别 GIF 与视频",
                    badgeText = "已就绪",
                    badgeTone = HzBadgeTone.SUCCESS,
                    enabled = true,
                    onClick = {
                        val extracted = UrlExtractor.extractUrl(inputText)
                        if (extracted != null) {
                            pendingUrl = extracted
                        } else if (clipboardUrl != null) {
                            inputText = clipboardUrl.orEmpty()
                            pendingUrl = clipboardUrl
                        } else {
                            inputError = "请先粘贴链接或从其他 App 分享"
                        }
                    },
                )
                ToolGridCard(
                    modifier = Modifier.weight(1f),
                    icon = Icons.Outlined.GifBox,
                    title = "本地视频转 GIF",
                    subtitle = "两遍调色板高质量转换",
                    badgeText = "已就绪",
                    badgeTone = HzBadgeTone.SUCCESS,
                    enabled = true,
                    onClick = { videoPicker.launch(arrayOf("video/*")) },
                )
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ToolGridCard(
                    modifier = Modifier.weight(1f),
                    icon = Icons.Outlined.SwapHoriz,
                    title = "格式转换",
                    subtitle = "音视频/图片无损转封装",
                    badgeText = "已就绪",
                    badgeTone = HzBadgeTone.SUCCESS,
                    enabled = true,
                    onClick = { activeTool = WorkbenchTool.FORMAT_CONVERT },
                )
                ToolGridCard(
                    modifier = Modifier.weight(1f),
                    icon = Icons.Outlined.AutoAwesomeMotion,
                    title = "视频压制",
                    subtitle = "H.264 / H.265 / AV1",
                    badgeText = "已就绪",
                    badgeTone = HzBadgeTone.SUCCESS,
                    enabled = true,
                    onClick = { activeTool = WorkbenchTool.VIDEO_COMPRESS },
                )
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ToolGridCard(
                    modifier = Modifier.weight(1f),
                    icon = Icons.Outlined.Translate,
                    title = "文本转码",
                    subtitle = "编码探测与批量转换",
                    badgeText = "已就绪",
                    badgeTone = HzBadgeTone.SUCCESS,
                    enabled = true,
                    onClick = { activeTool = WorkbenchTool.TEXT_CONVERT },
                )
                Spacer(modifier = Modifier.weight(1f))
            }
        }
    }

    pendingUrl?.let { cleanUrl ->
        ModalBottomSheet(
            onDismissRequest = { pendingUrl = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = c.bgSurface,
            tonalElevation = 0.dp,
            shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp),
        ) {
            UrlOptionsContent(
                url = cleanUrl,
                onSubmit = { spec ->
                    TaskForegroundService.enqueueTask(context, spec)
                    pendingUrl = null
                    onTaskSubmitted()
                },
                onCancel = { pendingUrl = null },
            )
        }
    }

    pendingVideoUri?.let { uri ->
        ModalBottomSheet(
            onDismissRequest = { pendingVideoUri = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = c.bgSurface,
            tonalElevation = 0.dp,
            shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp),
        ) {
            GifOptionsContent(
                label = "已选本地视频",
                detail = uri.lastPathSegment ?: uri.toString(),
                onSubmit = { fps, maxWidth ->
                    TaskForegroundService.enqueueTask(
                        context,
                        TaskSpec.LocalVideoToGif(
                            videoUri = uri.toString(),
                            title = "本地视频转 GIF",
                            gifFps = fps,
                            gifMaxWidth = maxWidth,
                        ),
                    )
                    pendingVideoUri = null
                    onTaskSubmitted()
                },
                onCancel = { pendingVideoUri = null },
            )
        }
    }
}

@Composable
private fun ToolGridCard(
    modifier: Modifier,
    icon: ImageVector,
    title: String,
    subtitle: String,
    badgeText: String,
    badgeTone: HzBadgeTone,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val c = LocalHangarColors.current
    HzCard(
        modifier = modifier,
        onClick = if (enabled) onClick else null,
        contentPadding = PaddingValues(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (enabled) c.textPrimary else c.textMuted,
                modifier = Modifier.size(18.dp),
            )
            HzBadge(text = badgeText, tone = badgeTone)
        }
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = title,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = if (enabled) c.textPrimary else c.textMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = subtitle,
            fontSize = 11.sp,
            color = c.textMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun UrlOptionsContent(
    url: String,
    onSubmit: (TaskSpec.DownloadUrl) -> Unit,
    onCancel: () -> Unit,
) {
    val c = LocalHangarColors.current
    val context = LocalContext.current
    val rules = remember(context) {
        (context.applicationContext as? HangarZeroApp)
            ?.ytdlpPluginManager
            ?.currentRules()
            ?: YtdlpPluginManager.DEFAULT_RULES
    }
    val matchedPlatform = remember(url, rules) { rules.matchPlatform(url) }
    val platformLabel = matchedPlatform?.name ?: UrlExtractor.detectPlatform(url).displayLabel
    val isTwitter = matchedPlatform?.id == "twitter" ||
        UrlExtractor.detectPlatform(url) == MediaPlatform.TWITTER_X

    var twitterMode by remember { mutableStateOf(TwitterOutputMode.AUTO) }
    var quality by remember { mutableStateOf(DownloadQuality.BEST) }
    var downloadSubs by remember { mutableStateOf(false) }
    var gifFps by remember { mutableIntStateOf(24) }
    var gifWidth by remember { mutableIntStateOf(480) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "保存媒体",
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = c.textPrimary,
            )
            HzBadge(text = platformLabel, tone = HzBadgeTone.ACCENT)
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(4.dp),
            color = c.bgSubtle,
            border = BorderStroke(1.dp, c.borderSubtle),
        ) {
            Text(
                text = url,
                style = MonoTabularStyle,
                color = c.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(10.dp),
            )
        }

        if (isTwitter) {
            Text(text = "输出模式（自动区分 /tweet_video/ 与普通视频）", fontSize = 12.sp, color = c.textSecondary)
            HzSegmentedControl(
                options = TwitterOutputMode.entries.map { it to it.label },
                selected = twitterMode,
                onSelect = { twitterMode = it },
            )
            if (twitterMode != TwitterOutputMode.FORCE_MP4) {
                Text(text = "GIF 帧率", fontSize = 12.sp, color = c.textSecondary)
                HzSegmentedControl(
                    options = listOf(15 to "15 FPS", 24 to "24 FPS", 30 to "30 FPS"),
                    selected = gifFps,
                    onSelect = { gifFps = it },
                )
                Text(text = "GIF 最大宽度", fontSize = 12.sp, color = c.textSecondary)
                HzSegmentedControl(
                    options = listOf(360 to "360px", 480 to "480px", 640 to "640px"),
                    selected = gifWidth,
                    onSelect = { gifWidth = it },
                )
            }
        } else {
            Text(text = "清晰度 / 格式", fontSize = 12.sp, color = c.textSecondary)
            HzSegmentedControl(
                options = listOf(
                    DownloadQuality.BEST to "最高",
                    DownloadQuality.P1080 to "1080p",
                    DownloadQuality.P720 to "720p",
                ),
                selected = quality,
                onSelect = { quality = it },
            )
            HzSegmentedControl(
                options = listOf(
                    DownloadQuality.AUDIO_MP3 to "仅音频 MP3",
                    DownloadQuality.AUDIO_M4A to "仅音频 M4A",
                ),
                selected = quality,
                onSelect = { quality = it },
            )
            if (!quality.isAudioOnly) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Checkbox(
                        checked = downloadSubs,
                        onCheckedChange = { downloadSubs = it },
                        colors = CheckboxDefaults.colors(
                            checkedColor = c.accent,
                            uncheckedColor = c.textMuted,
                        ),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "下载并嵌入字幕（自动排除 B 站弹幕）",
                        fontSize = 12.sp,
                        color = c.textPrimary,
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            HzOutlineButton(
                text = "取消",
                onClick = onCancel,
                modifier = Modifier.height(42.dp).weight(0.35f),
            )
            HzPrimaryButton(
                text = "开始保存",
                modifier = Modifier.weight(0.65f),
                onClick = {
                    val title = if (isTwitter) {
                        "X / Twitter 媒体保存"
                    } else {
                        "$platformLabel 视频保存"
                    }
                    onSubmit(
                        TaskSpec.DownloadUrl(
                            url = url,
                            title = title,
                            twitterMode = twitterMode,
                            quality = quality,
                            downloadSubtitles = downloadSubs,
                            gifFps = gifFps,
                            gifMaxWidth = gifWidth,
                        ),
                    )
                },
            )
        }
    }
}

@Composable
fun GifOptionsContent(
    label: String,
    detail: String,
    onSubmit: (fps: Int, maxWidth: Int) -> Unit,
    onCancel: () -> Unit,
) {
    val c = LocalHangarColors.current
    var gifFps by remember { mutableIntStateOf(24) }
    var gifWidth by remember { mutableIntStateOf(480) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "本地视频转高清 GIF",
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = c.textPrimary,
            )
            HzBadge(text = label, tone = HzBadgeTone.ACCENT)
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(4.dp),
            color = c.bgSubtle,
            border = BorderStroke(1.dp, c.borderSubtle),
        ) {
            Text(
                text = detail,
                style = MonoTabularStyle,
                color = c.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(10.dp),
            )
        }

        Text(text = "帧率 (FPS)", fontSize = 12.sp, color = c.textSecondary)
        HzSegmentedControl(
            options = listOf(15 to "15 FPS", 24 to "24 FPS", 30 to "30 FPS"),
            selected = gifFps,
            onSelect = { gifFps = it },
        )

        Text(text = "最大宽度", fontSize = 12.sp, color = c.textSecondary)
        HzSegmentedControl(
            options = listOf(360 to "360px", 480 to "480px", 640 to "640px"),
            selected = gifWidth,
            onSelect = { gifWidth = it },
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            HzOutlineButton(
                text = "取消",
                onClick = onCancel,
                modifier = Modifier.height(42.dp).weight(0.35f),
            )
            HzPrimaryButton(
                text = "开始保存",
                modifier = Modifier.weight(0.65f),
                onClick = { onSubmit(gifFps, gifWidth) },
            )
        }
    }
}
