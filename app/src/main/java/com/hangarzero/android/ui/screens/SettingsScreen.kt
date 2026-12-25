package com.hangarzero.android.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hangarzero.android.BuildConfig
import com.hangarzero.android.core.AppSettings
import com.hangarzero.android.core.AppUpdater
import com.hangarzero.android.core.MediaStoreSaver
import com.hangarzero.android.core.ProxyMode
import com.hangarzero.android.core.SettingsRepository
import com.hangarzero.android.core.ThemeMode
import com.hangarzero.android.core.UpdateUiState
import com.hangarzero.android.engine.EngineManager
import com.hangarzero.android.ui.components.HzCard
import com.hangarzero.android.ui.components.HzOutlineButton
import com.hangarzero.android.ui.components.HzPrimaryButton
import com.hangarzero.android.ui.components.HzSegmentedControl
import com.hangarzero.android.ui.theme.LocalHangarColors
import com.hangarzero.android.ui.theme.MonoTabularStyle
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(
    settings: AppSettings,
    settingsRepository: SettingsRepository,
    engineManager: EngineManager,
    appUpdater: AppUpdater,
) {
    val c = LocalHangarColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val updateState by appUpdater.state.collectAsStateWithLifecycle()

    var proxyMode by remember(settings.proxyMode) { mutableStateOf(settings.proxyMode) }
    var proxyUrl by remember(settings.proxyUrl) { mutableStateOf(settings.proxyUrl) }
    var proxyNotice by remember { mutableStateOf<String?>(null) }

    var ytdlpVersion by remember { mutableStateOf("检测中...") }
    var pluginVersion by remember { mutableStateOf<String?>(null) }
    var ytdlpBusy by remember { mutableStateOf(false) }
    var ytdlpNotice by remember { mutableStateOf<String?>(null) }

    var cacheBytes by remember { mutableLongStateOf(0L) }
    var cacheNotice by remember { mutableStateOf<String?>(null) }

    var cookiesNotice by remember { mutableStateOf<String?>(null) }
    var cookiesError by remember { mutableStateOf<String?>(null) }

    val cookiesPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                cookiesNotice = null
                cookiesError = null
                try {
                    val name = settingsRepository.importCookiesFromUri(uri)
                    cookiesNotice = "已导入并启用 $name"
                } catch (e: Exception) {
                    cookiesError = e.message ?: "导入 cookies.txt 失败"
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        cacheBytes = engineManager.getTempCacheSizeBytes()
        pluginVersion = engineManager.installedPluginVersion()
        ytdlpVersion = engineManager.getYtDlpVersion()
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column {
                Text(
                    text = "设置",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = c.textPrimary,
                )
                Text(
                    text = "外观主题、代理透传、引擎更新与缓存管理",
                    fontSize = 12.sp,
                    color = c.textSecondary,
                )
            }
        }

        // Theme
        item {
            HzCard {
                Text(
                    text = "外观主题",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = c.textPrimary,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "浅灰 #F8F8F7 / 炭灰 #141415 双主题",
                    style = MonoTabularStyle,
                    color = c.textMuted,
                )
                Spacer(modifier = Modifier.height(10.dp))
                HzSegmentedControl(
                    options = ThemeMode.entries.map { it to it.label },
                    selected = settings.themeMode,
                    onSelect = { mode -> scope.launch { settingsRepository.setThemeMode(mode) } },
                )
            }
        }

        // Proxy
        item {
            HzCard {
                Text(
                    text = "网络代理",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = c.textPrimary,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "抓取 X / Twitter 或海外站点时自动透传给 yt-dlp --proxy",
                    fontSize = 11.sp,
                    color = c.textSecondary,
                )
                Spacer(modifier = Modifier.height(10.dp))
                HzSegmentedControl(
                    options = ProxyMode.entries.map { it to it.label },
                    selected = proxyMode,
                    onSelect = {
                        proxyMode = it
                        proxyNotice = null
                    },
                )
                if (proxyMode == ProxyMode.CUSTOM) {
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = proxyUrl,
                        onValueChange = {
                            proxyUrl = it
                            proxyNotice = null
                        },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        placeholder = {
                            Text(
                                text = "http://127.0.0.1:7890 或 socks5://127.0.0.1:7891",
                                style = MonoTabularStyle,
                                color = c.textMuted,
                            )
                        },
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
                }
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = proxyNotice.orEmpty(),
                        fontSize = 11.sp,
                        color = c.success,
                    )
                    HzPrimaryButton(
                        text = "保存代理配置",
                        onClick = {
                            scope.launch {
                                settingsRepository.saveProxy(proxyMode, proxyUrl)
                                proxyNotice = "已保存"
                            }
                        },
                    )
                }
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "国内平台自动绕过自定义代理",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = c.textPrimary,
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "开启自定义代理时，对 B 站、抖音、小红书、微博等国内域名自动传 --proxy \"\" 走直连",
                            fontSize = 11.sp,
                            color = c.textMuted,
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Switch(
                        checked = settings.bypassProxyForDomestic,
                        onCheckedChange = { enabled ->
                            scope.launch { settingsRepository.setBypassProxyForDomestic(enabled) }
                        },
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
        }

        // Cookies import card
        item {
            HzCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Cookies 文件（cookies.txt）",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = c.textPrimary,
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "导入 Netscape 格式 cookies.txt 应对 YouTube / X / B 站登录校验",
                            fontSize = 11.sp,
                            color = c.textSecondary,
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Switch(
                        checked = settings.cookiesEnabled && settings.hasImportedCookies,
                        enabled = settings.hasImportedCookies,
                        onCheckedChange = { enabled ->
                            scope.launch { settingsRepository.setCookiesEnabled(enabled) }
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = c.accentOn,
                            checkedTrackColor = c.accent,
                            uncheckedThumbColor = c.textMuted,
                            uncheckedTrackColor = c.bgSubtle,
                            uncheckedBorderColor = c.borderSubtle,
                        ),
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = if (settings.hasImportedCookies) {
                        "${settings.cookiesFileName} · 更新于 ${settings.cookiesUpdatedAt}"
                    } else {
                        "未导入"
                    },
                    style = MonoTabularStyle,
                    color = c.textMuted,
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    HzOutlineButton(
                        text = if (settings.hasImportedCookies) "重新导入" else "导入 cookies.txt",
                        onClick = {
                            cookiesPicker.launch(
                                arrayOf("text/plain", "text/*", "application/octet-stream"),
                            )
                        },
                    )
                    if (settings.hasImportedCookies) {
                        HzOutlineButton(
                            text = "清除",
                            contentColor = c.danger,
                            onClick = {
                                scope.launch {
                                    settingsRepository.clearCookies()
                                    cookiesNotice = "已清除 cookies.txt"
                                    cookiesError = null
                                }
                            },
                        )
                    }
                }
                if (cookiesNotice != null) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(text = cookiesNotice.orEmpty(), fontSize = 11.sp, color = c.success)
                }
                if (cookiesError != null) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(text = cookiesError.orEmpty(), fontSize = 11.sp, color = c.danger)
                }
            }
        }

        // Generic page WebView media sniffing fallback
        item {
            HzCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "通用页面媒体嗅探兜底",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = c.textPrimary,
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "仅在 yt-dlp 无法解析陌生/动态渲染页面时启用系统 WebView 捕获直链，不影响正常直通平台",
                            fontSize = 11.sp,
                            color = c.textSecondary,
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Switch(
                        checked = settings.enableWebSniffFallback,
                        onCheckedChange = { enabled ->
                            scope.launch { settingsRepository.setEnableWebSniffFallback(enabled) }
                        },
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
        }

        // yt-dlp update
        item {
            HzCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "yt-dlp 引擎",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = c.textPrimary,
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "本体: $ytdlpVersion · 规则插件: ${pluginVersion?.let { "v$it" } ?: "内置默认"}",
                            style = MonoTabularStyle,
                            color = c.textMuted,
                        )
                    }
                    HzOutlineButton(
                        text = if (ytdlpBusy) "更新中..." else "更新 yt-dlp",
                        enabled = !ytdlpBusy,
                        onClick = {
                            scope.launch {
                                ytdlpBusy = true
                                ytdlpNotice = null
                                try {
                                    ytdlpNotice = engineManager.updateYtDlp()
                                    ytdlpVersion = engineManager.getYtDlpVersion()
                                    pluginVersion = engineManager.installedPluginVersion()
                                } catch (e: Exception) {
                                    ytdlpNotice = "更新失败: ${e.message ?: "请检查网络或代理"}"
                                } finally {
                                    ytdlpBusy = false
                                }
                            }
                        },
                    )
                }
                if (ytdlpNotice != null) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = ytdlpNotice.orEmpty(),
                        fontSize = 11.sp,
                        color = if (ytdlpNotice?.startsWith("更新失败") == true) c.danger else c.success,
                    )
                }
            }
        }

        // Cache cleanup
        item {
            HzCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "临时缓存",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = c.textPrimary,
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "当前占用: ${MediaStoreSaver.formatBytes(cacheBytes)}",
                            style = MonoTabularStyle,
                            color = c.textMuted,
                        )
                    }
                    HzOutlineButton(
                        text = "清理缓存",
                        onClick = {
                            val freed = engineManager.clearTempCache()
                            cacheBytes = engineManager.getTempCacheSizeBytes()
                            cacheNotice = "已释放 ${MediaStoreSaver.formatBytes(freed)}"
                        },
                    )
                }
                if (cacheNotice != null) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(text = cacheNotice.orEmpty(), fontSize = 11.sp, color = c.success)
                }
            }
        }

        // App update card
        item {
            HzCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "应用更新（免代理多源）",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = c.textPrimary,
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "当前版本: v${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE})",
                            style = MonoTabularStyle,
                            color = c.textMuted,
                        )
                    }
                    val busy = updateState is UpdateUiState.Checking || updateState is UpdateUiState.Downloading
                    HzOutlineButton(
                        text = if (updateState is UpdateUiState.Checking) "检查中..." else "检查应用更新",
                        enabled = !busy,
                        onClick = { scope.launch { appUpdater.checkForUpdates(silent = false) } },
                    )
                }

                when (val st = updateState) {
                    is UpdateUiState.UpToDate -> {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "当前已是最新版本 (v${st.currentVersion})",
                            fontSize = 11.sp,
                            color = c.success,
                        )
                    }

                    is UpdateUiState.Available -> {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "发现新版本 v${st.manifest.versionName}${if (st.manifest.changelog.isNotBlank()) "：${st.manifest.changelog}" else ""}",
                            fontSize = 11.sp,
                            color = c.accent,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        HzPrimaryButton(
                            text = "立即更新 v${st.manifest.versionName}",
                            modifier = Modifier.fillMaxWidth().height(38.dp),
                            onClick = {
                                appUpdater.startBackgroundDownload(st.manifest, st.prefixes)
                            },
                        )
                    }

                    is UpdateUiState.Downloading -> {
                        Spacer(modifier = Modifier.height(8.dp))
                        LinearProgressIndicator(
                            progress = { (st.progress / 100f).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(3.dp),
                            color = c.accent,
                            trackColor = c.bgSubtle,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = if (st.totalBytes > 0) {
                                "${String.format("%.1f%%", st.progress)} · ${MediaStoreSaver.formatBytes(st.downloadedBytes)} / ${MediaStoreSaver.formatBytes(st.totalBytes)} (${st.activeSource})"
                            } else {
                                "已下载 ${MediaStoreSaver.formatBytes(st.downloadedBytes)} (${st.activeSource})"
                            },
                            style = MonoTabularStyle,
                            color = c.textSecondary,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            HzOutlineButton(
                                text = "查看弹窗",
                                modifier = Modifier.weight(1f),
                                onClick = { appUpdater.showUpdateDialog() },
                            )
                            HzOutlineButton(
                                text = "取消",
                                modifier = Modifier.weight(1f),
                                contentColor = c.danger,
                                onClick = { appUpdater.cancelDownload() },
                            )
                        }
                    }

                    is UpdateUiState.ReadyToInstall -> {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = if (st.needsInstallPermission) {
                                "请先授予「安装未知应用」权限，然后点击立即安装。"
                            } else {
                                "v${st.manifest.versionName} 下载并校验完成，可覆盖安装。"
                            },
                            fontSize = 11.sp,
                            color = c.success,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        HzPrimaryButton(
                            text = "立即安装",
                            modifier = Modifier.fillMaxWidth().height(38.dp),
                            onClick = { appUpdater.launchApkInstall(context, st.apkFilePath) },
                        )
                    }

                    is UpdateUiState.Error -> {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(text = st.message, fontSize = 11.sp, color = c.danger)
                    }

                    else -> Unit
                }
            }
        }

        item {
            Text(
                text = "Hangar Zero Android v${BuildConfig.VERSION_NAME} · arm64-v8a",
                style = MonoTabularStyle,
                color = c.textMuted,
            )
        }
    }
}
