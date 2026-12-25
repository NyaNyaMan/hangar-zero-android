package com.hangarzero.android.service

import com.hangarzero.android.core.SavedMediaResult
import com.hangarzero.android.engine.EngineManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

class TaskRepository(private val engineManager: EngineManager) {
    private val _tasks = MutableStateFlow<List<TaskItem>>(emptyList())
    val tasks: StateFlow<List<TaskItem>> = _tasks.asStateFlow()

    private val runningJobs = ConcurrentHashMap<String, Job>()
    private val timeFormat = ThreadLocal.withInitial {
        SimpleDateFormat("HH:mm:ss", Locale.US)
    }

    fun enqueue(spec: TaskSpec): TaskItem {
        val subtitle = when (spec) {
            is TaskSpec.DownloadUrl -> spec.url
            is TaskSpec.LocalVideoToGif -> "${spec.gifFps} FPS · 最大 ${spec.gifMaxWidth}px"
            is TaskSpec.DownloadSniffedStream -> "嗅探 ${spec.stream.priority.label} · ${spec.originalUrl}"
            is TaskSpec.BatchTextConvert -> "${spec.files.size} 个文件 → ${spec.targetEncoding.label}"
            is TaskSpec.BatchFormatConvert -> when (spec.mode) {
                com.hangarzero.android.engine.FormatConvertMode.VIDEO_REMUX ->
                    "${spec.fileUris.size} 个视频 → ${spec.videoFormat.label}"
                com.hangarzero.android.engine.FormatConvertMode.AUDIO_EXTRACT ->
                    "${spec.fileUris.size} 个文件 → ${spec.audioFormat.label}"
                com.hangarzero.android.engine.FormatConvertMode.IMAGE_CONVERT ->
                    "${spec.fileUris.size} 张图片 → ${spec.imageFormat.label}"
            }
            is TaskSpec.VideoCompress ->
                "${spec.codec.label} · ${spec.qualityPreset.label} · ${spec.resolutionCap.label}"
        }
        val item = TaskItem(
            title = spec.displayTitle,
            subtitle = subtitle,
        )
        _tasks.update { listOf(item) + it }
        return item
    }

    fun attachJob(taskId: String, job: Job) {
        runningJobs[taskId] = job
    }

    fun detachJob(taskId: String) {
        runningJobs.remove(taskId)
    }

    fun hasActiveTasks(): Boolean = _tasks.value.any { !it.status.isTerminal }

    fun activeTaskCount(): Int = _tasks.value.count { !it.status.isTerminal }

    fun getTask(taskId: String): TaskItem? = _tasks.value.firstOrNull { it.id == taskId }

    fun markRunning(taskId: String) {
        updateTask(taskId) {
            it.copy(status = TaskStatus.RUNNING, stage = "启动中", message = "正在调度任务")
        }
    }

    fun updateProgress(taskId: String, progress: Float, stage: String, message: String) {
        updateTask(taskId) {
            if (it.status.isTerminal) it
            else it.copy(
                status = TaskStatus.RUNNING,
                progress = progress.coerceIn(0f, 100f),
                stage = stage,
                message = message,
            )
        }
    }

    fun appendLog(taskId: String, level: String, text: String) {
        val ts = timeFormat.get()?.format(Date()).orEmpty()
        val entry = TaskLogLine(timestamp = ts, level = level.uppercase(Locale.US), text = text)
        updateTask(taskId) { item ->
            val next = if (item.logs.size >= MAX_LOGS) {
                item.logs.drop(1) + entry
            } else {
                item.logs + entry
            }
            item.copy(logs = next)
        }
    }

    fun markCompleted(
        taskId: String,
        outputs: List<SavedMediaResult>,
        summaryOverride: String? = null,
    ) {
        updateTask(taskId) {
            it.copy(
                status = TaskStatus.COMPLETED,
                progress = 100f,
                stage = "已完成",
                message = summaryOverride ?: "已保存 ${outputs.size} 个文件到系统相册/媒体库",
                outputs = outputs,
                retryTaskSpec = null,
                retryActionLabel = null,
            )
        }
    }

    fun markFailed(
        taskId: String,
        error: String,
        manualSniffSpec: TaskSpec.DownloadUrl? = null,
        retryTaskSpec: TaskSpec? = null,
        retryActionLabel: String? = null,
    ) {
        updateTask(taskId) {
            if (it.status == TaskStatus.CANCELLED) it
            else it.copy(
                status = TaskStatus.FAILED,
                stage = "失败",
                message = error,
                error = error,
                manualSniffSpec = manualSniffSpec,
                retryTaskSpec = retryTaskSpec,
                retryActionLabel = retryActionLabel,
            )
        }
    }

    fun cancelTask(taskId: String) {
        updateTask(taskId) {
            if (it.status.isTerminal) it
            else it.copy(
                status = TaskStatus.CANCELLED,
                stage = "已取消",
                message = "用户取消了任务",
            )
        }
        appendLog(taskId, "sys", "已请求取消任务")
        engineManager.cancelActiveTask(taskId)
        runningJobs.remove(taskId)?.cancel()
    }

    fun clearFinished() {
        _tasks.update { list -> list.filterNot { it.status.isTerminal } }
    }

    private fun updateTask(taskId: String, transform: (TaskItem) -> TaskItem) {
        _tasks.update { list ->
            list.map { item -> if (item.id == taskId) transform(item) else item }
        }
    }

    private companion object {
        const val MAX_LOGS = 300
    }
}
