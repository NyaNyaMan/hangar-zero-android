package com.hangarzero.android.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hangarzero.android.HangarZeroApp
import com.hangarzero.android.core.AppSettings
import com.hangarzero.android.core.UrlExtractor
import com.hangarzero.android.service.TaskForegroundService
import com.hangarzero.android.service.TaskSpec
import com.hangarzero.android.ui.components.HzOutlineButton
import com.hangarzero.android.ui.screens.GifOptionsContent
import com.hangarzero.android.ui.screens.UrlOptionsContent
import com.hangarzero.android.ui.theme.HangarZeroTheme
import com.hangarzero.android.ui.theme.LocalHangarColors

class ShareSheetActivity : ComponentActivity() {

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val sharedPayload = parseIncomingIntent(intent)
        val hzApp = application as HangarZeroApp

        setContent {
            val settings by hzApp.settingsRepository.settingsFlow.collectAsStateWithLifecycle(
                initialValue = AppSettings(),
            )

            HangarZeroTheme(themeMode = settings.themeMode) {
                val c = LocalHangarColors.current
                val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

                ModalBottomSheet(
                    onDismissRequest = { finish() },
                    sheetState = sheetState,
                    containerColor = c.bgSurface,
                    tonalElevation = 0.dp,
                    shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp),
                ) {
                    when (sharedPayload) {
                        is SharedPayload.Url -> {
                            UrlOptionsContent(
                                url = sharedPayload.cleanUrl,
                                onSubmit = { spec ->
                                    TaskForegroundService.enqueueTask(this@ShareSheetActivity, spec)
                                    Toast.makeText(
                                        this@ShareSheetActivity,
                                        "已加入后台任务队列",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                    finish()
                                },
                                onCancel = { finish() },
                            )
                        }

                        is SharedPayload.Video -> {
                            GifOptionsContent(
                                label = "系统分享视频",
                                detail = sharedPayload.uri.lastPathSegment ?: sharedPayload.uri.toString(),
                                onSubmit = { fps, maxWidth ->
                                    TaskForegroundService.enqueueTask(
                                        this@ShareSheetActivity,
                                        TaskSpec.LocalVideoToGif(
                                            videoUri = sharedPayload.uri.toString(),
                                            title = "分享视频转 GIF",
                                            gifFps = fps,
                                            gifMaxWidth = maxWidth,
                                        ),
                                    )
                                    Toast.makeText(
                                        this@ShareSheetActivity,
                                        "已转入后台转换 GIF",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                    finish()
                                },
                                onCancel = { finish() },
                            )
                        }

                        is SharedPayload.Invalid -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp)
                                    .padding(bottom = 24.dp),
                            ) {
                                Text(
                                    text = "未识别到可用内容",
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = c.textPrimary,
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = sharedPayload.reason,
                                    fontSize = 12.sp,
                                    color = c.textSecondary,
                                )
                                Spacer(modifier = Modifier.height(14.dp))
                                HzOutlineButton(
                                    text = "关闭",
                                    modifier = Modifier.fillMaxWidth().height(40.dp),
                                    onClick = { finish() },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    private fun parseIncomingIntent(intent: Intent?): SharedPayload {
        if (intent?.action != Intent.ACTION_SEND) {
            return SharedPayload.Invalid("不支持的启动方式")
        }
        val type = intent.type.orEmpty()
        return when {
            type.startsWith("video/") -> {
                val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                if (uri != null) SharedPayload.Video(uri)
                else SharedPayload.Invalid("未能获取分享的视频文件 URI")
            }

            type == "text/plain" -> {
                val rawText = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
                val extracted = UrlExtractor.extractUrl(rawText)
                if (extracted != null) SharedPayload.Url(extracted)
                else SharedPayload.Invalid("未在分享文本中找到有效的 http(s):// 链接")
            }

            else -> SharedPayload.Invalid("仅支持分享链接 (text/plain) 或视频 (video/*)")
        }
    }

    private sealed interface SharedPayload {
        data class Url(val cleanUrl: String) : SharedPayload
        data class Video(val uri: Uri) : SharedPayload
        data class Invalid(val reason: String) : SharedPayload
    }
}
