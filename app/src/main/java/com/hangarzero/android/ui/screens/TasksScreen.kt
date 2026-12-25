package com.hangarzero.android.ui.screens

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hangarzero.android.core.MediaStoreSaver
import com.hangarzero.android.core.SavedMediaResult
import com.hangarzero.android.service.TaskForegroundService
import com.hangarzero.android.service.TaskItem
import com.hangarzero.android.service.TaskRepository
import com.hangarzero.android.service.TaskSpec
import com.hangarzero.android.service.TaskStatus
import com.hangarzero.android.ui.ManualSniffActivity
import com.hangarzero.android.ui.components.HzBadge
import com.hangarzero.android.ui.components.HzBadgeTone
import com.hangarzero.android.ui.components.HzCard
import com.hangarzero.android.ui.components.HzOutlineButton
import com.hangarzero.android.ui.theme.LocalHangarColors
import com.hangarzero.android.ui.theme.MonoTabularStyle

@Composable
fun TasksScreen(taskRepository: TaskRepository) {
    val c = LocalHangarColors.current
    val context = LocalContext.current
    val tasks by taskRepository.tasks.collectAsStateWithLifecycle()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        text = "任务",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = c.textPrimary,
                    )
                    Text(
                        text = "前台服务保活，点击卡片可展开原始日志",
                        fontSize = 12.sp,
                        color = c.textSecondary,
                    )
                }
                if (tasks.any { it.status.isTerminal }) {
                    HzOutlineButton(
                        text = "清理已完成",
                        onClick = { taskRepository.clearFinished() },
                    )
                }
            }
        }

        if (tasks.isEmpty()) {
            item {
                HzCard(contentPadding = PaddingValues(24.dp)) {
                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text(
                            text = "暂无任务。可从工作台粘贴链接，或在其他 App 点「分享 → Hangar Zero」。",
                            fontSize = 12.sp,
                            color = c.textMuted,
                        )
                    }
                }
            }
        }

        items(items = tasks, key = { it.id }) { item ->
            TaskCard(
                item = item,
                onCancel = { taskRepository.cancelTask(item.id) },
                onShare = { media -> shareMedia(context, media) },
                onPreview = { media -> previewMedia(context, media) },
                onManualSniff = { spec -> ManualSniffActivity.start(context, spec) },
                onRetry = { spec -> TaskForegroundService.enqueueTask(context, spec) },
            )
        }
    }
}

@Composable
private fun TaskCard(
    item: TaskItem,
    onCancel: () -> Unit,
    onShare: (SavedMediaResult) -> Unit,
    onPreview: (SavedMediaResult) -> Unit,
    onManualSniff: (TaskSpec.DownloadUrl) -> Unit,
    onRetry: (TaskSpec) -> Unit,
) {
    val c = LocalHangarColors.current
    var expanded by remember(item.id) { mutableStateOf(item.status == TaskStatus.FAILED) }

    val tone = when (item.status) {
        TaskStatus.COMPLETED -> HzBadgeTone.SUCCESS
        TaskStatus.FAILED -> HzBadgeTone.DANGER
        TaskStatus.RUNNING -> HzBadgeTone.ACCENT
        TaskStatus.QUEUED, TaskStatus.CANCELLED -> HzBadgeTone.NEUTRAL
    }

    HzCard(onClick = { expanded = !expanded }) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = item.title,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = c.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                HzBadge(text = item.status.label, tone = tone)
            }
            Text(
                text = String.format("%.0f%%", item.progress),
                style = MonoTabularStyle,
                color = c.textSecondary,
                fontWeight = FontWeight.Medium,
            )
        }

        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = item.subtitle,
            style = MonoTabularStyle,
            color = c.textMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )

        Spacer(modifier = Modifier.height(8.dp))
        LinearProgressIndicator(
            progress = { (item.progress / 100f).coerceIn(0f, 1f) },
            modifier = Modifier
                .fillMaxWidth()
                .height(3.dp),
            color = when (item.status) {
                TaskStatus.FAILED -> c.danger
                TaskStatus.COMPLETED -> c.success
                else -> c.accent
            },
            trackColor = c.bgSubtle,
        )

        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "${item.stage} · ${item.message}",
                fontSize = 11.sp,
                color = if (item.status == TaskStatus.FAILED) c.danger else c.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (!item.status.isTerminal) {
                Spacer(modifier = Modifier.padding(4.dp))
                HzOutlineButton(
                    text = "取消",
                    onClick = onCancel,
                    contentColor = c.danger,
                )
            }
        }

        if (item.manualSniffSpec != null) {
            Spacer(modifier = Modifier.height(8.dp))
            HzOutlineButton(
                text = "打开页面手动触发播放",
                onClick = { onManualSniff(item.manualSniffSpec) },
                modifier = Modifier.fillMaxWidth(),
                contentColor = c.accent,
            )
        }

        if (item.retryTaskSpec != null && !item.retryActionLabel.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(8.dp))
            HzOutlineButton(
                text = item.retryActionLabel,
                onClick = { onRetry(item.retryTaskSpec) },
                modifier = Modifier.fillMaxWidth(),
                contentColor = c.accent,
            )
        }

        if (item.outputs.isNotEmpty()) {
            Spacer(modifier = Modifier.height(10.dp))
            item.outputs.forEach { media ->
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    shape = RoundedCornerShape(4.dp),
                    color = c.bgSubtle,
                    border = BorderStroke(1.dp, c.borderSubtle),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = media.displayName,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = c.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = if (media.originalSizeBytes != null && media.originalSizeBytes > 0L) {
                                    MediaStoreSaver.formatCompressionSummary(
                                        media.originalSizeBytes,
                                        media.sizeBytes,
                                    )
                                } else {
                                    MediaStoreSaver.formatBytes(media.sizeBytes)
                                },
                                style = MonoTabularStyle,
                                color = c.textMuted,
                            )
                        }
                        HzOutlineButton(text = "预览", onClick = { onPreview(media) })
                        HzOutlineButton(
                            text = "转发",
                            onClick = { onShare(media) },
                            contentColor = c.accent,
                        )
                    }
                }
            }
        }

        if (expanded) {
            Spacer(modifier = Modifier.height(10.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 180.dp)
                    .background(c.bgSubtle, RoundedCornerShape(4.dp))
                    .verticalScroll(rememberScrollState())
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (item.logs.isEmpty()) {
                    Text(text = "暂无日志输出", style = MonoTabularStyle, color = c.textMuted)
                } else {
                    item.logs.forEach { log ->
                        val color = when (log.level) {
                            "ERR", "ERROR" -> c.danger
                            "WARN" -> c.textPrimary
                            else -> c.textSecondary
                        }
                        Text(
                            text = "${log.timestamp} [${log.level}] ${log.text}",
                            style = MonoTabularStyle,
                            color = color,
                        )
                    }
                }
            }
        }
    }
}

private fun shareMedia(context: Context, media: SavedMediaResult) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = media.mimeType
        putExtra(Intent.EXTRA_STREAM, media.parsedUri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, "转发到"))
}

private fun previewMedia(context: Context, media: SavedMediaResult) {
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(media.parsedUri, media.mimeType)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching { context.startActivity(intent) }
}
