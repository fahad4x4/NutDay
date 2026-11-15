package com.abufaisal.nutday.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.abufaisal.nutday.domain.model.ThemeMode

private val DarkColors = darkColorScheme(
    primary = BrandYellow,
    onPrimary = BrandInk,
    primaryContainer = BrandOlive,
    onPrimaryContainer = BrandCream,
    secondary = BrandSun,
    onSecondary = BrandInk,
    secondaryContainer = BrandDarkElevated,
    onSecondaryContainer = BrandSun,
    tertiary = BrandGreen,
    onTertiary = BrandInk,
    background = BrandDark,
    onBackground = BrandCream,
    surface = BrandDark,
    onSurface = BrandCream,
    surfaceVariant = BrandDarkSurface,
    onSurfaceVariant = BrandMuted,
    surfaceContainer = BrandDarkSurface,
    surfaceContainerHigh = BrandDarkElevated,
    surfaceContainerHighest = ColorTokens.SurfaceHighest,
    outline = ColorTokens.Outline,
    outlineVariant = ColorTokens.OutlineVariant,
    error = BrandError,
    onError = BrandInk,
    scrim = BrandInk,
)

private val LightColors = lightColorScheme(
    primary = ColorTokens.LightPrimary,
    onPrimary = BrandCream,
    primaryContainer = BrandSun,
    onPrimaryContainer = BrandInk,
    secondary = ColorTokens.LightSecondary,
    onSecondary = BrandCream,
    secondaryContainer = ColorTokens.LightSecondaryContainer,
    onSecondaryContainer = BrandInk,
    tertiary = ColorTokens.LightTertiary,
    onTertiary = BrandCream,
    background = BrandCream,
    onBackground = BrandInk,
    surface = BrandCream,
    onSurface = BrandInk,
    surfaceVariant = ColorTokens.LightSurfaceVariant,
    onSurfaceVariant = ColorTokens.LightMuted,
    surfaceContainer = ColorTokens.LightSurfaceContainer,
    surfaceContainerHigh = ColorTokens.LightSurfaceContainerHigh,
    surfaceContainerHighest = ColorTokens.LightSurfaceHighest,
    outline = ColorTokens.LightOutline,
    outlineVariant = ColorTokens.LightOutlineVariant,
    error = ColorTokens.LightError,
    onError = BrandCream,
    scrim = BrandInk,
)

private object ColorTokens {
    val SurfaceHighest = androidx.compose.ui.graphics.Color(0xFF373226)
    val Outline = androidx.compose.ui.graphics.Color(0xFF756D5A)
    val OutlineVariant = androidx.compose.ui.graphics.Color(0xFF4A4437)
    val LightPrimary = androidx.compose.ui.graphics.Color(0xFF6A5100)
    val LightSecondary = androidx.compose.ui.graphics.Color(0xFF6F5B00)
    val LightSecondaryContainer = androidx.compose.ui.graphics.Color(0xFFFFE17A)
    val LightTertiary = androidx.compose.ui.graphics.Color(0xFF3F6B3F)
    val LightSurfaceVariant = androidx.compose.ui.graphics.Color(0xFFF0E7D2)
    val LightMuted = androidx.compose.ui.graphics.Color(0xFF6D6554)
    val LightSurfaceContainer = androidx.compose.ui.graphics.Color(0xFFF6EEDD)
    val LightSurfaceContainerHigh = androidx.compose.ui.graphics.Color(0xFFF0E6D1)
    val LightSurfaceHighest = androidx.compose.ui.graphics.Color(0xFFEAE0C8)
    val LightOutline = androidx.compose.ui.graphics.Color(0xFF827966)
    val LightOutlineVariant = androidx.compose.ui.graphics.Color(0xFFD4C9B1)
    val LightError = androidx.compose.ui.graphics.Color(0xFFB3261E)
}

@Composable
fun NutDayTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val dark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val context = LocalContext.current
    val colors = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> DarkColors
        else -> LightColors
    }
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? android.app.Activity)?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }
    MaterialTheme(
        colorScheme = colors,
        typography = NutDayTypography,
        shapes = NutDayShapes,
        content = content,
    )
}
