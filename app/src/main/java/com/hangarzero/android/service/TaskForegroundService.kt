package com.hangarzero.android.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.hangarzero.android.HangarZeroApp
import com.hangarzero.android.R
import com.hangarzero.android.core.MediaStoreSaver
import com.hangarzero.android.engine.FormatFallbackException
import com.hangarzero.android.engine.ManualSniffRequiredException
import com.hangarzero.android.ui.MainActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class TaskForegroundService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val app: HangarZeroApp
        get() = application as HangarZeroApp

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL_TASK -> {
                val taskId = intent.getStringExtra(EXTRA_TASK_ID)
                if (!taskId.isNullOrBlank()) {
                    app.taskRepository.cancelTask(taskId)
                }
                if (!app.taskRepository.hasActiveTasks()) {
                    stopSelfSafely()
                }
            }

            ACTION_ENQUEUE_TASK -> {
                @Suppress("DEPRECATION")
                val spec = intent.getSerializableExtra(EXTRA_TASK_SPEC) as? TaskSpec
                if (spec != null) {
                    launchTask(spec)
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun launchTask(spec: TaskSpec) {
        val repo = app.taskRepository
        val task = repo.enqueue(spec)
        promoteForeground(task.id, task.title, "排队中", 0)

        val job = serviceScope.launch {
            repo.markRunning(task.id)
            repo.appendLog(task.id, "sys", "任务开始: ${task.title}")
            var lastNotifMs = 0L

            try {
                val settings = app.settingsRepository.currentSettings()
                val outputs = when (spec) {
                    is TaskSpec.DownloadUrl -> app.engineManager.executeDownloadTask(
                        taskId = task.id,
                        spec = spec,
                        settings = settings,
                        onProgress = { pct, stage, msg ->
                            repo.updateProgress(task.id, pct, stage, msg)
                            val now = System.currentTimeMillis()
                            if (now - lastNotifMs >= 450L || pct >= 99f) {
                                lastNotifMs = now
                                updateNotification(task.id, task.title, "$stage · $msg", pct.toInt())
                            }
                        },
                        onLog = { level, line -> repo.appendLog(task.id, level, line) },
                    )

                    is TaskSpec.LocalVideoToGif -> app.engineManager.executeLocalGifTask(
                        taskId = task.id,
                        spec = spec,
                        onProgress = { pct, stage, msg ->
                            repo.updateProgress(task.id, pct, stage, msg)
                            val now = System.currentTimeMillis()
                            if (now - lastNotifMs >= 450L || pct >= 99f) {
                                lastNotifMs = now
                                updateNotification(task.id, task.title, "$stage · $msg", pct.toInt())
                            }
                        },
                        onLog = { level, line -> repo.appendLog(task.id, level, line) },
                    )

                    is TaskSpec.DownloadSniffedStream -> app.engineManager.executeSniffedStreamTask(
                        taskId = task.id,
                        spec = spec,
                        settings = settings,
                        onProgress = { pct, stage, msg ->
                            repo.updateProgress(task.id, pct, stage, msg)
                            val now = System.currentTimeMillis()
                            if (now - lastNotifMs >= 450L || pct >= 99f) {
                                lastNotifMs = now
                                updateNotification(task.id, task.title, "$stage · $msg", pct.toInt())
                            }
                        },
                        onLog = { level, line -> repo.appendLog(task.id, level, line) },
                    )

                    is TaskSpec.BatchTextConvert -> app.engineManager.executeTextConvertTask(
                        taskId = task.id,
                        spec = spec,
                        onProgress = { pct, stage, msg ->
                            repo.updateProgress(task.id, pct, stage, msg)
                            val now = System.currentTimeMillis()
                            if (now - lastNotifMs >= 450L || pct >= 99f) {
                                lastNotifMs = now
                                updateNotification(task.id, task.title, "$stage · $msg", pct.toInt())
                            }
                        },
                        onLog = { level, line -> repo.appendLog(task.id, level, line) },
                    )

                    is TaskSpec.BatchFormatConvert -> app.engineManager.executeFormatConvertTask(
                        taskId = task.id,
                        spec = spec,
                        onProgress = { pct, stage, msg ->
                            repo.updateProgress(task.id, pct, stage, msg)
                            val now = System.currentTimeMillis()
                            if (now - lastNotifMs >= 450L || pct >= 99f) {
                                lastNotifMs = now
                                updateNotification(task.id, task.title, "$stage · $msg", pct.toInt())
                            }
                        },
                        onLog = { level, line -> repo.appendLog(task.id, level, line) },
                    )

                    is TaskSpec.VideoCompress -> app.engineManager.executeVideoCompressTask(
                        taskId = task.id,
                        spec = spec,
                        onProgress = { pct, stage, msg ->
                            repo.updateProgress(task.id, pct, stage, msg)
                            val now = System.currentTimeMillis()
                            if (now - lastNotifMs >= 450L || pct >= 99f) {
                                lastNotifMs = now
                                updateNotification(task.id, task.title, "$stage · $msg", pct.toInt())
                            }
                        },
                        onLog = { level, line -> repo.appendLog(task.id, level, line) },
                    )
                }
                val summaryOverride = when {
                    spec is TaskSpec.VideoCompress && outputs.firstOrNull()?.originalSizeBytes != null -> {
                        val first = outputs.first()
                        MediaStoreSaver.formatCompressionSummary(first.originalSizeBytes!!, first.sizeBytes)
                    }
                    spec is TaskSpec.BatchTextConvert -> {
                        val dest = if (spec.outputTreeUri != null) "所选目录" else "Download/HangarZero/TextConvert"
                        "已转码 ${outputs.size} 个文件至 $dest"
                    }
                    else -> null
                }
                repo.markCompleted(task.id, outputs, summaryOverride = summaryOverride)
                repo.appendLog(task.id, "sys", summaryOverride ?: "任务完成，共保存 ${outputs.size} 个文件")
                postResultNotification(task.title, summaryOverride ?: "已保存 ${outputs.size} 个文件至相册/媒体库")
            } catch (_: CancellationException) {
                repo.appendLog(task.id, "sys", "任务已中止")
            } catch (e: ManualSniffRequiredException) {
                val msg = e.message?.takeIf { it.isNotBlank() } ?: "需要手动触发播放"
                repo.markFailed(task.id, msg, manualSniffSpec = e.originalSpec)
                repo.appendLog(task.id, "warn", msg)
                postResultNotification(task.title, "静默嗅探超时，请打开页面手动触发播放")
            } catch (e: FormatFallbackException) {
                val msg = e.message?.takeIf { it.isNotBlank() } ?: "无损转封装不兼容"
                repo.markFailed(
                    taskId = task.id,
                    error = msg,
                    retryTaskSpec = e.retrySpec,
                    retryActionLabel = e.actionLabel,
                )
                repo.appendLog(task.id, "warn", msg)
                postResultNotification(task.title, "容器不兼容，可点击任务卡片一键转 AAC 重试")
            } catch (e: Exception) {
                val msg = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
                repo.markFailed(task.id, msg)
                repo.appendLog(task.id, "err", msg)
                postResultNotification(task.title, "失败: ${msg.take(80)}")
            } finally {
                repo.detachJob(task.id)
                if (!repo.hasActiveTasks()) {
                    stopSelfSafely()
                }
            }
        }

        repo.attachJob(task.id, job)
    }

    private fun promoteForeground(taskId: String, title: String, content: String, progress: Int) {
        val notification = buildProgressNotification(taskId, title, content, progress)
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID_ONGOING, notification, type)
    }

    private fun updateNotification(taskId: String, title: String, content: String, progress: Int) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(
            NOTIFICATION_ID_ONGOING,
            buildProgressNotification(taskId, title, content, progress),
        )
    }

    private fun postResultNotification(title: String, content: String) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                putExtra(MainActivity.EXTRA_INITIAL_TAB, 1)
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_hangar)
            .setContentTitle(title)
            .setContentText(content)
            .setAutoCancel(true)
            .setContentIntent(openIntent)
            .setSilent(true)
            .build()
        manager.notify((System.currentTimeMillis() % 100_000).toInt() + 100, notif)
    }

    private fun buildProgressNotification(
        taskId: String,
        title: String,
        content: String,
        progress: Int,
    ): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                putExtra(MainActivity.EXTRA_INITIAL_TAB, 1)
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val cancelIntent = PendingIntent.getService(
            this,
            taskId.hashCode(),
            Intent(this, TaskForegroundService::class.java).apply {
                action = ACTION_CANCEL_TASK
                putExtra(EXTRA_TASK_ID, taskId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_hangar)
            .setContentTitle(title)
            .setContentText("$content (${progress.coerceIn(0, 100)}%)")
            .setProgress(100, progress.coerceIn(0, 100), progress <= 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(openIntent)
            .addAction(0, getString(R.string.notif_action_cancel), cancelIntent)
            .build()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_channel_tasks),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.notif_channel_tasks_desc)
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun stopSelfSafely() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    companion object {
        const val CHANNEL_ID = "hangar_zero_tasks"
        const val NOTIFICATION_ID_ONGOING = 1001
        const val ACTION_ENQUEUE_TASK = "com.hangarzero.android.action.ENQUEUE_TASK"
        const val ACTION_CANCEL_TASK = "com.hangarzero.android.action.CANCEL_TASK"
        const val EXTRA_TASK_SPEC = "extra_task_spec"
        const val EXTRA_TASK_ID = "extra_task_id"

        fun enqueueTask(context: Context, spec: TaskSpec) {
            val intent = Intent(context, TaskForegroundService::class.java).apply {
                action = ACTION_ENQUEUE_TASK
                putExtra(EXTRA_TASK_SPEC, spec)
            }
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
