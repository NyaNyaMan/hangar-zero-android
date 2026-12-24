package com.hangarzero.android.core

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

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
) {
    val activeProxyUrl: String?
        get() = if (proxyMode == ProxyMode.CUSTOM) proxyUrl.trim().takeIf { it.isNotEmpty() } else null
}

class SettingsRepository(private val context: Context) {
    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val PROXY_MODE = stringPreferencesKey("proxy_mode")
        val PROXY_URL = stringPreferencesKey("proxy_url")
        val BYPASS_DOMESTIC_PROXY = booleanPreferencesKey("bypass_domestic_proxy")
    }

    val settingsFlow: Flow<AppSettings> = context.hangarDataStore.data.map { prefs ->
        AppSettings(
            themeMode = ThemeMode.fromKey(prefs[Keys.THEME_MODE]),
            proxyMode = ProxyMode.fromKey(prefs[Keys.PROXY_MODE]),
            proxyUrl = prefs[Keys.PROXY_URL].orEmpty(),
            bypassProxyForDomestic = prefs[Keys.BYPASS_DOMESTIC_PROXY] ?: true,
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
}
