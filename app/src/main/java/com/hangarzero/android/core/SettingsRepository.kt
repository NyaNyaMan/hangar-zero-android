package com.hangarzero.android.core

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val Context.hangarDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "hangar_zero_settings",
)

enum class ThemeMode(val key: String, val label: String) {
    SYSTEM("system", "跟随系统"),
    LIGHT("light", "浅灰"),
    DARK("dark", "炭灰");

    companion object {
        fun fromKey(key: String?): ThemeMode = entries.firstOrNull { it.key == key } ?: SYSTEM
    }
}

enum class ProxyMode(val key: String, val label: String) {
    DIRECT("direct", "直连"),
    CUSTOM("custom", "自定义代理");

    companion object {
        fun fromKey(key: String?): ProxyMode = entries.firstOrNull { it.key == key } ?: DIRECT
    }
}

data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val proxyMode: ProxyMode = ProxyMode.DIRECT,
    val proxyUrl: String = "",
    val bypassProxyForDomestic: Boolean = true,
    val enableWebSniffFallback: Boolean = true,
    val cookiesEnabled: Boolean = false,
    val cookiesFileName: String = "",
    val cookiesUpdatedAt: String = "",
) {
    val activeProxyUrl: String?
        get() = if (proxyMode == ProxyMode.CUSTOM) proxyUrl.trim().takeIf { it.isNotEmpty() } else null

    val hasImportedCookies: Boolean
        get() = cookiesFileName.isNotBlank()
}

class SettingsRepository(private val context: Context) {
    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val PROXY_MODE = stringPreferencesKey("proxy_mode")
        val PROXY_URL = stringPreferencesKey("proxy_url")
        val BYPASS_DOMESTIC_PROXY = booleanPreferencesKey("bypass_domestic_proxy")
        val ENABLE_WEB_SNIFF_FALLBACK = booleanPreferencesKey("enable_web_sniff_fallback")
        val COOKIES_ENABLED = booleanPreferencesKey("cookies_enabled")
        val COOKIES_FILE_NAME = stringPreferencesKey("cookies_file_name")
        val COOKIES_UPDATED_AT = stringPreferencesKey("cookies_updated_at")
    }

    val cookiesFile: File
        get() = File(context.filesDir, COOKIES_RELATIVE_PATH)

    val settingsFlow: Flow<AppSettings> = context.hangarDataStore.data.map { prefs ->
        AppSettings(
            themeMode = ThemeMode.fromKey(prefs[Keys.THEME_MODE]),
            proxyMode = ProxyMode.fromKey(prefs[Keys.PROXY_MODE]),
            proxyUrl = prefs[Keys.PROXY_URL].orEmpty(),
            bypassProxyForDomestic = prefs[Keys.BYPASS_DOMESTIC_PROXY] ?: true,
            enableWebSniffFallback = prefs[Keys.ENABLE_WEB_SNIFF_FALLBACK] ?: true,
            cookiesEnabled = prefs[Keys.COOKIES_ENABLED] ?: false,
            cookiesFileName = prefs[Keys.COOKIES_FILE_NAME].orEmpty(),
            cookiesUpdatedAt = prefs[Keys.COOKIES_UPDATED_AT].orEmpty(),
        )
    }

    suspend fun currentSettings(): AppSettings = settingsFlow.first()

    suspend fun setThemeMode(mode: ThemeMode) {
        context.hangarDataStore.edit { it[Keys.THEME_MODE] = mode.key }
    }

    suspend fun saveProxy(mode: ProxyMode, url: String) {
        context.hangarDataStore.edit { prefs ->
            prefs[Keys.PROXY_MODE] = mode.key
            prefs[Keys.PROXY_URL] = url.trim()
        }
    }

    suspend fun setBypassProxyForDomestic(enabled: Boolean) {
        context.hangarDataStore.edit { it[Keys.BYPASS_DOMESTIC_PROXY] = enabled }
    }

    suspend fun setEnableWebSniffFallback(enabled: Boolean) {
        context.hangarDataStore.edit { it[Keys.ENABLE_WEB_SNIFF_FALLBACK] = enabled }
    }

    suspend fun importCookiesFromUri(uri: Uri): String = withContext(Dispatchers.IO) {
        val displayName = queryDisplayName(uri) ?: "cookies.txt"
        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                total += n
                if (total > MAX_COOKIES_BYTES) {
                    throw IOException("cookies.txt 文件过大（上限 5 MB）")
                }
                out.write(buf, 0, n)
            }
            out.toByteArray()
        } ?: throw IOException("无法读取所选文件")

        if (bytes.isEmpty()) {
            throw IOException("所选文件为空")
        }
        if (bytes.any { it == 0.toByte() }) {
            throw IOException("所选文件包含二进制字节，请确认是文本格式 cookies.txt")
        }

        val text = String(bytes, Charsets.UTF_8)
        val looksLikeNetscape = text.lineSequence().any { rawLine ->
            val line = rawLine.trim()
            line.startsWith("# Netscape", ignoreCase = true) ||
                line.startsWith("# HTTP Cookie", ignoreCase = true) ||
                line.split('\t').size >= 6
        }
        if (!looksLikeNetscape) {
            throw IOException("文件不符合 Netscape cookies.txt 格式（缺少制表符分隔记录或文件头）")
        }

        val target = cookiesFile
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "cookies.txt.tmp")
        FileOutputStream(tmp).use { it.write(bytes) }
        if (target.exists()) target.delete()
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }

        val updatedAt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
        context.hangarDataStore.edit { prefs ->
            prefs[Keys.COOKIES_ENABLED] = true
            prefs[Keys.COOKIES_FILE_NAME] = displayName
            prefs[Keys.COOKIES_UPDATED_AT] = updatedAt
        }
        displayName
    }

    suspend fun setCookiesEnabled(enabled: Boolean) {
        context.hangarDataStore.edit { it[Keys.COOKIES_ENABLED] = enabled }
    }

    suspend fun clearCookies() = withContext(Dispatchers.IO) {
        if (cookiesFile.exists()) cookiesFile.delete()
        context.hangarDataStore.edit { prefs ->
            prefs[Keys.COOKIES_ENABLED] = false
            prefs[Keys.COOKIES_FILE_NAME] = ""
            prefs[Keys.COOKIES_UPDATED_AT] = ""
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0)?.takeIf(String::isNotBlank) else null
            }
        }.getOrNull()
    }

    companion object {
        const val COOKIES_RELATIVE_PATH = "cookies/cookies.txt"
        private const val MAX_COOKIES_BYTES = 5 * 1024 * 1024
    }
}
