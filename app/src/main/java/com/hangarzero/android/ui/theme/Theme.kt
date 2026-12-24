package com.hangarzero.android.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import com.hangarzero.android.core.ThemeMode

@Immutable
data class HangarColors(
    val bgCanvas: Color,
    val bgSurface: Color,
    val bgSubtle: Color,
    val borderSubtle: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val accent: Color,
    val accentOn: Color,
    val success: Color,
    val danger: Color,
    val isDark: Boolean,
)

private val LightHangarColors = HangarColors(
    bgCanvas = Color(0xFFF8F8F7),
    bgSurface = Color(0xFFFFFFFF),
    bgSubtle = Color(0xFFF1F1EF),
    borderSubtle = Color(0xFFE5E5E3),
    textPrimary = Color(0xFF18181B),
    textSecondary = Color(0xFF52525B),
    textMuted = Color(0xFF71717A),
    accent = Color(0xFF2F6FEB),
    accentOn = Color(0xFFFFFFFF),
    success = Color(0xFF16A34A),
    danger = Color(0xFFDC2626),
    isDark = false,
)

private val DarkHangarColors = HangarColors(
    bgCanvas = Color(0xFF141415),
    bgSurface = Color(0xFF1C1C1E),
    bgSubtle = Color(0xFF242426),
    borderSubtle = Color(0xFF2C2C2E),
    textPrimary = Color(0xFFF4F4F5),
    textSecondary = Color(0xFFA1A1AA),
    textMuted = Color(0xFF71717A),
    accent = Color(0xFF3B82F6),
    accentOn = Color(0xFFFFFFFF),
    success = Color(0xFF22C55E),
    danger = Color(0xFFEF4444),
    isDark = true,
)

val LocalHangarColors = staticCompositionLocalOf { LightHangarColors }

val MonoTabularStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontFeatureSettings = "tnum",
    fontSize = 11.sp,
    lineHeight = 16.sp,
)

@Composable
fun HangarZeroTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit,
) {
    val isDark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val hzColors = if (isDark) DarkHangarColors else LightHangarColors
    val m3Scheme = if (isDark) {
        darkColorScheme(
            primary = hzColors.accent,
            onPrimary = hzColors.accentOn,
            background = hzColors.bgCanvas,
            onBackground = hzColors.textPrimary,
            surface = hzColors.bgSurface,
            onSurface = hzColors.textPrimary,
            surfaceVariant = hzColors.bgSubtle,
            onSurfaceVariant = hzColors.textSecondary,
            outline = hzColors.borderSubtle,
            error = hzColors.danger,
        )
    } else {
        lightColorScheme(
            primary = hzColors.accent,
            onPrimary = hzColors.accentOn,
            background = hzColors.bgCanvas,
            onBackground = hzColors.textPrimary,
            surface = hzColors.bgSurface,
            onSurface = hzColors.textPrimary,
            surfaceVariant = hzColors.bgSubtle,
            onSurfaceVariant = hzColors.textSecondary,
            outline = hzColors.borderSubtle,
            error = hzColors.danger,
        )
    }

    CompositionLocalProvider(LocalHangarColors provides hzColors) {
        MaterialTheme(
            colorScheme = m3Scheme,
            content = content,
        )
    }
}
