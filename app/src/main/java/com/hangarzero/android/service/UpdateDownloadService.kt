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
import com.hangarzero.android.core.UpdateDownloadResult
import com.hangarzero.android.core.UpdateManifest
import com.hangarzero.android.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

class UpdateDownloadService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cancelled = AtomicBoolean(false)

    @Volatile
    private var activeJob: Job? = null

    @Volatile
    private var activeVersionCode: Int? = null

    private val app: HangarZeroApp
        get() = application as HangarZeroApp

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL_UPDATE -> {
                cancelled.set(true)
                activeJob?.cancel()
                val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                manager.cancel(NOTIFICATION_ID_RESULT)
                stopSelfSafely()
            }

            ACTION_START_UPDATE -> {
                @Suppress("DEPRECATION")
                val manifest = intent.getSerializableExtra(EXTRA_MANIFEST) as? UpdateManifest
                val prefixes = intent.getStringArrayListExtra(EXTRA_PREFIXES)?.toList().orEmpty()
                if (manifest == null) {
                    stopSelfSafely()
                    return START_NOT_STICKY
                }
                startUpdateDownload(manifest, prefixes)
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        cancelled.set(true)
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startUpdateDownload(manifest: UpdateManifest, prefixes: List<String>) {
        // Re-entrancy guard: ignore duplicate requests while the same version is downloading.
        if (activeJob?.isActive == true && activeVersionCode == manifest.versionCode) {
            return
        }
        if (activeJob?.isActive == true) {
            return
        }

        cancelled.set(false)
        activeVersionCode = manifest.versionCode

        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.cancel(NOTIFICATION_ID_RESULT)
        promoteForeground(
            buildProgressNotification(
                versionName = manifest.versionName,
                progressPct = 0,
                downloadedBytes = 0L,
                totalBytes = -1L,
                activeSource = "准备中",
            ),
        )

        var lastNotifMs = 0L
        var lastNotifPct = -1

        val job = serviceScope.launch {
            try {
                val result = app.appUpdater.executeDownloadInService(
                    manifest = manifest,
                    prefixes = prefixes,
                    isCancelled = { cancelled.get() },
                    onProgress = { pct, downloaded, total, source ->
                        val pctInt = pct.toInt().coerceIn(0, 100)
                        val now = System.currentTimeMillis()
                        if (now - lastNotifMs >= 500L ||
                            pctInt != lastNotifPct ||
                            (total > 0L && downloaded >= total)
                        ) {
                            lastNotifMs = now
                            lastNotifPct = pctInt
                            manager.notify(
                                NOTIFICATION_ID_ONGOING,
                                buildProgressNotification(
                                    versionName = manifest.versionName,
                                    progressPct = pctInt,
                                    downloadedBytes = downloaded,
                                    totalBytes = total,
                                    activeSource = source,
                                ),
                            )
                        }
                    },
                )

                when (result) {
                    is UpdateDownloadResult.Ready -> {
                        ServiceCompat.stopForeground(this@UpdateDownloadService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                        postReadyNotification(manifest.versionName, result.apkFilePath)
                    }

                    is UpdateDownloadResult.Failed -> {
                        ServiceCompat.stopForeground(this@UpdateDownloadService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                        postFailedNotification(manifest.versionName, result.message)
                    }

                    is UpdateDownloadResult.Cancelled,
                    is UpdateDownloadResult.AlreadyRunning,
                    -> {
                        ServiceCompat.stopForeground(this@UpdateDownloadService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    }
                }
            } finally {
                activeVersionCode = null
                activeJob = null
                stopSelfSafely()
            }
        }
        activeJob = job
    }

    private fun promoteForeground(notification: Notification) {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID_ONGOING, notification, type)
    }

    private fun buildProgressNotification(
        versionName: String,
        progressPct: Int,
        downloadedBytes: Long,
        totalBytes: Long,
        activeSource: String,
    ): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            NOTIFICATION_ID_ONGOING,
            Intent(this, MainActivity::class.java).apply {
                putExtra(MainActivity.EXTRA_OPEN_UPDATE_DIALOG, true)
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val cancelIntent = PendingIntent.getService(
            this,
            NOTIFICATION_ID_ONGOING + 10,
            Intent(this, UpdateDownloadService::class.java).apply {
                action = ACTION_CANCEL_UPDATE
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val sizeText = if (totalBytes > 0L) {
            "$progressPct% · ${MediaStoreSaver.formatBytes(downloadedBytes)} / ${MediaStoreSaver.formatBytes(totalBytes)}"
        } else if (downloadedBytes > 0L) {
            "已下载 ${MediaStoreSaver.formatBytes(downloadedBytes)}"
        } else {
            "正在连接镜像节点..."
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_hangar)
            .setContentTitle("正在下载更新 v$versionName")
            .setContentText("$sizeText · $activeSource")
            .setProgress(100, progressPct.coerceIn(0, 100), totalBytes <= 0L)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(openIntent)
            .addAction(0, getString(R.string.notif_action_cancel), cancelIntent)
            .build()
    }

    private fun postReadyNotification(versionName: String, apkFilePath: String) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val installIntent = PendingIntent.getActivity(
            this,
            NOTIFICATION_ID_RESULT,
            Intent(this, MainActivity::class.java).apply {
                putExtra(MainActivity.EXTRA_INSTALL_APK_PATH, apkFilePath)
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_hangar)
            .setContentTitle("更新已就绪，点击安装")
            .setContentText("Hangar Zero v$versionName 已通过 SHA-256 校验")
            .setAutoCancel(true)
            .setContentIntent(installIntent)
            .setSilent(true)
            .build()
        manager.notify(NOTIFICATION_ID_RESULT, notif)
    }

    private fun postFailedNotification(versionName: String, message: String) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val openIntent = PendingIntent.getActivity(
            this,
            NOTIFICATION_ID_RESULT + 1,
            Intent(this, MainActivity::class.java).apply {
                putExtra(MainActivity.EXTRA_INITIAL_TAB, 2)
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_hangar)
            .setContentTitle("更新 v$versionName 下载失败")
            .setContentText(message.take(100))
            .setAutoCancel(true)
            .setContentIntent(openIntent)
            .setSilent(true)
            .build()
        manager.notify(NOTIFICATION_ID_RESULT, notif)
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_channel_updates),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.notif_channel_updates_desc)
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
        const val CHANNEL_ID = "hangar_zero_updates"
        const val NOTIFICATION_ID_ONGOING = 1002
        const val NOTIFICATION_ID_RESULT = 1003
        const val ACTION_START_UPDATE = "com.hangarzero.android.action.START_UPDATE"
        const val ACTION_CANCEL_UPDATE = "com.hangarzero.android.action.CANCEL_UPDATE"
        const val EXTRA_MANIFEST = "extra_update_manifest"
        const val EXTRA_PREFIXES = "extra_update_prefixes"

        fun startDownload(context: Context, manifest: UpdateManifest, prefixes: List<String>) {
            val intent = Intent(context, UpdateDownloadService::class.java).apply {
                action = ACTION_START_UPDATE
                putExtra(EXTRA_MANIFEST, manifest)
                putStringArrayListExtra(EXTRA_PREFIXES, ArrayList(prefixes))
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun cancelDownload(context: Context) {
            val intent = Intent(context, UpdateDownloadService::class.java).apply {
                action = ACTION_CANCEL_UPDATE
            }
            runCatching { context.startService(intent) }
        }
    }
}
