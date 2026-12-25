package com.hangarzero.android.service

import com.hangarzero.android.core.SavedMediaResult
import com.hangarzero.android.engine.SniffedStream
import com.hangarzero.android.engine.TwitterOutputMode
import java.io.Serializable
import java.util.UUID

enum class DownloadQuality(val key: String, val label: String) {
    BEST("best", "最高"),
    P1080("1080p", "1080p"),
    P720("720p", "720p"),
    AUDIO_MP3("audio_mp3", "仅 MP3"),
    AUDIO_M4A("audio_m4a", "仅 M4A");

    val isAudioOnly: Boolean
        get() = this == AUDIO_MP3 || this == AUDIO_M4A

    companion object {
        fun fromKey(key: String?): DownloadQuality = entries.firstOrNull { it.key == key } ?: BEST
    }
}

sealed interface TaskSpec : Serializable {
    val displayTitle: String

    data class DownloadUrl(
        val url: String,
        val title: String,
        val twitterMode: TwitterOutputMode = TwitterOutputMode.AUTO,
        val quality: DownloadQuality = DownloadQuality.BEST,
        val downloadSubtitles: Boolean = false,
        val gifFps: Int = 24,
        val gifMaxWidth: Int = 480,
    ) : TaskSpec {
        override val displayTitle: String
            get() = title
    }

    data class LocalVideoToGif(
        val videoUri: String,
        val title: String,
        val gifFps: Int = 24,
        val gifMaxWidth: Int = 480,
    ) : TaskSpec {
        override val displayTitle: String
            get() = title
    }

    data class DownloadSniffedStream(
        val originalUrl: String,
        val title: String,
        val stream: SniffedStream,
        val quality: DownloadQuality = DownloadQuality.BEST,
    ) : TaskSpec {
        override val displayTitle: String
            get() = title
    }
}

enum class TaskStatus(val label: String) {
    QUEUED("排队中"),
    RUNNING("执行中"),
    COMPLETED("已完成"),
    FAILED("失败"),
    CANCELLED("已取消");

    val isTerminal: Boolean
        get() = this == COMPLETED || this == FAILED || this == CANCELLED
}

data class TaskLogLine(
    val timestamp: String,
    val level: String,
    val text: String,
)

data class TaskItem(
    val id: String = "t-${UUID.randomUUID().toString().take(8)}",
    val title: String,
    val subtitle: String,
    val status: TaskStatus = TaskStatus.QUEUED,
    val progress: Float = 0f,
    val stage: String = "排队中",
    val message: String = "等待前台服务启动",
    val error: String? = null,
    val outputs: List<SavedMediaResult> = emptyList(),
    val logs: List<TaskLogLine> = emptyList(),
    val manualSniffSpec: TaskSpec.DownloadUrl? = null,
)
