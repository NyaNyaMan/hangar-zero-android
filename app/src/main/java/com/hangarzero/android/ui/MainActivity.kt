package com.hangarzero.android.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hangarzero.android.HangarZeroApp
import com.hangarzero.android.core.AppSettings
import com.hangarzero.android.ui.screens.SettingsScreen
import com.hangarzero.android.ui.screens.TasksScreen
import com.hangarzero.android.ui.screens.WorkbenchScreen
import com.hangarzero.android.ui.theme.HangarZeroTheme
import com.hangarzero.android.ui.theme.LocalHangarColors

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

        setContent {
            val settings by hzApp.settingsRepository.settingsFlow.collectAsStateWithLifecycle(
                initialValue = AppSettings(),
            )
            val tasks by hzApp.taskRepository.tasks.collectAsStateWithLifecycle()
            val activeCount = tasks.count { !it.status.isTerminal }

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
                            )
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
    }
}
