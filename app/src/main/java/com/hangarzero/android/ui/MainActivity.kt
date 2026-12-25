package com.hangarzero.android.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hangarzero.android.HangarZeroApp
import com.hangarzero.android.core.AppSettings
import com.hangarzero.android.core.AppUpdater
import com.hangarzero.android.core.MediaStoreSaver
import com.hangarzero.android.core.UpdateUiState
import com.hangarzero.android.ui.components.HzBadge
import com.hangarzero.android.ui.components.HzBadgeTone
import com.hangarzero.android.ui.components.HzOutlineButton
import com.hangarzero.android.ui.components.HzPrimaryButton
import com.hangarzero.android.ui.screens.SettingsScreen
import com.hangarzero.android.ui.screens.TasksScreen
import com.hangarzero.android.ui.screens.WorkbenchScreen
import com.hangarzero.android.ui.theme.HangarZeroTheme
import com.hangarzero.android.ui.theme.LocalHangarColors
import com.hangarzero.android.ui.theme.MonoTabularStyle

class MainActivity : ComponentActivity() {
    private var activeTab by mutableIntStateOf(0)

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { /* User may decline; foreground service still runs. */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        activeTab = intent?.getIntExtra(EXTRA_INITIAL_TAB, 0) ?: 0
        requestNotificationPermissionIfNeeded()

        val hzApp = application as HangarZeroApp
        handleUpdateIntent(intent, hzApp)

        setContent {
            val settings by hzApp.settingsRepository.settingsFlow.collectAsStateWithLifecycle(
                initialValue = AppSettings(),
            )
            val tasks by hzApp.taskRepository.tasks.collectAsStateWithLifecycle()
            val updateState by hzApp.appUpdater.state.collectAsStateWithLifecycle()
            val dismissedToBackground by hzApp.appUpdater.dismissedToBackground.collectAsStateWithLifecycle()
            val activeCount = tasks.count { !it.status.isTerminal }

            LaunchedEffect(Unit) {
                hzApp.appUpdater.checkForUpdates(silent = true)
            }

            HangarZeroTheme(themeMode = settings.themeMode) {
                val c = LocalHangarColors.current
                Scaffold(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(c.bgCanvas),
                    containerColor = c.bgCanvas,
                    bottomBar = {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            HorizontalDivider(thickness = 1.dp, color = c.borderSubtle)
                            NavigationBar(
                                containerColor = c.bgSurface,
                                tonalElevation = 0.dp,
                            ) {
                                val navColors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = c.accent,
                                    selectedTextColor = c.accent,
                                    unselectedIconColor = c.textMuted,
                                    unselectedTextColor = c.textMuted,
                                    indicatorColor = Color.Transparent,
                                )

                                NavigationBarItem(
                                    selected = activeTab == 0,
                                    onClick = { activeTab = 0 },
                                    colors = navColors,
                                    icon = {
                                        Icon(
                                            imageVector = Icons.Outlined.Dashboard,
                                            contentDescription = "工作台",
                                            modifier = Modifier.size(20.dp),
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = "工作台",
                                            fontSize = 11.sp,
                                            fontWeight = if (activeTab == 0) FontWeight.Medium else FontWeight.Normal,
                                        )
                                    },
                                )

                                NavigationBarItem(
                                    selected = activeTab == 1,
                                    onClick = { activeTab = 1 },
                                    colors = navColors,
                                    icon = {
                                        BadgedBox(
                                            badge = {
                                                if (activeCount > 0) {
                                                    Badge(
                                                        containerColor = c.accent,
                                                        contentColor = c.accentOn,
                                                    ) {
                                                        Text(text = activeCount.toString(), fontSize = 10.sp)
                                                    }
                                                }
                                            },
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.SwapVert,
                                                contentDescription = "任务",
                                                modifier = Modifier.size(20.dp),
                                            )
                                        }
                                    },
                                    label = {
                                        Text(
                                            text = "任务",
                                            fontSize = 11.sp,
                                            fontWeight = if (activeTab == 1) FontWeight.Medium else FontWeight.Normal,
                                        )
                                    },
                                )

                                NavigationBarItem(
                                    selected = activeTab == 2,
                                    onClick = { activeTab = 2 },
                                    colors = navColors,
                                    icon = {
                                        Icon(
                                            imageVector = Icons.Outlined.Settings,
                                            contentDescription = "设置",
                                            modifier = Modifier.size(20.dp),
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = "设置",
                                            fontSize = 11.sp,
                                            fontWeight = if (activeTab == 2) FontWeight.Medium else FontWeight.Normal,
                                        )
                                    },
                                )
                            }
                        }
                    },
                ) { innerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding),
                    ) {
                        when (activeTab) {
                            0 -> WorkbenchScreen(onTaskSubmitted = { activeTab = 1 })
                            1 -> TasksScreen(taskRepository = hzApp.taskRepository)
                            else -> SettingsScreen(
                                settings = settings,
                                settingsRepository = hzApp.settingsRepository,
                                engineManager = hzApp.engineManager,
                                appUpdater = hzApp.appUpdater,
                            )
                        }
                    }
                }

                // Minimalist update dialog decoupled from progress emissions via dismissedToBackground.
                val showUpdateDialog = AppUpdater.shouldShowUpdateDialog(
                    state = updateState,
                    dismissedToBackground = dismissedToBackground,
                )
                if (showUpdateDialog) {
                    Dialog(onDismissRequest = { hzApp.appUpdater.dismissToBackground() }) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(8.dp),
                            color = c.bgSurface,
                            border = BorderStroke(1.dp, c.borderSubtle),
                            tonalElevation = 0.dp,
                            shadowElevation = 0.dp,
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                when (val st = updateState) {
                                    is UpdateUiState.Available -> {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Text(
                                                text = "发现新版本",
                                                fontSize = 15.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = c.textPrimary,
                                            )
                                            HzBadge(
                                                text = "v${st.manifest.versionName}",
                                                tone = HzBadgeTone.ACCENT,
                                            )
                                        }
                                        if (st.manifest.changelog.isNotBlank()) {
                                            Text(
                                                text = st.manifest.changelog,
                                                fontSize = 12.sp,
                                                color = c.textSecondary,
                                            )
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            HzOutlineButton(
                                                text = "稍后",
                                                modifier = Modifier.weight(0.4f).height(40.dp),
                                                onClick = { hzApp.appUpdater.dismissToBackground() },
                                            )
                                            HzPrimaryButton(
                                                text = "立即更新",
                                                modifier = Modifier.weight(0.6f).height(40.dp),
                                                onClick = {
                                                    hzApp.appUpdater.startBackgroundDownload(
                                                        st.manifest,
                                                        st.prefixes,
                                                    )
                                                },
                                            )
                                        }
                                    }

                                    is UpdateUiState.Downloading -> {
                                        Text(
                                            text = "正在下载 v${st.manifest.versionName}",
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = c.textPrimary,
                                        )
                                        LinearProgressIndicator(
                                            progress = { (st.progress / 100f).coerceIn(0f, 1f) },
                                            modifier = Modifier.fillMaxWidth().height(3.dp),
                                            color = c.accent,
                                            trackColor = c.bgSubtle,
                                        )
                                        Text(
                                            text = if (st.totalBytes > 0) {
                                                "${String.format("%.1f%%", st.progress)} · ${MediaStoreSaver.formatBytes(st.downloadedBytes)} / ${MediaStoreSaver.formatBytes(st.totalBytes)}"
                                            } else {
                                                "已下载 ${MediaStoreSaver.formatBytes(st.downloadedBytes)}"
                                            },
                                            style = MonoTabularStyle,
                                            color = c.textSecondary,
                                        )
                                        Text(
                                            text = "当前节点: ${st.activeSource}",
                                            style = MonoTabularStyle,
                                            color = c.textMuted,
                                        )
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            HzOutlineButton(
                                                text = "取消",
                                                modifier = Modifier.weight(0.38f).height(38.dp),
                                                contentColor = c.danger,
                                                onClick = { hzApp.appUpdater.cancelDownload() },
                                            )
                                            HzOutlineButton(
                                                text = "后台继续",
                                                modifier = Modifier.weight(0.62f).height(38.dp),
                                                onClick = { hzApp.appUpdater.dismissToBackground() },
                                            )
                                        }
                                    }

                                    is UpdateUiState.ReadyToInstall -> {
                                        Text(
                                            text = "更新包已校验完成",
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = c.textPrimary,
                                        )
                                        Text(
                                            text = if (st.needsInstallPermission) {
                                                "请在系统设置中允许 Hangar Zero「安装未知应用」，返回后点击立即安装。"
                                            } else {
                                                "v${st.manifest.versionName} 已通过 SHA-256 完整性校验，可直接覆盖安装。"
                                            },
                                            fontSize = 12.sp,
                                            color = c.textSecondary,
                                        )
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            HzOutlineButton(
                                                text = "稍后",
                                                modifier = Modifier.weight(0.4f).height(40.dp),
                                                onClick = { hzApp.appUpdater.dismissToBackground() },
                                            )
                                            HzPrimaryButton(
                                                text = "立即安装",
                                                modifier = Modifier.weight(0.6f).height(40.dp),
                                                onClick = {
                                                    hzApp.appUpdater.launchApkInstall(
                                                        this@MainActivity,
                                                        st.apkFilePath,
                                                    )
                                                },
                                            )
                                        }
                                    }

                                    else -> Unit
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.hasExtra(EXTRA_INITIAL_TAB)) {
            activeTab = intent.getIntExtra(EXTRA_INITIAL_TAB, activeTab)
        }
        handleUpdateIntent(intent, application as HangarZeroApp)
    }

    private fun handleUpdateIntent(intent: Intent?, hzApp: HangarZeroApp) {
        if (intent == null) return
        val installPath = intent.getStringExtra(EXTRA_INSTALL_APK_PATH)
        if (!installPath.isNullOrBlank()) {
            intent.removeExtra(EXTRA_INSTALL_APK_PATH)
            hzApp.appUpdater.launchApkInstall(this, installPath)
        }
        if (intent.getBooleanExtra(EXTRA_OPEN_UPDATE_DIALOG, false)) {
            intent.removeExtra(EXTRA_OPEN_UPDATE_DIALOG)
            hzApp.appUpdater.showUpdateDialog()
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    companion object {
        const val EXTRA_INITIAL_TAB = "extra_initial_tab"
        const val EXTRA_OPEN_UPDATE_DIALOG = "extra_open_update_dialog"
        const val EXTRA_INSTALL_APK_PATH = "extra_install_apk_path"
    }
}
