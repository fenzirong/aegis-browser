package com.aegis.browser.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.compose.foundation.shape.RoundedCornerShape

/**
 * Refined Mixia-inspired minimalist color palette:
 * - Pure, crisp light surfaces with subtle cool-gray cards
 * - Deep, eye-friendly dark mode surfaces
 * - Distinct functional accents: Ocean Blue (primary), Jade Teal (fingerprint/privacy), Violet (extensions/incognito)
 */
private val MixiaBlueLight = Color(0xFF1677FF)
private val MixiaBlueContainerLight = Color(0xFFE8F2FF)
private val MixiaTealLight = Color(0xFF0F766E)
private val MixiaTealContainerLight = Color(0xFFE0F4F1)
private val MixiaVioletLight = Color(0xFF6D28D9)
private val MixiaVioletContainerLight = Color(0xFFF0E8FF)

private val MixiaBlueDark = Color(0xFF60A5FA)
private val MixiaBlueContainerDark = Color(0xFF172B4D)
private val MixiaTealDark = Color(0xFF2DD4BF)
private val MixiaTealContainerDark = Color(0xFF113330)
private val MixiaVioletDark = Color(0xFFA78BFA)
private val MixiaVioletContainerDark = Color(0xFF2B1D4A)

private val MixiaLightColors = lightColorScheme(
    primary = MixiaBlueLight,
    onPrimary = Color.White,
    primaryContainer = MixiaBlueContainerLight,
    onPrimaryContainer = Color(0xFF0A397A),
    secondary = MixiaTealLight,
    onSecondary = Color.White,
    secondaryContainer = MixiaTealContainerLight,
    onSecondaryContainer = Color(0xFF08423D),
    tertiary = MixiaVioletLight,
    onTertiary = Color.White,
    tertiaryContainer = MixiaVioletContainerLight,
    onTertiaryContainer = Color(0xFF3D1380),
    background = Color(0xFFFFFFFF),
    onBackground = Color(0xFF14171F),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF14171F),
    surfaceVariant = Color(0xFFF2F4F8),
    onSurfaceVariant = Color(0xFF5F6778),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF7F8FA),
    surfaceContainer = Color(0xFFF1F3F7),
    surfaceContainerHigh = Color(0xFFE8ECF2),
    surfaceContainerHighest = Color(0xFFDFE4EC),
    outline = Color(0xFFC7CEDB),
    outlineVariant = Color(0xFFE7EAF0),
    error = Color(0xFFD93025),
    onError = Color.White,
    errorContainer = Color(0xFFFDE8E7),
    onErrorContainer = Color(0xFF7A1510),
)

private val MixiaDarkColors = darkColorScheme(
    primary = MixiaBlueDark,
    onPrimary = Color(0xFF082247),
    primaryContainer = MixiaBlueContainerDark,
    onPrimaryContainer = Color(0xFFD6E8FF),
    secondary = MixiaTealDark,
    onSecondary = Color(0xFF042B27),
    secondaryContainer = MixiaTealContainerDark,
    onSecondaryContainer = Color(0xFFCCFBF1),
    tertiary = MixiaVioletDark,
    onTertiary = Color(0xFF230A52),
    tertiaryContainer = MixiaVioletContainerDark,
    onTertiaryContainer = Color(0xFFEDE9FE),
    background = Color(0xFF0D1016),
    onBackground = Color(0xFFE8ECF4),
    surface = Color(0xFF11151D),
    onSurface = Color(0xFFE8ECF4),
    surfaceVariant = Color(0xFF1C222E),
    onSurfaceVariant = Color(0xFF94A0B8),
    surfaceContainerLowest = Color(0xFF0A0D12),
    surfaceContainerLow = Color(0xFF141923),
    surfaceContainer = Color(0xFF1A202C),
    surfaceContainerHigh = Color(0xFF222938),
    surfaceContainerHighest = Color(0xFF2B3345),
    outline = Color(0xFF3E485C),
    outlineVariant = Color(0xFF252D3D),
    error = Color(0xFFF87171),
    onError = Color(0xFF450A0A),
    errorContainer = Color(0xFF5C1515),
    onErrorContainer = Color(0xFFFEE2E2),
)

private val MixiaShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

@Composable
fun AegisBrowserTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> MixiaDarkColors
        else -> MixiaLightColors
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val insetsController = WindowCompat.getInsetsController(window, view)
            insetsController.isAppearanceLightStatusBars = !darkTheme
            insetsController.isAppearanceLightNavigationBars = !darkTheme
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        shapes = MixiaShapes,
        content = content,
    )
}
