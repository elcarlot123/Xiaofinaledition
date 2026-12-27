package com.multiai.core.designsystem.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf

val LocalXiaoPreset = staticCompositionLocalOf { ThemePresetLoader.builtInObsidian }

@Composable
fun MultiAiTheme(
    preset: XiaoThemePreset = ThemePresetLoader.builtInObsidian,
    content: @Composable () -> Unit,
) {
    val colorScheme = darkColorScheme(
        primary = preset.primary,
        onPrimary = preset.onPrimary,
        secondary = preset.secondary,
        background = preset.background,
        onBackground = preset.onBackground,
        surface = preset.surface,
        onSurface = preset.onSurface,
        surfaceVariant = preset.surfaceVariant,
        onSurfaceVariant = preset.onSurfaceVariant,
        outline = preset.outline,
        outlineVariant = preset.outline.copy(alpha = 0.55f),
        error = preset.danger,
        surfaceContainerLowest = preset.background,
        surfaceContainerLow = preset.surface,
        surfaceContainer = preset.surface,
        surfaceContainerHigh = preset.surfaceVariant,
        surfaceContainerHighest = preset.surfaceVariant.copy(alpha = 0.92f),
    )

    CompositionLocalProvider(LocalXiaoPreset provides preset) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = XiaoTypography,
            shapes = XiaoShapes,
            content = content,
        )
    }
}
